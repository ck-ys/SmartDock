package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.gateway.kb.KbDocumentStatus;
import com.smartdock.assistant.domain.gateway.kb.KbErrorType;
import com.smartdock.assistant.domain.gateway.kb.KbProviderException;
import com.smartdock.assistant.domain.gateway.kb.KbSsrfException;
import com.smartdock.assistant.domain.gateway.kb.KbUploadFile;
import com.smartdock.assistant.domain.gateway.kb.KnowledgeProvider;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.model.KbDocument;
import com.smartdock.assistant.domain.vo.KbDocumentListVo;
import com.smartdock.assistant.domain.vo.KbDocumentVo;
import com.smartdock.assistant.mapper.KbDocumentMapper;
import com.smartdock.assistant.support.KbSnippetSanitizer;
import com.smartdock.assistant.support.KbUploadValidator;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 知识库文档服务（WP2）：上传 / 列表（本地台账 + 知识库服务文档合并） / 重试 / 删除。
 *
 * <p>上传：扩展名 + MIME + 文件头三重校验、文件名净化、单文件 ≤50MB、租户配额默认 500 篇 / 5GB、
 * SHA-256 去重（同库同哈希已存在则提示；仅 FAILED 旧台账允许替换）、临时文件 finally 清理、
 * 先写 UPLOADING 台账再调外库并回写状态。删除：先删外部再删本地，外部失败保留台账并报错。
 * 列表：每次拉取知识库服务文档与本地台账对齐（与左栏文档数同源），外部自有文档只读展示；
 * 外库不可用时保留本地台账并标记降级，不抛错。台账不保存文档正文与凭据。</p>
 */
@Slf4j
@Service
public class AssistantKbDocumentService {

    private static final int EXTERNAL_LIST_PAGE_SIZE = 100;
    /** 分页安全上限：最多 10 页 × 100 = 1000 条，防外库分页异常导致死循环 */
    private static final int EXTERNAL_LIST_MAX_PAGES = 10;
    private static final String EXTERNAL_UNAVAILABLE_MESSAGE = "知识库服务暂不可用，下面只显示本系统上传的文档";
    private static final String UNTITLED_FILE_NAME = "未命名文档";

    private final KbDocumentMapper documentMapper;
    private final AssistantKbConnectionService connectionService;
    private final AssistantKbProviderRegistry providerRegistry;
    /** 同租户上传串行段（去重 / 配额 / 替换 / 台账写入），防并发同哈希双写与配额竞态 */
    private static final ReentrantLock[] UPLOAD_LOCKS = new ReentrantLock[64];

    static {
        for (int i = 0; i < UPLOAD_LOCKS.length; i++) {
            UPLOAD_LOCKS[i] = new ReentrantLock();
        }
    }

    @Value("${smartdock.assistant.kb.max-file-bytes:52428800}")
    long maxFileBytes = 50L * 1024 * 1024;

    @Value("${smartdock.assistant.kb.max-documents:500}")
    long maxDocuments = 500L;

    @Value("${smartdock.assistant.kb.max-total-bytes:5368709120}")
    long maxTotalBytes = 5L * 1024 * 1024 * 1024;

    public AssistantKbDocumentService(KbDocumentMapper documentMapper,
                                      AssistantKbConnectionService connectionService,
                                      AssistantKbProviderRegistry providerRegistry) {
        this.documentMapper = documentMapper;
        this.connectionService = connectionService;
        this.providerRegistry = providerRegistry;
    }

    /** 上传文档到当前租户启用连接下的指定知识库 */
    public KbDocumentVo upload(String tenantId, Long userId, String kbId, MultipartFile file) {
        if (kbId == null || kbId.isBlank()) {
            throw new ServiceException("请选择知识库", 400);
        }
        String targetKbId = kbId.trim();
        if (targetKbId.length() > 128) {
            throw new ServiceException("知识库标识不能超过 128 个字符", 400);
        }
        if (file == null || file.isEmpty()) {
            throw new ServiceException("上传文件为空", 400);
        }
        KbConnection conn = connectionService.requireEnabledConnection(tenantId);
        KnowledgeProvider provider = providerRegistry.requireAvailable(conn.getProvider());

        String sanitized = KbUploadValidator.sanitizeFileName(file.getOriginalFilename());
        String mime = normalizeMime(file.getContentType());
        KbUploadValidator.precheck(sanitized, file.getContentType(), file.getSize(), maxFileBytes);
        Path temp = null;
        try {
            temp = Files.createTempFile("smartdock-kb-", ".upload");
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            }
            long size = Files.size(temp);
            KbUploadValidator.validate(sanitized, file.getContentType(), temp, size, maxFileBytes);
            String contentHash = sha256Hex(temp);
            // 先解密凭据：密钥未配置等失败发生在任何台账 / 外库写操作之前
            String plainKey = connectionService.decryptCredential(conn);

            KbDocument ledger;
            ReentrantLock lock = uploadLock(tenantId);
            lock.lock();
            try {
                List<KbDocument> sameHash = documentMapper.selectByHash(tenantId, conn.getId(), targetKbId,
                    contentHash);
                List<KbDocument> replaceable = new ArrayList<>();
                if (sameHash != null) {
                    for (KbDocument row : sameHash) {
                        if (KbDocumentStatus.FAILED.equals(row.getUploadStatus())) {
                            replaceable.add(row);
                        } else {
                            throw new ServiceException("该知识库中已存在相同内容的文件：" + sanitized, 409);
                        }
                    }
                }
                // 配额按「替换旧 FAILED 台账后的最终数量与容量」判断，避免满额时无法用原文件重传替换
                long replaceCount = replaceable.size();
                long replaceBytes = 0L;
                for (KbDocument old : replaceable) {
                    replaceBytes += old.getSizeBytes() == null ? 0L : old.getSizeBytes();
                }
                long documentCount = documentMapper.countByTenant(tenantId);
                if (documentCount - replaceCount >= maxDocuments) {
                    throw new ServiceException("知识库文档数量已达上限（" + maxDocuments + " 篇）", 400);
                }
                long totalSize = documentMapper.sumSizeByTenant(tenantId);
                if (totalSize - replaceBytes + size > maxTotalBytes) {
                    throw new ServiceException("知识库存储容量不足（已达上限）", 400);
                }
                for (KbDocument old : replaceable) {
                    deleteExternalBeforeReplace(conn, provider, plainKey, targetKbId, old);
                    documentMapper.deleteByIdTenant(tenantId, old.getId());
                }

                ledger = new KbDocument();
                ledger.setId(IdWorker.getId());
                ledger.setTenantId(tenantId);
                ledger.setConnectionId(conn.getId());
                ledger.setKbId(targetKbId);
                ledger.setFileName(sanitized);
                ledger.setMimeType(mime);
                ledger.setSizeBytes(size);
                ledger.setContentHash(contentHash);
                ledger.setUploadStatus(KbDocumentStatus.UPLOADING);
                ledger.setCreateBy(userId);
                ledger.setUpdateBy(userId);
                documentMapper.insertDocument(ledger);
            } finally {
                lock.unlock();
            }

            KbDocumentStatus providerStatus;
            try {
                providerStatus = provider.uploadDocument(conn, plainKey, targetKbId,
                    new KbUploadFile(sanitized, mime, temp, size));
            } catch (KbProviderException e) {
                String message = readable(e);
                documentMapper.updateUploadResult(tenantId, ledger.getId(), null,
                    KbDocumentStatus.FAILED, message, userId);
                log.warn("[KB-AUDIT] action=upload tenant={} user={} connectionId={} kbId={} file={}"
                    + " result=FAILED errorType={}", tenantId, userId, conn.getId(), targetKbId,
                    sanitized, e.errorType());
                throw new ServiceException("知识库服务调用失败：" + message, 502);
            } catch (KbSsrfException e) {
                String message = e.getMessage();
                documentMapper.updateUploadResult(tenantId, ledger.getId(), null,
                    KbDocumentStatus.FAILED, message, userId);
                throw new ServiceException(message, 400);
            } catch (RuntimeException e) {
                documentMapper.updateUploadResult(tenantId, ledger.getId(), null,
                    KbDocumentStatus.FAILED, "知识库服务调用失败", userId);
                log.warn("[KB-AUDIT] action=upload tenant={} user={} connectionId={} kbId={} result=FAILED",
                    tenantId, userId, conn.getId(), targetKbId);
                throw new ServiceException("知识库服务调用失败", 502);
            }

            String status = providerStatus.uploadStatus() == null
                ? KbDocumentStatus.PARSING : providerStatus.uploadStatus();
            String errorMessage = providerStatus.errorMessage();
            int updated = documentMapper.updateUploadResult(tenantId, ledger.getId(), providerStatus.externalDocId(),
                status, errorMessage, userId);
            if (updated == 0) {
                // 台账在上传期间被删除：回滚已上传的外部文档，避免留下孤儿
                String externalId = providerStatus.externalDocId();
                if (externalId != null && !externalId.isBlank()) {
                    try {
                        provider.deleteDocument(conn, plainKey, targetKbId, externalId);
                    } catch (RuntimeException cleanupError) {
                        log.error("[KB-AUDIT] action=upload-orphan-cleanup tenant={} docId={} errorType={}",
                            tenantId, ledger.getId(), cleanupError.getClass().getSimpleName());
                    }
                }
                throw new ServiceException("文档台账已被删除，上传已回滚", 409);
            }
            log.info("[KB-AUDIT] action=upload tenant={} user={} connectionId={} kbId={} file={} docId={} status={}",
                tenantId, userId, conn.getId(), targetKbId, sanitized, ledger.getId(), status);
            return new KbDocumentVo(ledger.getId(), ledger.getConnectionId(), ledger.getKbId(),
                providerStatus.externalDocId(), ledger.getFileName(), ledger.getMimeType(),
                ledger.getSizeBytes(), status, errorMessage, null, null,
                KbDocumentVo.ORIGIN_LOCAL, false);
        } catch (IOException e) {
            throw new ServiceException("保存上传文件失败", 500);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException e) {
                    log.warn("知识库上传临时文件清理失败: {}", e.getClass().getSimpleName());
                }
            }
        }
    }

    /**
     * 台账列表：本地台账与知识库服务文档对齐合并（与左栏文档数同源）。
     *
     * <p>每次列表都拉取知识库服务文档（分页到短页或安全上限），命中本地台账的行保留本地身份
     * （可删除 / 重试）并刷新状态；未命中的外部文档输出只读行（不落库、不自动同步）。
     * 外库不可用时不抛错，保留本地台账并返回降级标记。</p>
     */
    public KbDocumentListVo list(String tenantId, Long userId, String kbId) {
        KbConnection conn = connectionService.findConnectionByTenant(tenantId);
        if (conn == null) {
            return new KbDocumentListVo(List.of(), false, null);
        }
        String requestedKbId = (kbId == null || kbId.isBlank()) ? null : kbId.trim();
        // 只列当前租户连接勾选允许的库：指定不在允许范围的 kbId 不拉外部、也不回本地行
        Set<String> allowedKbIds = normalizeAllowedKbIds(connectionService.allowedKbIds(conn));
        if (requestedKbId != null && !allowedKbIds.contains(requestedKbId)) {
            return new KbDocumentListVo(List.of(), false, null);
        }
        List<KbDocument> rows = requestedKbId != null
            ? documentMapper.selectByTenantConnectionKb(tenantId, conn.getId(), requestedKbId)
            : documentMapper.selectByTenantConnection(tenantId, conn.getId());
        if (rows == null) {
            rows = List.of();
        }
        // 本地台账同样只保留允许库的行（历史库/已取消勾选的库不展示、不触发外呼）
        List<KbDocument> allowedRows = new ArrayList<>(rows.size());
        for (KbDocument row : rows) {
            String rowKbId = row == null || row.getKbId() == null ? null : row.getKbId().trim();
            if (rowKbId != null && allowedKbIds.contains(rowKbId)) {
                allowedRows.add(row);
            }
        }
        rows = allowedRows;

        List<ExternalDocument> externalDocs = new ArrayList<>();
        boolean externalUnavailable = false;
        String externalMessage = null;
        List<String> targetKbIds = resolveExternalKbIds(allowedKbIds, requestedKbId);
        if (!targetKbIds.isEmpty()) {
            try {
                KnowledgeProvider provider = providerRegistry.requireAvailable(conn.getProvider());
                String plainKey = connectionService.decryptCredential(conn);
                for (String targetKbId : targetKbIds) {
                    pullExternalDocuments(conn, provider, plainKey, targetKbId, externalDocs);
                }
            } catch (RuntimeException e) {
                // 外库 / 凭据 / 注册表不可用：降级为本地台账，避免列表接口 500
                externalUnavailable = true;
                externalMessage = EXTERNAL_UNAVAILABLE_MESSAGE;
                externalDocs = List.of();
                log.warn("知识库文档列表拉取外部文档失败 connectionId={} type={}",
                    conn.getId(), e.getClass().getSimpleName());
            }
        }

        Map<String, KbDocumentStatus> externalByKey = new LinkedHashMap<>();
        for (ExternalDocument doc : externalDocs) {
            externalByKey.putIfAbsent(externalKey(doc.kbId(), doc.status().externalDocId()), doc.status());
        }

        List<KbDocumentVo> items = new ArrayList<>(rows.size() + externalByKey.size());
        Set<String> matchedKeys = new LinkedHashSet<>();
        for (KbDocument row : rows) {
            String key = (row.getKbId() == null || row.getExternalDocId() == null)
                ? null : externalKey(row.getKbId(), row.getExternalDocId());
            if (key != null) {
                matchedKeys.add(key);
                KbDocumentStatus status = externalByKey.get(key);
                if (status != null) {
                    mergeExternalStatus(tenantId, userId, row, status);
                }
            }
            items.add(toVo(row));
        }
        for (ExternalDocument doc : externalDocs) {
            String key = externalKey(doc.kbId(), doc.status().externalDocId());
            if (!matchedKeys.add(key)) {
                // 已命中本地台账或同一次拉取内重复返回的外部文档只展示一行
                continue;
            }
            items.add(toExternalVo(conn, doc.kbId(), doc.status()));
        }
        return new KbDocumentListVo(items, externalUnavailable, externalMessage);
    }

    /** 拉外部文档的目标知识库：只允许连接勾选允许的库；指定 kbId 不在允许范围返回空 */
    private List<String> resolveExternalKbIds(Set<String> allowedKbIds, String requestedKbId) {
        if (requestedKbId != null) {
            return allowedKbIds.contains(requestedKbId) ? List.of(requestedKbId) : List.of();
        }
        return new ArrayList<>(allowedKbIds);
    }

    private static Set<String> normalizeAllowedKbIds(List<String> allowed) {
        Set<String> out = new LinkedHashSet<>();
        if (allowed == null) {
            return out;
        }
        for (String id : allowed) {
            if (id != null && !id.isBlank()) {
                out.add(id.trim());
            }
        }
        return out;
    }

    /** 分页拉取单个知识库的外部文档，直到返回短页或达到安全上限 */
    private void pullExternalDocuments(KbConnection conn, KnowledgeProvider provider, String plainKey,
                                       String targetKbId, List<ExternalDocument> sink) {
        for (int page = 1; page <= EXTERNAL_LIST_MAX_PAGES; page++) {
            List<KbDocumentStatus> batch = provider.listDocuments(conn, plainKey, targetKbId,
                page, EXTERNAL_LIST_PAGE_SIZE);
            if (batch == null || batch.isEmpty()) {
                break;
            }
            for (KbDocumentStatus status : batch) {
                if (status == null || status.externalDocId() == null
                    || status.externalDocId().isBlank()) {
                    continue;
                }
                sink.add(new ExternalDocument(targetKbId, status));
            }
            if (batch.size() < EXTERNAL_LIST_PAGE_SIZE) {
                break;
            }
        }
    }

    private void mergeExternalStatus(String tenantId, Long userId, KbDocument row,
                                     KbDocumentStatus status) {
        if (status == null || status.uploadStatus() == null) {
            return;
        }
        String statusValue = KbDocumentStatus.normalizeParseStatus(status.uploadStatus());
        String errorMessage = status.errorMessage();
        boolean statusChanged = !statusValue.equals(row.getUploadStatus());
        boolean errorChanged = !equalNullable(errorMessage, row.getErrorMessage());
        if (!statusChanged && !errorChanged) {
            return;
        }
        try {
            documentMapper.updateStatus(tenantId, row.getId(), statusValue, errorMessage, userId);
        } catch (RuntimeException e) {
            // 状态回写失败不阻断列表读取，保留台账原状态
            log.warn("知识库文档状态回写失败 docId={} type={}", row.getId(),
                e.getClass().getSimpleName());
            return;
        }
        row.setUploadStatus(statusValue);
        row.setErrorMessage(errorMessage);
        row.setUpdateBy(userId);
    }

    private static String externalKey(String kbId, String externalDocId) {
        return (kbId == null ? "" : kbId) + '\u0000' + (externalDocId == null ? "" : externalDocId);
    }

    private static KbDocumentVo toExternalVo(KbConnection conn, String kbId, KbDocumentStatus status) {
        String fileName = KbSnippetSanitizer.sanitizeLabel(status.fileName(), 120);
        if (fileName.isBlank()) {
            fileName = UNTITLED_FILE_NAME;
        }
        String errorMessage = status.errorMessage();
        if (errorMessage != null && errorMessage.isBlank()) {
            errorMessage = null;
        }
        return new KbDocumentVo(
            null,
            conn.getId(),
            kbId,
            status.externalDocId(),
            fileName,
            null,
            null,
            KbDocumentStatus.normalizeParseStatus(status.uploadStatus()),
            errorMessage,
            null,
            null,
            KbDocumentVo.ORIGIN_EXTERNAL,
            true);
    }

    private record ExternalDocument(String kbId, KbDocumentStatus status) {
    }

    /** 重试解析失败的文档（仅 FAILED 且有外部编号） */
    public KbDocumentVo retry(String tenantId, Long userId, Long id) {
        KbDocument row = documentMapper.selectByIdTenant(tenantId, id);
        if (row == null) {
            throw new ServiceException("文档不存在", 404);
        }
        if (!KbDocumentStatus.FAILED.equals(row.getUploadStatus())) {
            throw new ServiceException("仅解析失败的文档可以重试", 400);
        }
        if (row.getExternalDocId() == null || row.getExternalDocId().isBlank()) {
            throw new ServiceException("该文档缺少外部编号，请重新上传", 400);
        }
        KbConnection conn = connectionService.findConnection(tenantId, row.getConnectionId());
        if (conn == null || !"1".equals(conn.getEnabled())) {
            throw new ServiceException("知识库连接不存在或已停用", 404);
        }
        KnowledgeProvider provider = providerRegistry.requireAvailable(conn.getProvider());
        String plainKey = connectionService.decryptCredential(conn);
        try {
            provider.retryDocument(conn, plainKey, row.getKbId(), row.getExternalDocId());
        } catch (KbProviderException e) {
            throw new ServiceException("知识库服务调用失败：" + readable(e), 502);
        } catch (KbSsrfException e) {
            throw new ServiceException(e.getMessage(), 400);
        }
        documentMapper.updateStatus(tenantId, id, KbDocumentStatus.PARSING, null, userId);
        row.setUploadStatus(KbDocumentStatus.PARSING);
        row.setErrorMessage(null);
        row.setUpdateBy(userId);
        log.info("[KB-AUDIT] action=retry tenant={} user={} docId={} externalDocId={}",
            tenantId, userId, id, row.getExternalDocId());
        return toVo(row);
    }

    /** 删除文档：先删外部再删本地；外部失败保留台账并报错 */
    public void delete(String tenantId, Long userId, Long id) {
        KbDocument row = documentMapper.selectByIdTenant(tenantId, id);
        if (row == null) {
            throw new ServiceException("文档不存在", 404);
        }
        if (KbDocumentStatus.UPLOADING.equals(row.getUploadStatus())) {
            throw new ServiceException("文档正在上传，暂时不能删除", 409);
        }
        if (row.getExternalDocId() != null && !row.getExternalDocId().isBlank()) {
            KbConnection conn = connectionService.findConnection(tenantId, row.getConnectionId());
            if (conn == null) {
                throw new ServiceException("知识库连接不存在，删除失败", 400);
            }
            KnowledgeProvider provider = providerRegistry.requireAvailable(conn.getProvider());
            String plainKey = connectionService.decryptCredential(conn);
            try {
                provider.deleteDocument(conn, plainKey, row.getKbId(), row.getExternalDocId());
            } catch (KbProviderException e) {
                throw new ServiceException("知识库文档删除失败：" + readable(e), 502);
            } catch (KbSsrfException e) {
                throw new ServiceException("知识库文档删除失败：" + e.getMessage(), 400);
            }
        }
        documentMapper.deleteByIdTenant(tenantId, id);
        log.info("[KB-AUDIT] action=delete tenant={} user={} docId={} externalDocId={}",
            tenantId, userId, id, row.getExternalDocId());
    }

    private static ReentrantLock uploadLock(String tenantId) {
        int slot = (tenantId == null ? 0 : tenantId.hashCode()) & (UPLOAD_LOCKS.length - 1);
        return UPLOAD_LOCKS[slot];
    }

    /** 替换解析失败的旧台账前，先清干净远端可能残留的旧文档 */
    private static void deleteExternalBeforeReplace(KbConnection conn, KnowledgeProvider provider,
                                                    String plainKey, String targetKbId, KbDocument old) {
        if (old == null || old.getExternalDocId() == null || old.getExternalDocId().isBlank()) {
            return;
        }
        try {
            provider.deleteDocument(conn, plainKey,
                old.getKbId() == null || old.getKbId().isBlank() ? targetKbId : old.getKbId(),
                old.getExternalDocId());
        } catch (KbProviderException e) {
            throw new ServiceException("知识库旧文档清理失败：" + readable(e), 502);
        } catch (KbSsrfException e) {
            throw new ServiceException("知识库旧文档清理失败：" + e.getMessage(), 400);
        }
    }

    private static boolean equalNullable(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static String normalizeMime(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return "application/octet-stream";
        }
        String value = contentType;
        int semi = value.indexOf(';');
        if (semi >= 0) {
            value = value.substring(0, semi);
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static String sha256Hex(Path path) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            byte[] hash = digest.digest();
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static String readable(KbProviderException e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            KbErrorType type = e.errorType();
            return type == null ? "知识库调用失败" : type.name();
        }
        return message;
    }

    private static KbDocumentVo toVo(KbDocument row) {
        return new KbDocumentVo(
            row.getId(),
            row.getConnectionId(),
            row.getKbId(),
            row.getExternalDocId(),
            row.getFileName(),
            row.getMimeType(),
            row.getSizeBytes(),
            row.getUploadStatus(),
            row.getErrorMessage(),
            row.getCreateTime(),
            row.getUpdateTime(),
            KbDocumentVo.ORIGIN_LOCAL,
            false);
    }
}

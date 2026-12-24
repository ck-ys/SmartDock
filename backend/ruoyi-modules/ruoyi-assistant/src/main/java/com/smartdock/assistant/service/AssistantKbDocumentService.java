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
import com.smartdock.assistant.domain.vo.KbDocumentVo;
import com.smartdock.assistant.mapper.KbDocumentMapper;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 知识库文档服务（WP2）：上传 / 列表（合并外库状态与节流） / 重试 / 删除。
 *
 * <p>上传：扩展名 + MIME + 文件头三重校验、文件名净化、单文件 ≤50MB、租户配额默认 500 篇 / 5GB、
 * SHA-256 去重（同库同哈希已存在则提示；仅 FAILED 旧台账允许替换）、临时文件 finally 清理、
 * 先写 UPLOADING 台账再调外库并回写状态。删除：先删外部再删本地，外部失败保留台账并报错。
 * 台账不保存文档正文与凭据。</p>
 */
@Slf4j
@Service
public class AssistantKbDocumentService {

    private static final int STATUS_REFRESH_PAGE_SIZE = 100;

    private final KbDocumentMapper documentMapper;
    private final AssistantKbConnectionService connectionService;
    private final AssistantKbProviderRegistry providerRegistry;
    private final Map<Long, Long> lastRefreshAt = new ConcurrentHashMap<>();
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

    @Value("${smartdock.assistant.kb.status-refresh-min-interval-ms:5000}")
    long statusRefreshMinIntervalMs = 5000L;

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
                ledger.getSizeBytes(), status, errorMessage, null, null);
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

    /** 台账列表：合并外库状态（同一连接节流刷新，外库失败保留台账不报错） */
    public List<KbDocumentVo> list(String tenantId, Long userId, String kbId) {
        KbConnection conn = connectionService.findConnectionByTenant(tenantId);
        if (conn == null) {
            return List.of();
        }
        List<KbDocument> rows;
        if (kbId != null && !kbId.isBlank()) {
            rows = documentMapper.selectByTenantConnectionKb(tenantId, conn.getId(), kbId.trim());
        } else {
            rows = documentMapper.selectByTenantConnection(tenantId, conn.getId());
        }
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        refreshExternalStatuses(tenantId, userId, conn, rows);
        List<KbDocumentVo> result = new ArrayList<>(rows.size());
        for (KbDocument row : rows) {
            result.add(toVo(row));
        }
        return result;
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

    private void refreshExternalStatuses(String tenantId, Long userId, KbConnection conn,
                                         List<KbDocument> rows) {
        long now = System.currentTimeMillis();
        Long last = lastRefreshAt.get(conn.getId());
        if (last != null && now - last < statusRefreshMinIntervalMs) {
            return;
        }
        Map<String, List<KbDocument>> byKb = new LinkedHashMap<>();
        boolean anyRefreshable = false;
        for (KbDocument row : rows) {
            if (row.getKbId() == null || row.getKbId().isBlank()
                || row.getExternalDocId() == null || row.getExternalDocId().isBlank()) {
                continue;
            }
            byKb.computeIfAbsent(row.getKbId(), key -> new ArrayList<>()).add(row);
            if (isRefreshable(row.getUploadStatus())) {
                anyRefreshable = true;
            }
        }
        if (!anyRefreshable) {
            return;
        }
        String plainKey = null;
        for (Map.Entry<String, List<KbDocument>> entry : byKb.entrySet()) {
            try {
                KnowledgeProvider provider = providerRegistry.requireAvailable(conn.getProvider());
                if (plainKey == null) {
                    plainKey = connectionService.decryptCredential(conn);
                }
                // 配额最多 500 篇，必须逐页刷新，不能只拉第一页 100 条
                int maxPages = (int) Math.max(1L,
                    (maxDocuments + STATUS_REFRESH_PAGE_SIZE - 1) / STATUS_REFRESH_PAGE_SIZE);
                for (int page = 1; page <= maxPages; page++) {
                    List<KbDocumentStatus> external = provider.listDocuments(conn, plainKey,
                        entry.getKey(), page, STATUS_REFRESH_PAGE_SIZE);
                    mergeStatuses(tenantId, userId, entry.getValue(), external);
                    if (external == null || external.size() < STATUS_REFRESH_PAGE_SIZE) {
                        break;
                    }
                }
            } catch (RuntimeException e) {
                // 外库刷新失败保留台账，不阻断列表
                log.warn("知识库文档状态刷新失败 connectionId={} kbId={} type={}", conn.getId(),
                    entry.getKey(), e.getClass().getSimpleName());
            }
        }
        lastRefreshAt.put(conn.getId(), now);
    }

    private void mergeStatuses(String tenantId, Long userId, List<KbDocument> rows,
                               List<KbDocumentStatus> external) {
        if (external == null || external.isEmpty()) {
            return;
        }
        Map<String, KbDocumentStatus> byExternalId = new LinkedHashMap<>();
        for (KbDocumentStatus status : external) {
            if (status != null && status.externalDocId() != null) {
                byExternalId.put(status.externalDocId(), status);
            }
        }
        for (KbDocument row : rows) {
            KbDocumentStatus status = byExternalId.get(row.getExternalDocId());
            if (status == null || status.uploadStatus() == null) {
                continue;
            }
            boolean statusChanged = !status.uploadStatus().equals(row.getUploadStatus());
            boolean errorChanged = !equalNullable(status.errorMessage(), row.getErrorMessage());
            if (statusChanged || errorChanged) {
                documentMapper.updateStatus(tenantId, row.getId(), status.uploadStatus(),
                    status.errorMessage(), userId);
                row.setUploadStatus(status.uploadStatus());
                row.setErrorMessage(status.errorMessage());
                row.setUpdateBy(userId);
            }
        }
    }

    private static boolean isRefreshable(String status) {
        return KbDocumentStatus.UPLOADING.equals(status) || KbDocumentStatus.PARSING.equals(status);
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
            row.getUpdateTime());
    }
}

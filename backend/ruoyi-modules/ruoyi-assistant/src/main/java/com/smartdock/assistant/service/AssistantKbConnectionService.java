package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.domain.bo.KbConnectionBo;
import com.smartdock.assistant.domain.gateway.kb.KbProviderException;
import com.smartdock.assistant.domain.gateway.kb.KbSsrfException;
import com.smartdock.assistant.domain.gateway.kb.KnowledgeProvider;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.KbConnectionVo;
import com.smartdock.assistant.domain.vo.KbKnowledgeBaseVo;
import com.smartdock.assistant.domain.vo.KbTestResultVo;
import com.smartdock.assistant.infrastructure.kb.KbSsrfGuard;
import com.smartdock.assistant.mapper.KbConnectionMapper;
import com.smartdock.assistant.mapper.KbDocumentMapper;
import com.smartdock.assistant.support.KbConnectionTestTicketStore;
import com.smartdock.assistant.support.KbCredentialCipher;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.net.URI;
import java.util.Map;
import java.util.Objects;

/**
 * 知识库连接服务（WP2）：租户级连接保存 / 查询 / 测试 / 列库。
 *
 * <p>安全口径：API Key 只收明文用于加密，落库仅存 {@code ENC_} 密文与掩码；出参永不返回明文或密文；
 * 保存前经 SSRF 校验（私网需显式确认、云元数据一律拒绝）；编辑时留空沿用旧密文；
 * {@code allowedKbIds} / {@code kbNames} 存 {@code config_json}；操作写安全审计日志（不含密钥）。</p>
 */
@Slf4j
@Service
public class AssistantKbConnectionService {

    public static final String AUTH_TYPE_API_KEY = "API_KEY";
    public static final int DEFAULT_TIMEOUT_MS = 3000;
    public static final int MIN_TIMEOUT_MS = 500;
    public static final int MAX_TIMEOUT_MS = 30000;
    private static final int MAX_DISPLAY_NAME_LENGTH = 100;
    private static final int MAX_WORKSPACE_REF_LENGTH = 128;
    private static final String DEFAULT_PROVIDER = AssistantKbProviderRegistry.WEKNORA;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final KbConnectionMapper connectionMapper;
    private final KbDocumentMapper documentMapper;
    private final AssistantKbProviderRegistry providerRegistry;
    private final KbCredentialCipher credentialCipher;
    private final KbSsrfGuard ssrfGuard;
    private final KbConnectionTestTicketStore testTicketStore;

    @Autowired
    public AssistantKbConnectionService(KbConnectionMapper connectionMapper,
                                        KbDocumentMapper documentMapper,
                                        AssistantKbProviderRegistry providerRegistry,
                                        KbCredentialCipher credentialCipher,
                                        KbSsrfGuard ssrfGuard,
                                        KbConnectionTestTicketStore testTicketStore) {
        this.connectionMapper = connectionMapper;
        this.documentMapper = documentMapper;
        this.providerRegistry = providerRegistry;
        this.credentialCipher = credentialCipher;
        this.ssrfGuard = ssrfGuard;
        this.testTicketStore = testTicketStore;
    }

    /** 兼容旧单测 / 非 Spring 构造：不带测试凭据（保存时按未测试处理） */
    public AssistantKbConnectionService(KbConnectionMapper connectionMapper,
                                        KbDocumentMapper documentMapper,
                                        AssistantKbProviderRegistry providerRegistry,
                                        KbCredentialCipher credentialCipher,
                                        KbSsrfGuard ssrfGuard) {
        this(connectionMapper, documentMapper, providerRegistry, credentialCipher, ssrfGuard, null);
    }

    /** 当前租户连接（空态返回 unconfigured；有则返回掩码 VO） */
    public KbConnectionVo getConnection(String tenantId) {
        List<KbConnection> rows = connectionMapper.selectByTenant(tenantId);
        if (rows == null || rows.isEmpty()) {
            return KbConnectionVo.unconfigured();
        }
        return toVo(rows.get(0));
    }

    /** 保存连接（新建 / 更新同 provider 的唯一连接）；返回掩码 VO */
    public KbConnectionVo saveConnection(String tenantId, Long userId, KbConnectionBo bo) {
        if (bo == null) {
            throw new ServiceException("请求体不能为空", 400);
        }
        String providerType = normalizeProvider(bo.provider());
        providerRegistry.requireAvailable(providerType);
        KbConnection existing = connectionMapper.selectByTenantAndProvider(tenantId, providerType);

        boolean allowPrivate = bo.allowPrivateNetwork() != null
            ? bo.allowPrivateNetwork()
            : (existing != null && "1".equals(existing.getAllowPrivateNetwork()));
        String baseUrl = validatedBaseUrl(bo.baseUrl(), allowPrivate);
        String displayName = resolveDisplayName(bo.displayName(), existing, providerType);
        String workspaceRef = resolveWorkspaceRef(bo.workspaceRef(), existing);
        int timeoutMs = resolveTimeout(bo.timeoutMs(), existing);
        String enabled = bo.enabled() != null
            ? (bo.enabled() ? "1" : "0")
            : (existing != null && existing.getEnabled() != null ? existing.getEnabled() : "1");
        // 已有文档台账时不允许改地址/工作空间：旧 external_doc_id 会静默指向新外库，删除/重试可能误操作
        if (existing != null && existing.getId() != null
            && (!Objects.equals(existing.getBaseUrl(), baseUrl)
                || !Objects.equals(existing.getWorkspaceRef(), workspaceRef))
            && documentMapper.countByTenantConnection(tenantId, existing.getId()) > 0) {
            throw new ServiceException("修改服务地址或工作空间前请先删除该连接下的文档台账", 409);
        }

        String plainKey = bo.apiKey() == null ? "" : bo.apiKey().trim();
        String ciphertext;
        String mask;
        if (!plainKey.isEmpty()) {
            ciphertext = credentialCipher.encrypt(plainKey);
            mask = credentialCipher.mask(plainKey);
        } else if (existing != null && existing.getCredentialCiphertext() != null
            && !existing.getCredentialCiphertext().isBlank()) {
            if (!sameOrigin(existing.getBaseUrl(), baseUrl)) {
                throw new ServiceException("修改服务地址后请重新填写 API Key", 400);
            }
            ciphertext = existing.getCredentialCiphertext();
            mask = existing.getCredentialMask();
            if (mask == null || mask.isBlank()) {
                mask = credentialCipher.mask(credentialCipher.decrypt(ciphertext));
            }
        } else {
            throw new ServiceException("请填写 API Key", 400);
        }
        String configJson = buildConfigJson(existing, bo.allowedKbIds(), bo.kbNames());
        String effectiveKey = effectiveKeyForSave(existing, plainKey);

        KbConnection conn;
        if (existing == null) {
            conn = new KbConnection();
            conn.setId(IdWorker.getId());
            conn.setTenantId(tenantId);
            conn.setProvider(providerType);
            applyConnectionFields(conn, displayName, baseUrl, workspaceRef, ciphertext, mask, configJson,
                timeoutMs, enabled, allowPrivate, userId);
            applyTestStatusOnSave(conn, tenantId, userId, providerType, baseUrl, workspaceRef, timeoutMs,
                allowPrivate, effectiveKey, bo.testTicket());
            conn.setCreateBy(userId);
            try {
                connectionMapper.insertConnection(conn);
            } catch (DuplicateKeyException e) {
                // 并发首次保存：另一请求先插入了同租户同类型连接，改走更新
                KbConnection raced = connectionMapper.selectByTenantAndProvider(tenantId, providerType);
                if (raced == null) {
                    throw new ServiceException("知识库连接保存冲突，请刷新后重试", 409);
                }
                // 以先插入成功的行作为 existing 重新推导缺省字段，不能拿新建默认值覆盖对方已保存配置
                boolean racedAllowPrivate = bo.allowPrivateNetwork() != null
                    ? bo.allowPrivateNetwork()
                    : "1".equals(raced.getAllowPrivateNetwork());
                String racedBaseUrl = validatedBaseUrl(bo.baseUrl(), racedAllowPrivate);
                String racedDisplayName = resolveDisplayName(bo.displayName(), raced, providerType);
                String racedWorkspaceRef = resolveWorkspaceRef(bo.workspaceRef(), raced);
                int racedTimeoutMs = resolveTimeout(bo.timeoutMs(), raced);
                String racedEnabled = bo.enabled() != null
                    ? (bo.enabled() ? "1" : "0")
                    : (raced.getEnabled() != null ? raced.getEnabled() : "1");
                String racedConfigJson = buildConfigJson(raced, bo.allowedKbIds(), bo.kbNames());
                boolean changed = connectionConfigChanged(raced, racedBaseUrl, racedWorkspaceRef, racedTimeoutMs,
                    racedAllowPrivate, !plainKey.isEmpty());
                conn = raced;
                applyConnectionFields(conn, racedDisplayName, racedBaseUrl, racedWorkspaceRef, ciphertext, mask,
                    racedConfigJson, racedTimeoutMs, racedEnabled, racedAllowPrivate, userId);
                if (changed) {
                    applyTestStatusOnSave(conn, tenantId, userId, providerType, racedBaseUrl, racedWorkspaceRef,
                        racedTimeoutMs, racedAllowPrivate, effectiveKeyForSave(raced, plainKey), bo.testTicket());
                }
                if (connectionMapper.updateConnection(conn) == 0) {
                    throw new ServiceException("知识库连接保存冲突，请刷新后重试", 409);
                }
            }
        } else {
            boolean changed = connectionConfigChanged(existing, baseUrl, workspaceRef, timeoutMs,
                allowPrivate, !plainKey.isEmpty());
            conn = existing;
            applyConnectionFields(conn, displayName, baseUrl, workspaceRef, ciphertext, mask, configJson,
                timeoutMs, enabled, allowPrivate, userId);
            if (changed) {
                // 连接参数变了：有有效测试凭据就保留「连接正常」，否则清空旧测试结论
                applyTestStatusOnSave(conn, tenantId, userId, providerType, baseUrl, workspaceRef, timeoutMs,
                    allowPrivate, effectiveKey, bo.testTicket());
            }
            if (connectionMapper.updateConnection(conn) == 0) {
                throw new ServiceException("知识库连接保存冲突，请刷新后重试", 409);
            }
        }
        log.info("[KB-AUDIT] action=save tenant={} user={} provider={} connectionId={} enabled={} allowPrivate={}",
            tenantId, userId, providerType, conn.getId(), enabled, allowPrivate);
        return toVo(conn);
    }

    /** 测试连接（不保存连接配置；仅当试测参数与已存连接一致时回写最近测试状态；空白密钥用已存密文） */
    public KbTestResultVo testConnection(String tenantId, Long userId, KbConnectionBo bo) {
        if (bo == null) {
            throw new ServiceException("请求体不能为空", 400);
        }
        String providerType = normalizeProvider(bo.provider());
        KnowledgeProvider provider = providerRegistry.requireAvailable(providerType);
        KbConnection existing = connectionMapper.selectByTenantAndProvider(tenantId, providerType);

        boolean keyProvided = bo.apiKey() != null && !bo.apiKey().trim().isEmpty();
        boolean hasStoredKey = existing != null && existing.getCredentialCiphertext() != null
            && !existing.getCredentialCiphertext().isBlank();
        if (!keyProvided && !hasStoredKey) {
            return KbTestResultVo.unconfigured("请先填写 API Key 并保存连接");
        }

        boolean allowPrivate = bo.allowPrivateNetwork() != null
            ? bo.allowPrivateNetwork()
            : (existing != null && "1".equals(existing.getAllowPrivateNetwork()));
        String baseUrl = validatedBaseUrl(bo.baseUrl(), allowPrivate);
        String plainKey;
        if (keyProvided) {
            plainKey = bo.apiKey().trim();
        } else {
            if (!sameOrigin(existing.getBaseUrl(), baseUrl)) {
                throw new ServiceException("修改服务地址后请重新填写 API Key", 400);
            }
            plainKey = credentialCipher.decrypt(existing.getCredentialCiphertext());
        }
        String workspaceRef = resolveWorkspaceRef(bo.workspaceRef(), existing);
        int timeoutMs = resolveTimeout(bo.timeoutMs(), existing);

        KbConnection probe = new KbConnection();
        probe.setProvider(providerType);
        probe.setBaseUrl(baseUrl);
        probe.setWorkspaceRef(workspaceRef);
        probe.setAllowPrivateNetwork(allowPrivate ? "1" : "0");
        probe.setTimeoutMs(timeoutMs);
        probe.setEnabled("1");

        KbTestResultVo result = provider.testConnection(probe, plainKey);
        boolean matchesStored = existing != null
            && Objects.equals(existing.getBaseUrl(), baseUrl)
            && Objects.equals(existing.getWorkspaceRef(), workspaceRef)
            && Objects.equals(existing.getTimeoutMs(), timeoutMs)
            && Objects.equals("1".equals(existing.getAllowPrivateNetwork()), allowPrivate)
            && (!keyProvided || keyMatchesStored(existing, plainKey));
        if (existing != null && existing.getId() != null && matchesStored) {
            connectionMapper.updateTestStatus(tenantId, existing.getId(), result.status(), result.message());
        }
        String ticket = null;
        if (KbTestResultVo.CONNECTED.equals(result.status()) && testTicketStore != null && userId != null) {
            ticket = testTicketStore.issue(tenantId, userId,
                fingerprint(providerType, baseUrl, workspaceRef, timeoutMs, allowPrivate, plainKey));
        }
        log.info("[KB-AUDIT] action=test tenant={} user={} provider={} connectionId={} status={} persisted={} ticketIssued={}",
            tenantId, userId, providerType, existing == null ? null : existing.getId(), result.status(),
            existing != null && matchesStored, ticket != null);
        return ticket == null ? result
            : new KbTestResultVo(result.status(), result.message(), result.durationMs(), ticket);
    }

    /** 连接参数指纹：供应商 + 地址 + 工作空间 + 超时 + 私网开关 + 密钥摘要；用于绑定短期测试凭据 */
    static String fingerprint(String provider, String baseUrl, String workspaceRef, int timeoutMs,
                              boolean allowPrivate, String plainKey) {
        return KbConnectionTestTicketStore.sha256(String.join("\n",
            provider == null ? "" : provider,
            baseUrl == null ? "" : baseUrl,
            workspaceRef == null ? "" : workspaceRef,
            String.valueOf(timeoutMs),
            allowPrivate ? "1" : "0",
            KbConnectionTestTicketStore.digestKey(plainKey)));
    }

    /** 保存时用于指纹的实际密钥：新填明文优先，否则解密已存密文；解不开返回 null（凭据按无效处理） */
    private String effectiveKeyForSave(KbConnection existing, String plainKey) {
        if (plainKey != null && !plainKey.isBlank()) {
            return plainKey;
        }
        if (existing == null || existing.getCredentialCiphertext() == null
            || existing.getCredentialCiphertext().isBlank()) {
            return null;
        }
        try {
            return credentialCipher.decrypt(existing.getCredentialCiphertext());
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 连接参数变化时：凭据与参数指纹匹配则保留「连接正常」，否则清空最近测试状态 */
    private void applyTestStatusOnSave(KbConnection conn, String tenantId, Long userId, String provider,
                                       String baseUrl, String workspaceRef, int timeoutMs, boolean allowPrivate,
                                       String effectiveKey, String testTicket) {
        boolean verified = testTicketStore != null && userId != null && effectiveKey != null
            && testTicketStore.matches(tenantId, userId,
                fingerprint(provider, baseUrl, workspaceRef, timeoutMs, allowPrivate, effectiveKey), testTicket);
        if (verified) {
            conn.setLastTestStatus(KbTestResultVo.CONNECTED);
            conn.setLastTestAt(LocalDateTime.now());
            conn.setLastTestMessage("连接成功");
        } else {
            conn.setLastTestStatus(null);
            conn.setLastTestAt(null);
            conn.setLastTestMessage(null);
        }
    }

    private boolean keyMatchesStored(KbConnection existing, String plainKey) {
        if (existing.getCredentialCiphertext() == null || existing.getCredentialCiphertext().isBlank()) {
            return false;
        }
        try {
            return plainKey.equals(credentialCipher.decrypt(existing.getCredentialCiphertext()));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean connectionConfigChanged(KbConnection existing, String baseUrl,
                                                   String workspaceRef, int timeoutMs,
                                                   boolean allowPrivate, boolean keyChanged) {
        return keyChanged
            || !Objects.equals(existing.getBaseUrl(), baseUrl)
            || !Objects.equals(existing.getWorkspaceRef(), workspaceRef)
            || !Objects.equals(existing.getTimeoutMs(), timeoutMs)
            || !Objects.equals("1".equals(existing.getAllowPrivateNetwork()), allowPrivate);
    }

    private static void applyConnectionFields(KbConnection conn, String displayName, String baseUrl,
                                              String workspaceRef, String ciphertext, String mask,
                                              String configJson, int timeoutMs, String enabled,
                                              boolean allowPrivate, Long userId) {
        conn.setDisplayName(displayName);
        conn.setBaseUrl(baseUrl);
        conn.setWorkspaceRef(workspaceRef);
        conn.setAuthType(AUTH_TYPE_API_KEY);
        conn.setCredentialCiphertext(ciphertext);
        conn.setCredentialMask(mask);
        conn.setConfigJson(configJson);
        conn.setTimeoutMs(timeoutMs);
        conn.setEnabled(enabled);
        conn.setAllowPrivateNetwork(allowPrivate ? "1" : "0");
        conn.setUpdateBy(userId);
    }

    /** 列可用连接下的知识库（成员/配置者读取用；只返回非敏感字段） */
    public List<KbKnowledgeBaseVo> listKnowledgeBases(String tenantId, Long userId) {
        KbConnection conn = requireEnabledConnection(tenantId);
        KnowledgeProvider provider = providerRegistry.requireAvailable(conn.getProvider());
        String plainKey = decryptCredential(conn);
        log.info("[KB-AUDIT] action=list-kb tenant={} user={} connectionId={}", tenantId, userId, conn.getId());
        try {
            return provider.listKnowledgeBases(conn, plainKey);
        } catch (KbProviderException e) {
            String message = e.getMessage();
            throw new ServiceException("知识库服务调用失败：" + (message == null || message.isBlank() ? "未知错误" : message), 502);
        } catch (KbSsrfException e) {
            throw new ServiceException(e.getMessage(), 400);
        }
    }

    /** 按租户 + 连接编号查（含停用；不存在返回 null） */
    public KbConnection findConnection(String tenantId, Long id) {
        if (tenantId == null || id == null) {
            return null;
        }
        return connectionMapper.selectByIdTenant(tenantId, id);
    }

    /** 当前租户启用的连接（不存在返回 null） */
    public KbConnection findConnectionByTenant(String tenantId) {
        if (tenantId == null) {
            return null;
        }
        return connectionMapper.selectEnabledByTenant(tenantId);
    }

    /** 当前租户必须存在启用连接 */
    public KbConnection requireEnabledConnection(String tenantId) {
        KbConnection conn = findConnectionByTenant(tenantId);
        if (conn == null) {
            throw new ServiceException("尚未配置知识库连接", 400);
        }
        return conn;
    }

    /** 指定连接必须存在且启用 */
    public KbConnection requireEnabledConnection(String tenantId, Long id) {
        KbConnection conn = findConnection(tenantId, id);
        if (conn == null || !"1".equals(conn.getEnabled())) {
            throw new ServiceException("知识库连接不存在或已停用", 404);
        }
        return conn;
    }

    /** 解密连接凭据（仅在调用外部知识库前使用；绝不进日志 / VO） */
    public String decryptCredential(KbConnection conn) {
        if (conn == null) {
            return "";
        }
        return credentialCipher.decrypt(conn.getCredentialCiphertext());
    }

    /** 管理员允许专家使用的知识库范围（config_json.allowedKbIds） */
    public List<String> allowedKbIds(KbConnection conn) {
        JsonNode config = parseConfig(conn);
        List<String> result = new ArrayList<>();
        JsonNode ids = config.get("allowedKbIds");
        if (ids != null && ids.isArray()) {
            for (JsonNode item : ids) {
                if (item != null && item.isTextual() && !item.asText().isBlank()) {
                    result.add(item.asText());
                }
            }
        }
        return result;
    }

    /** 知识库 id → 名称映射（config_json.kbNames） */
    public Map<String, String> kbNames(KbConnection conn) {
        JsonNode config = parseConfig(conn);
        Map<String, String> result = new LinkedHashMap<>();
        JsonNode names = config.get("kbNames");
        if (names != null && names.isObject()) {
            names.fields().forEachRemaining(entry -> {
                if (entry.getValue() != null && entry.getValue().isTextual()) {
                    result.put(entry.getKey(), entry.getValue().asText());
                }
            });
        }
        return result;
    }

    private KbConnectionVo toVo(KbConnection row) {
        return new KbConnectionVo(
            true,
            row.getId(),
            row.getProvider(),
            providerRegistry.displayName(row.getProvider()),
            row.getDisplayName(),
            row.getBaseUrl(),
            row.getWorkspaceRef(),
            row.getAuthType(),
            row.getCredentialMask(),
            allowedKbIds(row),
            kbNames(row),
            row.getTimeoutMs(),
            "1".equals(row.getEnabled()),
            "1".equals(row.getAllowPrivateNetwork()),
            row.getLastTestStatus(),
            row.getLastTestAt(),
            row.getLastTestMessage());
    }

    /** 仅同源（同协议 / 主机 / 端口）才允许复用已存 API Key，避免改地址后把旧密钥发给新主机 */
    static boolean sameOrigin(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        try {
            URI ua = new URI(a.trim());
            URI ub = new URI(b.trim());
            return ua.getScheme() != null && ub.getScheme() != null
                && ua.getScheme().equalsIgnoreCase(ub.getScheme())
                && ua.getHost() != null && ub.getHost() != null
                && ua.getHost().equalsIgnoreCase(ub.getHost())
                && effectivePort(ua) == effectivePort(ub);
        } catch (Exception e) {
            return false;
        }
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() > 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static String normalizeProvider(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_PROVIDER;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private String validatedBaseUrl(String raw, boolean allowPrivate) {
        if (raw == null || raw.isBlank()) {
            throw new ServiceException("服务地址不能为空", 400);
        }
        try {
            String normalized = KbSsrfGuard.normalizeBaseUrl(raw);
            if (normalized.length() > 500) {
                throw new ServiceException("服务地址不能超过 500 个字符", 400);
            }
            URI uri = URI.create(normalized);
            if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new ServiceException("服务地址不能包含查询参数或片段", 400);
            }
            ssrfGuard.validate(normalized, allowPrivate);
            return normalized;
        } catch (IllegalArgumentException e) {
            throw new ServiceException("服务地址格式非法", 400);
        } catch (KbSsrfException e) {
            throw new ServiceException(e.getMessage(), 400);
        }
    }

    private static String resolveDisplayName(String raw, KbConnection existing, String providerType) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            if (existing != null && existing.getDisplayName() != null && !existing.getDisplayName().isBlank()) {
                return existing.getDisplayName();
            }
            value = providerType + " 知识库";
        }
        if (value.length() > MAX_DISPLAY_NAME_LENGTH) {
            throw new ServiceException("连接名称不能超过 " + MAX_DISPLAY_NAME_LENGTH + " 个字符", 400);
        }
        return value;
    }

    private static String resolveWorkspaceRef(String raw, KbConnection existing) {
        if (raw != null) {
            String value = raw.trim();
            if (value.length() > MAX_WORKSPACE_REF_LENGTH) {
                throw new ServiceException("工作空间标识不能超过 " + MAX_WORKSPACE_REF_LENGTH + " 个字符", 400);
            }
            return value.isEmpty() ? null : value;
        }
        return existing == null ? null : existing.getWorkspaceRef();
    }

    private static int resolveTimeout(Integer raw, KbConnection existing) {
        int value;
        if (raw != null) {
            value = raw;
        } else if (existing != null && existing.getTimeoutMs() != null) {
            value = existing.getTimeoutMs();
        } else {
            value = DEFAULT_TIMEOUT_MS;
        }
        if (value < MIN_TIMEOUT_MS || value > MAX_TIMEOUT_MS) {
            throw new ServiceException("超时时间需在 " + MIN_TIMEOUT_MS + "–" + MAX_TIMEOUT_MS + " 毫秒之间", 400);
        }
        return value;
    }

    private static String buildConfigJson(KbConnection existing, List<String> allowedInput,
                                          Map<String, String> namesInput) {
        LinkedHashSet<String> allowed = new LinkedHashSet<>();
        if (allowedInput == null) {
            if (existing != null) {
                allowed.addAll(parseAllowedKbIds(existing));
            }
        } else {
            for (String id : allowedInput) {
                if (id != null && !id.isBlank()) {
                    allowed.add(id.trim());
                }
            }
        }
        Map<String, String> existingNames = existing == null ? Map.of() : parseKbNames(existing);
        Map<String, String> sourceNames = namesInput != null ? namesInput : existingNames;
        ObjectNode node = JSON.createObjectNode();
        ArrayNode ids = node.putArray("allowedKbIds");
        for (String id : allowed) {
            ids.add(id);
        }
        ObjectNode namesNode = node.putObject("kbNames");
        for (String id : allowed) {
            String name = sourceNames.get(id);
            if (name != null && !name.isBlank()) {
                namesNode.put(id, name.trim());
            }
        }
        return node.toString();
    }

    private static List<String> parseAllowedKbIds(KbConnection conn) {
        JsonNode config = parseConfig(conn);
        List<String> result = new ArrayList<>();
        JsonNode ids = config.get("allowedKbIds");
        if (ids != null && ids.isArray()) {
            for (JsonNode item : ids) {
                if (item != null && item.isTextual() && !item.asText().isBlank()) {
                    result.add(item.asText());
                }
            }
        }
        return result;
    }

    private static Map<String, String> parseKbNames(KbConnection conn) {
        JsonNode config = parseConfig(conn);
        Map<String, String> result = new LinkedHashMap<>();
        JsonNode names = config.get("kbNames");
        if (names != null && names.isObject()) {
            names.fields().forEachRemaining(entry -> {
                if (entry.getValue() != null && entry.getValue().isTextual()) {
                    result.put(entry.getKey(), entry.getValue().asText());
                }
            });
        }
        return result;
    }

    private static JsonNode parseConfig(KbConnection conn) {
        if (conn == null || conn.getConfigJson() == null || conn.getConfigJson().isBlank()) {
            return JSON.createObjectNode();
        }
        try {
            JsonNode node = JSON.readTree(conn.getConfigJson());
            if (node != null && node.isObject()) {
                return node;
            }
        } catch (Exception ignored) {
            // 坏配置按空处理，不阻断读路径
        }
        return JSON.createObjectNode();
    }
}

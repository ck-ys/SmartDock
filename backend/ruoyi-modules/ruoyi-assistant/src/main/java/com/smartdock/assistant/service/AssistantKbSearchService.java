package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.kb.KbErrorType;
import com.smartdock.assistant.domain.gateway.kb.KbProviderException;
import com.smartdock.assistant.domain.gateway.kb.KbSearchHit;
import com.smartdock.assistant.domain.gateway.kb.KbSearchQuery;
import com.smartdock.assistant.domain.gateway.kb.KbSearchOutcome;
import com.smartdock.assistant.domain.gateway.kb.KbSsrfException;
import com.smartdock.assistant.domain.gateway.kb.KnowledgeProvider;
import com.smartdock.assistant.domain.model.KbBinding;
import com.smartdock.assistant.domain.model.KbCallLog;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.KbReferenceVo;
import com.smartdock.assistant.domain.vo.KbSearchResultVo;
import com.smartdock.assistant.infrastructure.kb.KbFailureCircuitBreaker;
import com.smartdock.assistant.mapper.KbCallLogMapper;
import com.smartdock.assistant.support.KbSnippetSanitizer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 知识库检索服务（WP2，供 WP3 工具层调用）。
 *
 * <p>冻结口径：只返回结构化引用 {@code {index, fileName, snippet, page, kbName, score}}，
 * 不调外部问答 / chat 接口生成答案；片段截断并做不可信包裹；失败时引用恒为空，绝不伪造引用。
 * 范围校验：绑定中的知识库必须是连接 {@code allowedKbIds} 的子集（模型不能指定连接或库 id）。
 * 调用日志存 query 的 SHA-256 哈希与截断后的问题文本（≤200 字符，去换行 / 控制字符），
 * 不存回答 / 片段 / 凭据；熔断按连接独立。</p>
 */
@Slf4j
@Service
public class AssistantKbSearchService {

    /** 调用日志问题文本上限（Q4-1：只存截断文本，不存回答 / 片段 / 凭据） */
    public static final int MAX_QUERY_TEXT_CHARS = 200;

    private final AssistantKbConnectionService connectionService;
    private final AssistantKbProviderRegistry providerRegistry;
    private final KbFailureCircuitBreaker circuitBreaker;
    private final KbCallLogMapper callLogMapper;

    public AssistantKbSearchService(AssistantKbConnectionService connectionService,
                                    AssistantKbProviderRegistry providerRegistry,
                                    KbFailureCircuitBreaker circuitBreaker,
                                    KbCallLogMapper callLogMapper) {
        this.connectionService = connectionService;
        this.providerRegistry = providerRegistry;
        this.circuitBreaker = circuitBreaker;
        this.callLogMapper = callLogMapper;
    }

    /**
     * 按专家绑定执行一次知识库检索。
     *
     * @param tenantId 当前生效租户
     * @param userId   当前用户
     * @param expertId 专家编号（可空）
     * @param binding  专家知识来源绑定（来自冻结快照）
     * @param query    检索问题
     */
    public KbSearchResultVo search(String tenantId, Long userId, Long expertId, KbBinding binding,
                                   String query) {
        return search(tenantId, userId, expertId, binding, query, KbCallLog.TRIGGER_TOOL);
    }

    /**
     * 按专家绑定执行一次知识库检索，并记录触发方式（SYSTEM=系统先查，TOOL=模型自查）。
     */
    public KbSearchResultVo search(String tenantId, Long userId, Long expertId, KbBinding binding,
                                   String query, String triggerType) {
        return search(tenantId, userId, expertId, binding, query, triggerType, query);
    }

    /**
     * 按专家绑定执行一次知识库检索；{@code logQuery} 只用于写调用日志（query_hash / query_text），
     * provider 检索仍用完整 {@code query}——系统先查的追问查询会拼上一轮问答，日志只记本轮问题。
     */
    public KbSearchResultVo search(String tenantId, Long userId, Long expertId, KbBinding binding,
                                   String query, String triggerType, String logQuery) {
        String trigger = normalizeTriggerType(triggerType);
        String logText = logQuery == null ? query : logQuery;
        if (binding == null || !binding.effective()) {
            return new KbSearchResultVo(KbSearchResultVo.STATUS_DEGRADED, "NO_BINDING",
                "未配置知识来源", List.of());
        }
        long start = System.currentTimeMillis();
        Long connectionId = binding.connectionId();
        boolean blockPolicy = KbBinding.POLICY_BLOCK.equals(binding.failurePolicy());

        KbConnection conn = connectionId == null ? null : connectionService.findConnection(tenantId, connectionId);
        if (conn == null || !"1".equals(conn.getEnabled())) {
            return finish(tenantId, connectionId, expertId, userId, query, logText, trigger, start, 0,
                failureStatus(blockPolicy), "CONNECTION_UNAVAILABLE",
                "知识库连接未配置或已停用", List.of());
        }

        KnowledgeProvider provider;
        try {
            provider = providerRegistry.requireAvailable(conn.getProvider());
        } catch (RuntimeException e) {
            return finish(tenantId, connectionId, expertId, userId, query, logText, trigger, start, 0,
                failureStatus(blockPolicy), "PROVIDER_UNAVAILABLE",
                "知识库类型暂不可用", List.of());
        }

        List<String> allowed = connectionService.allowedKbIds(conn);
        if (allowed == null || allowed.isEmpty() || !allowed.containsAll(binding.kbIds())) {
            return finish(tenantId, connectionId, expertId, userId, query, logText, trigger, start, 0,
                failureStatus(blockPolicy), "SCOPE_DENIED",
                "知识来源超出管理员允许的知识库范围", List.of());
        }

        if (!circuitBreaker.tryAcquire(connectionId)) {
            return finish(tenantId, connectionId, expertId, userId, query, logText, trigger, start, 0,
                failureStatus(blockPolicy), "CIRCUIT_OPEN",
                "知识库连续失败已熔断，请稍后重试", List.of());
        }

        try {
            String plainKey = connectionService.decryptCredential(conn);
            KbSearchQuery request = new KbSearchQuery(query, binding.kbIds(), binding.topK(),
                binding.scoreThreshold());
            KbSearchOutcome response = provider.search(conn, plainKey, request);
            circuitBreaker.recordSuccess(connectionId);

            List<KbReferenceVo> references = buildReferences(response.hits(), binding,
                connectionService.kbNames(conn));
            if (references.isEmpty()) {
                return finish(tenantId, connectionId, expertId, userId, query, logText, trigger, start, 0,
                    KbSearchResultVo.STATUS_EMPTY, null, "未检索到相关知识", List.of());
            }
            return finish(tenantId, connectionId, expertId, userId, query, logText, trigger, start, references.size(),
                KbSearchResultVo.STATUS_OK, null, null, references);
        } catch (KbProviderException e) {
            circuitBreaker.recordFailure(connectionId);
            String errorType = e.errorType() == null ? KbErrorType.UNKNOWN.name() : e.errorType().name();
            if (e.errorType() == KbErrorType.UNAUTHORIZED) {
                log.warn("[KB-AUDIT] action=search tenant={} user={} connectionId={} expertId={}"
                    + " result=UNAUTHORIZED", tenantId, userId, connectionId, expertId);
            }
            return finish(tenantId, connectionId, expertId, userId, query, logText, trigger, start, 0,
                failureStatus(blockPolicy), errorType,
                failureMessage(e.errorType(), blockPolicy), List.of());
        } catch (KbSsrfException e) {
            circuitBreaker.recordFailure(connectionId);
            return finish(tenantId, connectionId, expertId, userId, query, logText, trigger, start, 0,
                failureStatus(blockPolicy), "SSRF_REJECTED",
                blockPolicy ? "知识库地址校验未通过，请稍后重试" : "知识库地址校验未通过，已降级回答",
                List.of());
        } catch (RuntimeException e) {
            circuitBreaker.recordFailure(connectionId);
            log.warn("知识库检索异常 connectionId={} type={}", connectionId, e.getClass().getSimpleName());
            return finish(tenantId, connectionId, expertId, userId, query, logText, trigger, start, 0,
                failureStatus(blockPolicy), "INTERNAL_ERROR",
                "知识库检索异常，请稍后重试", List.of());
        }
    }

    /** 查询词 SHA-256（小写 hex），调用日志哈希口径不变 */
    public static String sha256Hex(String query) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((query == null ? "" : query).getBytes(StandardCharsets.UTF_8));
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

    /**
     * 调用日志存的问题文本（Q4-1）：换行 / 制表符折叠为空格，其余控制字符丢弃，trim 后
     * 截断到 200 字符；空白返回 null（旧行同样为 null，前端回落「（仅哈希）」）。
     */
    public static String sanitizeQueryText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        StringBuilder clean = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t') {
                clean.append(' ');
            } else if (!Character.isISOControl(c) && Character.getType(c) != Character.FORMAT) {
                clean.append(c);
            }
        }
        String trimmed = clean.toString().trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.codePointCount(0, trimmed.length()) <= MAX_QUERY_TEXT_CHARS) {
            return trimmed;
        }
        return trimmed.substring(0, trimmed.offsetByCodePoints(0, MAX_QUERY_TEXT_CHARS));
    }

    private static String failureStatus(boolean blockPolicy) {
        return blockPolicy ? KbSearchResultVo.STATUS_BLOCKED : KbSearchResultVo.STATUS_DEGRADED;
    }

    private static String failureMessage(KbErrorType type, boolean blockPolicy) {
        if (type == KbErrorType.UNAUTHORIZED) {
            return "知识库未授权：API Key 无效或没有检索权限";
        }
        if (type == KbErrorType.PROVIDER_UNAVAILABLE) {
            return "知识库类型暂不可用";
        }
        if (type == KbErrorType.CIRCUIT_OPEN) {
            return "知识库连续失败已熔断，请稍后重试";
        }
        if (type == KbErrorType.SCOPE_DENIED) {
            return "知识来源超出管理员允许的知识库范围";
        }
        if (type == KbErrorType.CONNECTION_UNAVAILABLE) {
            return "知识库连接未配置或已停用";
        }
        if (blockPolicy) {
            return "知识库暂不可用，请稍后重试";
        }
        return "知识库暂不可用，已降级为无知识来源回答";
    }

    private static List<KbReferenceVo> buildReferences(List<KbSearchHit> hits, KbBinding binding,
                                                       Map<String, String> kbNames) {
        if (hits == null || hits.isEmpty()) {
            return List.of();
        }
        double threshold = binding.scoreThreshold();
        int topK = binding.topK();
        List<KbReferenceVo> result = new ArrayList<>();
        int index = 1;
        for (KbSearchHit hit : hits) {
            if (hit == null) {
                continue;
            }
            if (hit.score() != null && hit.score() < threshold) {
                continue;
            }
            if (result.size() >= topK) {
                break;
            }
            String fileName = KbSnippetSanitizer.sanitizeLabel(
                hit.knowledgeTitle() == null || hit.knowledgeTitle().isBlank()
                    ? "未命名文档" : hit.knowledgeTitle(), 120);
            if (fileName.isBlank()) {
                fileName = "未命名文档";
            }
            String kbId = hit.knowledgeBaseId();
            String rawKbName = kbId == null ? null
                : (kbNames == null ? kbId : kbNames.getOrDefault(kbId, kbId));
            String kbName = rawKbName == null ? null
                : KbSnippetSanitizer.sanitizeLabel(rawKbName, 80);
            if (kbName != null && kbName.isBlank()) {
                kbName = null;
            }
            result.add(new KbReferenceVo(
                index++,
                fileName,
                KbSnippetSanitizer.sanitize(hit.content()),
                hit.page(),
                kbName,
                hit.score()));
        }
        return result;
    }

    private static String normalizeTriggerType(String raw) {
        if (raw != null && KbCallLog.TRIGGER_SYSTEM.equalsIgnoreCase(raw.trim())) {
            return KbCallLog.TRIGGER_SYSTEM;
        }
        return KbCallLog.TRIGGER_TOOL;
    }

    private KbSearchResultVo finish(String tenantId, Long connectionId, Long expertId, Long userId,
                                    String query, String logQuery, String triggerType, long startMs,
                                    int hitCount, String status, String errorType, String message,
                                    List<KbReferenceVo> references) {
        writeCallLog(tenantId, connectionId, expertId, userId, logQuery, triggerType, hitCount, startMs,
            status, errorType);
        return new KbSearchResultVo(status, errorType, message, references);
    }

    private void writeCallLog(String tenantId, Long connectionId, Long expertId, Long userId,
                              String logQuery, String triggerType, int hitCount, long startMs,
                              String status, String errorType) {
        try {
            KbCallLog row = new KbCallLog();
            row.setTenantId(tenantId);
            row.setConnectionId(connectionId);
            row.setExpertId(expertId);
            row.setUserId(userId);
            row.setQueryHash(sha256Hex(logQuery));
            row.setQueryText(sanitizeQueryText(logQuery));
            row.setHitCount(hitCount);
            row.setDurationMs((int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - startMs));
            row.setStatus(status);
            row.setErrorType(errorType);
            row.setTriggerType(triggerType);
            row.setCreateTime(LocalDateTime.now());
            callLogMapper.insert(row);
        } catch (RuntimeException e) {
            log.warn("知识库调用日志写入失败 type={}", e.getClass().getSimpleName());
        }
    }
}

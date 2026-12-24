package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.domain.model.KbBinding;
import com.smartdock.assistant.domain.vo.KbReferenceVo;
import com.smartdock.assistant.domain.vo.KbSearchResultVo;
import com.smartdock.assistant.service.AssistantKbSearchService;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * 专家知识库检索工具 {@code knowledge_search}（WP3）。
 *
 * <p><b>模型可见面只有 query</b>：连接、知识库范围、topK、阈值、故障策略全部来自专家绑定
 * （冻结快照注入本实例），模型无法改范围；连接地址 / 密钥 / 内部 id 不进工具结果。</p>
 *
 * <p><b>结果契约（冻结）</b>：单层 JSON 字符串（与前端 {@code knowledgeRefs.ts} 对齐）：</p>
 * <ul>
 *   <li>OK：{@code {"tool":"knowledge_search","status":"OK","references":[{index,fileName,snippet,page,kbName,score}]}}</li>
 *   <li>EMPTY：{@code {"tool":"knowledge_search","status":"EMPTY","message":"未检索到相关知识","references":[]}}</li>
 *   <li>DEGRADED：{@code {"tool":"knowledge_search","status":"DEGRADED","error":"<错误码>","message":"知识库暂不可用：…","references":[]}}</li>
 *   <li>BLOCKED：{@code {"tool":"knowledge_search","status":"BLOCKED","error":"<错误码>","message":"知识库不可用，本次未回答，请稍后重试","references":[]}}</li>
 * </ul>
 *
 * <p><b>故障策略</b>：WP2 检索服务已按 {@code failurePolicy} 返回 BLOCKED / DEGRADED；
 * 这里再兜一层——只要绑定策略是 BLOCK，任何非 OK/EMPTY 的失败一律按 BLOCKED 输出并标记守卫，
 * 防止连接不可用等分支在 WP2 侧仍返回 DEGRADED 时绕过阻断。</p>
 *
 * <p><b>不伪造引用</b>：只有 status=OK 且服务返回非空 references 才输出引用；EMPTY / DEGRADED /
 * BLOCKED / 异常一律 {@code references:[]}。snippet 原样使用 WP2 的截断与不可信包裹结果，不二次加工。</p>
 *
 * <p><b>每回合最多 2 次</b>：第 3 次返回纯文本人话（非 JSON），不调用检索服务；
 * 前端按纯文本兜底不会误改知识库状态。命中 BLOCK 后由中间件在工具批结束后发停止事件，
 * 本轮不再继续推理出正文答案。</p>
 */
@Slf4j
public class KnowledgeSearchTools {

    public static final String TOOL_NAME = "knowledge_search";
    public static final String STATUS_OK = "OK";
    public static final String STATUS_EMPTY = "EMPTY";
    public static final String STATUS_DEGRADED = "DEGRADED";
    public static final String STATUS_BLOCKED = "BLOCKED";

    public static final String EMPTY_MESSAGE = "未检索到相关知识";
    public static final String BLOCKED_MESSAGE = "知识库不可用，本次未回答，请稍后重试";
    public static final String DEGRADED_PREFIX = "知识库暂不可用：";

    public static final int MAX_QUERY_LENGTH = 500;
    public static final String LIMIT_MESSAGE =
        "本轮知识库检索次数已达上限（最多 " + KnowledgeSearchGuard.MAX_CALLS_PER_TURN
            + " 次），请基于已有检索结果回答；不要编造来源。";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SERIALIZE_FAILED_JSON =
        "{\"tool\":\"knowledge_search\",\"status\":\"DEGRADED\",\"error\":\"SERIALIZE_ERROR\","
            + "\"message\":\"知识库暂不可用：结果序列化失败\",\"references\":[]}";

    /** 工厂注入的只读上下文：检索服务、专家编号、冻结绑定、每回合守卫、会话号、生效租户 */
    public record Deps(
        AssistantKbSearchService searchService,
        Long expertId,
        KbBinding binding,
        KnowledgeSearchGuard guard,
        String threadId,
        String tenantId
    ) {
        /** 旧五参构造：未注入生效租户时回落到 ToolIdentity 的登录快照租户 */
        public Deps(AssistantKbSearchService searchService, Long expertId, KbBinding binding,
                    KnowledgeSearchGuard guard, String threadId) {
            this(searchService, expertId, binding, guard, threadId, null);
        }
    }

    private final ToolIdentity identity;
    private final AssistantKbSearchService searchService;
    private final Long expertId;
    private final KbBinding binding;
    private final KnowledgeSearchGuard guard;
    private final String threadId;
    private final String tenantId;

    public KnowledgeSearchTools(ToolIdentity identity, Deps deps) {
        this(identity,
            deps == null ? null : deps.searchService(),
            deps == null ? null : deps.expertId(),
            deps == null ? null : deps.binding(),
            deps == null ? null : deps.guard(),
            deps == null ? null : deps.threadId(),
            deps == null ? null : deps.tenantId());
    }

    public KnowledgeSearchTools(ToolIdentity identity, AssistantKbSearchService searchService,
                                Long expertId, KbBinding binding, KnowledgeSearchGuard guard,
                                String threadId) {
        this(identity, searchService, expertId, binding, guard, threadId, null);
    }

    public KnowledgeSearchTools(ToolIdentity identity, AssistantKbSearchService searchService,
                                Long expertId, KbBinding binding, KnowledgeSearchGuard guard,
                                String threadId, String tenantId) {
        this.identity = identity;
        this.searchService = searchService;
        this.expertId = expertId;
        this.binding = binding;
        this.guard = guard == null ? new KnowledgeSearchGuard() : guard;
        this.threadId = threadId;
        // 动态租户（平台管理员跨租户会话）优先于登录快照租户
        this.tenantId = tenantId != null && !tenantId.isBlank()
            ? tenantId : (identity == null ? null : identity.getTenantId());
    }

    /**
     * 检索专家绑定的知识库。只有 query 一个模型参数；连接 / 库范围 / topK 等全部由绑定决定。
     */
    @Tool(name = TOOL_NAME,
        description = "仅检索专家绑定的知识库片段，返回文档片段与来源；不编造来源、不生成答案。"
            + "只填 query，不能指定知识库或连接。",
        readOnly = true)
    public String knowledgeSearch(
        @ToolParam(name = "query", required = true, description = "检索问题，1~" + MAX_QUERY_LENGTH + " 字")
        String query) {

        // 1) 每回合次数闸：第 3 次不调用服务，返回纯文本人话（不冒充知识库结果 JSON）
        if (!guard.tryAcquire(threadId)) {
            if (guard.isBlocked(threadId)) {
                return blockedJson("TURN_BLOCKED");
            }
            return LIMIT_MESSAGE;
        }
        // 同批并发调用中若已有别的调用命中 BLOCK，本调用直接阻断，不再打服务
        if (guard.isBlocked(threadId)) {
            return blockedJson("TURN_BLOCKED");
        }
        // 2) 入参校验：空 / 超长不调用服务
        String q = query == null ? "" : query.trim();
        if (q.isEmpty() || q.length() > MAX_QUERY_LENGTH) {
            return degradedJson("BAD_REQUEST",
                DEGRADED_PREFIX + "检索问题须为 1~" + MAX_QUERY_LENGTH + " 字");
        }
        // 3) 防御：未注入绑定 / 服务（正常不会走到；工具只在绑定生效时注册）
        if (binding == null || !binding.effective()) {
            return degradedJson("NO_BINDING", DEGRADED_PREFIX + "未配置知识来源");
        }
        if (searchService == null || identity == null) {
            return failureResult("INTERNAL_ERROR", "知识库检索服务暂不可用", null);
        }
        // 4) 调用 WP2 检索服务（模型不能传连接 / 库 id）
        KbSearchResultVo result;
        try {
            result = searchService.search(tenantId, identity.getUserId(), expertId,
                binding, q);
        } catch (RuntimeException e) {
            log.warn("知识库检索工具异常 threadId={} type={}", threadId, e.getClass().getSimpleName());
            result = null;
        }
        return render(result);
    }

    /** 把 WP2 结果映射为冻结 JSON 契约（单层 JSON 字符串） */
    String render(KbSearchResultVo result) {
        // 并发同批已有阻断：不再把后续结果写成 OK / EMPTY，避免前端状态被翻回
        if (guard.isBlocked(threadId)) {
            return blockedJson("TURN_BLOCKED");
        }
        if (result == null) {
            return failureResult("INTERNAL_ERROR", "知识库检索异常，请稍后重试", null);
        }
        String status = result.status() == null ? "" : result.status().trim().toUpperCase();
        if (STATUS_OK.equals(status)) {
            List<KbReferenceVo> refs = result.references();
            if (refs == null || refs.isEmpty()) {
                return emptyJson();
            }
            return okJson(refs);
        }
        if (STATUS_EMPTY.equals(status)) {
            return emptyJson();
        }
        String errorCode = result.errorType() == null || result.errorType().isBlank()
            ? "UNKNOWN" : result.errorType().trim();
        String message = result.message();
        if (STATUS_BLOCKED.equals(status)) {
            return blockedResult(errorCode);
        }
        return failureResult(errorCode, message, status);
    }

    /** 失败统一收口：BLOCK 策略一律 BLOCKED 并标记守卫；否则 DEGRADED（引用恒为空） */
    private String failureResult(String errorCode, String message, String upstreamStatus) {
        if (binding != null && KbBinding.POLICY_BLOCK.equals(binding.failurePolicy())) {
            return blockedResult(errorCode);
        }
        if (STATUS_BLOCKED.equalsIgnoreCase(upstreamStatus)) {
            return blockedResult(errorCode);
        }
        String msg = message == null || message.isBlank() ? "请稍后重试" : message.trim();
        if (!msg.startsWith(DEGRADED_PREFIX)) {
            if (msg.startsWith("知识库暂不可用")) {
                msg = DEGRADED_PREFIX + msg.substring("知识库暂不可用".length()).replaceFirst("^[，：:\\s]+", "");
            } else if (msg.startsWith("知识库不可用")) {
                msg = DEGRADED_PREFIX + msg.substring("知识库不可用".length()).replaceFirst("^[，：:\\s]+", "");
            } else {
                msg = DEGRADED_PREFIX + msg;
            }
        }
        return degradedJson(errorCode, msg);
    }

    private String blockedResult(String errorCode) {
        guard.markBlocked(threadId);
        return blockedJson(errorCode);
    }

    private String okJson(List<KbReferenceVo> references) {
        ObjectNode out = JSON.createObjectNode();
        out.put("tool", TOOL_NAME);
        out.put("status", STATUS_OK);
        ArrayNode arr = out.putArray("references");
        for (KbReferenceVo ref : references) {
            if (ref == null) {
                continue;
            }
            ObjectNode r = arr.addObject();
            r.put("index", ref.index());
            r.put("fileName", ref.fileName());
            r.put("snippet", ref.snippet());
            if (ref.page() == null) {
                r.putNull("page");
            } else {
                r.put("page", ref.page());
            }
            r.put("kbName", ref.kbName());
            if (ref.score() == null) {
                r.putNull("score");
            } else {
                r.put("score", ref.score());
            }
        }
        if (arr.isEmpty()) {
            // 理论不会走到（上游已判空）；兜底仍按空结果，不伪造引用
            return emptyJson();
        }
        return write(out);
    }

    private String emptyJson() {
        ObjectNode out = JSON.createObjectNode();
        out.put("tool", TOOL_NAME);
        out.put("status", STATUS_EMPTY);
        out.put("message", EMPTY_MESSAGE);
        out.putArray("references");
        return write(out);
    }

    private String degradedJson(String errorCode, String message) {
        ObjectNode out = JSON.createObjectNode();
        out.put("tool", TOOL_NAME);
        out.put("status", STATUS_DEGRADED);
        out.put("error", errorCode);
        out.put("message", message);
        out.putArray("references");
        return write(out);
    }

    private String blockedJson(String errorCode) {
        ObjectNode out = JSON.createObjectNode();
        out.put("tool", TOOL_NAME);
        out.put("status", STATUS_BLOCKED);
        out.put("error", errorCode);
        out.put("message", BLOCKED_MESSAGE);
        out.putArray("references");
        return write(out);
    }

    private static String write(ObjectNode out) {
        try {
            return JSON.writeValueAsString(out);
        } catch (Exception e) {
            return SERIALIZE_FAILED_JSON;
        }
    }
}

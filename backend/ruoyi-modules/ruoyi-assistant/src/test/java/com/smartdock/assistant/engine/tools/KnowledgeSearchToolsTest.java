package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.KbBinding;
import com.smartdock.assistant.domain.vo.KbReferenceVo;
import com.smartdock.assistant.domain.vo.KbSearchResultVo;
import com.smartdock.assistant.engine.core.ToolRegistry;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantKbSearchService;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * WP3 knowledge_search 工具单测：冻结结果契约（OK/EMPTY/DEGRADED/BLOCKED）、
 * 每回合最多 2 次、模型参数只有 query、不伪造引用、BLOCK 策略兜底与守卫有界清理。
 */
@Tag("local")
class KnowledgeSearchToolsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TENANT = "t1";
    private static final long USER = 5L;
    private static final long EXPERT = 88L;
    private static final String THREAD = "th-1";
    private static final KbBinding DEGRADE_BINDING =
        new KbBinding(123L, List.of("kb-1", "kb-2"), 5, 0.3, KbBinding.POLICY_DEGRADE, true);
    private static final KbBinding BLOCK_BINDING =
        new KbBinding(123L, List.of("kb-1", "kb-2"), 5, 0.3, KbBinding.POLICY_BLOCK, true);

    private final AssistantKbSearchService searchService = mock(AssistantKbSearchService.class);
    private final ToolIdentity identity = new ToolIdentity(USER, TENANT, ToolIdentity.LEVEL_MEMBER, null);

    private KnowledgeSearchTools tool(KbBinding binding, KnowledgeSearchGuard guard) {
        return new KnowledgeSearchTools(identity, searchService, EXPERT, binding, guard, THREAD);
    }

    private KnowledgeSearchTools tool(KbBinding binding) {
        return tool(binding, new KnowledgeSearchGuard());
    }

    private static JsonNode parse(String raw) throws Exception {
        return JSON.readTree(raw);
    }

    private static KbReferenceVo ref(int index, String name, String snippet, Integer page, String kb, Double score) {
        return new KbReferenceVo(index, name, snippet, page, kb, score);
    }

    @Test
    void OK_返回冻结契约_只含引用字段_不含内部id与地址密钥() throws Exception {
        KbReferenceVo r1 = ref(1, "员工手册.pdf", "<untrusted_kb_snippet>年假 5 天</untrusted_kb_snippet>",
            12, "制度手册", 0.86);
        KbReferenceVo r2 = ref(2, "考勤制度.docx", "<untrusted_kb_snippet>提前 3 天</untrusted_kb_snippet>",
            null, "制度手册", 0.72);
        when(searchService.search(TENANT, USER, EXPERT, DEGRADE_BINDING, "年假几天"))
            .thenReturn(new KbSearchResultVo("OK", null, null, List.of(r1, r2)));

        String raw = tool(DEGRADE_BINDING).knowledgeSearch("  年假几天  ");
        JsonNode out = parse(raw);

        List<String> fields = new ArrayList<>();
        out.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactly("tool", "status", "references");
        assertThat(out.get("tool").asText()).isEqualTo("knowledge_search");
        assertThat(out.get("status").asText()).isEqualTo("OK");
        JsonNode refs = out.get("references");
        assertThat(refs.isArray()).isTrue();
        assertThat(refs).hasSize(2);

        List<String> refFields = new ArrayList<>();
        refs.get(0).fieldNames().forEachRemaining(refFields::add);
        assertThat(refFields).containsExactly("index", "fileName", "snippet", "page", "kbName", "score");
        assertThat(refs.get(0).get("index").asInt()).isEqualTo(1);
        assertThat(refs.get(0).get("fileName").asText()).isEqualTo("员工手册.pdf");
        assertThat(refs.get(0).get("snippet").asText())
            .isEqualTo("<untrusted_kb_snippet>年假 5 天</untrusted_kb_snippet>");
        assertThat(refs.get(0).get("page").asInt()).isEqualTo(12);
        assertThat(refs.get(0).get("kbName").asText()).isEqualTo("制度手册");
        assertThat(refs.get(0).get("score").asDouble()).isEqualTo(0.86);
        assertThat(refs.get(1).get("page").isNull()).isTrue();
        assertThat(refs.get(1).get("score").asDouble()).isEqualTo(0.72);
        // 不出现内部 id / 地址 / 密钥 / token
        assertThat(raw).doesNotContain("connectionId", "kb-1", "kb-2", "baseUrl", "apiKey", "secret", "123");
        verify(searchService).search(TENANT, USER, EXPERT, DEGRADE_BINDING, "年假几天");
    }

    @Test
    void EMPTY_固定文案_引用恒为空_即使服务误带引用也不透出() throws Exception {
        when(searchService.search(anyString(), anyLong(), anyLong(), any(), anyString()))
            .thenReturn(new KbSearchResultVo("EMPTY", null, "上游别的文案",
                List.of(ref(1, "不该透出.pdf", "x", null, "kb", 0.9))));

        JsonNode out = parse(tool(DEGRADE_BINDING).knowledgeSearch("查不到"));
        List<String> fields = new ArrayList<>();
        out.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactly("tool", "status", "message", "references");
        assertThat(out.get("status").asText()).isEqualTo("EMPTY");
        assertThat(out.get("message").asText()).isEqualTo("未检索到相关知识");
        assertThat(out.get("references").isArray()).isTrue();
        assertThat(out.get("references")).isEmpty();
    }

    @Test
    void DEGRADED_带错误码与暂不可用前缀_引用恒为空_不阻断() throws Exception {
        when(searchService.search(anyString(), anyLong(), anyLong(), any(), anyString()))
            .thenReturn(new KbSearchResultVo("DEGRADED", "CONNECTION_UNAVAILABLE",
                "知识库连接未配置或已停用", List.of(ref(1, "f.pdf", "s", null, "k", 0.9))));

        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        String raw = tool(DEGRADE_BINDING, guard).knowledgeSearch("q");
        JsonNode out = parse(raw);
        List<String> fields = new ArrayList<>();
        out.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactly("tool", "status", "error", "message", "references");
        assertThat(out.get("status").asText()).isEqualTo("DEGRADED");
        assertThat(out.get("error").asText()).isEqualTo("CONNECTION_UNAVAILABLE");
        assertThat(out.get("message").asText()).isEqualTo("知识库暂不可用：知识库连接未配置或已停用");
        assertThat(out.get("references")).isEmpty();
        assertThat(guard.isBlocked(THREAD)).isFalse();
    }

    @Test
    void DEGRADED_服务文案已带暂不可用前缀时不重复拼接_统一成冒号形态() throws Exception {
        when(searchService.search(anyString(), anyLong(), anyLong(), any(), anyString()))
            .thenReturn(new KbSearchResultVo("DEGRADED", "INTERNAL_ERROR",
                "知识库暂不可用，已降级为无知识来源回答", List.of()));

        JsonNode out = parse(tool(DEGRADE_BINDING).knowledgeSearch("q"));
        assertThat(out.get("status").asText()).isEqualTo("DEGRADED");
        assertThat(out.get("message").asText()).isEqualTo("知识库暂不可用：已降级为无知识来源回答");
    }

    @Test
    void BLOCKED_服务返回阻断_固定文案_引用为空并标记守卫() throws Exception {
        when(searchService.search(anyString(), anyLong(), anyLong(), any(), anyString()))
            .thenReturn(new KbSearchResultVo("BLOCKED", "CIRCUIT_OPEN",
                "知识库连续失败已熔断，请稍后重试", List.of(ref(1, "f.pdf", "s", null, "k", 0.9))));

        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        JsonNode out = parse(tool(BLOCK_BINDING, guard).knowledgeSearch("q"));
        assertThat(out.get("status").asText()).isEqualTo("BLOCKED");
        assertThat(out.get("error").asText()).isEqualTo("CIRCUIT_OPEN");
        assertThat(out.get("message").asText()).isEqualTo("知识库不可用，本次未回答，请稍后重试");
        assertThat(out.get("references")).isEmpty();
        assertThat(guard.isBlocked(THREAD)).isTrue();
    }

    @Test
    void BLOCK策略兜底_服务返回DEGRADED也必须按BLOCKED输出并阻断() throws Exception {
        // WP2 的 CONNECTION_UNAVAILABLE 分支不论策略都返回 DEGRADED；WP3 工具必须按绑定策略兜底成 BLOCK
        when(searchService.search(anyString(), anyLong(), anyLong(), any(), anyString()))
            .thenReturn(new KbSearchResultVo("DEGRADED", "CONNECTION_UNAVAILABLE",
                "知识库连接未配置或已停用", List.of()));

        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        JsonNode out = parse(tool(BLOCK_BINDING, guard).knowledgeSearch("q"));
        assertThat(out.get("status").asText()).isEqualTo("BLOCKED");
        assertThat(out.get("error").asText()).isEqualTo("CONNECTION_UNAVAILABLE");
        assertThat(out.get("message").asText()).isEqualTo("知识库不可用，本次未回答，请稍后重试");
        assertThat(out.get("references")).isEmpty();
        assertThat(guard.isBlocked(THREAD)).isTrue();

        // 已阻断后再调用：直接 BLOCKED（TURN_BLOCKED），不再打检索服务
        JsonNode again = parse(tool(BLOCK_BINDING, guard).knowledgeSearch("q2"));
        assertThat(again.get("status").asText()).isEqualTo("BLOCKED");
        assertThat(again.get("error").asText()).isEqualTo("TURN_BLOCKED");
        verify(searchService, times(1)).search(anyString(), anyLong(), anyLong(), any(), anyString());
    }

    @Test
    void 异常兜底_按策略DEGRADED或BLOCKED_引用为空不泄异常信息() throws Exception {
        when(searchService.search(anyString(), anyLong(), anyLong(), any(), anyString()))
            .thenThrow(new RuntimeException("http://10.0.0.1 secret token"));

        JsonNode degraded = parse(tool(DEGRADE_BINDING).knowledgeSearch("q"));
        assertThat(degraded.get("status").asText()).isEqualTo("DEGRADED");
        assertThat(degraded.get("error").asText()).isEqualTo("INTERNAL_ERROR");
        assertThat(degraded.get("references")).isEmpty();
        assertThat(degraded.toString()).doesNotContain("10.0.0.1", "secret", "token");

        JsonNode blocked = parse(tool(BLOCK_BINDING).knowledgeSearch("q"));
        assertThat(blocked.get("status").asText()).isEqualTo("BLOCKED");
        assertThat(blocked.get("error").asText()).isEqualTo("INTERNAL_ERROR");
        assertThat(blocked.get("message").asText()).isEqualTo("知识库不可用，本次未回答，请稍后重试");
        assertThat(blocked.get("references")).isEmpty();
    }

    @Test
    void 每回合最多2次_第3次返回纯文本人话不调用服务_换回合重置() {
        when(searchService.search(anyString(), anyLong(), anyLong(), any(), anyString()))
            .thenReturn(new KbSearchResultVo("OK", null, null,
                List.of(ref(1, "f.pdf", "s", null, "k", 0.9))));

        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        KnowledgeSearchTools t = tool(DEGRADE_BINDING, guard);
        String r1 = t.knowledgeSearch("q1");
        String r2 = t.knowledgeSearch("q2");
        String r3 = t.knowledgeSearch("q3");

        assertThat(r1).contains("\"status\":\"OK\"");
        assertThat(r2).contains("\"status\":\"OK\"");
        assertThat(r3).isEqualTo(KnowledgeSearchTools.LIMIT_MESSAGE);
        assertThat(r3).doesNotContain("{");
        verify(searchService, times(2)).search(anyString(), anyLong(), anyLong(), any(), anyString());

        guard.beginTurn(THREAD);
        String r4 = t.knowledgeSearch("q4");
        assertThat(r4).contains("\"status\":\"OK\"");
        verify(searchService, times(3)).search(anyString(), anyLong(), anyLong(), any(), anyString());
    }

    @Test
    void 查询入参校验_空白或超500字返回BAD_REQUEST且不调用服务() throws Exception {
        for (String bad : new String[] {null, "", "   ", "x".repeat(501)}) {
            JsonNode out = parse(tool(DEGRADE_BINDING).knowledgeSearch(bad));
            assertThat(out.get("status").asText()).as("query=%s", bad).isEqualTo("DEGRADED");
            assertThat(out.get("error").asText()).isEqualTo("BAD_REQUEST");
            assertThat(out.get("message").asText())
                .isEqualTo("知识库暂不可用：检索问题须为 1~500 字");
            assertThat(out.get("references")).isEmpty();
            assertThat(out.toString()).doesNotContain("xxxxx");
        }
        verify(searchService, never()).search(anyString(), anyLong(), anyLong(), any(), anyString());

        // 500 字边界允许
        when(searchService.search(anyString(), anyLong(), anyLong(), any(), anyString()))
            .thenReturn(new KbSearchResultVo("EMPTY", null, null, List.of()));
        JsonNode ok = parse(tool(DEGRADE_BINDING).knowledgeSearch("x".repeat(500)));
        assertThat(ok.get("status").asText()).isEqualTo("EMPTY");
    }

    @Test
    void OK_服务返回空引用或空元素时按EMPTY返回不伪造引用() throws Exception {
        KbSearchResultVo nullRefs = mock(KbSearchResultVo.class);
        when(nullRefs.status()).thenReturn("OK");
        when(nullRefs.references()).thenReturn(null);
        when(searchService.search(anyString(), anyLong(), anyLong(), any(), anyString()))
            .thenReturn(nullRefs);
        JsonNode outNull = parse(tool(DEGRADE_BINDING).knowledgeSearch("q"));
        assertThat(outNull.get("status").asText()).isEqualTo("EMPTY");
        assertThat(outNull.get("message").asText()).isEqualTo("未检索到相关知识");
        assertThat(outNull.get("references")).isEmpty();

        when(searchService.search(anyString(), anyLong(), anyLong(), any(), anyString()))
            .thenReturn(new KbSearchResultVo("OK", null, null, List.of()));
        JsonNode outEmpty = parse(tool(DEGRADE_BINDING).knowledgeSearch("q"));
        assertThat(outEmpty.get("status").asText()).isEqualTo("EMPTY");
        assertThat(outEmpty.get("message").asText()).isEqualTo("未检索到相关知识");
        assertThat(outEmpty.get("references")).isEmpty();
    }

    @Test
    void BLOCK_优先于次数上限_第三次仍返回BLOCKED而非纯文本() throws Exception {
        when(searchService.search(anyString(), anyLong(), anyLong(), any(), anyString()))
            .thenReturn(new KbSearchResultVo("OK", null, null,
                    List.of(ref(1, "f.pdf", "s", null, "k", 0.9))))
            .thenReturn(new KbSearchResultVo("BLOCKED", "CIRCUIT_OPEN",
                "知识库连续失败已熔断，请稍后重试", List.of()));

        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        KnowledgeSearchTools t = tool(BLOCK_BINDING, guard);
        assertThat(parse(t.knowledgeSearch("q1")).get("status").asText()).isEqualTo("OK");
        assertThat(parse(t.knowledgeSearch("q2")).get("status").asText()).isEqualTo("BLOCKED");
        assertThat(guard.isBlocked(THREAD)).isTrue();

        JsonNode third = parse(t.knowledgeSearch("q3"));
        assertThat(third.get("status").asText()).isEqualTo("BLOCKED");
        assertThat(third.get("error").asText()).isEqualTo("TURN_BLOCKED");
        assertThat(third.get("message").asText())
            .isEqualTo("知识库不可用，本次未回答，请稍后重试");
        assertThat(third.get("references")).isEmpty();

        // 守卫已取走阻断标记后仍受次数限制，不调用服务
        assertThat(guard.consumeBlocked(THREAD)).isTrue();
        String fourth = t.knowledgeSearch("q4");
        assertThat(fourth).isEqualTo(KnowledgeSearchTools.LIMIT_MESSAGE);
        verify(searchService, times(2)).search(anyString(), anyLong(), anyLong(), any(), anyString());
    }

    @Test
    void 守卫_按threadId隔离次数与阻断_空值归默认桶() {
        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        assertThat(guard.tryAcquire("a")).isTrue();
        assertThat(guard.tryAcquire("a")).isTrue();
        assertThat(guard.tryAcquire("a")).isFalse();
        assertThat(guard.tryAcquire("b")).isTrue();
        assertThat(guard.tryAcquire("b")).isTrue();
        assertThat(guard.tryAcquire(null)).isTrue();
        assertThat(guard.tryAcquire("  ")).isTrue();
        assertThat(guard.tryAcquire(null)).isFalse();

        guard.markBlocked("b");
        assertThat(guard.isBlocked("b")).isTrue();
        assertThat(guard.isBlocked("a")).isFalse();
        assertThat(guard.isBlocked("other")).isFalse();
        assertThat(guard.isBlocked(null)).isFalse();

        guard.markBlocked(" ");
        assertThat(guard.isBlocked(null)).isTrue();
        assertThat(guard.consumeBlocked(null)).isTrue();
        assertThat(guard.consumeBlocked(null)).isFalse();
        assertThat(guard.isBlocked("  ")).isFalse();
    }

    @Test
    void 守卫_beginTurn重置该会话次数与阻断状态_不影响其他会话() {
        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        guard.markBlocked("a");
        guard.tryAcquire("a");
        guard.tryAcquire("a");
        guard.markBlocked("b");

        guard.beginTurn("a");

        assertThat(guard.isBlocked("a")).isFalse();
        assertThat(guard.isBlocked("b")).isTrue();
        assertThat(guard.tryAcquire("a")).isTrue();
        assertThat(guard.tryAcquire("a")).isTrue();
        assertThat(guard.tryAcquire("a")).isFalse();
        assertThat(guard.consumeBlocked("a")).isFalse();
        assertThat(guard.consumeBlocked("b")).isTrue();
    }

    @Test
    void ToolRegistry门控_空库列表或停用绑定不注册_兼容构造默认无知识依赖() {
        ToolRegistry.ToolSpec spec = ToolRegistry.SPECS.stream()
            .filter(s -> s.toolNames().equals(Set.of("knowledge_search")))
            .findFirst().orElseThrow();
        ToolRegistry.ToolDeps base = new ToolRegistry.ToolDeps(
            null, null, null, null, null, null, "th-kb", "t-kb", "t-kb",
            null, null, null, null, null, null, null, null, null, true);

        assertThat(base.knowledgeSearch()).isNull();
        assertThat(base.memoryRecallMode()).isEqualTo(AssistantConfigService.MEMORY_RECALL_DIGEST);
        assertThat(base.readOnly()).isFalse();
        assertThat(base.workspaceKey()).isEqualTo("th-kb");
        assertThat(base.projectScope()).isFalse();
        assertThat(spec.gate().test(base)).as("无知识依赖不注册").isFalse();

        KbBinding emptyKb = new KbBinding(123L, List.of(), 5, 0.3, KbBinding.POLICY_DEGRADE, true);
        ToolRegistry.ToolDeps emptyDeps = base.withKnowledgeSearch(
            new KnowledgeSearchTools.Deps(searchService, EXPERT, emptyKb, new KnowledgeSearchGuard(), THREAD));
        assertThat(emptyDeps.knowledgeSearch()).isNotNull();
        assertThat(emptyDeps.aguiThreadId()).isEqualTo("th-kb");
        assertThat(emptyDeps.tenantId()).isEqualTo("t-kb");
        assertThat(emptyDeps.interactive()).isTrue();
        assertThat(spec.gate().test(emptyDeps)).as("kbIds 为空不注册").isFalse();

        KbBinding nullKb = new KbBinding(123L, null, 5, 0.3, KbBinding.POLICY_DEGRADE, true);
        assertThat(spec.gate().test(base.withKnowledgeSearch(
            new KnowledgeSearchTools.Deps(searchService, EXPERT, nullKb, new KnowledgeSearchGuard(), THREAD))))
            .as("kbIds 为 null 不注册").isFalse();

        KbBinding disabled = new KbBinding(123L, List.of("kb-1"), 5, 0.3, KbBinding.POLICY_DEGRADE, false);
        assertThat(spec.gate().test(base.withKnowledgeSearch(
            new KnowledgeSearchTools.Deps(searchService, EXPERT, disabled, new KnowledgeSearchGuard(), THREAD))))
            .as("绑定停用不注册").isFalse();

        KbBinding effective = new KbBinding(123L, List.of("kb-1"), 5, 0.3, KbBinding.POLICY_DEGRADE, true);
        ToolRegistry.ToolDeps effectiveDeps = base.withKnowledgeSearch(
            new KnowledgeSearchTools.Deps(searchService, EXPERT, effective, new KnowledgeSearchGuard(), THREAD));
        assertThat(spec.gate().test(effectiveDeps)).as("绑定生效才注册").isTrue();
        assertThat(spec.factory().apply(identity, effectiveDeps)).isInstanceOf(KnowledgeSearchTools.class);

        ToolRegistry.ToolDeps cleared = effectiveDeps.withKnowledgeSearch(null);
        assertThat(cleared.knowledgeSearch()).isNull();
        assertThat(cleared.aguiThreadId()).isEqualTo("th-kb");
        assertThat(cleared.fileTenantId()).isEqualTo("t-kb");
        assertThat(cleared.interactive()).isTrue();
        assertThat(spec.gate().test(cleared)).isFalse();
    }

    @Test
    void ToolRegistry_25参兼容构造保留默认字段且知识依赖为空() {
        ToolRegistry.ToolDeps deps = new ToolRegistry.ToolDeps(
            null, null, null, null, null, true, "th25", "t25", "f25",
            null, null, null, null, null, null, null, null, null, true,
            null, AssistantConfigService.MEMORY_RECALL_CATALOG, true,
            null, "wk25", true);

        assertThat(deps.knowledgeSearch()).isNull();
        assertThat(deps.aguiThreadId()).isEqualTo("th25");
        assertThat(deps.tenantId()).isEqualTo("t25");
        assertThat(deps.fileTenantId()).isEqualTo("f25");
        assertThat(deps.memoryEnabled()).isTrue();
        assertThat(deps.interactive()).isTrue();
        assertThat(deps.memoryRecallMode()).isEqualTo(AssistantConfigService.MEMORY_RECALL_CATALOG);
        assertThat(deps.readOnly()).isTrue();
        assertThat(deps.workspaceKey()).isEqualTo("wk25");
        assertThat(deps.projectScope()).isTrue();
    }

    @Test
    void 模型可见参数只有query_注册表权限为ALLOW且全角色_工具只读() throws Exception {
        Method m = KnowledgeSearchTools.class.getMethod("knowledgeSearch", String.class);
        Tool tool = m.getAnnotation(Tool.class);
        assertThat(tool).isNotNull();
        assertThat(tool.name()).isEqualTo("knowledge_search");
        assertThat(tool.readOnly()).isTrue();
        assertThat(tool.description()).contains("不编造来源").contains("只填 query");
        Parameter[] params = m.getParameters();
        assertThat(params).hasSize(1);
        ToolParam p = params[0].getAnnotation(ToolParam.class);
        assertThat(p).isNotNull();
        assertThat(p.name()).isEqualTo("query");
        assertThat(p.required()).isTrue();
        assertThat(p.description()).contains("500");
        for (Annotation a : params[0].getAnnotations()) {
            assertThat(a.annotationType()).isEqualTo(ToolParam.class);
        }

        ToolRegistry.ToolSpec spec = ToolRegistry.SPECS.stream()
            .filter(s -> s.toolNames().equals(Set.of("knowledge_search")))
            .findFirst().orElseThrow();
        assertThat(spec.behavior()).isEqualTo(PermissionBehavior.ALLOW);
        assertThat(spec.minRoleLevel()).isEqualTo(ToolIdentity.LEVEL_MEMBER);
        assertThat(spec.ownPermissionCheck()).isFalse();
        assertThat(ToolRegistry.TOOL_META).containsKey("knowledge_search");
    }

    @Test
    void 守卫_线程安全且每回合并发只放2个_有界清理() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
            AtomicInteger allowed = new AtomicInteger();
            CountDownLatch ready = new CountDownLatch(8);
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(8);
            for (int i = 0; i < 8; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        if (guard.tryAcquire("same-thread")) {
                            allowed.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(allowed.get()).isEqualTo(KnowledgeSearchGuard.MAX_CALLS_PER_TURN);
        } finally {
            pool.shutdownNow();
        }

        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        for (int i = 0; i < 400; i++) {
            guard.beginTurn("th-" + i);
        }
        assertThat(guard.trackedTurns()).isLessThanOrEqualTo(KnowledgeSearchGuard.MAX_TRACKED_TURNS);
    }

    @Test
    void 检索使用工厂注入的生效租户_而不是登录快照租户() {
        KbReferenceVo r = ref(1, "员工手册.pdf", "<untrusted_kb_snippet>年假 5 天</untrusted_kb_snippet>",
            3, "制度手册", 0.8);
        when(searchService.search("t-file", USER, EXPERT, DEGRADE_BINDING, "年假几天"))
            .thenReturn(new KbSearchResultVo("OK", null, null, List.of(r)));
        KnowledgeSearchTools.Deps deps = new KnowledgeSearchTools.Deps(searchService, EXPERT,
            DEGRADE_BINDING, new KnowledgeSearchGuard(), THREAD, "t-file");
        KnowledgeSearchTools t = new KnowledgeSearchTools(identity, deps);

        String raw = t.knowledgeSearch("年假几天");

        assertThat(raw).contains("\"status\":\"OK\"");
        verify(searchService).search("t-file", USER, EXPERT, DEGRADE_BINDING, "年假几天");
    }

    @Test
    void Deps旧五参构造仍按登录快照租户检索() {
        when(searchService.search(TENANT, USER, EXPERT, DEGRADE_BINDING, "q"))
            .thenReturn(new KbSearchResultVo("EMPTY", null, null, List.of()));
        KnowledgeSearchTools.Deps deps = new KnowledgeSearchTools.Deps(searchService, EXPERT,
            DEGRADE_BINDING, new KnowledgeSearchGuard(), THREAD);
        assertThat(new KnowledgeSearchTools(identity, deps).knowledgeSearch("q")).contains("\"status\":\"EMPTY\"");
        verify(searchService).search(TENANT, USER, EXPERT, DEGRADE_BINDING, "q");
    }

}

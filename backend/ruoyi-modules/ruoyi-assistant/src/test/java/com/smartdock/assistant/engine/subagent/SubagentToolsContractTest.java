package com.smartdock.assistant.engine.subagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartdock.assistant.engine.core.ToolRegistry;
import com.smartdock.assistant.engine.subagent.SubagentDispatcher.DispatchOutcome;
import com.smartdock.assistant.engine.subagent.SubagentDispatcher.WaitOutcome;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("local")
class SubagentToolsContractTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String THREAD = "thread-1";

    private static SubagentDispatchContext context() {
        return new SubagentDispatchContext(TENANT, USER, TENANT, THREAD, "parent-run-1", 2,
            Set.of("tenant"), Map.of(), "balanced", true, null, "balanced", false,
            Path.of("."), Path.of("."), null);
    }

    private static SubagentDefSnapshot def(String slug, String name) {
        return new SubagentDefSnapshot(10L, TENANT, slug, name, "#2f5fd0", null, null,
            "说明", "all", Set.of(), "系统提示", true, true, true);
    }

    private static JsonNode json(String s) {
        try {
            return SubagentJson.MAPPER.readTree(s);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static class FakeDispatcher implements SubagentDispatcher {
        boolean background = true;
        DispatchOutcome outcome = new DispatchOutcome("STARTED", "run-1", "探索者",
            "已在后台开始执行", null);
        WaitOutcome waitOutcome = new WaitOutcome(List.of(), List.of(), false);
        int dispatchCalls;
        Boolean lastWait;
        SubagentParentSnapshot lastSnapshot;
        SubagentDefSnapshot lastDef;
        String lastTask;
        WaitRequest lastWaitRequest;

        @Override
        public DispatchOutcome dispatch(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String task,
                                        boolean wait) {
            dispatchCalls++;
            lastSnapshot = snapshot;
            lastDef = def;
            lastTask = task;
            lastWait = wait;
            return outcome;
        }

        @Override
        public boolean alwaysBackground(String tenantId) {
            return background;
        }

        @Override
        public WaitOutcome await(WaitRequest request) {
            lastWaitRequest = request;
            return waitOutcome;
        }
    }

    @Test
    void dispatchUnknownNameReturnsRejectedWithAvailableListAndDoesNotCallDispatcher() {
        FakeDispatcher dispatcher = new FakeDispatcher();
        SubagentDefCatalog catalog = tenant -> List.of(def("explore", "探索者"), def("general", "通用"));
        DispatchSubagentTools tool = new DispatchSubagentTools(dispatcher, catalog, context());
        JsonNode out = json(tool.dispatchSubagent("missing", "做点事", false));
        assertEquals("REJECTED", out.path("status").asText());
        assertTrue(out.path("message").asText().contains("explore"));
        assertTrue(out.path("message").asText().contains("探索者"));
        assertEquals(0, dispatcher.dispatchCalls);
    }

    @Test
    void dispatchValidatesTaskAndMatchesBySlugOrName() {
        FakeDispatcher dispatcher = new FakeDispatcher();
        SubagentDefCatalog catalog = tenant -> List.of(def("explore", "探索者"));
        DispatchSubagentTools tool = new DispatchSubagentTools(dispatcher, catalog, context());

        assertEquals("REJECTED", json(tool.dispatchSubagent("explore", "  ", false)).path("status").asText());
        assertEquals("REJECTED", json(tool.dispatchSubagent("explore", "字".repeat(4001), false))
            .path("status").asText());
        assertEquals(0, dispatcher.dispatchCalls);

        JsonNode byName = json(tool.dispatchSubagent("探索者", " 帮我查目录 ", false));
        assertEquals("STARTED", byName.path("status").asText());
        assertEquals("run-1", byName.path("runId").asText());
        assertEquals("探索者", byName.path("name").asText());
        assertEquals("已在后台开始执行", byName.path("message").asText());
        assertEquals("帮我查目录", dispatcher.lastTask, "task 前后空白要去掉");
        assertEquals(1, dispatcher.dispatchCalls);
        assertEquals(THREAD, dispatcher.lastSnapshot.parentThreadId());
        assertEquals("parent-run-1", dispatcher.lastSnapshot.parentRunId());
        assertEquals(TENANT, dispatcher.lastSnapshot.tenantId());
    }

    @Test
    void waitIsHonoredOnlyWhenTenantAllowsSyncWait() {
        FakeDispatcher dispatcher = new FakeDispatcher();
        SubagentDefCatalog catalog = tenant -> List.of(def("explore", "探索者"));
        DispatchSubagentTools tool = new DispatchSubagentTools(dispatcher, catalog, context());

        dispatcher.background = true;
        tool.dispatchSubagent("explore", "任务", true);
        assertFalse(dispatcher.lastWait, "总在后台=1 时 wait 必须被忽略");

        dispatcher.background = false;
        dispatcher.outcome = new DispatchOutcome("DONE", "run-2", "探索者", "子智能体已完成", "结果摘要");
        JsonNode out = json(tool.dispatchSubagent("explore", "任务", true));
        assertTrue(dispatcher.lastWait, "alwaysBackground=0 且 wait=true 时允许同步等待");
        assertEquals("DONE", out.path("status").asText());
        assertEquals("结果摘要", out.path("resultSummary").asText());
        assertEquals("子智能体已完成", out.path("message").asText());
    }

    @Test
    void dispatchExceptionIsSanitizedAndNoStackLeaks() {
        FakeDispatcher dispatcher = new FakeDispatcher() {
            @Override
            public DispatchOutcome dispatch(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String task,
                                            boolean wait) {
                throw new IllegalStateException("internal-secret-host:5432 exploded");
            }
        };
        DispatchSubagentTools tool = new DispatchSubagentTools(dispatcher, tenant -> List.of(def("explore", "探索者")),
            context());
        JsonNode out = json(tool.dispatchSubagent("explore", "任务", false));
        assertEquals("ERROR", out.path("status").asText());
        assertFalse(out.path("message").asText().contains("secret"));
        assertFalse(out.path("message").asText().contains("5432"));
    }

    @Test
    void dispatchWithoutDependenciesReturnsError() {
        JsonNode out = json(new DispatchSubagentTools(null, null, null).dispatchSubagent("x", "y", false));
        assertEquals("ERROR", out.path("status").asText());
    }

    @Test
    void waitTimeoutClampAndRunIdNormalization() {
        assertEquals(120_000L, WaitSubagentsTools.normalizeTimeoutMs(null));
        assertEquals(1_000L, WaitSubagentsTools.normalizeTimeoutMs(0));
        assertEquals(1_000L, WaitSubagentsTools.normalizeTimeoutMs(-5));
        assertEquals(300_000L, WaitSubagentsTools.normalizeTimeoutMs(301));
        assertEquals(300_000L, WaitSubagentsTools.normalizeTimeoutMs(300));
        assertEquals(List.of("r1", "r2"), WaitSubagentsTools.normalizeRunIds(List.of(" r1 ", "r2", "r1", " ")));
        assertEquals(List.of(), WaitSubagentsTools.normalizeRunIds(null));
        assertEquals(List.of(), WaitSubagentsTools.normalizeRunIds(new ArrayList<>()));
    }

    @Test
    void waitReturnsRowsMissingAndTimeoutContract() {
        FakeDispatcher dispatcher = new FakeDispatcher();
        SubagentRunRow row = SubagentRunRow.builder()
            .tenantId(TENANT).userId(USER).parentThreadId(THREAD).subagentRunId("r1")
            .defSlug("explore").defName("探索者").status("completed")
            .resultSummary("做完了").usageJson("{\"inputTokens\":5,\"outputTokens\":3}").build();
        dispatcher.waitOutcome = new WaitOutcome(List.of(row), List.of("ghost"), true);
        WaitSubagentsTools tool = new WaitSubagentsTools(dispatcher, context());

        JsonNode out = json(tool.waitSubagents(List.of("r1", "ghost"), 999));
        assertEquals(300_000L, dispatcher.lastWaitRequest.timeoutMs());
        assertEquals(List.of("r1", "ghost"), dispatcher.lastWaitRequest.runIds());
        assertEquals(TENANT, dispatcher.lastWaitRequest.tenantId());
        assertEquals(USER, dispatcher.lastWaitRequest.userId());
        assertTrue(out.path("timedOut").asBoolean());
        assertEquals(2, out.path("subagents").size());
        JsonNode first = out.path("subagents").get(0);
        assertEquals("r1", first.path("runId").asText());
        assertEquals("completed", first.path("status").asText());
        assertEquals("做完了", first.path("resultSummary").asText());
        assertEquals(5, first.path("usage").path("inputTokens").asInt());
        JsonNode second = out.path("subagents").get(1);
        assertEquals("ghost", second.path("runId").asText());
        assertEquals("not_found", second.path("status").asText());
        assertTrue(out.path("message").asText().contains("超时"));

        dispatcher.waitOutcome = new WaitOutcome(List.of(), List.of(), false);
        JsonNode empty = json(tool.waitSubagents(List.of(), 5));
        assertNull(dispatcher.lastWaitRequest.runIds());
        assertEquals(5_000L, dispatcher.lastWaitRequest.timeoutMs());
        assertFalse(empty.path("timedOut").asBoolean());
        assertEquals(0, empty.path("subagents").size());
        assertTrue(empty.path("message").asText().contains("没有正在运行"));
    }

    @Test
    void waitExceptionAndMissingDependencyAreSanitized() {
        FakeDispatcher dispatcher = new FakeDispatcher() {
            @Override
            public WaitOutcome await(WaitRequest request) {
                throw new IllegalStateException("db-password-leak");
            }
        };
        WaitSubagentsTools tool = new WaitSubagentsTools(dispatcher, context());
        JsonNode out = json(tool.waitSubagents(null, null));
        assertEquals("ERROR", out.path("status").asText());
        assertFalse(out.path("message").asText().contains("password"));
        assertFalse(out.path("message").asText().contains("db-"));
        assertEquals("ERROR", json(new WaitSubagentsTools(null, null).waitSubagents(null, null))
            .path("status").asText());
    }

    @Test
    void toolMetaAndSceneCategoriesCoverDispatchAndWait() {
        assertTrue(ToolRegistry.allToolNames().containsAll(Set.of("dispatch_subagent", "wait_subagents")));
        Map<String, Set<String>> categories = ToolRegistry.sceneCategories();
        assertEquals(Set.of("interactive"), categories.get("dispatch_subagent"));
        assertEquals(Set.of("interactive"), categories.get("wait_subagents"));
    }
}

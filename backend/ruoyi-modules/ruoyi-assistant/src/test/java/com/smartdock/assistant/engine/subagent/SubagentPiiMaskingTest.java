package com.smartdock.assistant.engine.subagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartdock.assistant.domain.model.AssistantTodoItem;
import com.smartdock.assistant.engine.core.AssistantInstanceContext;
import com.smartdock.assistant.support.AssistantPiiFilter;
import com.smartdock.assistant.support.SubagentRunStatus;
import io.agentscope.core.agent.Event;
import io.agentscope.core.agent.EventType;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("local")
class SubagentPiiMaskingTest {

    private static final String TENANT = "pii-tenant-1";
    private static final String TENANT_2 = "pii-tenant-2";
    private static final Long USER = 7L;
    private static final String PARENT = "pii-parent";

    private static final String PHONE = "13800138000";
    private static final String PHONE_MASKED = "138****8000";
    private static final String EMAIL = "zhangsan@example.com";
    private static final String EMAIL_MASKED = "z**@example.com";
    private static final String NAME = "张三丰";
    private static final String NAME_MASKED = "张**";

    private static final String PHONE_2 = "13912345678";
    private static final String PHONE_2_MASKED = "139****5678";
    private static final String EMAIL_2 = "lisi@corp.example";
    private static final String EMAIL_2_MASKED = "l**@corp.example";
    private static final String NAME_2 = "李四";
    private static final String NAME_2_MASKED = "李*";

    @TempDir
    Path base;

    private static AssistantPiiFilter realFilter(String tenantId, List<String> names) {
        AssistantPiiFilter filter = new AssistantPiiFilter(null);
        try {
            Method m = AssistantPiiFilter.class.getDeclaredMethod("putDictForTest", String.class, List.class);
            m.setAccessible(true);
            m.invoke(filter, tenantId, names);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("无法注入 AssistantPiiFilter 姓名字典", e);
        }
        return filter;
    }

    private static SubagentEventProjector projectorWithMasker(SubagentRunRow row, SubagentRunStore store,
                                                              Function<String, String> fileReader,
                                                              AssistantPiiFilter filter, String tenantId) {
        try {
            Constructor<SubagentEventProjector> c = SubagentEventProjector.class.getConstructor(
                SubagentRunRow.class, SubagentRunStore.class, Function.class, UnaryOperator.class);
            @SuppressWarnings("unchecked")
            UnaryOperator<String> masker = s -> s == null ? null : filter.mask(s, tenantId);
            return c.newInstance(row, store, fileReader, masker);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("SubagentEventProjector 缺少带 masker 的构造注入点", e);
        }
    }

    private static SubagentRunnerService runnerWithFilter(InMemorySubagentRunStore store,
                                                          SubagentChildBuilder builder,
                                                          AssistantPiiFilter filter) {
        AssistantInstanceContext instance = new AssistantInstanceContext(null, "inst-pii", 45, 15_000);
        try {
            Constructor<SubagentRunnerService> c = SubagentRunnerService.class.getConstructor(
                SubagentRunStore.class, SubagentChildBuilder.class, AssistantInstanceContext.class,
                long.class, long.class, long.class, long.class, AssistantPiiFilter.class);
            return c.newInstance(store, builder, instance, 50L, 5_000L, 10L, 30_000L, filter);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("SubagentRunnerService 缺少 AssistantPiiFilter 构造注入点", e);
        }
    }

    private static SubagentRunRow seed(InMemorySubagentRunStore store, String runId, String tenantId, String task) {
        return store.insertRun(SubagentRunRow.builder()
            .tenantId(tenantId).userId(USER).parentThreadId(PARENT).parentRunId("prun")
            .subagentRunId(runId).defId(1L).defSlug("explore").defName("探索者")
            .status(SubagentRunStatus.RUNNING).taskText(task).latestAction("准备执行任务")
            .cancelRequested(false).ownerInstance("inst-test").lastHeartbeatAt(Instant.now())
            .startedAt(Instant.now()).seq(0L).build());
    }

    private static SubagentDefSnapshot def() {
        return new SubagentDefSnapshot(1L, TENANT, "explore", "探索者", "#2f5fd0", null, null,
            "d", "all", Set.of(), "只做探索", true, true, false);
    }

    private static Event event(EventType type, ContentBlock... blocks) {
        Msg msg = Msg.builderForRole(MsgRole.ASSISTANT).content(blocks).build();
        return new Event(type, msg, true);
    }

    private static JsonNode parse(String json) {
        try {
            return SubagentJson.MAPPER.readTree(json);
        } catch (Exception e) {
            throw new AssertionError("无效 JSON: " + json, e);
        }
    }

    private static List<SubagentEventRow> eventsOfType(InMemorySubagentRunStore store, String runId, String type) {
        List<SubagentEventRow> out = new ArrayList<>();
        for (SubagentEventRow e : store.eventsOf(runId)) {
            if (type.equals(e.type())) {
                out.add(e);
            }
        }
        return out;
    }

    private static void assertNoRawPii(InMemorySubagentRunStore store, String runId, String... rawTokens) {
        for (SubagentEventRow e : store.eventsOf(runId)) {
            for (String raw : rawTokens) {
                assertFalse(e.payloadJson().contains(raw),
                    "事件 " + e.type() + " 泄露原文 PII[" + raw + "]: " + e.payloadJson());
            }
        }
    }

    @Test
    void projectorMasksEveryPersistedStringField() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "pii-run-1";
        SubagentRunRow row = seed(store, runId, TENANT, "task");
        AssistantPiiFilter filter = realFilter(TENANT, List.of(NAME, "张三"));
        SubagentEventProjector p = projectorWithMasker(row, store, path -> null, filter, TENANT);

        p.projectStart(def(), "请核查 张三丰 手机 13800138000 邮箱 zhangsan@example.com");
        p.onEvent(event(EventType.REASONING,
            TextBlock.builder().text("思考 张三丰 13800138000").build(),
            ToolUseBlock.builder().id("call-search").name("web_search")
                .input(Map.of("query", "张三丰 13800138000 zhangsan@example.com")).build()));
        p.onEvent(event(EventType.TOOL_RESULT,
            ToolResultBlock.builder().id("call-search").name("web_search")
                .output(TextBlock.builder().text("结果 张三丰 13800138000 zhangsan@example.com").build())
                .state(ToolResultState.SUCCESS).build()));
        p.onEvent(event(EventType.REASONING,
            ToolUseBlock.builder().id("call-write").name("write_file")
                .input(Map.of("path", "notes.md",
                    "content", "联系人 张三丰 13800138000 zhangsan@example.com\n第二行")).build()));
        p.onEvent(event(EventType.TOOL_RESULT,
            ToolResultBlock.builder().id("call-write").name("write_file")
                .output(TextBlock.builder().text(
                    "{\"ok\":true,\"message\":\"已写入 张三丰\",\"path\":\"notes.md\",\"version\":1,\"lines\":2}").build())
                .state(ToolResultState.SUCCESS).build()));
        p.projectTodo(List.of(
            new AssistantTodoItem("跟进 张三丰 13800138000", "in_progress", "high"),
            new AssistantTodoItem("邮件 zhangsan@example.com", "pending", "medium")));
        p.projectNotice("模型回退：联系 13800138000");
        p.onEvent(event(EventType.AGENT_RESULT,
            TextBlock.builder().text("最终 张三丰 13800138000 zhangsan@example.com").build()));
        assertTrue(p.finishCompleted(10L, null));

        SubagentRunRow stored = store.row(runId);
        assertEquals("跟进 张** 138****8000", stored.todoItems().get(0).content());
        assertEquals("邮件 z**@example.com", stored.todoItems().get(1).content());
        assertEquals("提示：模型回退：联系 138****8000", stored.latestAction());
        assertEquals("最终 张** 138****8000 z**@example.com", stored.resultSummary());

        JsonNode task = parse(eventsOfType(store, runId, "task").get(0).payloadJson());
        assertEquals("请核查 张** 手机 138****8000 邮箱 z**@example.com", task.path("text").asText());
        JsonNode text = parse(eventsOfType(store, runId, "text").get(0).payloadJson());
        assertEquals("思考 张** 138****8000", text.path("delta").asText());
        JsonNode toolCall = parse(eventsOfType(store, runId, "tool_call").get(0).payloadJson());
        assertEquals("张** 138****8000 z**@example.com", toolCall.path("args").path("query").asText());
        JsonNode toolResult = parse(eventsOfType(store, runId, "tool_result").get(0).payloadJson());
        assertTrue(toolResult.path("summary").asText().contains(PHONE_MASKED));
        assertTrue(toolResult.path("summary").asText().contains(NAME_MASKED));
        assertTrue(toolResult.path("resultPreview").asText().contains(EMAIL_MASKED));
        List<SubagentEventRow> writeCalls = eventsOfType(store, runId, "tool_call");
        assertEquals("联系人 张** 138****8000 z**@example.com\n第二行",
            parse(writeCalls.get(1).payloadJson()).path("args").path("content").asText());
        JsonNode edit = parse(eventsOfType(store, runId, "file_edit").get(0).payloadJson());
        assertEquals("联系人 张** 138****8000 z**@example.com",
            edit.path("diff").get(0).path("text").asText());
        JsonNode todo = parse(eventsOfType(store, runId, "todo").get(0).payloadJson());
        assertEquals("跟进 张** 138****8000", todo.path("items").get(0).path("content").asText());
        assertEquals("邮件 z**@example.com", todo.path("items").get(1).path("content").asText());
        JsonNode error = parse(eventsOfType(store, runId, "error").get(0).payloadJson());
        assertEquals("模型回退：联系 138****8000", error.path("message").asText());
        JsonNode result = parse(eventsOfType(store, runId, "result").get(0).payloadJson());
        assertEquals("最终 张** 138****8000 z**@example.com", result.path("summary").asText());

        assertNoRawPii(store, runId, PHONE, EMAIL, NAME);
        assertFalse(stored.latestAction().contains(PHONE), "latestAction 不得含原文手机");
        assertFalse(stored.resultSummary().contains(EMAIL), "result_summary 不得含原文邮箱");
    }

    @Test
    void projectorMasksBeforeTruncatingBoundaryStrings() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "pii-run-boundary";
        SubagentRunRow row = seed(store, runId, TENANT, "task");
        AssistantPiiFilter filter = realFilter(TENANT, List.of(NAME));
        SubagentEventProjector p = projectorWithMasker(row, store, path -> null, filter, TENANT);
        p.projectStart(def(), "task");

        String rawContent = "x".repeat(295) + PHONE;
        p.onEvent(event(EventType.REASONING,
            ToolUseBlock.builder().id("b1").name("write_file")
                .input(Map.of("path", "notes.md", "content", rawContent)).build()));
        JsonNode toolCall = parse(eventsOfType(store, runId, "tool_call").get(0).payloadJson());
        assertEquals("x".repeat(295) + "138**", toolCall.path("args").path("content").asText(),
            "必须先脱敏再截断，避免截断手机号尾巴后正则漏匹配");

        String rawMessage = "a".repeat(195) + PHONE;
        p.onEvent(event(EventType.REASONING,
            ToolUseBlock.builder().id("b2").name("read_file").input(Map.of("path", "big.txt")).build()));
        p.onEvent(event(EventType.TOOL_RESULT,
            ToolResultBlock.builder().id("b2").name("read_file")
                .output(TextBlock.builder().text(
                    "{\"ok\":true,\"message\":\"" + rawMessage + "\"}").build())
                .state(ToolResultState.SUCCESS).build()));
        JsonNode result = parse(eventsOfType(store, runId, "tool_result").get(0).payloadJson());
        assertEquals("a".repeat(195) + "138**", result.path("summary").asText(),
            "summary 必须先脱敏再截 200 字");
        assertTrue(result.path("resultPreview").asText().contains(PHONE_MASKED));

        String rawQuery = "x".repeat(35) + PHONE;
        p.onEvent(event(EventType.REASONING,
            ToolUseBlock.builder().id("b3").name("web_search")
                .input(Map.of("query", rawQuery)).build()));
        assertEquals("正在联网搜索「" + "x".repeat(35) + "138**」", store.row(runId).latestAction(),
            "web_search query 必须先脱敏再截 40 字");
        assertNoRawPii(store, runId, PHONE);
    }

    @Test
    void secondTenantDifferentPiiInputIsMaskedEverywhere() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "pii-run-2";
        SubagentRunRow row = seed(store, runId, TENANT_2, "task");
        AssistantPiiFilter filter = realFilter(TENANT_2, List.of(NAME_2));
        SubagentEventProjector p = projectorWithMasker(row, store, path -> null, filter, TENANT_2);

        p.projectStart(def(), "请处理 李四 13912345678 lisi@corp.example");
        p.projectTodo(List.of(new AssistantTodoItem("回复 李四 lisi@corp.example", "pending", "low")));
        p.onEvent(event(EventType.AGENT_RESULT,
            TextBlock.builder().text("完成 李四 13912345678 lisi@corp.example").build()));
        assertTrue(p.finishCompleted(5L, null));

        assertEquals("请处理 李* 139****5678 l**@corp.example",
            parse(eventsOfType(store, runId, "task").get(0).payloadJson()).path("text").asText());
        assertEquals("回复 李* l**@corp.example",
            store.row(runId).todoItems().get(0).content());
        assertEquals("完成 李* 139****5678 l**@corp.example",
            store.row(runId).resultSummary());
        assertNoRawPii(store, runId, PHONE_2, EMAIL_2, NAME_2);
    }

    private static final class PiiChildBuilder implements SubagentChildBuilder {
        final List<String> streamedTasks = new CopyOnWriteArrayList<>();
        final Map<String, SubagentEventProjector> projectors = new ConcurrentHashMap<>();

        @Override
        public BuiltChild create(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String runId,
                                 SubagentEventProjector projector) {
            String childKey = SubagentKey.childKey(snapshot.parentThreadId(), runId);
            projectors.put(childKey, projector);
            return new BuiltChild(null, new SubagentUsageCollector(), Set.of("todo_write"),
                "", childKey, projector);
        }

        @Override
        public Flux<Event> stream(BuiltChild child, String task, RuntimeContext ctx) {
            streamedTasks.add(task);
            SubagentEventProjector projector = projectors.get(child.childKey());
            return Flux.defer(() -> {
                projector.projectTodo(List.of(
                    new AssistantTodoItem("处理 张三丰 13800138000", "in_progress", "high")));
                return Flux.just(
                    new Event(EventType.REASONING, Msg.builderForRole(MsgRole.ASSISTANT).content(
                        TextBlock.builder().text("思考 张三丰 13800138000").build(),
                        ToolUseBlock.builder().id("s1").name("web_search")
                            .input(Map.of("query", "张三丰 13800138000 zhangsan@example.com")).build()
                    ).build(), true),
                    new Event(EventType.TOOL_RESULT, Msg.builderForRole(MsgRole.ASSISTANT).content(
                        ToolResultBlock.builder().id("s1").name("web_search")
                            .output(TextBlock.builder().text("搜索 张三丰 13800138000 zhangsan@example.com").build())
                            .state(ToolResultState.SUCCESS).build()
                    ).build(), false),
                    new Event(EventType.AGENT_RESULT, Msg.builderForRole(MsgRole.ASSISTANT)
                        .textContent("完成 张三丰 13800138000 zhangsan@example.com").build(), true));
            });
        }
    }

    private SubagentParentSnapshot snapshot(String parentThread) {
        return new SubagentParentSnapshot(TENANT, USER, TENANT, parentThread, "prun", 2,
            Set.of("tenant"), Map.of(), Set.of("read_file", "write_file"), "balanced", true,
            null, "balanced", false, base, base, null);
    }

    private static void awaitTrue(BooleanSupplier condition, long timeoutMs, String message) throws Exception {
        long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(10L);
        }
        assertTrue(condition.getAsBoolean(), message);
    }

    @Test
    void runnerMasksPersistedCopiesAndEventsWhileChildExecutesRawTask() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        PiiChildBuilder builder = new PiiChildBuilder();
        AssistantPiiFilter filter = realFilter(TENANT, List.of(NAME, "张三"));
        SubagentRunnerService runner = runnerWithFilter(store, builder, filter);
        try {
            runner.start();
            String rawTask = "请核查 张三丰 13800138000 zhangsan@example.com 的订单";
            SubagentDispatcher.DispatchOutcome out = runner.dispatch(
                snapshot("pii-thread"), def(), rawTask, false);
            assertEquals("STARTED", out.status(), out.message());
            assertNotNull(out.runId());
            awaitTrue(() -> {
                SubagentRunRow r = store.row(out.runId());
                return r != null && SubagentRunStatus.isTerminal(r.status());
            }, 5_000L, "子体应执行到终态");

            SubagentRunRow stored = store.row(out.runId());
            assertEquals(SubagentRunStatus.COMPLETED, stored.status());
            assertEquals("请核查 张** 138****8000 z**@example.com 的订单", stored.taskText(),
                "run.task_text 必须脱敏落库");
            assertEquals(rawTask, builder.streamedTasks.get(0),
                "子体实际执行任务仍用原文（执行侧另有出网 PII 装饰器）");
            assertEquals("处理 张** 138****8000", stored.todoItems().get(0).content());
            assertEquals("完成 张** 138****8000 z**@example.com", stored.resultSummary());
            assertEquals("正在联网搜索「张** 138****8000 z**@example.com」", stored.latestAction());
            assertNoRawPii(store, out.runId(), PHONE, EMAIL, NAME);
            assertFalse(stored.taskText().contains(PHONE));
            assertFalse(stored.latestAction().contains(EMAIL));
        } finally {
            runner.shutdown();
        }
    }
}

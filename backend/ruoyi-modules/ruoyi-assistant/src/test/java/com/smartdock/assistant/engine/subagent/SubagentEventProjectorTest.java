package com.smartdock.assistant.engine.subagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartdock.assistant.domain.model.AssistantTodoItem;
import com.smartdock.assistant.support.SubagentRunStatus;
import io.agentscope.core.agent.Event;
import io.agentscope.core.agent.EventType;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatUsage;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("local")
class SubagentEventProjectorTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String PARENT = "parent-thread";

    private static SubagentRunRow seed(InMemorySubagentRunStore store, String runId) {
        return store.insertRun(SubagentRunRow.builder()
            .tenantId(TENANT).userId(USER).parentThreadId(PARENT).parentRunId("prun")
            .subagentRunId(runId).defId(1L).defSlug("explore").defName("探索者")
            .status(SubagentRunStatus.RUNNING).taskText("task").latestAction("准备执行任务")
            .cancelRequested(false).ownerInstance("inst-test").lastHeartbeatAt(Instant.now())
            .startedAt(Instant.now()).seq(0L).build());
    }

    private static SubagentDefSnapshot def() {
        return new SubagentDefSnapshot(1L, TENANT, "explore", "探索者", "#2f5fd0", null, null,
            "d", "all", Set.of(), "只做探索", true, true, false);
    }

    private static Event event(EventType type, ContentBlock... blocks) {
        return event(type, true, blocks);
    }

    private static Event event(EventType type, boolean isLast, ContentBlock... blocks) {
        Msg msg = Msg.builderForRole(MsgRole.ASSISTANT).content(blocks).build();
        return new Event(type, msg, isLast);
    }

    private static JsonNode payload(InMemorySubagentRunStore store, String runId, int index) {
        List<SubagentEventRow> events = store.eventsOf(runId);
        return parse(events.get(index).payloadJson());
    }

    private static JsonNode parse(String json) {
        try {
            return SubagentJson.MAPPER.readTree(json);
        } catch (Exception e) {
            throw new AssertionError("无效 JSON: " + json, e);
        }
    }

    @Test
    void startEmitsStartedTaskStatusInMonotonicSeqAndUpdatesAction() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-start";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector p = new SubagentEventProjector(row, store, path -> null);
        p.projectStart(def(), "检查目录结构");

        List<SubagentEventRow> events = store.eventsOf(runId);
        assertEquals(List.of("started", "task", "status"), events.stream().map(SubagentEventRow::type).toList());
        assertEquals(List.of(1, 2, 3), events.stream().map(SubagentEventRow::seq).toList(), "seq 必须从 1 连续递增");
        assertEquals("explore", payload(store, runId, 0).path("slug").asText());
        assertEquals("检查目录结构", payload(store, runId, 1).path("text").asText());
        assertEquals("running", payload(store, runId, 2).path("status").asText());
        assertEquals("开始执行任务", store.row(runId).latestAction());
        assertEquals(3L, store.row(runId).seq());
    }

    @Test
    void reasoningTextAndToolCallAreProjectedAndArgsSanitized() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-tool-call";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector p = new SubagentEventProjector(row, store, path -> null);
        p.projectStart(def(), "task");

        String longContent = "x".repeat(1000);
        p.onEvent(event(EventType.REASONING,
            TextBlock.builder().text("先想一下").build(),
            ToolUseBlock.builder().id("call-1").name("write_file")
                .input(Map.of("path", "notes.md", "content", longContent)).build()));

        List<SubagentEventRow> events = store.eventsOf(runId);
        assertEquals(5, events.size());
        assertEquals("text", events.get(3).type());
        assertEquals("先想一下", parse(events.get(3).payloadJson()).path("delta").asText());
        assertEquals("tool_call", events.get(4).type());
        JsonNode toolCall = parse(events.get(4).payloadJson());
        assertEquals("write_file", toolCall.path("tool").asText());
        assertEquals("call-1", toolCall.path("callId").asText());
        assertEquals("notes.md", toolCall.path("args").path("path").asText());
        assertEquals(300, toolCall.path("args").path("content").asText().length(), "长参数在事件里截到 300 字");
        assertEquals("正在写 notes.md", store.row(runId).latestAction());
    }

    @Test
    void streamingChunksOnlyEmitTextAndFinalAggregateEmitsCompleteToolCallOnce() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-stream-dedupe";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector p = new SubagentEventProjector(row, store, path -> null);
        p.projectStart(def(), "task");

        // 流式中间块（isLast=false）：文本是增量；工具块是半成品/占位，不能直接投影成多条工具行
        p.onEvent(event(EventType.REASONING, false,
            TextBlock.builder().text("当前").build(),
            ToolUseBlock.builder().id("call-dup").name("read_file").input(Map.of()).build()));
        p.onEvent(event(EventType.REASONING, false,
            TextBlock.builder().text("根目录").build(),
            ToolUseBlock.builder().id("call-dup").name("__fragment__").input(Map.of()).build()));
        // 最终聚合块（isLast=true）：带完整参数，工具调用在这里投影一次；聚合文本已经流过，不能再吐一遍
        p.onEvent(event(EventType.REASONING, true,
            TextBlock.builder().text("当前根目录").build(),
            ToolUseBlock.builder().id("call-dup").name("read_file")
                .input(Map.of("path", "notes.md")).build()));

        List<SubagentEventRow> events = store.eventsOf(runId);
        List<SubagentEventRow> texts = events.stream().filter(e -> "text".equals(e.type())).toList();
        assertEquals(List.of("当前", "根目录"),
            texts.stream().map(e -> parse(e.payloadJson()).path("delta").asText()).toList(),
            "最终聚合文本不能重复落一份");
        List<SubagentEventRow> calls = events.stream().filter(e -> "tool_call".equals(e.type())).toList();
        assertEquals(1, calls.size(), "流式半成品与最终聚合只能落一条 tool_call");
        assertEquals("read_file", parse(calls.get(0).payloadJson()).path("tool").asText());
        assertEquals("notes.md", parse(calls.get(0).payloadJson()).path("args").path("path").asText(),
            "工具参数取最终聚合块的完整入参");
    }

    @Test
    void progressToolResultChunksAreIgnoredUntilFinalAggregate() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-tool-progress";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector p = new SubagentEventProjector(row, store, path -> null);
        p.projectStart(def(), "task");
        p.onEvent(event(EventType.REASONING,
            ToolUseBlock.builder().id("ws-1").name("web_search")
                .input(Map.of("query", "SmartDock")).build()));

        // AgentScope 工具进度帧：isLast=false、RUNNING，不是正式结果
        p.onEvent(event(EventType.TOOL_RESULT, false,
            ToolResultBlock.builder().id("ws-1").name("web_search")
                .output(TextBlock.builder().text("正在搜索...").build())
                .state(ToolResultState.RUNNING).build()));
        p.onEvent(event(EventType.TOOL_RESULT, false,
            ToolResultBlock.builder().id("ws-1").name("web_search")
                .output(TextBlock.builder().text("已找到结果，正在整理...").build())
                .state(ToolResultState.RUNNING).build()));
        // 最终聚合帧：isLast=true、SUCCESS，只应投影这一条
        p.onEvent(event(EventType.TOOL_RESULT, true,
            ToolResultBlock.builder().id("ws-1").name("web_search")
                .output(TextBlock.builder().text("{\"ok\":true,\"message\":\"搜索完成\",\"results\":[]}").build())
                .state(ToolResultState.SUCCESS).build()));

        List<SubagentEventRow> events = store.eventsOf(runId);
        List<SubagentEventRow> results = events.stream().filter(e -> "tool_result".equals(e.type())).toList();
        assertEquals(1, results.size(), "进度帧不能当正式 tool_result 落库");
        JsonNode only = parse(results.get(0).payloadJson());
        assertTrue(only.path("ok").asBoolean(), "只有最终成功结果落库");
        assertEquals("搜索完成", only.path("summary").asText());
    }

    @Test
    void toolResultTruncatesSummaryAndPreviewAndComputesFileEditDiff() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-write";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector p = new SubagentEventProjector(row, store, path -> null);
        p.projectStart(def(), "task");

        String content = String.join("\n", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10",
            "11", "12", "13", "14") + "\n";
        p.onEvent(event(EventType.REASONING,
            ToolUseBlock.builder().id("c1").name("write_file")
                .input(Map.of("path", "notes.md", "content", content)).build()));
        String hugeResult = "A".repeat(3000);
        p.onEvent(event(EventType.TOOL_RESULT,
            ToolResultBlock.builder().id("c1").name("write_file")
                .output(TextBlock.builder().text("{\"ok\":true,\"message\":\"" + "B".repeat(500)
                    + "\",\"path\":\"notes.md\",\"version\":3,\"lines\":14}").build())
                .state(ToolResultState.SUCCESS).build()));

        List<SubagentEventRow> events = store.eventsOf(runId);
        assertEquals("tool_result", events.get(4).type());
        JsonNode result = parse(events.get(4).payloadJson());
        assertTrue(result.path("ok").asBoolean());
        assertTrue(result.path("summary").asText().length() <= 200, "summary 截到 200 字");
        assertEquals("file_edit", events.get(5).type());
        JsonNode edit = parse(events.get(5).payloadJson());
        assertEquals("notes.md", edit.path("path").asText());
        assertEquals(14, edit.path("added").asInt());
        assertEquals(0, edit.path("removed").asInt());
        assertEquals(14, edit.path("lines").asInt());
        assertEquals(3, edit.path("version").asInt());
        assertEquals(12, edit.path("diff").size(), "diff 预览最多 12 行");
        assertEquals("add", edit.path("diff").get(0).path("type").asText());

        // 直接构造一个超大预览的失败工具结果，验证 resultPreview <= 2000 且 ok=false
        p.onEvent(event(EventType.REASONING,
            ToolUseBlock.builder().id("c2").name("read_file").input(Map.of("path", "big.txt")).build()));
        p.onEvent(event(EventType.TOOL_RESULT,
            ToolResultBlock.builder().id("c2").name("read_file")
                .output(TextBlock.builder().text(hugeResult).build())
                .state(ToolResultState.SUCCESS).build()));
        List<SubagentEventRow> after = store.eventsOf(runId);
        JsonNode second = parse(after.get(after.size() - 1).payloadJson());
        assertEquals(2000, second.path("resultPreview").asText().length());
        assertTrue(second.path("ok").asBoolean());
    }

    @Test
    void editFileComputesDiffFromOldContentAndBusinessOkFalseMarksFailure() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-edit";
        SubagentRunRow row = seed(store, runId);
        Map<String, String> files = new HashMap<>();
        files.put("a.txt", "a\nb\nc\n");
        SubagentEventProjector p = new SubagentEventProjector(row, store, files::get);
        p.projectStart(def(), "task");

        p.onEvent(event(EventType.REASONING,
            ToolUseBlock.builder().id("e1").name("edit_file")
                .input(Map.of("path", "a.txt", "old_text", "b", "new_text", "B\nB2")).build()));
        p.onEvent(event(EventType.TOOL_RESULT,
            ToolResultBlock.builder().id("e1").name("edit_file")
                .output(TextBlock.builder().text("{\"ok\":true,\"message\":\"已改\",\"path\":\"a.txt\"}").build())
                .state(ToolResultState.SUCCESS).build()));
        List<SubagentEventRow> events = store.eventsOf(runId);
        assertEquals("file_edit", events.get(events.size() - 1).type());
        JsonNode edit = parse(events.get(events.size() - 1).payloadJson());
        assertEquals(2, edit.path("added").asInt());
        assertEquals(1, edit.path("removed").asInt());
        assertEquals(4, edit.path("lines").asInt());

        p.onEvent(event(EventType.REASONING,
            ToolUseBlock.builder().id("e2").name("read_file").input(Map.of("path", "missing.txt")).build()));
        p.onEvent(event(EventType.TOOL_RESULT,
            ToolResultBlock.builder().id("e2").name("read_file")
                .output(TextBlock.builder().text("{\"ok\":false,\"message\":\"文件不存在\"}").build())
                .state(ToolResultState.SUCCESS).build()));
        events = store.eventsOf(runId);
        JsonNode result = parse(events.get(events.size() - 1).payloadJson());
        assertFalse(result.path("ok").asBoolean(), "业务 JSON ok=false 必须判失败，即使传输状态是 SUCCESS");
        assertEquals("文件不存在", result.path("summary").asText());
    }

    @Test
    void todoProjectionPersistsRunTodoItemsAndEmitsOnlyRunEvents() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-todo";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector p = new SubagentEventProjector(row, store, path -> null);
        p.projectStart(def(), "task");

        List<AssistantTodoItem> items = List.of(
            new AssistantTodoItem("核对文件", "in_progress", "high"),
            new AssistantTodoItem("给结论", "pending", "medium"));
        p.projectTodo(items);

        assertEquals(items, store.row(runId).todoItems());
        SubagentEventRow todoEvent = store.eventsOfType(runId, "todo").get(0);
        JsonNode payload = parse(todoEvent.payloadJson());
        assertEquals(2, payload.path("items").size());
        assertEquals("核对文件", payload.path("items").get(0).path("content").asText());
        assertEquals("in_progress", payload.path("items").get(0).path("status").asText());
        assertEquals("high", payload.path("items").get(0).path("priority").asText());
        assertEquals(1, store.eventsOfType(runId, "todo").size(), "todo 只写自己 run 的事件行");
    }

    @Test
    void finishCompletedWritesResultDoneAndUsageIdempotently() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-complete";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector p = new SubagentEventProjector(row, store, path -> null);
        p.projectStart(def(), "task");
        p.onEvent(event(EventType.REASONING, TextBlock.builder().text("中间文本").build()));
        p.onEvent(event(EventType.AGENT_RESULT, TextBlock.builder().text("最终结论：通过").build()));

        SubagentUsageCollector usage = new SubagentUsageCollector();
        usage.accept(new ChatUsage(12, 8, 2, 0.0), false);
        assertTrue(p.finishCompleted(1234L, usage));
        assertFalse(p.finishCompleted(9999L, usage), "终态幂等：第二次 finish 返回 false 且不追加事件");

        List<SubagentEventRow> events = store.eventsOf(runId);
        assertEquals("result", events.get(events.size() - 2).type());
        assertEquals("最终结论：通过", parse(events.get(events.size() - 2).payloadJson()).path("summary").asText());
        assertEquals("done", events.get(events.size() - 1).type());
        JsonNode done = parse(events.get(events.size() - 1).payloadJson());
        assertEquals("completed", done.path("status").asText());
        assertEquals(1234L, done.path("elapsedMs").asLong());
        assertEquals(12, done.path("usage").path("inputTokens").asInt());
        assertEquals(8, done.path("usage").path("outputTokens").asInt());
        assertEquals(2, done.path("usage").path("cachedTokens").asInt());
        SubagentRunRow stored = store.row(runId);
        assertEquals(SubagentRunStatus.COMPLETED, stored.status());
        assertEquals("最终结论：通过", stored.resultSummary());
        assertEquals(1234L, stored.elapsedMs());
        assertNotNull(stored.usageJson());
    }

    @Test
    void finishFailedWritesErrorAndDoneAndDoesNotFabricateTokens() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-failed";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector p = new SubagentEventProjector(row, store, path -> null);
        p.projectStart(def(), "task");
        SubagentUsageCollector estimated = new SubagentUsageCollector();
        estimated.accept(null, true);
        assertTrue(p.finishFailed(77L, "子智能体执行失败，请稍后再试", estimated));

        List<SubagentEventRow> events = store.eventsOf(runId);
        assertEquals("error", events.get(events.size() - 2).type());
        assertEquals("子智能体执行失败，请稍后再试",
            parse(events.get(events.size() - 2).payloadJson()).path("message").asText());
        JsonNode done = parse(events.get(events.size() - 1).payloadJson());
        assertEquals("failed", done.path("status").asText());
        assertTrue(done.path("usage").path("inputTokens").isNull(), "取不到真实 usage 时 token 写 null 不编造");
        assertEquals(1, done.path("usage").path("modelCalls").asInt());
        SubagentRunRow stored = store.row(runId);
        assertEquals(SubagentRunStatus.FAILED, stored.status());
        assertEquals("子智能体执行失败，请稍后再试", stored.errorMessage());
        assertNull(stored.resultSummary());
        assertTrue(stored.usageJson().contains("\"inputTokens\":null"));
    }

    @Test
    void secondProjectorOnSameRunLosesFinishCasAndEmitsNoTerminalEvents() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-finish-race-seq";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector first = new SubagentEventProjector(row, store, path -> null);
        SubagentEventProjector second = new SubagentEventProjector(row, store, path -> null);
        first.projectStart(def(), "task");

        assertTrue(first.finishCompleted(123L, null), "先到者 CAS 成功");
        assertFalse(second.finishCancelled(456L, null), "后到者终态落库 CAS 失败返回 false");
        assertTrue(second.isFinished(), "失败方也标记 finished，不再写事件");

        List<SubagentEventRow> events = store.eventsOf(runId);
        assertEquals(List.of("started", "task", "status", "result", "done"),
            events.stream().map(SubagentEventRow::type).toList(),
            "终态 CAS 失败方不得重复追加 status/done 等终态事件");
        assertEquals(1, store.eventsOfType(runId, "done").size());
        assertEquals(SubagentRunStatus.COMPLETED, store.row(runId).status());
    }

    @Test
    void concurrentFinishFromTwoProjectorsOnlyWinnerEmitsTerminalEvents() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-finish-race-concurrent";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector complete = new SubagentEventProjector(row, store, path -> null);
        SubagentEventProjector cancel = new SubagentEventProjector(row, store, path -> null);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        boolean[] won = new boolean[2];
        Thread t1 = new Thread(() -> {
            ready.countDown();
            await(go);
            won[0] = complete.finishCompleted(10L, null);
        });
        Thread t2 = new Thread(() -> {
            ready.countDown();
            await(go);
            won[1] = cancel.finishCancelled(20L, null);
        });
        t1.start();
        t2.start();
        assertTrue(ready.await(5, TimeUnit.SECONDS), "两个完成线程应就绪");
        go.countDown();
        t1.join(5_000L);
        t2.join(5_000L);

        assertTrue(won[0] != won[1], "只能是其中一个完成方抢到终态");
        assertEquals(1, store.eventsOfType(runId, "done").size(), "并发终态只应有一条 done 事件");
        if (won[0]) {
            assertEquals(SubagentRunStatus.COMPLETED, store.row(runId).status());
            assertEquals(1, store.eventsOfType(runId, "result").size());
            assertEquals(0, store.eventsOfType(runId, "status").size(), "loser 的 cancelled status 不得写出");
        } else {
            assertEquals(SubagentRunStatus.CANCELLED, store.row(runId).status());
            assertEquals(0, store.eventsOfType(runId, "result").size(), "loser 的 result 不得写出");
            assertEquals(1, store.eventsOfType(runId, "status").size());
        }
    }

    @Test
    void finishCompletedPassesMaskedTerminalEventsThroughAtomicStoreApi() {
        AtomicReference<List<SubagentRunStore.TerminalEvent>> captured = new AtomicReference<>();
        InMemorySubagentRunStore store = new InMemorySubagentRunStore() {
            @Override
            public synchronized boolean finishRunWithEvents(String tenantId, String runId,
                                                             String terminalStatus, String resultSummary,
                                                             String errorMessage, String usageJson,
                                                             Instant endedAt, long elapsedMs,
                                                             List<SubagentRunStore.TerminalEvent> events) {
                captured.set(events == null ? List.of() : List.copyOf(events));
                return super.finishRunWithEvents(tenantId, runId, terminalStatus, resultSummary,
                    errorMessage, usageJson, endedAt, elapsedMs, events);
            }
        };
        String runId = "run-atomic-terminal";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector p = new SubagentEventProjector(row, store, path -> null,
            text -> text.replace("13812345678", "138****5678"));
        p.projectStart(def(), "task");
        p.onEvent(event(EventType.AGENT_RESULT,
            TextBlock.builder().text("结论：联系 13812345678").build()));

        assertTrue(p.finishCompleted(55L, null));
        assertNotNull(captured.get(), "终态必须走原子 finishRunWithEvents，而不是先 finishRun 再逐条 appendEvent");
        assertEquals(List.of("result", "done"), captured.get().stream()
            .map(SubagentRunStore.TerminalEvent::type).toList());
        assertEquals("结论：联系 138****5678",
            parse(captured.get().get(0).payloadJson()).path("summary").asText(),
            "终态事件 payload 也必须在进入 store 前脱敏");
        assertEquals(List.of("started", "task", "status", "result", "done"),
            store.eventsOf(runId).stream().map(SubagentEventRow::type).toList());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timeout");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void finishCancelledAndNoticeAndLostBehavePerContract() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-cancel";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector p = new SubagentEventProjector(row, store, path -> null);
        p.projectStart(def(), "task");
        p.projectNotice("子智能体配置的模型不可用，已回退父会话模型");
        assertEquals("提示：子智能体配置的模型不可用，已回退父会话模型", store.row(runId).latestAction());
        assertEquals(SubagentRunStatus.RUNNING, store.row(runId).status(), "通知事件不终止运行");
        assertTrue(p.finishCancelled(50L, null));
        SubagentEventRow done = store.eventsOf(runId).get(store.eventsOf(runId).size() - 1);
        assertEquals("done", done.type());
        assertEquals("cancelled", parse(done.payloadJson()).path("status").asText());
        assertEquals(SubagentRunStatus.CANCELLED, store.row(runId).status());
        assertEquals("已停止", store.row(runId).latestAction());

        String lostId = "run-lost";
        SubagentRunRow lostRow = seed(store, lostId);
        SubagentEventProjector lostP = new SubagentEventProjector(lostRow, store, path -> null);
        lostP.projectStart(def(), "task");
        assertTrue(lostP.finishLost(4321L, "{\"inputTokens\":5,\"outputTokens\":3}"));
        List<SubagentEventRow> lostEvents = store.eventsOf(lostId);
        assertEquals("error", lostEvents.get(lostEvents.size() - 3).type());
        assertEquals("status", lostEvents.get(lostEvents.size() - 2).type());
        assertEquals("done", lostEvents.get(lostEvents.size() - 1).type());
        assertEquals("lost", parse(lostEvents.get(lostEvents.size() - 2).payloadJson()).path("status").asText());
        // 明确按类型检查：started 时一条 status(running) + lost 一条 status(lost)
        long statusCount = lostEvents.stream().filter(e -> "status".equals(e.type())).count();
        assertEquals(2, statusCount, "started 时一条 running + lost 一条");
        JsonNode lostDone = parse(lostEvents.get(lostEvents.size() - 1).payloadJson());
        assertEquals("lost", lostDone.path("status").asText());
        assertEquals(5, lostDone.path("usage").path("inputTokens").asInt());
        assertEquals(SubagentRunStatus.LOST, store.row(lostId).status());
    }

    @Test
    void finishCompletedStaysUnfinishedWhenStoreThrowsAndRetriesWithoutDuplicatingDone() {
        FaultySubagentRunStore store = new FaultySubagentRunStore();
        String runId = "run-finish-retry-ok";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector p = new SubagentEventProjector(row, store, path -> null);
        p.projectStart(def(), "task");
        p.onEvent(event(EventType.AGENT_RESULT, TextBlock.builder().text("重试后结论").build()));

        store.failFinishRunTimes(runId, 1);
        assertThrows(RuntimeException.class, () -> p.finishCompleted(321L, null),
            "第一次 finishRun 抛异常应向上传递且不得吞掉");
        assertFalse(p.isFinished(), "finishRun 未成功前不得置 finished=true");
        assertEquals(SubagentRunStatus.RUNNING, store.row(runId).status(), "终态未落库仍为 running");

        assertTrue(p.finishCompleted(321L, null), "第二次由调用方重试同一终局应成功");
        assertTrue(p.isFinished(), "终态 CAS 成功后才置 finished");
        assertEquals(SubagentRunStatus.COMPLETED, store.row(runId).status());
        assertEquals("重试后结论", store.row(runId).resultSummary());
        assertEquals(321L, store.row(runId).elapsedMs());
        assertEquals(1, store.eventsOfType(runId, "result").size(), "result 事件不得重复");
        assertEquals(1, store.eventsOfType(runId, "done").size(), "done 事件恰好一次");
        assertEquals("completed", parse(store.eventsOfType(runId, "done").get(0).payloadJson())
            .path("status").asText());
    }

    @Test
    void finishFailedStaysUnfinishedWhenStoreThrowsAndPreservesErrorOnRetry() {
        FaultySubagentRunStore store = new FaultySubagentRunStore();
        String runId = "run-finish-retry-fail";
        SubagentRunRow row = seed(store, runId);
        SubagentEventProjector p = new SubagentEventProjector(row, store, path -> null);
        p.projectStart(def(), "task");

        store.failFinishRunTimes(runId, 1);
        assertThrows(RuntimeException.class, () -> p.finishFailed(88L, "超时", null));
        assertFalse(p.isFinished(), "finishRun 抛异常后不得标记 finished");
        assertEquals(SubagentRunStatus.RUNNING, store.row(runId).status());

        assertTrue(p.finishFailed(88L, "超时", null), "第二次重试应成功并保留失败文案");
        assertEquals(SubagentRunStatus.FAILED, store.row(runId).status());
        assertEquals("超时", store.row(runId).errorMessage());
        assertEquals(88L, store.row(runId).elapsedMs());
        assertEquals(1, store.eventsOfType(runId, "error").size(), "error 事件恰好一次");
        assertEquals(1, store.eventsOfType(runId, "done").size(), "done 事件恰好一次");
    }
}

package com.smartdock.assistant.engine.subagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartdock.assistant.domain.model.AssistantTodoItem;
import com.smartdock.assistant.support.SubagentRunStatus;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("local")
class SubagentTodoToolsTest {

    private static SubagentEventProjector projector(InMemorySubagentRunStore store, String runId) {
        SubagentRunRow row = store.insertRun(SubagentRunRow.builder()
            .tenantId("t1").userId(7L).parentThreadId("thread-1")
            .subagentRunId(runId).defSlug("explore").defName("探索")
            .status(SubagentRunStatus.RUNNING).taskText("task").latestAction("准备")
            .cancelRequested(false).ownerInstance("inst").lastHeartbeatAt(Instant.now())
            .startedAt(Instant.now()).seq(0L).build());
        return new SubagentEventProjector(row, store, path -> null);
    }

    private static JsonNode json(String s) {
        try {
            return SubagentJson.MAPPER.readTree(s);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void todoWriteReplacesOwnRunTodoItemsAndEmitsTodoEventOnly() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        SubagentTodoTools tool = new SubagentTodoTools(projector(store, "run-1"));
        String payload = "[{\"content\":\"核对文件\",\"status\":\"in_progress\",\"priority\":\"high\"},"
            + "{\"content\":\"给出结论\",\"status\":\"pending\",\"priority\":\"medium\"}]";
        JsonNode out = json(tool.todoWrite(payload));
        assertEquals("OK", out.path("status").asText());
        assertEquals(2, out.path("count").asInt());

        SubagentRunRow row = store.row("run-1");
        assertEquals(2, row.todoItems().size());
        AssistantTodoItem first = row.todoItems().get(0);
        assertEquals("核对文件", first.content());
        assertEquals("in_progress", first.status());
        assertEquals("high", first.priority());
        assertEquals(1, store.eventsOfType("run-1", "todo").size());
        assertEquals(2, json(store.eventsOfType("run-1", "todo").get(0).payloadJson()).path("items").size());
        // 只写自己 run 的事件行，不向父会话/其它 run 写任何事件
        assertTrue(store.eventsOf("run-1").stream().allMatch(e -> "run-1".equals(e.runId())));
    }

    @Test
    void todoWriteTruncatesContentAndListLength() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        SubagentTodoTools tool = new SubagentTodoTools(projector(store, "run-long"));
        StringBuilder arr = new StringBuilder("[");
        for (int i = 0; i < 25; i++) {
            if (i > 0) {
                arr.append(",");
            }
            String content = i == 0 ? "长".repeat(50) : "步骤" + i;
            arr.append("{\"content\":\"").append(content)
                .append("\",\"status\":\"pending\",\"priority\":\"low\"}");
        }
        arr.append("]");
        JsonNode out = json(tool.todoWrite(arr.toString()));
        assertEquals("OK", out.path("status").asText());
        assertEquals(20, out.path("count").asInt());
        assertTrue(out.path("truncated").asBoolean());
        assertEquals(20, store.row("run-long").todoItems().size());
        assertEquals(40, store.row("run-long").todoItems().get(0).content().codePointCount(0,
            store.row("run-long").todoItems().get(0).content().length()), "content 截到 40 字（按码点）");
    }

    @Test
    void invalidPayloadsReturnErrorAndLeaveRunUntouched() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        SubagentTodoTools tool = new SubagentTodoTools(projector(store, "run-bad"));
        for (String bad : new String[]{
            null, "", "not json", "{}", "[]",
            "[{\"content\":\"x\",\"status\":\"weird\",\"priority\":\"low\"}]",
            "[{\"content\":\"x\",\"status\":\"pending\",\"priority\":\"urgent\"}]",
            "[{\"content\":\" \",\"status\":\"pending\",\"priority\":\"low\"}]"}) {
            JsonNode out = json(tool.todoWrite(bad));
            assertEquals("ERROR", out.path("status").asText(), "非法载荷必须 ERROR: " + bad);
        }
        assertTrue(store.eventsOf("run-bad").isEmpty());
        assertEquals(null, store.row("run-bad").todoItems());
        assertEquals("ERROR", json(new SubagentTodoTools(null).todoWrite("[]")).path("status").asText());
    }

    @Test
    void projectTodoIsIdempotentlyIgnoredAfterFinished() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        SubagentEventProjector projector = projector(store, "run-fin");
        SubagentTodoTools tool = new SubagentTodoTools(projector);
        assertTrue(projector.finishCompleted(1L, null));
        int eventsBefore = store.eventsOf("run-fin").size();
        JsonNode out = json(tool.todoWrite("[{\"content\":\"x\",\"status\":\"completed\",\"priority\":\"low\"}]"));
        // 工具校验通过，但投影器已终态：明确返回 ERROR，不追加事件，也不改 todo（终态保持）
        assertEquals("ERROR", out.path("status").asText());
        assertEquals(eventsBefore, store.eventsOf("run-fin").size());
        assertFalse(store.row("run-fin").todoItems() != null && !store.row("run-fin").todoItems().isEmpty());
    }

    @Test
    void todoWriteReturnsErrorAndNoEventWhenRunBecameTerminalInStore() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        SubagentEventProjector projector = projector(store, "run-gone");
        SubagentTodoTools tool = new SubagentTodoTools(projector);
        assertTrue(store.finishRun("t1", "run-gone", SubagentRunStatus.COMPLETED, "done", null, null,
            Instant.now(), 12L));
        int eventsBefore = store.eventsOf("run-gone").size();
        JsonNode out = json(tool.todoWrite("[{\"content\":\"x\",\"status\":\"in_progress\",\"priority\":\"high\"}]"));
        assertEquals("ERROR", out.path("status").asText(), "落库被终态谓词拒绝时不得回报 OK");
        assertEquals(eventsBefore, store.eventsOf("run-gone").size(), "落库失败不得补发 todo 事件");
    }
}

package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.support.SubagentRunStatus;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 终态行 + 终态事件原子性（数据面审查 P2-2）：
 * 旧路径先 finishRun 再逐条 appendEvent，任一事件失败会留下已终态行但事件缺失且不再重试；
 * 新接口 finishRunWithEvents 必须整笔成功或整笔回滚，CAS 未命中不写事件。
 */
@Tag("local")
class SubagentTerminalAtomicityTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String THREAD = "th-1";
    private static final Instant ENDED = Instant.ofEpochSecond(1_700_000_000L);

    private final FaultySubagentRunStore store = new FaultySubagentRunStore();

    private void seed(String runId) {
        store.insertRun(SubagentRunRow.builder()
            .tenantId(TENANT).userId(USER).parentThreadId(THREAD).subagentRunId(runId)
            .defSlug("explore").defName("探索者").status(SubagentRunStatus.RUNNING).taskText("task")
            .latestAction("执行中").cancelRequested(false).ownerInstance("inst")
            .lastHeartbeatAt(ENDED).startedAt(ENDED).seq(0L).build());
    }

    private static SubagentRunStore.TerminalEvent ev(String type, String payload) {
        return new SubagentRunStore.TerminalEvent(type, payload);
    }

    @Test
    void finishRunWithEvents_completed_终态与result和done事件一次落库且seq连续() {
        String runId = "r-completed";
        seed(runId);
        store.appendEvent(TENANT, USER, THREAD, runId, "task", "{\"text\":\"任务\"}");

        boolean ok = store.finishRunWithEvents(TENANT, runId, SubagentRunStatus.COMPLETED,
            "完成结论", null, "{\"inputTokens\":9}", ENDED, 123L,
            List.of(ev("result", "{\"summary\":\"完成结论\"}"),
                ev("done", "{\"status\":\"completed\",\"elapsedMs\":123,\"usage\":{\"inputTokens\":9}}")));

        assertTrue(ok);
        SubagentRunRow row = store.row(runId);
        assertEquals(SubagentRunStatus.COMPLETED, row.status());
        assertEquals("完成结论", row.resultSummary());
        assertNull(row.errorMessage());
        assertEquals("{\"inputTokens\":9}", row.usageJson());
        assertEquals(123L, row.elapsedMs());
        assertEquals(ENDED, row.endedAt());
        List<SubagentEventRow> events = store.eventsOf(runId);
        assertEquals(List.of("task", "result", "done"),
            events.stream().map(SubagentEventRow::type).collect(Collectors.toList()));
        assertEquals(List.of(1, 2, 3),
            events.stream().map(SubagentEventRow::seq).collect(Collectors.toList()),
            "终态事件 seq 必须接续既有事件且连续");
        assertEquals("{\"summary\":\"完成结论\"}", events.get(1).payloadJson());
    }

    @Test
    void finishRunWithEvents_failed_终态与error和done事件一次落库_空payload归一() {
        String runId = "r-failed";
        seed(runId);

        boolean ok = store.finishRunWithEvents(TENANT, runId, SubagentRunStatus.FAILED,
            null, "超时", null, ENDED, 88L,
            List.of(ev("error", "{\"message\":\"超时\"}"), ev("done", "")));

        assertTrue(ok);
        SubagentRunRow row = store.row(runId);
        assertEquals(SubagentRunStatus.FAILED, row.status());
        assertNull(row.resultSummary());
        assertEquals("超时", row.errorMessage());
        assertEquals(88L, row.elapsedMs());
        List<SubagentEventRow> events = store.eventsOf(runId);
        assertEquals(List.of("error", "done"),
            events.stream().map(SubagentEventRow::type).collect(Collectors.toList()));
        assertEquals(List.of(1, 2),
            events.stream().map(SubagentEventRow::seq).collect(Collectors.toList()));
        assertEquals("{}", events.get(1).payloadJson(), "空 payload 归一为合法 JSON {}");
    }

    @Test
    void finishRunWithEvents_completed_第二条事件失败整笔回滚_重试成功且终态事件恰好一次() {
        String runId = "r-completed-retry";
        seed(runId);
        List<SubagentRunStore.TerminalEvent> events = List.of(
            ev("result", "{\"summary\":\"完成结论\"}"),
            ev("done", "{\"status\":\"completed\",\"elapsedMs\":123,\"usage\":null}"));
        store.failAppendEventOnCall(runId, 2);

        assertThrows(RuntimeException.class, () -> store.finishRunWithEvents(TENANT, runId,
            SubagentRunStatus.COMPLETED, "完成结论", null, "{\"inputTokens\":9}", ENDED, 123L, events),
            "第 2 条终态事件写失败必须向上抛出，不能吞掉");

        SubagentRunRow afterFailure = store.row(runId);
        assertEquals(SubagentRunStatus.RUNNING, afterFailure.status(), "回滚后终态行不得落库");
        assertNull(afterFailure.resultSummary(), "回滚后结果摘要不得落库");
        assertEquals(0L, afterFailure.seq(), "回滚后 run.seq 不得推进");
        assertEquals(List.of(), store.eventsOf(runId), "回滚后部分终态事件不得残留");

        assertTrue(store.finishRunWithEvents(TENANT, runId, SubagentRunStatus.COMPLETED,
            "完成结论", null, "{\"inputTokens\":9}", ENDED, 123L, events),
            "故障清除后重试同一终局必须成功");
        SubagentRunRow row = store.row(runId);
        assertEquals(SubagentRunStatus.COMPLETED, row.status());
        assertEquals("完成结论", row.resultSummary());
        List<SubagentEventRow> afterRetry = store.eventsOf(runId);
        assertEquals(List.of("result", "done"),
            afterRetry.stream().map(SubagentEventRow::type).collect(Collectors.toList()),
            "重试后终态事件恰好一次");
        assertEquals(List.of(1, 2),
            afterRetry.stream().map(SubagentEventRow::seq).collect(Collectors.toList()));

        assertFalse(store.finishRunWithEvents(TENANT, runId, SubagentRunStatus.FAILED,
            null, "再次终结", null, ENDED, 1L,
            List.of(ev("error", "{\"message\":\"再次终结\"}"), ev("done", "{}"))),
            "CAS 已终态必须返回 false");
        assertEquals(2, store.eventsOf(runId).size(), "CAS 未命中不得追加任何事件");
        assertEquals(SubagentRunStatus.COMPLETED, store.row(runId).status());
    }

    @Test
    void finishRunWithEvents_failed_第二条事件失败整笔回滚_重试成功且error与done恰好一次() {
        String runId = "r-failed-retry";
        seed(runId);
        List<SubagentRunStore.TerminalEvent> events = List.of(
            ev("error", "{\"message\":\"超时\"}"),
            ev("done", "{\"status\":\"failed\",\"elapsedMs\":88,\"usage\":null}"));
        store.failAppendEventOnCall(runId, 2);

        assertThrows(RuntimeException.class, () -> store.finishRunWithEvents(TENANT, runId,
            SubagentRunStatus.FAILED, null, "超时", null, ENDED, 88L, events));

        assertEquals(SubagentRunStatus.RUNNING, store.row(runId).status());
        assertNull(store.row(runId).errorMessage());
        assertEquals(0L, store.row(runId).seq());
        assertEquals(List.of(), store.eventsOf(runId));

        assertTrue(store.finishRunWithEvents(TENANT, runId, SubagentRunStatus.FAILED,
            null, "超时", null, ENDED, 88L, events));
        assertEquals(SubagentRunStatus.FAILED, store.row(runId).status());
        assertEquals("超时", store.row(runId).errorMessage());
        List<SubagentEventRow> afterRetry = store.eventsOf(runId);
        assertEquals(List.of("error", "done"),
            afterRetry.stream().map(SubagentEventRow::type).collect(Collectors.toList()));
        assertEquals(List.of(1, 2),
            afterRetry.stream().map(SubagentEventRow::seq).collect(Collectors.toList()));
    }

    @Test
    void finishRunWithEvents_lost_三条事件第二条失败全部回滚_重试后error_status_done完整() {
        String runId = "r-lost-retry";
        seed(runId);
        List<SubagentRunStore.TerminalEvent> events = List.of(
            ev("error", "{\"message\":\"子智能体所在实例已失联，运行标记为丢失\"}"),
            ev("status", "{\"status\":\"lost\",\"latestAction\":\"子智能体失联\"}"),
            ev("done", "{\"status\":\"lost\",\"elapsedMs\":42,\"usage\":null}"));
        store.failAppendEventOnCall(runId, 2);

        assertThrows(RuntimeException.class, () -> store.finishRunWithEvents(TENANT, runId,
            SubagentRunStatus.LOST, null,
            "子智能体所在实例已失联，运行标记为丢失", null, ENDED, 42L, events));

        assertEquals(SubagentRunStatus.RUNNING, store.row(runId).status());
        assertEquals(List.of(), store.eventsOf(runId));

        assertTrue(store.finishRunWithEvents(TENANT, runId, SubagentRunStatus.LOST,
            null, "子智能体所在实例已失联，运行标记为丢失", null, ENDED, 42L, events));
        SubagentRunRow row = store.row(runId);
        assertEquals(SubagentRunStatus.LOST, row.status());
        assertEquals("子智能体失联", row.latestAction());
        List<SubagentEventRow> afterRetry = store.eventsOf(runId);
        assertEquals(List.of("error", "status", "done"),
            afterRetry.stream().map(SubagentEventRow::type).collect(Collectors.toList()));
        assertEquals(List.of(1, 2, 3),
            afterRetry.stream().map(SubagentEventRow::seq).collect(Collectors.toList()));
    }

    @Test
    void finishRunWithEvents_CAS未命中_已终态或不存在返回false且不写任何事件() {
        String runId = "r-already-terminal";
        seed(runId);
        assertTrue(store.finishRunWithEvents(TENANT, runId, SubagentRunStatus.COMPLETED,
            "完成", null, null, ENDED, 10L,
            List.of(ev("result", "{\"summary\":\"完成\"}"), ev("done", "{\"status\":\"completed\"}"))));
        assertEquals(2, store.eventsOf(runId).size());

        assertFalse(store.finishRunWithEvents(TENANT, runId, SubagentRunStatus.FAILED,
            null, "失败", null, ENDED, 11L,
            List.of(ev("error", "{\"message\":\"失败\"}"), ev("done", "{\"status\":\"failed\"}"))));
        assertEquals(2, store.eventsOf(runId).size(), "已终态 CAS 未命中不得追加事件");
        assertEquals(SubagentRunStatus.COMPLETED, store.row(runId).status(), "终态不得被覆盖");
        assertFalse(store.finishRunWithEvents(TENANT, "r-missing", SubagentRunStatus.COMPLETED,
            "完成", null, null, ENDED, 10L,
            List.of(ev("result", "{}"), ev("done", "{}"))), "不存在的 run 返回 false");
        assertEquals(List.of(), store.eventsOf("r-missing"));
    }
}

package com.smartdock.assistant.engine.subagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartdock.assistant.engine.core.AssistantInstanceContext;
import com.smartdock.assistant.support.SubagentLimits;
import com.smartdock.assistant.support.SubagentRunStatus;
import io.agentscope.core.agent.Event;
import io.agentscope.core.agent.EventType;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

import java.lang.reflect.Field;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("local")
class SubagentRunnerServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String OTHER_TENANT = "t2";
    private static final Long OTHER_USER = 8L;

    @TempDir
    Path base;

    private final List<SubagentRunnerService> runners = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (SubagentRunnerService runner : runners) {
            runner.shutdown();
        }
    }

    private SubagentRunnerService runner(InMemorySubagentRunStore store, SubagentChildBuilder builder,
                                          long heartbeatMs, long timeoutMs, long pollMs) {
        return runner(store, builder, heartbeatMs, timeoutMs, pollMs, 30_000);
    }

    private SubagentRunnerService runner(InMemorySubagentRunStore store, SubagentChildBuilder builder,
                                          long heartbeatMs, long timeoutMs, long pollMs, long reconcileMs) {
        AssistantInstanceContext instance = new AssistantInstanceContext(null, "inst-test", 45, 15_000);
        SubagentRunnerService runner = new SubagentRunnerService(store, builder, instance,
            heartbeatMs, timeoutMs, pollMs, reconcileMs);
        runners.add(runner);
        return runner;
    }

    private static String ownerTokenOf(SubagentRunnerService runner) {
        try {
            Field field = SubagentRunnerService.class.getDeclaredField("instanceId");
            field.setAccessible(true);
            return (String) field.get(runner);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> privateMap(SubagentRunnerService runner, String name) {
        try {
            Field field = SubagentRunnerService.class.getDeclaredField(name);
            field.setAccessible(true);
            return (Map<String, Object>) field.get(runner);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int parentSlotCount(SubagentRunnerService runner, String parentKey, String fieldName) {
        Object parentState = privateMap(runner, "parents").get(parentKey);
        if (parentState == null) {
            return 0;
        }
        try {
            Field field = parentState.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            synchronized (parentState) {
                return ((java.util.Collection<?>) field.get(parentState)).size();
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private SubagentParentSnapshot snapshot(String parentThread, String tenant, Long userId, String parentRun) {
        return new SubagentParentSnapshot(tenant, userId, tenant, parentThread, parentRun, 2,
            Set.of("tenant"), Map.of(), Set.of("read_file", "write_file"), "balanced", true,
            null, "balanced", false, base, base, null);
    }

    private static SubagentDefSnapshot def(String slug, String name) {
        return new SubagentDefSnapshot(1L, TENANT, slug, name, "#2f5fd0", null, null,
            "探索", "all", Set.of(), "只做探索", true, true, true);
    }

    private static Event agentResult(String text) {
        return new Event(EventType.AGENT_RESULT,
            Msg.builderForRole(MsgRole.ASSISTANT).textContent(text).build(), true);
    }

    private static Event reasoning(String text) {
        return new Event(EventType.REASONING,
            Msg.builderForRole(MsgRole.ASSISTANT).textContent(text).build(), false);
    }

    private static class Call {
        final SubagentParentSnapshot snapshot;
        final SubagentDefSnapshot def;
        final String runId;
        final String task;
        final RuntimeContext ctx;

        Call(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String runId, String task, RuntimeContext ctx) {
            this.snapshot = snapshot;
            this.def = def;
            this.runId = runId;
            this.task = task;
            this.ctx = ctx;
        }
    }

    /** 让 stream 与 create 对齐：按 childKey 解析 runId，映射建时的 snapshot/def */
    private static class TrackingChildBuilder implements SubagentChildBuilder {
        volatile Function<Call, Flux<Event>> behavior = call -> Flux.just(agentResult("结果:" + call.task));
        final List<String> createdRuns = new CopyOnWriteArrayList<>();
        final List<Call> calls = new CopyOnWriteArrayList<>();
        final Map<String, BuiltChild> builtByRun = new ConcurrentHashMap<>();
        final Map<String, SubagentParentSnapshot> snapshotByRun = new ConcurrentHashMap<>();
        final Map<String, SubagentDefSnapshot> defByRun = new ConcurrentHashMap<>();
        final AtomicInteger inFlight = new AtomicInteger();
        final AtomicInteger maxInFlight = new AtomicInteger();
        final Map<String, AtomicInteger> inFlightByThread = new ConcurrentHashMap<>();
        final Map<String, AtomicInteger> maxByThread = new ConcurrentHashMap<>();

        @Override
        public BuiltChild create(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String runId,
                                 SubagentEventProjector projector) {
            createdRuns.add(runId);
            snapshotByRun.put(runId, snapshot);
            defByRun.put(runId, def);
            BuiltChild built = new BuiltChild(null, new SubagentUsageCollector(), Set.of("todo_write"), "",
                SubagentKey.childKey(snapshot.parentThreadId(), runId), projector);
            builtByRun.put(runId, built);
            return built;
        }

        @Override
        public Flux<Event> stream(BuiltChild child, String task, RuntimeContext ctx) {
            String key = child.childKey();
            String runId = key.substring(key.lastIndexOf(SubagentKey.SUB_SEPARATOR) + SubagentKey.SUB_SEPARATOR.length());
            Call call = new Call(snapshotByRun.get(runId), defByRun.get(runId), runId, task, ctx);
            calls.add(call);
            return Flux.defer(() -> {
                String thread = call.snapshot == null ? "?" : call.snapshot.parentThreadId();
                int n = inFlight.incrementAndGet();
                maxInFlight.accumulateAndGet(n, Math::max);
                int pn = inFlightByThread.computeIfAbsent(thread, k -> new AtomicInteger()).incrementAndGet();
                maxByThread.computeIfAbsent(thread, k -> new AtomicInteger()).accumulateAndGet(pn, Math::max);
                try {
                    return behavior.apply(call);
                } catch (Throwable t) {
                    return Flux.error(t);
                }
            }).doFinally(signal -> {
                String thread = call.snapshot == null ? "?" : call.snapshot.parentThreadId();
                inFlight.decrementAndGet();
                inFlightByThread.getOrDefault(thread, new AtomicInteger()).decrementAndGet();
            });
        }
    }

    private static Flux<Event> blocking(AtomicInteger started, CountDownLatch release, String result) {
        return Flux.defer(() -> {
            started.incrementAndGet();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Flux.error(new RuntimeException("interrupted"));
            }
            return Flux.just(agentResult(result));
        });
    }

    /** 模拟不响应 interrupt 的子体（取消/超时后 worker 仍占着并发槽，直到 release 放行） */
    private static Flux<Event> blockingIgnoringInterrupt(AtomicInteger started, CountDownLatch release,
                                                         String result) {
        return Flux.defer(() -> {
            started.incrementAndGet();
            while (true) {
                try {
                    if (release.await(10, TimeUnit.SECONDS)) {
                        break;
                    }
                } catch (InterruptedException ignored) {
                    // 故意吞掉中断：验证槽位释放必须等 worker 线程真正退出
                }
            }
            return Flux.just(agentResult(result));
        });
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

    private static SubagentRunRow waitTerminal(SubagentRunnerService runner, InMemorySubagentRunStore store,
                                               String tenant, Long user, String thread, String runId)
        throws Exception {
        awaitTrue(() -> {
            SubagentRunRow row = store.row(runId);
            return row != null && SubagentRunStatus.isTerminal(row.status());
        }, 5_000L, "run 未按预期到达终态: " + runId);
        return store.row(runId);
    }

    @Test
    void backgroundDispatchRunsAndWaitCollectsTerminalResultFromStore() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        builder.behavior = call -> Flux.just(reasoning("思考中"), agentResult("结论 A"));
        SubagentRunnerService runner = runner(store, builder, 50, 5_000, 10);
        runner.start();

        SubagentParentSnapshot snapshot = snapshot("thread-1", TENANT, USER, "parent-run-1");
        SubagentDispatcher.DispatchOutcome out = runner.dispatch(snapshot, def("explore", "探索者"), " 查目录 ", false);
        assertEquals("STARTED", out.status());
        assertNotNull(out.runId());
        assertEquals(32, out.runId().length(), "runId 为 32 位 UUID hex");
        assertEquals("探索者", out.name());
        assertNull(out.resultSummary());

        SubagentRunRow terminal = waitTerminal(runner, store, TENANT, USER, "thread-1", out.runId());
        assertEquals(SubagentRunStatus.COMPLETED, terminal.status());
        assertEquals("结论 A", terminal.resultSummary());
        assertEquals("parent-run-1", terminal.parentRunId());
        assertEquals("explore", terminal.defSlug());
        assertEquals("查目录", terminal.taskText());
        assertEquals(List.of("started", "task", "status", "text", "result", "done"),
            store.eventsOf(out.runId()).stream().map(SubagentEventRow::type).toList());
        assertEquals(List.of(1, 2, 3, 4, 5, 6),
            store.eventsOf(out.runId()).stream().map(SubagentEventRow::seq).toList());

        assertEquals(1, builder.calls.size());
        Call call = builder.calls.get(0);
        assertEquals("查目录", call.task);
        String childKey = SubagentKey.childKey("thread-1", out.runId());
        assertEquals(childKey, call.ctx.getSessionId());
        assertEquals(childKey, call.ctx.getThreadId());
        assertEquals("7", call.ctx.getUserId());
        assertEquals(out.runId(), call.ctx.getTurnId());
        assertEquals(out.runId(), call.ctx.getRunId());
        assertEquals("thread-1", call.ctx.get("smartdock.parentThreadId", String.class));
        assertEquals("parent-run-1", call.ctx.get("smartdock.parentRunId", String.class));

        SubagentDispatcher.WaitOutcome waited = runner.await(new SubagentDispatcher.WaitRequest(
            TENANT, USER, "thread-1", List.of(out.runId()), 2_000));
        assertFalse(waited.timedOut());
        assertEquals(1, waited.rows().size());
        assertEquals("结论 A", waited.rows().get(0).resultSummary());
    }

    @Test
    void perParentConcurrencyIsThreeWithFifoQueueAndOtherParentNotBlocked() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = call -> blocking(started, release, "完成:" + call.task);
        SubagentRunnerService runner = runner(store, builder, 50, 5_000, 10);
        runner.start();

        SubagentParentSnapshot parentA = snapshot("thread-A", TENANT, USER, "run-A");
        List<String> aRuns = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            SubagentDispatcher.DispatchOutcome out = runner.dispatch(parentA, def("explore", "探索者"), "A" + i, false);
            if (i <= SubagentLimits.MAX_CONCURRENT_PER_PARENT) {
                assertEquals("STARTED", out.status(), "前三个应立即运行");
            } else {
                assertEquals("WAITING", out.status(), "第四个必须排队");
                assertNotNull(out.runId());
            }
            aRuns.add(out.runId());
        }
        awaitTrue(() -> started.get() == 3, 3_000L, "前三个应并发启动");
        assertEquals(List.of(SubagentRunStatus.RUNNING, SubagentRunStatus.RUNNING, SubagentRunStatus.RUNNING,
                SubagentRunStatus.WAITING), aRuns.stream().map(id -> store.row(id).status()).toList());
        assertFalse(builder.createdRuns.contains(aRuns.get(3)), "排队的第四个不得提前 create");

        // 另一个父会话不受 A 的并发槽影响
        SubagentParentSnapshot parentB = snapshot("thread-B", TENANT, USER, "run-B");
        SubagentDispatcher.DispatchOutcome bOut = runner.dispatch(parentB, def("explore", "探索者"), "B1", false);
        assertEquals("STARTED", bOut.status(), "不同父会话并发额度独立");
        awaitTrue(() -> started.get() == 4, 3_000L, "父 B 应能立即启动");
        assertEquals(SubagentRunStatus.RUNNING, store.row(bOut.runId()).status());

        release.countDown();

        SubagentDispatcher.WaitOutcome waited = runner.await(new SubagentDispatcher.WaitRequest(
            TENANT, USER, "thread-A", aRuns, 5_000));
        assertFalse(waited.timedOut());
        assertEquals(4, waited.rows().size());
        assertTrue(waited.rows().stream().allMatch(r -> SubagentRunStatus.COMPLETED.equals(r.status())));
        assertTrue(waited.rows().stream().allMatch(r -> r.resultSummary() != null && r.resultSummary().startsWith("完成:")));
        waitTerminal(runner, store, TENANT, USER, "thread-B", bOut.runId());
        assertEquals(3, builder.maxByThread.get("thread-A").get(), "父 A 同时运行不得超过 3");
        assertEquals(1, builder.maxByThread.get("thread-B").get());
        assertEquals(4, builder.createdRuns.stream().filter(aRuns::contains).count());
    }

    @Test
    void timeoutFailsWith超时AndReleasesSlotForNextQueuedTask() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        AtomicInteger started = new AtomicInteger();
        CountDownLatch never = new CountDownLatch(1); // 不被释放：超时靠 interrupt 结束
        builder.behavior = call -> {
            if (call.task.startsWith("slow")) {
                return blocking(started, never, "不应成功:" + call.task);
            }
            return Flux.just(agentResult("快任务完成"));
        };
        SubagentRunnerService runner = runner(store, builder, 20, 120, 5);
        runner.start();

        SubagentParentSnapshot snap = snapshot("thread-timeout", TENANT, USER, "prun");
        SubagentDispatcher.DispatchOutcome slow = runner.dispatch(snap, def("explore", "探索者"), "slow-1", false);
        SubagentDispatcher.DispatchOutcome fast = runner.dispatch(snap, def("explore", "探索者"), "fast-1", false);
        assertEquals("STARTED", slow.status());
        assertEquals("STARTED", fast.status());
        awaitTrue(() -> started.get() == 1, 2_000L, "慢任务应启动");

        SubagentRunRow slowRow = waitTerminal(runner, store, TENANT, USER, "thread-timeout", slow.runId());
        assertEquals(SubagentRunStatus.FAILED, slowRow.status());
        assertEquals("超时", slowRow.errorMessage());
        List<SubagentEventRow> events = store.eventsOf(slow.runId());
        assertEquals("error", events.get(events.size() - 2).type());
        assertEquals("超时", parse(events.get(events.size() - 2).payloadJson()).path("message").asText());
        assertEquals("done", events.get(events.size() - 1).type());
        assertEquals("failed", parse(events.get(events.size() - 1).payloadJson()).path("status").asText());

        SubagentRunRow fastRow = waitTerminal(runner, store, TENANT, USER, "thread-timeout", fast.runId());
        assertEquals(SubagentRunStatus.COMPLETED, fastRow.status());
        assertEquals("快任务完成", fastRow.resultSummary());
        // 取消的 slow 的 worker 也会退出，槽位释放后能接新任务
        SubagentDispatcher.DispatchOutcome next = runner.dispatch(snap, def("explore", "探索者"), "fast-2", false);
        assertEquals("STARTED", next.status());
        assertEquals(SubagentRunStatus.COMPLETED,
            waitTerminal(runner, store, TENANT, USER, "thread-timeout", next.runId()).status());
    }

    @Test
    void requestStopIsIdempotentForRunningAndWaitingAndCascadeByParentThread() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = call -> blocking(started, release, "late:" + call.task);
        SubagentRunnerService runner = runner(store, builder, 50, 5_000, 10);
        runner.start();

        SubagentParentSnapshot snapA = snapshot("thread-cancel-A", TENANT, USER, "prun-A");
        SubagentDispatcher.DispatchOutcome running = runner.dispatch(snapA, def("explore", "探索者"), "任务1", false);
        awaitTrue(() -> started.get() >= 1, 2_000L, "运行任务应启动");
        assertTrue(runner.owns(running.runId()));
        runner.requestStop(running.runId());
        SubagentRunRow cancelled = store.row(running.runId());
        assertEquals(SubagentRunStatus.CANCELLED, cancelled.status());
        assertTrue(cancelled.cancelRequested());
        int eventsAfterFirstStop = store.eventsOf(running.runId()).size();
        long doneCount = store.eventsOfType(running.runId(), "done").size();
        assertEquals(1, doneCount);
        assertFalse(runner.owns(running.runId()));
        runner.requestStop(running.runId());
        runner.requestStop("不存在-run");
        assertEquals(eventsAfterFirstStop, store.eventsOf(running.runId()).size(), "重复停止不得重复写事件");
        assertEquals(1, store.eventsOfType(running.runId(), "done").size());
        assertEquals(SubagentRunStatus.CANCELLED, store.row(running.runId()).status());

        // 重新填满 3 个槽，第四个排队后取消排队
        List<String> fills = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            SubagentDispatcher.DispatchOutcome fill = runner.dispatch(snapA, def("explore", "探索者"), "填" + i, false);
            assertEquals("STARTED", fill.status());
            fills.add(fill.runId());
        }
        SubagentDispatcher.DispatchOutcome waiting = runner.dispatch(snapA, def("explore", "探索者"), "排队", false);
        assertEquals("WAITING", waiting.status());
        assertTrue(runner.owns(waiting.runId()), "排队中的 run 也归本实例控制，才能安全取消队列项");
        runner.requestStop(waiting.runId());
        runner.requestStop(waiting.runId());
        assertEquals(SubagentRunStatus.CANCELLED, store.row(waiting.runId()).status());
        assertEquals(1, store.eventsOfType(waiting.runId(), "done").size());
        assertFalse(builder.createdRuns.contains(waiting.runId()), "取消的排队项不得被拉起");
        release.countDown();
        for (String id : fills) {
            assertEquals(SubagentRunStatus.COMPLETED, waitTerminal(runner, store, TENANT, USER,
                "thread-cancel-A", id).status());
        }

        // 父会话级联：只停匹配 tenant+parentThread 的本地子体（新 latch，避免沿用已放行的 release）
        CountDownLatch bcRelease = new CountDownLatch(1);
        builder.behavior = call -> blocking(started, bcRelease, "late:" + call.task);
        SubagentParentSnapshot snapB = snapshot("thread-cancel-B", TENANT, USER, "prun-B");
        SubagentParentSnapshot snapC = snapshot("thread-cancel-C", TENANT, USER, "prun-C");
        SubagentDispatcher.DispatchOutcome b = runner.dispatch(snapB, def("explore", "探索者"), "B-task", false);
        SubagentDispatcher.DispatchOutcome c = runner.dispatch(snapC, def("explore", "探索者"), "C-task", false);
        assertEquals("STARTED", b.status());
        assertEquals("STARTED", c.status());
        awaitTrue(() -> builder.inFlight.get() >= 2, 2_000L, "B/C 应启动");
        runner.stopChildrenByParentThread(TENANT, "thread-cancel-B");
        assertEquals(SubagentRunStatus.CANCELLED, store.row(b.runId()).status());
        assertEquals(SubagentRunStatus.RUNNING, store.row(c.runId()).status(), "其它父会话不受级联影响");
        bcRelease.countDown();
        waitTerminal(runner, store, TENANT, USER, "thread-cancel-C", c.runId());
    }

    @Test
    void startupReconcileMarksNonLocalStaleRunningLostAndKeepsFreshOrOwn() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        AssistantInstanceContext instance = new AssistantInstanceContext(null, "inst-test", 45, 15_000);
        SubagentRunnerService runner = new SubagentRunnerService(store, builder, instance, 60_000, 600_000, 50, 30_000);
        runners.add(runner);
        String ownToken = ownerTokenOf(runner);
        Instant old = Instant.now().minusSeconds(120);
        Instant fresh = Instant.now();
        SubagentRunRow staleOther = store.insertRun(row("stale-other", TENANT, "other-inst", old, SubagentRunStatus.RUNNING));
        SubagentRunRow staleNoOwner = store.insertRun(row("stale-no-owner", OTHER_TENANT, null, null, SubagentRunStatus.RUNNING));
        SubagentRunRow freshOther = store.insertRun(row("fresh-other", TENANT, "other-inst", fresh, SubagentRunStatus.RUNNING));
        SubagentRunRow ownOld = store.insertRun(row("own-old", TENANT, ownToken, old, SubagentRunStatus.RUNNING));
        SubagentRunRow done = store.insertRun(row("done-row", TENANT, "other-inst", old, SubagentRunStatus.COMPLETED));
        store.insertRun(waitingRow("stale-waiting", OTHER_TENANT, null, old));
        SubagentRunRow ownWaiting = store.insertRun(waitingRow("own-waiting", TENANT, ownToken, old));

        runner.start();

        SubagentRunRow lost1 = store.row("stale-other");
        SubagentRunRow lost2 = store.row("stale-no-owner");
        assertEquals(SubagentRunStatus.LOST, lost1.status());
        assertEquals(SubagentRunStatus.LOST, lost2.status());
        assertTrue(lost1.errorMessage().contains("失联"));
        assertNotNull(lost1.endedAt());
        List<SubagentEventRow> lostEvents = store.eventsOf("stale-other");
        assertEquals(List.of("error", "status", "done"), lostEvents.stream().map(SubagentEventRow::type).toList());
        assertEquals("lost", parse(lostEvents.get(lostEvents.size() - 1).payloadJson()).path("status").asText());
        assertEquals("lost", parse(lostEvents.get(lostEvents.size() - 2).payloadJson()).path("status").asText());

        assertEquals(SubagentRunStatus.RUNNING, store.row("fresh-other").status(), "心跳未超时不能误判");
        assertTrue(store.eventsOf("fresh-other").isEmpty());
        assertEquals(SubagentRunStatus.LOST, store.row("own-old").status(),
            "同实例名下已无内存句柄的旧 running 行（旧进程遗留）也要判丢");
        assertEquals(SubagentRunStatus.COMPLETED, store.row(done.subagentRunId()).status());

        assertEquals(SubagentRunStatus.CANCELLED, store.row("stale-waiting").status(),
            "启动恢复也应回收无主过期 waiting 行");
        assertEquals(1, store.eventsOfType("stale-waiting", "done").size(), "回收 waiting 需补唯一 done 事件");
        assertEquals("cancelled", parse(store.eventsOfType("stale-waiting", "done").get(0).payloadJson())
            .path("status").asText());
        assertEquals(SubagentRunStatus.CANCELLED, store.row("own-waiting").status(),
            "同实例名下已无内存队列的旧 waiting 行也要回收");
        assertEquals(1, store.eventsOfType("own-waiting", "done").size());
    }

    @Test
    void dispatchAssemblyFailureMarksRowFailedAndReleasesSlot() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        SubagentRunnerService runner = runner(store, builder, 50, 5_000, 10);
        runner.start();

        SubagentParentSnapshot bad = badWorkspaceSnapshot("thread-bad-ws");
        SubagentDispatcher.DispatchOutcome out = runner.dispatch(bad, def("explore", "探索者"), "坏装配", false);
        assertEquals("ERROR", out.status());
        assertNotNull(out.runId());
        SubagentRunRow row = store.findRun(TENANT, out.runId()).orElseThrow();
        assertEquals(SubagentRunStatus.FAILED, row.status());
        assertEquals("子智能体执行失败，请稍后再试", row.errorMessage());
        assertEquals(1, store.eventsOfType(out.runId(), "done").size());
        assertFalse(runner.owns(out.runId()), "装配失败不得留在内存句柄");
        assertEquals(0, parentSlotCount(runner, SubagentRunnerService.parentKey(bad), "active"),
            "装配异常不得泄漏父会话并发槽");

        SubagentDispatcher.DispatchOutcome ok = runner.dispatch(
            snapshot("thread-bad-ws", TENANT, USER, "prun"), def("explore", "探索者"), "正常任务", false);
        assertEquals("STARTED", ok.status(), "释放后的槽位应可再次派活");
        awaitTrue(() -> !SubagentRunStatus.isActive(store.row(ok.runId()).status()), 4_000L,
            "正常任务应完成");
    }

    @Test
    void queuedAssemblyFailureMarksFailedAndReleasesSlot() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        AtomicInteger started = new AtomicInteger();
        Map<String, CountDownLatch> latches = new ConcurrentHashMap<>();
        builder.behavior = call -> blocking(started,
            latches.computeIfAbsent(call.task, k -> new CountDownLatch(1)), "done:" + call.task);
        SubagentRunnerService runner = runner(store, builder, 60_000, 600_000, 100, 30_000);
        runner.start();
        try {
            SubagentParentSnapshot parentA = snapshot("thread-p1-qa", TENANT, USER, "prun");
            for (int i = 0; i < 3; i++) {
                assertEquals("STARTED", runner.dispatch(parentA, def("explore", "探索者"), "A" + i, false).status());
            }
            awaitTrue(() -> started.get() == 3, 3_000L, "三个工作任务应启动");
            SubagentParentSnapshot bad = badWorkspaceSnapshot("thread-p1-qa");
            SubagentDispatcher.DispatchOutcome waiting = runner.dispatch(bad, def("explore", "探索者"),
                "坏排队", false);
            assertEquals("WAITING", waiting.status());
            String waitId = waiting.runId();

            latches.computeIfAbsent("A0", k -> new CountDownLatch(1)).countDown();
            awaitTrue(() -> {
                SubagentRunRow r = store.row(waitId);
                return r != null && SubagentRunStatus.isTerminal(r.status()) && !runner.owns(waitId)
                    && parentSlotCount(runner, SubagentRunnerService.parentKey(parentA), "active") == 2;
            }, 4_000L, "排队晋升装配失败应落终态、释放内存占用并回退父会话活动槽位");
            SubagentRunRow row = store.row(waitId);
            assertEquals(SubagentRunStatus.FAILED, row.status());
            assertEquals("子智能体执行失败，请稍后再试", row.errorMessage());
            assertEquals(1, store.eventsOfType(waitId, "done").size());
            assertFalse(builder.createdRuns.contains(waitId), "装配失败的排队任务不得进入执行");
            assertFalse(runner.owns(waitId));
            assertEquals(2, parentSlotCount(runner, SubagentRunnerService.parentKey(parentA), "active"),
                "晋升异常不得泄漏并发槽，A 只剩 A1/A2");
        } finally {
            for (CountDownLatch latch : latches.values()) {
                latch.countDown();
            }
        }
    }

    @Test
    void heartbeatTickHonorsCancelRequestedWhenStopNotificationWasMissed() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        AtomicInteger started = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        builder.behavior = call -> blocking(started, release, "done");
        SubagentRunnerService runner = runner(store, builder, 40, 10_000, 10);
        runner.start();
        try {
            SubagentParentSnapshot snap = snapshot("thread-stop-tick", TENANT, USER, "prun");
            SubagentDispatcher.DispatchOutcome out = runner.dispatch(snap, def("explore", "探索者"), "慢任务", false);
            awaitTrue(() -> started.get() == 1, 2_000L, "任务应启动");
            assertTrue(store.requestCancel(TENANT, out.runId(), Instant.now()), "落 cancel_requested");
            awaitTrue(() -> SubagentRunStatus.isTerminal(store.row(out.runId()).status()), 2_000L,
                "心跳巡检应发现 cancel_requested 并终止运行");
            assertEquals(SubagentRunStatus.CANCELLED, store.row(out.runId()).status());
            assertEquals(1, store.eventsOfType(out.runId(), "done").size());
        } finally {
            release.countDown();
        }
    }

    @Test
    void stopByOwnerAndTenantStopActiveAndWaitingLocalRuns() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        AtomicInteger started = new AtomicInteger();
        Map<String, CountDownLatch> latches = new ConcurrentHashMap<>();
        builder.behavior = call -> blocking(started,
            latches.computeIfAbsent(call.task, k -> new CountDownLatch(1)), "done:" + call.task);
        SubagentRunnerService runner = runner(store, builder, 60_000, 600_000, 10, 30_000);
        runner.start();
        List<String> ownerRuns = new ArrayList<>();
        try {
            SubagentParentSnapshot owner = snapshot("thread-stop-owner", TENANT, USER, "prun");
            for (int i = 0; i < 3; i++) {
                SubagentDispatcher.DispatchOutcome out = runner.dispatch(owner, def("explore", "探索者"),
                    "U1-" + i, false);
                assertEquals("STARTED", out.status());
                ownerRuns.add(out.runId());
            }
            awaitTrue(() -> started.get() == 3, 2_000L, "三个任务应启动");
            SubagentDispatcher.DispatchOutcome wait = runner.dispatch(owner, def("explore", "探索者"),
                "U1-wait", false);
            assertEquals("WAITING", wait.status());
            ownerRuns.add(wait.runId());

            SubagentParentSnapshot other = snapshot("thread-stop-other", TENANT, 99L, "prun");
            SubagentDispatcher.DispatchOutcome otherRun = runner.dispatch(other, def("explore", "探索者"),
                "U2-run", false);
            assertEquals("STARTED", otherRun.status());
            awaitTrue(() -> started.get() == 4, 2_000L, "其它用户任务应启动");

            runner.stopByOwner(TENANT, USER);
            awaitTrue(() -> ownerRuns.stream()
                    .allMatch(id -> SubagentRunStatus.isTerminal(store.row(id).status())),
                3_000L, "清人前停止应覆盖该用户运行中与排队中全部子体");
            for (String id : ownerRuns) {
                assertEquals(SubagentRunStatus.CANCELLED, store.row(id).status());
                assertEquals(1, store.eventsOfType(id, "done").size());
            }
            assertEquals(SubagentRunStatus.RUNNING, store.row(otherRun.runId()).status(),
                "stopByOwner 不得误停其它用户");

            runner.stopByTenant(TENANT);
            awaitTrue(() -> SubagentRunStatus.isTerminal(store.row(otherRun.runId()).status()),
                3_000L, "租户注销前停止应覆盖整租户子体");
            assertEquals(SubagentRunStatus.CANCELLED, store.row(otherRun.runId()).status());
        } finally {
            for (CountDownLatch latch : latches.values()) {
                latch.countDown();
            }
        }
    }

    private SubagentParentSnapshot badWorkspaceSnapshot(String parentThread) {        return new SubagentParentSnapshot(TENANT, USER, TENANT, parentThread, "prun", 2,
            Set.of("tenant"), Map.of(), Set.of("read_file"), "balanced", true, null, "balanced", false,
            base, null, null);
    }

    private static SubagentRunRow row(String runId, String tenant, String owner, Instant heartbeat, String status) {
        return SubagentRunRow.builder()
            .tenantId(tenant).userId(USER).parentThreadId("thread-reconcile").subagentRunId(runId)
            .defSlug("explore").defName("探索者").status(status).taskText("task").latestAction("执行中")
            .cancelRequested(false).ownerInstance(owner).lastHeartbeatAt(heartbeat)
            .startedAt(heartbeat == null ? Instant.now().minusSeconds(60) : heartbeat)
            .seq(0L).build();
    }

    private static SubagentRunRow waitingRow(String runId, String tenant, String owner, Instant old) {
        return SubagentRunRow.builder()
            .tenantId(tenant).userId(USER).parentThreadId("thread-reconcile").subagentRunId(runId)
            .defSlug("explore").defName("探索者").status(SubagentRunStatus.WAITING).taskText("task")
            .latestAction("排队等待中").cancelRequested(false).ownerInstance(owner).lastHeartbeatAt(null)
            .createTime(old).updateTime(old).seq(0L).build();
    }

    @Test
    void failureIsSanitizedInStoreAndEventsWhileStillTerminalFailed() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        builder.behavior = call -> Flux.error(new IllegalStateException("super-secret-password-host"));
        SubagentRunnerService runner = runner(store, builder, 50, 5_000, 10);
        runner.start();

        SubagentDispatcher.DispatchOutcome out = runner.dispatch(snapshot("thread-fail", TENANT, USER, "prun"),
            def("explore", "探索者"), "task", false);
        SubagentRunRow terminal = waitTerminal(runner, store, TENANT, USER, "thread-fail", out.runId());
        assertEquals(SubagentRunStatus.FAILED, terminal.status());
        assertEquals("子智能体执行失败，请稍后再试", terminal.errorMessage());
        assertFalse(terminal.errorMessage().contains("secret"));
        assertTrue(store.eventsOf(out.runId()).stream().noneMatch(e -> e.payloadJson().contains("secret")),
            "事件行不得泄露内部异常细节");
        List<SubagentEventRow> events = store.eventsOf(out.runId());
        assertEquals("done", events.get(events.size() - 1).type());
        assertEquals("failed", parse(events.get(events.size() - 1).payloadJson()).path("status").asText());
    }

    @Test
    void awaitSupportsTimeoutMissingDefaultActiveAndSyncDispatchWait() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = call -> call.task.startsWith("slow")
            ? blocking(started, release, "慢任务结果") : Flux.just(agentResult("同步结果"));
        SubagentRunnerService runner = runner(store, builder, 50, 5_000, 10);
        runner.start();

        SubagentParentSnapshot snap = snapshot("thread-await", TENANT, USER, "prun");
        SubagentDispatcher.DispatchOutcome slow = runner.dispatch(snap, def("explore", "探索者"), "slow-task", false);
        awaitTrue(() -> started.get() == 1, 2_000L, "慢任务应启动");
        SubagentDispatcher.WaitOutcome timedOut = runner.await(new SubagentDispatcher.WaitRequest(
            TENANT, USER, "thread-await", List.of(slow.runId()), 80));
        assertTrue(timedOut.timedOut());
        assertEquals(1, timedOut.rows().size());
        assertEquals(SubagentRunStatus.RUNNING, timedOut.rows().get(0).status());

        SubagentDispatcher.WaitOutcome missing = runner.await(new SubagentDispatcher.WaitRequest(
            TENANT, USER, "thread-await", List.of("ghost-run"), 5_000));
        assertFalse(missing.timedOut());
        assertEquals(List.of("ghost-run"), missing.missingRunIds());
        assertTrue(missing.rows().isEmpty());

        release.countDown();
        SubagentDispatcher.WaitOutcome completed = runner.await(new SubagentDispatcher.WaitRequest(
            TENANT, USER, "thread-await", List.of(slow.runId(), "ghost-run"), 5_000));
        assertFalse(completed.timedOut());
        assertEquals(1, completed.rows().size());
        assertEquals("慢任务结果", completed.rows().get(0).resultSummary());
        assertEquals(List.of("ghost-run"), completed.missingRunIds());

        SubagentDispatcher.DispatchOutcome sync = runner.dispatch(snap, def("explore", "探索者"), "fast-task", true);
        assertEquals("DONE", sync.status());
        assertEquals("同步结果", sync.resultSummary());
        assertEquals("子智能体已完成", sync.message());

        store.alwaysBackground = false;
        assertFalse(runner.alwaysBackground(TENANT));
        store.alwaysBackground = true;
        assertTrue(runner.alwaysBackground(TENANT));
    }

    @Test
    void heartbeatRefreshesActiveRows() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = call -> blocking(started, release, "done");
        SubagentRunnerService runner = runner(store, builder, 20, 5_000, 8);
        runner.start();

        SubagentDispatcher.DispatchOutcome out = runner.dispatch(snapshot("thread-hb", TENANT, USER, "prun"),
            def("explore", "探索者"), "slow", false);
        awaitTrue(() -> started.get() == 1, 2_000L, "任务应启动");
        SubagentRunRow initial = store.row(out.runId());
        awaitTrue(() -> {
            SubagentRunRow now = store.row(out.runId());
            return now.lastHeartbeatAt() != null && initial.lastHeartbeatAt() != null
                && now.lastHeartbeatAt().isAfter(initial.lastHeartbeatAt());
        }, 2_000L, "调度器应定期刷新心跳");
        release.countDown();
        assertEquals(SubagentRunStatus.COMPLETED,
            waitTerminal(runner, store, TENANT, USER, "thread-hb", out.runId()).status());
    }

    @Test
    void ownerTokenIsUniquePerRunnerAndKeepsBasePrefix() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        SubagentRunnerService first = runner(store, builder, 60_000, 600_000, 50, 30_000);
        SubagentRunnerService second = runner(store, builder, 60_000, 600_000, 50, 30_000);

        String firstToken = ownerTokenOf(first);
        String secondToken = ownerTokenOf(second);
        assertTrue(firstToken.matches("inst-test-[0-9a-f]{8}"), "owner token 保留可辨识前缀 + 8 位随机: " + firstToken);
        assertTrue(secondToken.matches("inst-test-[0-9a-f]{8}"), "第二个 runner 也应有独立 token: " + secondToken);
        assertNotEquals(firstToken, secondToken, "同实例上下文下多个 runner 不得共用 owner token");
    }

    @Test
    void tickPeriodicallyReclaimsStaleRunningAndWaitingFromOtherOwners() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        SubagentRunnerService runner = runner(store, builder, 20, 5_000, 5, 80);
        runner.start();
        Instant old = Instant.now().minusSeconds(120);
        store.insertRun(row("tick-stale-run", TENANT, "other-inst", old, SubagentRunStatus.RUNNING));
        store.insertRun(waitingRow("tick-stale-waiting", TENANT, "other-inst", old));

        awaitTrue(() -> SubagentRunStatus.LOST.equals(store.row("tick-stale-run").status()),
            3_000L, "tick 应周期性回收失联 running 行");
        awaitTrue(() -> SubagentRunStatus.CANCELLED.equals(store.row("tick-stale-waiting").status()),
            3_000L, "tick 应周期性回收失联 waiting 行");

        assertEquals(1, store.eventsOfType("tick-stale-run", "done").size());
        assertEquals("lost", parse(store.eventsOfType("tick-stale-run", "done").get(0).payloadJson())
            .path("status").asText());
        assertEquals(1, store.eventsOfType("tick-stale-waiting", "done").size());
        assertEquals("cancelled", parse(store.eventsOfType("tick-stale-waiting", "done").get(0).payloadJson())
            .path("status").asText());
    }

    @Test
    void localWaitingEntryGetsHeartbeatAndIsNotReclaimedByReconcile() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = call -> blocking(started, release, "done:" + call.task);
        SubagentRunnerService runner = runner(store, builder, 20, 5_000, 5, 80);
        runner.start();
        try {
            SubagentParentSnapshot snap = snapshot("thread-f3-local", TENANT, USER, "prun");
            List<String> ids = new ArrayList<>();
            for (int i = 1; i <= 3; i++) {
                SubagentDispatcher.DispatchOutcome out = runner.dispatch(snap, def("explore", "探索者"), "task-" + i, false);
                assertEquals("STARTED", out.status());
                ids.add(out.runId());
            }
            awaitTrue(() -> started.get() == 3, 3_000L, "前三个任务应启动");
            SubagentDispatcher.DispatchOutcome waiting = runner.dispatch(snap, def("explore", "探索者"), "task-wait", false);
            assertEquals("WAITING", waiting.status());
            String waitId = waiting.runId();
            ids.add(waitId);
            String token = ownerTokenOf(runner);

            awaitTrue(() -> {
                SubagentRunRow row = store.row(waitId);
                return row != null && token.equals(row.ownerInstance()) && row.lastHeartbeatAt() != null;
            }, 2_000L, "等待行应带本实例 owner token 与心跳");
            Thread.sleep(250L);
            assertEquals(SubagentRunStatus.WAITING, store.row(waitId).status(), "本实例排队项不得被周期回收");
            assertTrue(store.eventsOf(waitId).isEmpty(), "排队项未启动前不得被写终态事件");

            release.countDown();
            for (String id : ids) {
                assertEquals(SubagentRunStatus.COMPLETED,
                    waitTerminal(runner, store, TENANT, USER, "thread-f3-local", id).status());
            }
        } finally {
            release.countDown();
        }
    }

    @Test
    void transientMarkRunningFailureRequeuesWaitingRunAndRetries() throws Exception {
        FaultySubagentRunStore store = new FaultySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = call -> blocking(started, release, "done:" + call.task);
        SubagentRunnerService runner = runner(store, builder, 20, 5_000, 5, 30_000);
        runner.start();
        try {
            SubagentParentSnapshot snap = snapshot("thread-f4-mark", TENANT, USER, "prun");
            for (int i = 1; i <= 3; i++) {
                assertEquals("STARTED", runner.dispatch(snap, def("explore", "探索者"), "task-" + i, false).status());
            }
            awaitTrue(() -> started.get() == 3, 3_000L, "前三个任务应启动");
            SubagentDispatcher.DispatchOutcome waiting = runner.dispatch(snap, def("explore", "探索者"), "task-wait", false);
            assertEquals("WAITING", waiting.status());
            String waitId = waiting.runId();

            store.failMarkRunningTimes(waitId, 1);
            release.countDown();
            SubagentRunRow row = waitTerminal(runner, store, TENANT, USER, "thread-f4-mark", waitId);
            assertEquals(SubagentRunStatus.COMPLETED, row.status(), "markRunning 瞬时异常后应保留排队项并重试成功");
            assertTrue(row.resultSummary() != null && row.resultSummary().startsWith("done:"),
                "排队项最终应真正执行并产出结果");
            assertEquals(1, store.eventsOfType(waitId, "done").size());
            assertEquals("completed", parse(store.eventsOfType(waitId, "done").get(0).payloadJson())
                .path("status").asText());
        } finally {
            release.countDown();
        }
    }

    @Test
    void transientFindRunFailureRequeuesWaitingRunAndRetries() throws Exception {
        FaultySubagentRunStore store = new FaultySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = call -> blocking(started, release, "done:" + call.task);
        SubagentRunnerService runner = runner(store, builder, 20, 5_000, 5, 30_000);
        runner.start();
        try {
            SubagentParentSnapshot snap = snapshot("thread-f4-find", TENANT, USER, "prun");
            for (int i = 1; i <= 3; i++) {
                assertEquals("STARTED", runner.dispatch(snap, def("explore", "探索者"), "task-" + i, false).status());
            }
            awaitTrue(() -> started.get() == 3, 3_000L, "前三个任务应启动");
            SubagentDispatcher.DispatchOutcome waiting = runner.dispatch(snap, def("explore", "探索者"), "task-wait", false);
            assertEquals("WAITING", waiting.status());
            String waitId = waiting.runId();

            store.failFindRunTimes(waitId, 1);
            release.countDown();
            awaitTrue(() -> {
                SubagentRunRow row = store.row(waitId);
                return row != null && SubagentRunStatus.isTerminal(row.status());
            }, 3_000L, "findRun 瞬时异常后排队项不得丢失，应重试到终态");
            SubagentRunRow row = store.row(waitId);
            assertEquals(SubagentRunStatus.COMPLETED, row.status(), "瞬时异常不得把排队项误标终态或丢弃");
            assertTrue(row.resultSummary() != null && row.resultSummary().startsWith("done:"));
            assertEquals(1, store.eventsOfType(waitId, "done").size());
        } finally {
            release.countDown();
        }
    }

    @Test
    void waitingRunWithCancelRequestedBeforeDrainEndsCancelledOnceNotStarted() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = call -> blocking(started, release, "done:" + call.task);
        SubagentRunnerService runner = runner(store, builder, 20, 5_000, 5, 30_000);
        runner.start();
        try {
            SubagentParentSnapshot snap = snapshot("thread-f4-cancel", TENANT, USER, "prun");
            for (int i = 1; i <= 3; i++) {
                assertEquals("STARTED", runner.dispatch(snap, def("explore", "探索者"), "task-" + i, false).status());
            }
            awaitTrue(() -> started.get() == 3, 3_000L, "前三个任务应启动");
            SubagentDispatcher.DispatchOutcome waiting = runner.dispatch(snap, def("explore", "探索者"), "task-wait", false);
            assertEquals("WAITING", waiting.status());
            String waitId = waiting.runId();
            assertTrue(store.requestCancel(TENANT, waitId, Instant.now()));
            release.countDown();

            awaitTrue(() -> SubagentRunStatus.CANCELLED.equals(store.row(waitId).status())
                    && store.eventsOfType(waitId, "done").size() == 1,
                3_000L, "已明确取消标记的排队项应落 cancelled 终态并补唯一 done 事件");
            assertEquals(1, store.eventsOfType(waitId, "done").size(), "取消终态 done 事件恰好一次");
            assertFalse(builder.createdRuns.contains(waitId), "已取消排队项不得被拉起执行");
        } finally {
            release.countDown();
        }
    }

    @Test
    void timeoutKeepsSlotUntilWorkerExits() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        AtomicInteger started = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        builder.behavior = call -> call.task.startsWith("slow")
            ? blockingIgnoringInterrupt(started, release, "late:" + call.task)
            : Flux.just(agentResult("fast:" + call.task));
        SubagentRunnerService runner = runner(store, builder, 20, 120, 5, 30_000);
        runner.start();
        try {
            SubagentParentSnapshot snap = snapshot("thread-f5-timeout", TENANT, USER, "prun");
            List<String> slowIds = new ArrayList<>();
            for (int i = 1; i <= 3; i++) {
                SubagentDispatcher.DispatchOutcome out = runner.dispatch(snap, def("explore", "探索者"), "slow-" + i, false);
                assertEquals("STARTED", out.status());
                slowIds.add(out.runId());
            }
            awaitTrue(() -> started.get() == 3, 3_000L, "三个慢任务应启动");
            SubagentDispatcher.DispatchOutcome waiting = runner.dispatch(snap, def("explore", "探索者"), "fast-wait", false);
            assertEquals("WAITING", waiting.status());
            String waitId = waiting.runId();

            for (String id : slowIds) {
                SubagentRunRow row = waitTerminal(runner, store, TENANT, USER, "thread-f5-timeout", id);
                assertEquals(SubagentRunStatus.FAILED, row.status());
                assertEquals("超时", row.errorMessage());
            }
            Thread.sleep(150L);
            assertEquals(SubagentRunStatus.WAITING, store.row(waitId).status(),
                "worker 未真正退出前不得释放并发槽启动排队项");
            assertFalse(builder.createdRuns.contains(waitId), "排队项不得在 worker 未退出时提前启动");
            assertEquals(3, builder.inFlight.get(), "已超时终态但 worker 仍占槽");

            release.countDown();
            SubagentRunRow fourth = waitTerminal(runner, store, TENANT, USER, "thread-f5-timeout", waitId);
            assertEquals(SubagentRunStatus.COMPLETED, fourth.status());
            assertEquals("fast:fast-wait", fourth.resultSummary());
            assertTrue(builder.maxInFlight.get() <= SubagentLimits.MAX_CONCURRENT_PER_PARENT,
                "已取消 worker 仍在跑时不得再启动第 4 个导致并发超限: max=" + builder.maxInFlight.get());
        } finally {
            release.countDown();
        }
    }

    @Test
    void stopKeepsSlotUntilWorkerExits() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        AtomicInteger started = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        builder.behavior = call -> call.task.startsWith("slow")
            ? blockingIgnoringInterrupt(started, release, "late:" + call.task)
            : Flux.just(agentResult("fast:" + call.task));
        SubagentRunnerService runner = runner(store, builder, 20, 5_000, 5, 30_000);
        runner.start();
        try {
            SubagentParentSnapshot snap = snapshot("thread-f5-stop", TENANT, USER, "prun");
            List<String> slowIds = new ArrayList<>();
            for (int i = 1; i <= 3; i++) {
                SubagentDispatcher.DispatchOutcome out = runner.dispatch(snap, def("explore", "探索者"), "slow-" + i, false);
                assertEquals("STARTED", out.status());
                slowIds.add(out.runId());
            }
            awaitTrue(() -> started.get() == 3, 3_000L, "三个慢任务应启动");
            SubagentDispatcher.DispatchOutcome waiting = runner.dispatch(snap, def("explore", "探索者"), "fast-wait", false);
            assertEquals("WAITING", waiting.status());
            String waitId = waiting.runId();

            runner.requestStop(slowIds.get(0));
            assertEquals(SubagentRunStatus.CANCELLED, store.row(slowIds.get(0)).status());
            Thread.sleep(150L);
            assertEquals(SubagentRunStatus.WAITING, store.row(waitId).status(),
                "requestStop 后 worker 未退出前不得释放并发槽");
            assertFalse(builder.createdRuns.contains(waitId), "被停止 worker 未退出时不得启动排队项");

            release.countDown();
            SubagentRunRow fourth = waitTerminal(runner, store, TENANT, USER, "thread-f5-stop", waitId);
            assertEquals(SubagentRunStatus.COMPLETED, fourth.status());
            assertEquals("fast:fast-wait", fourth.resultSummary());
            assertTrue(builder.maxInFlight.get() <= SubagentLimits.MAX_CONCURRENT_PER_PARENT,
                "停止中的 worker 仍占槽时并发不得超过 3: max=" + builder.maxInFlight.get());
        } finally {
            release.countDown();
        }
    }

    @Test
    void transientFinishRunFailureIsRetriedByTickWithoutDuplicateDone() throws Exception {
        FaultySubagentRunStore store = new FaultySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        CountDownLatch gate = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = call -> blocking(started, gate, "结论 F6");
        SubagentRunnerService runner = runner(store, builder, 20, 5_000, 5, 30_000);
        runner.start();
        try {
            SubagentDispatcher.DispatchOutcome out = runner.dispatch(
                snapshot("thread-f6", TENANT, USER, "prun"), def("explore", "探索者"), "task", false);
            assertEquals("STARTED", out.status());
            awaitTrue(() -> started.get() == 1, 2_000L, "任务应启动");
            store.failFinishRunTimes(out.runId(), 1);
            gate.countDown();

            awaitTrue(() -> {
                SubagentRunRow row = store.row(out.runId());
                return row != null && SubagentRunStatus.COMPLETED.equals(row.status());
            }, 3_000L, "finishRun 瞬时异常后 tick 应重试终态落库");
            awaitTrue(() -> store.eventsOfType(out.runId(), "done").size() == 1, 2_000L,
                "终态重试应补出恰好一条 done 事件");
            SubagentRunRow row = store.row(out.runId());
            assertEquals("结论 F6", row.resultSummary());
            assertEquals(1, store.eventsOfType(out.runId(), "done").size(), "终态重试不得重复 done");
            assertEquals(1, store.eventsOfType(out.runId(), "result").size(), "终态重试不得重复 result");
            awaitTrue(() -> privateMap(runner, "running").isEmpty(), 2_000L, "终态重试成功后应移除运行 handle");
        } finally {
            gate.countDown();
        }
    }

    @Test
    void parentsMapEntriesAreRemovedAfterParentBecomesIdle() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        builder.behavior = call -> Flux.just(agentResult("结果:" + call.task));
        SubagentRunnerService runner = runner(store, builder, 50, 5_000, 10, 30_000);
        runner.start();

        for (int i = 0; i < 5; i++) {
            SubagentParentSnapshot snap = snapshot("thread-f7-" + i, TENANT, USER, "prun-" + i);
            SubagentDispatcher.DispatchOutcome out = runner.dispatch(snap, def("explore", "探索者"), "task-" + i, true);
            assertEquals("DONE", out.status(), out.message());
        }
        awaitTrue(() -> privateMap(runner, "parents").isEmpty(), 2_000L, "同步完成的父会话空闲后应从 parents 清理");

        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = call -> blocking(started, release, "done:" + call.task);
        SubagentParentSnapshot snap = snapshot("thread-f7-queued", TENANT, USER, "prun-q");
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            SubagentDispatcher.DispatchOutcome out = runner.dispatch(snap, def("explore", "探索者"), "task-" + i, false);
            assertEquals("STARTED", out.status());
            ids.add(out.runId());
        }
        awaitTrue(() -> started.get() == 3, 3_000L, "前三个任务应启动");
        SubagentDispatcher.DispatchOutcome waiting = runner.dispatch(snap, def("explore", "探索者"), "task-4", false);
        assertEquals("WAITING", waiting.status());
        ids.add(waiting.runId());
        release.countDown();
        for (String id : ids) {
            assertEquals(SubagentRunStatus.COMPLETED,
                waitTerminal(runner, store, TENANT, USER, "thread-f7-queued", id).status());
        }
        awaitTrue(() -> privateMap(runner, "parents").isEmpty(), 2_000L, "排队项全部结束后父会话也应从 parents 清理");
    }

    @Test
    void boundedWorkerQueueRejectsWhenFullAndReleasesSlotWithoutLeak() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = call -> blocking(started, release, "done:" + call.task);
        SubagentRunnerService runner = runner(store, builder, 60_000, 600_000, 100, 30_000);
        runner.start();
        try {
            SubagentParentSnapshot parentA = snapshot("thread-f9-a", TENANT, USER, "pa");
            for (int i = 0; i < 3; i++) {
                assertEquals("STARTED", runner.dispatch(parentA, def("explore", "探索者"), "A" + i, false).status());
            }
            SubagentParentSnapshot parentB = snapshot("thread-f9-b", TENANT, USER, "pb");
            assertEquals("STARTED", runner.dispatch(parentB, def("explore", "探索者"), "B", false).status());
            awaitTrue(() -> started.get() == 4, 3_000L, "四个工作任务应占满线程池");

            int queued = 0;
            for (int p = 0; p < 90 && queued < 256; p++) {
                SubagentParentSnapshot qp = snapshot("thread-f9-q-" + p, TENANT, USER, "pq-" + p);
                for (int j = 0; j < 3 && queued < 256; j++) {
                    SubagentDispatcher.DispatchOutcome out = runner.dispatch(qp, def("explore", "探索者"),
                        "Q-" + p + "-" + j, false);
                    assertEquals("STARTED", out.status(), "队列未满时提交应成功(序号 " + queued + ")");
                    queued++;
                }
            }
            assertEquals(256, queued);

            SubagentDispatcher.DispatchOutcome rejected = runner.dispatch(parentB, def("explore", "探索者"), "B2", false);
            assertEquals("ERROR", rejected.status(), "队列满必须拒绝而不是无限排队");
            assertTrue(rejected.message().contains("执行池繁忙"), rejected.message());
            String rejectedId = rejected.runId();
            assertNotNull(rejectedId);
            assertEquals(SubagentRunStatus.FAILED, store.row(rejectedId).status());
            assertTrue(store.row(rejectedId).errorMessage().contains("执行池繁忙"));
            assertEquals(1, store.eventsOfType(rejectedId, "done").size());
            assertFalse(privateMap(runner, "running").containsKey(rejectedId), "被拒任务不得留在 running");
            assertEquals(1, parentSlotCount(runner, SubagentRunnerService.parentKey(parentB), "active"),
                "拒绝任务不得泄漏并发槽");

            SubagentDispatcher.DispatchOutcome again = runner.dispatch(parentB, def("explore", "探索者"), "B3", false);
            assertEquals("ERROR", again.status(), "槽位已释放，再次派活应再次走到提交拒绝而非 WAITING");
        } finally {
            release.countDown();
        }
    }

    @Test
    void queuedStartSubmitRejectionMarksFailedAndReleasesSlot() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TrackingChildBuilder builder = new TrackingChildBuilder();
        AtomicInteger started = new AtomicInteger();
        Map<String, CountDownLatch> latches = new ConcurrentHashMap<>();
        builder.behavior = call -> blocking(started,
            latches.computeIfAbsent(call.task, k -> new CountDownLatch(1)), "done:" + call.task);
        SubagentRunnerService runner = runner(store, builder, 60_000, 600_000, 100, 30_000);
        runner.start();
        try {
            SubagentParentSnapshot parentA = snapshot("thread-f9-qa", TENANT, USER, "pa");
            for (int i = 0; i < 3; i++) {
                assertEquals("STARTED", runner.dispatch(parentA, def("explore", "探索者"), "A" + i, false).status());
            }
            SubagentParentSnapshot parentB = snapshot("thread-f9-qb", TENANT, USER, "pb");
            assertEquals("STARTED", runner.dispatch(parentB, def("explore", "探索者"), "B", false).status());
            awaitTrue(() -> started.get() == 4, 3_000L, "四个工作任务应占满线程池");

            int queued = 0;
            for (int p = 0; p < 90 && queued < 256; p++) {
                SubagentParentSnapshot qp = snapshot("thread-f9-qq-" + p, TENANT, USER, "pqq-" + p);
                for (int j = 0; j < 3 && queued < 256; j++) {
                    SubagentDispatcher.DispatchOutcome out = runner.dispatch(qp, def("explore", "探索者"),
                        "Q-" + p + "-" + j, false);
                    assertEquals("STARTED", out.status(), "队列未满时提交应成功(序号 " + queued + ")");
                    queued++;
                }
            }
            assertEquals(256, queued);

            SubagentDispatcher.DispatchOutcome waiting = runner.dispatch(parentA, def("explore", "探索者"), "A-wait", false);
            assertEquals("WAITING", waiting.status());
            String waitId = waiting.runId();

            latches.computeIfAbsent("A0", k -> new CountDownLatch(1)).countDown();
            awaitTrue(() -> {
                SubagentRunRow row = store.row(waitId);
                return row != null && SubagentRunStatus.isTerminal(row.status());
            }, 4_000L, "排队任务启动提交被拒后应落终态，不能停在 running/waiting");
            SubagentRunRow row = store.row(waitId);
            assertEquals(SubagentRunStatus.FAILED, row.status());
            assertTrue(row.errorMessage().contains("执行池繁忙"));
            assertEquals(1, store.eventsOfType(waitId, "done").size());
            assertFalse(builder.createdRuns.contains(waitId), "被拒排队任务不得进入执行");
            assertFalse(privateMap(runner, "running").containsKey(waitId));
            assertEquals(2, parentSlotCount(runner, SubagentRunnerService.parentKey(parentA), "active"),
                "被拒排队项不得占槽，A 只剩 A1/A2");
        } finally {
            for (CountDownLatch latch : latches.values()) {
                latch.countDown();
            }
        }
    }

    private static JsonNode parse(String json) {
        try {
            return SubagentJson.MAPPER.readTree(json);
        } catch (Exception e) {
            throw new AssertionError("无效 JSON: " + json, e);
        }
    }
}

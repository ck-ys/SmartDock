package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.engine.core.AssistantInstanceContext;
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

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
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

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("local")
class SubagentStopRaceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    @TempDir
    Path base;

    private final List<SubagentRunnerService> runners = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (SubagentRunnerService runner : runners) {
            runner.shutdown();
        }
    }

    private SubagentRunnerService runner(InMemorySubagentRunStore store, SubagentChildBuilder builder) {
        AssistantInstanceContext instance = new AssistantInstanceContext(null, "inst-stop", 45, 15_000);
        SubagentRunnerService runner = new SubagentRunnerService(store, builder, instance,
            20L, 5_000L, 5L, 30_000L);
        runners.add(runner);
        return runner;
    }

    private SubagentParentSnapshot snapshot(String parentThread) {
        return new SubagentParentSnapshot(TENANT, USER, TENANT, parentThread, "prun", 2,
            Set.of("tenant"), Map.of(), Set.of("read_file", "write_file"), "balanced", true,
            null, "balanced", false, base, base, null);
    }

    private static SubagentDefSnapshot def() {
        return new SubagentDefSnapshot(1L, TENANT, "explore", "探索者", "#2f5fd0", null, null,
            "探索", "all", Set.of(), "只做探索", true, true, true);
    }

    private static Event agentResult(String text) {
        return new Event(EventType.AGENT_RESULT,
            Msg.builderForRole(MsgRole.ASSISTANT).textContent(text).build(), true);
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

    private static SubagentRunRow waitTerminal(InMemorySubagentRunStore store, String runId) throws Exception {
        awaitTrue(() -> {
            SubagentRunRow row = store.row(runId);
            return row != null && SubagentRunStatus.isTerminal(row.status());
        }, 5_000L, "run 未按预期到达终态: " + runId);
        return store.row(runId);
    }

    private static final class TestBuilder implements SubagentChildBuilder {
        volatile Function<String, Flux<Event>> behavior = task -> Flux.just(agentResult("结果:" + task));
        final List<String> created = new CopyOnWriteArrayList<>();
        final List<String> streamedTasks = new CopyOnWriteArrayList<>();
        final Map<String, BuiltChild> builtByKey = new ConcurrentHashMap<>();

        @Override
        public BuiltChild create(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String runId,
                                 SubagentEventProjector projector) {
            created.add(runId);
            String childKey = SubagentKey.childKey(snapshot.parentThreadId(), runId);
            BuiltChild built = new BuiltChild(null, new SubagentUsageCollector(), Set.of("todo_write"),
                "", childKey, projector);
            builtByKey.put(childKey, built);
            return built;
        }

        @Override
        public Flux<Event> stream(BuiltChild child, String task, RuntimeContext ctx) {
            streamedTasks.add(task);
            return behavior.apply(task);
        }
    }

    /** 在 markRunning 窗口前卡住：不持有 store 监视器，便于停止线程并发读写其它行。 */
    private static final class BarrierMarkRunningStore extends InMemorySubagentRunStore {
        volatile String targetRunId;
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        void blockOn(String runId) {
            targetRunId = runId;
        }

        @Override
        public boolean markRunning(String tenantId, String runId, String ownerInstance,
                                   Instant startedAt, Instant heartbeatAt) {
            if (runId != null && runId.equals(targetRunId)) {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("markRunning release 超时");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
            return super.markRunning(tenantId, runId, ownerInstance, startedAt, heartbeatAt);
        }
    }

    @Test
    void stopDuringWaitingToRunningWindowIsHonoredAndOwnershipCoversWindow() throws Exception {
        BarrierMarkRunningStore store = new BarrierMarkRunningStore();
        TestBuilder builder = new TestBuilder();
        CountDownLatch releaseSlots = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = task -> task.startsWith("slot-")
            ? blocking(started, releaseSlots, "done:" + task)
            : Flux.just(agentResult("等待任务结果"));
        SubagentRunnerService runner = runner(store, builder);
        try {
            runner.start();
            SubagentParentSnapshot snap = snapshot("thread-window");
            for (int i = 1; i <= 3; i++) {
                SubagentDispatcher.DispatchOutcome out = runner.dispatch(snap, def(), "slot-" + i, false);
                assertEquals("STARTED", out.status());
            }
            awaitTrue(() -> started.get() == 3, 3_000L, "前三个任务应启动");
            SubagentDispatcher.DispatchOutcome waiting = runner.dispatch(snap, def(), "wait-task", false);
            assertEquals("WAITING", waiting.status());
            String waitId = waiting.runId();

            store.blockOn(waitId);
            releaseSlots.countDown();
            assertTrue(store.entered.await(5, TimeUnit.SECONDS), "startQueued 应进入 markRunning 窗口");

            boolean ownedInWindow = runner.owns(waitId);
            runner.requestStop(waitId);
            store.release.countDown();

            SubagentRunRow row = waitTerminal(store, waitId);
            assertAll("waiting→running 窗口停止竞态",
                () -> assertTrue(ownedInWindow, "窗口内 owns 必须为 true，不得让本地已认领 run 被误判 409"),
                () -> assertEquals(SubagentRunStatus.CANCELLED, row.status(), "窗口内收到的 stop 不得丢失"),
                () -> assertEquals(1, store.eventsOfType(waitId, "done").size(), "取消终态 done 恰好一次"),
                () -> assertFalse(builder.created.contains(waitId), "收到 stop 后不得再启动子体"),
                () -> assertFalse(builder.streamedTasks.contains("wait-task"), "收到 stop 后不得执行子体任务"));
        } finally {
            store.release.countDown();
            releaseSlots.countDown();
        }
    }

    @Test
    void stopDuringRunningAfterDispatchCancelsAndDoesNotDuplicateDone() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TestBuilder builder = new TestBuilder();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = task -> blocking(started, release, "late:" + task);
        SubagentRunnerService runner = runner(store, builder);
        try {
            runner.start();
            SubagentDispatcher.DispatchOutcome out = runner.dispatch(
                snapshot("thread-running"), def(), "running-task", false);
            assertEquals("STARTED", out.status());
            awaitTrue(() -> started.get() == 1, 3_000L, "运行任务应启动");
            assertTrue(runner.owns(out.runId()));
            runner.requestStop(out.runId());
            SubagentRunRow row = waitTerminal(store, out.runId());
            assertEquals(SubagentRunStatus.CANCELLED, row.status(), "运行中停必须落 cancelled");
            assertTrue(row.cancelRequested());
            assertEquals(1, store.eventsOfType(out.runId(), "done").size());
            awaitTrue(() -> !runner.owns(out.runId()), 2_000L, "worker 退出释放槽位后不再归本实例控制");
            runner.requestStop(out.runId());
            assertEquals(1, store.eventsOfType(out.runId(), "done").size(), "重复停止不得重复 done");
            assertEquals(List.of("running-task"), builder.streamedTasks);
        } finally {
            release.countDown();
        }
    }

    @Test
    void stopDoesNotRequeueStaleWaitingEntryWhenDbRowAlreadyRunning() throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        TestBuilder builder = new TestBuilder();
        CountDownLatch releaseSlots = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        builder.behavior = task -> blocking(started, releaseSlots, "done:" + task);
        SubagentRunnerService runner = runner(store, builder);
        try {
            runner.start();
            SubagentParentSnapshot snap = snapshot("thread-stale");
            for (int i = 1; i <= 3; i++) {
                assertEquals("STARTED", runner.dispatch(snap, def(), "slot-" + i, false).status());
            }
            awaitTrue(() -> started.get() == 3, 3_000L, "前三个任务应启动");
            SubagentDispatcher.DispatchOutcome waiting = runner.dispatch(snap, def(), "wait-stale", false);
            assertEquals("WAITING", waiting.status());
            String waitId = waiting.runId();

            assertTrue(store.markRunning(TENANT, waitId, "other-inst", Instant.now(), Instant.now()),
                "模拟 DB 行已被其它路径从 waiting 推到 running");
            assertEquals(SubagentRunStatus.RUNNING, store.row(waitId).status());

            runner.requestStop(waitId);
            assertFalse(runner.owns(waitId),
                "requestStop 发现 DB 已 running 时绝不能把过期 WaitEntry 放回等待队列");
        } finally {
            releaseSlots.countDown();
        }
    }
}

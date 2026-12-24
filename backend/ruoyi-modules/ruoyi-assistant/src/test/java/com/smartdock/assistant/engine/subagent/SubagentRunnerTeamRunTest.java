package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.engine.core.AssistantInstanceContext;
import com.smartdock.assistant.support.SubagentRunStatus;
import io.agentscope.core.agent.Event;
import io.agentscope.core.agent.RuntimeContext;
import reactor.core.publisher.Flux;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 运行器扩展（计划 §7.7）：5 参 dispatch 透传 teamRunId；stopChildrenByTeamRun 把团队
 * 运行中 + 排队中成员全部取消（排队位不能被空位拉起）。
 */
@Tag("local")
class SubagentRunnerTeamRunTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String THREAD = "th-team";
    private static final long TEAM_RUN_ID = 55L;

    @TempDir
    Path base;

    private SubagentRunnerService runner;

    @AfterEach
    void tearDown() {
        if (runner != null) {
            runner.shutdown();
        }
    }

    private static class BlockingBuilder implements SubagentChildBuilder {
        final AtomicInteger created = new AtomicInteger();
        final AtomicInteger streamed = new AtomicInteger();
        final Map<String, SubagentParentSnapshot> snapshots = new ConcurrentHashMap<>();
        final List<String> createdRuns = new CopyOnWriteArrayList<>();

        @Override
        public BuiltChild create(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String runId,
                                 SubagentEventProjector projector) {
            created.incrementAndGet();
            createdRuns.add(runId);
            snapshots.put(runId, snapshot);
            return new BuiltChild(null, new SubagentUsageCollector(), Set.of("todo_write"), "",
                SubagentKey.childKey(snapshot.parentThreadId(), runId), projector);
        }

        @Override
        public Flux<Event> stream(BuiltChild child, String task, RuntimeContext ctx) {
            streamed.incrementAndGet();
            return Flux.never();
        }
    }

    private SubagentParentSnapshot snapshot() {
        return new SubagentParentSnapshot(TENANT, USER, TENANT, THREAD, "run-parent", 2,
            Set.of("tenant"), Map.of(), Set.of("read_file"), "balanced", true, null,
            "balanced", false, base, base, null);
    }

    private static SubagentDefSnapshot def(long id, String slug, String name) {
        return new SubagentDefSnapshot(id, TENANT, slug, name, "#2f5fd0", null, null,
            "探索", "all", Set.of(), "只做探索", true, true, false);
    }

    private void start(BlockingBuilder builder) throws Exception {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        runner = new SubagentRunnerService(store, builder,
            new AssistantInstanceContext(null, "inst-team", 45, 15_000), 50, 30_000, 10, 30_000);
        runner.start();
    }

    @Test
    void 五参dispatch写入teamRunId_四参为null() throws Exception {
        BlockingBuilder builder = new BlockingBuilder();
        start(builder);
        SubagentDispatcher.DispatchOutcome out = runner.dispatch(snapshot(), def(2L, "a", "甲"), "任务一", false,
            TEAM_RUN_ID);
        assertEquals("STARTED", out.status());
        SubagentRunRow row = runner.await(new SubagentDispatcher.WaitRequest(TENANT, USER, THREAD,
            List.of(out.runId()), 100)).rows().get(0);
        assertEquals(TEAM_RUN_ID, row.teamRunId());

        SubagentDispatcher.DispatchOutcome plain = runner.dispatch(snapshot(), def(3L, "b", "乙"), "任务二", false);
        SubagentRunRow plainRow = runner.await(new SubagentDispatcher.WaitRequest(TENANT, USER, THREAD,
            List.of(plain.runId()), 100)).rows().get(0);
        assertNull(plainRow.teamRunId());
    }

    @Test
    void 停止团队运行_运行中与排队中成员全部取消且第4位未被拉起() throws Exception {
        BlockingBuilder builder = new BlockingBuilder();
        start(builder);
        List<String> runIds = new java.util.ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            SubagentDispatcher.DispatchOutcome out = runner.dispatch(snapshot(), def(i, "s" + i, "成员" + i),
                "任务" + i, false, TEAM_RUN_ID);
            runIds.add(out.runId());
        }
        // 等前 3 位进入运行（第 4 位排队）
        long deadline = System.currentTimeMillis() + 5_000;
        while (builder.streamed.get() < 3 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertEquals(3, builder.streamed.get(), "并发上限 3：第 4 位应排队");

        runner.stopChildrenByTeamRun(TENANT, USER, TEAM_RUN_ID);

        deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            boolean allTerminal = true;
            for (String id : runIds) {
                SubagentRunRow r = runner.await(new SubagentDispatcher.WaitRequest(TENANT, USER, THREAD,
                    List.of(id), 1)).rows().get(0);
                if (!SubagentRunStatus.isTerminal(r.status())) {
                    allTerminal = false;
                    break;
                }
            }
            if (allTerminal) {
                break;
            }
            Thread.sleep(20);
        }
        for (String id : runIds) {
            SubagentRunRow r = runner.await(new SubagentDispatcher.WaitRequest(TENANT, USER, THREAD,
                List.of(id), 1)).rows().get(0);
            assertEquals(SubagentRunStatus.CANCELLED, r.status(), "成员应全部取消: " + id);
            assertNotNull(r.teamRunId());
        }
        assertEquals(3, builder.streamed.get(), "排队中的第 4 位被取消后不能被空位拉起");
        assertTrue(builder.createdRuns.size() <= 4);
    }
}

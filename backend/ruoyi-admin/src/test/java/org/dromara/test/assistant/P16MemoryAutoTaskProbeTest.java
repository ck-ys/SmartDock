package org.dromara.test.assistant;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.model.AssistantMemoryAutoTask;
import com.smartdock.assistant.mapper.AssistantMemoryAutoTaskMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0-T16 探针（P1-3 自动记任务表真库）：并发认领原子性、同人只留 1 个等待位且新回合顶掉旧等待位、
 * 租约过期回收（次数没用完退回等待，用完放弃）。只在实验库跑（@Tag("p0probe")），
 * 本席（P1-乙）连不了库，只写不跑，由主代理在实验库执行。
 */
@Tag("p0probe")
@SpringBootTest
class P16MemoryAutoTaskProbeTest {

    private static final String TENANT = "p16probe";
    private static final Long USER_CONCURRENT = 16001L;
    private static final Long USER_FIVE_TURNS = 16002L;
    private static final Long USER_LEASE = 16003L;

    @Autowired
    AssistantMemoryAutoTaskMapper taskMapper;

    @AfterEach
    void cleanup() {
        taskMapper.purgeUser(TENANT, USER_CONCURRENT);
        taskMapper.purgeUser(TENANT, USER_FIVE_TURNS);
        taskMapper.purgeUser(TENANT, USER_LEASE);
    }

    private AssistantMemoryAutoTask newTask(Long userId, Long anchorMessageId, Date nextRunAt) {
        long now = System.currentTimeMillis();
        AssistantMemoryAutoTask t = new AssistantMemoryAutoTask();
        t.setId(IdWorker.getId());
        t.setTenantId(TENANT);
        t.setUserId(userId);
        t.setThreadId("p16-thread-" + userId);
        t.setRunId("p16-run-" + userId);
        t.setAnchorMessageId(anchorMessageId);
        t.setStatus("PENDING");
        t.setAttempts(0);
        t.setNextRunAt(nextRunAt);
        t.setModelId(null);
        t.setSavedCount(0);
        t.setCreateTime(new Date(now));
        t.setUpdateTime(new Date(now));
        return t;
    }

    private AssistantMemoryAutoTask latestPending(Long userId) {
        List<AssistantMemoryAutoTask> rows = taskMapper.listByUser(TENANT, userId, 50);
        for (AssistantMemoryAutoTask row : rows) {
            if ("PENDING".equals(row.getStatus())) {
                return row;
            }
        }
        return null;
    }

    @Test
    void concurrentClaimOnSameRowOnlyOneWins() throws Exception {
        long now = System.currentTimeMillis();
        taskMapper.upsertPending(newTask(USER_CONCURRENT, 160001L, new Date(now - 1_000L)));
        AssistantMemoryAutoTask pending = latestPending(USER_CONCURRENT);
        assertNotNull(pending, "应先落一条 PENDING 行");

        Date nowDate = new Date(now);
        Date lease = new Date(now + 60_000L);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<AssistantMemoryAutoTask>> futures = new ArrayList<>();
        for (String owner : List.of("p16-a", "p16-b")) {
            Callable<AssistantMemoryAutoTask> c = () -> {
                start.await(5, TimeUnit.SECONDS);
                return taskMapper.claim(pending.getId(), TENANT, USER_CONCURRENT, owner, lease, nowDate);
            };
            futures.add(pool.submit(c));
        }
        start.countDown();
        AssistantMemoryAutoTask r1 = futures.get(0).get(15, TimeUnit.SECONDS);
        AssistantMemoryAutoTask r2 = futures.get(1).get(15, TimeUnit.SECONDS);
        pool.shutdownNow();

        int winners = (r1 != null ? 1 : 0) + (r2 != null ? 1 : 0);
        assertEquals(1, winners, "两线程同时认领同一行，必须恰好一个成功");
        AssistantMemoryAutoTask winner = r1 != null ? r1 : r2;
        assertEquals("RUNNING", winner.getStatus());
        assertEquals(1, winner.getAttempts().intValue());
    }

    @Test
    void fiveTurnsSameUserLeavesOneRunningAndNewestPending() {
        long now = System.currentTimeMillis();
        Date nowDate = new Date(now);
        Date due = new Date(now - 1_000L);
        Date lease = new Date(now + 60_000L);

        taskMapper.upsertPending(newTask(USER_FIVE_TURNS, 1L, due));
        AssistantMemoryAutoTask first = latestPending(USER_FIVE_TURNS);
        assertNotNull(first);
        AssistantMemoryAutoTask running = taskMapper.claim(first.getId(), TENANT, USER_FIVE_TURNS,
            "p16-owner", lease, nowDate);
        assertNotNull(running, "第一轮应认领成功进入 RUNNING");

        for (long anchor = 2L; anchor <= 5L; anchor++) {
            taskMapper.upsertPending(newTask(USER_FIVE_TURNS, anchor, due));
        }

        List<AssistantMemoryAutoTask> rows = taskMapper.listByUser(TENANT, USER_FIVE_TURNS, 50);
        long runningCount = rows.stream().filter(r -> "RUNNING".equals(r.getStatus())).count();
        long pendingCount = rows.stream().filter(r -> "PENDING".equals(r.getStatus())).count();
        assertEquals(1L, runningCount, "同一人同时只许一个在跑");
        assertEquals(1L, pendingCount, "同一人只许一个等待位");
        AssistantMemoryAutoTask pending = latestPending(USER_FIVE_TURNS);
        assertNotNull(pending);
        assertEquals(5L, pending.getAnchorMessageId().longValue(), "等待位必须是最新一轮");
    }

    @Test
    void expiredLeaseRequeuesUntilAttemptsExhaustedThenAbandons() {
        long now = System.currentTimeMillis();
        Date due = new Date(now - 1_000L);
        taskMapper.upsertPending(newTask(USER_LEASE, 160099L, due));

        Date current = new Date(now);
        for (int attempt = 1; attempt <= 4; attempt++) {
            AssistantMemoryAutoTask pending = latestPending(USER_LEASE);
            assertNotNull(pending, "第 " + attempt + " 次尝试前应有 PENDING 行");
            Date pastLease = new Date(current.getTime() - 60_000L);
            AssistantMemoryAutoTask claimed = taskMapper.claim(pending.getId(), TENANT, USER_LEASE,
                "p16-lease", pastLease, current);
            assertNotNull(claimed, "第 " + attempt + " 次认领应成功");
            assertEquals(attempt, claimed.getAttempts().intValue());

            Date recoverAt = new Date(current.getTime() + 5_000L);
            Date retry1 = new Date(current.getTime() + 60_000L);
            Date retry2 = new Date(current.getTime() + 5 * 60_000L);
            Date retry3 = new Date(current.getTime() + 15 * 60_000L);
            int recovered = taskMapper.recoverExpired(recoverAt, 4, retry1, retry2, retry3);
            assertEquals(1, recovered, "租约过期回收应命中这一行");

            List<AssistantMemoryAutoTask> rows = taskMapper.listByUser(TENANT, USER_LEASE, 50);
            AssistantMemoryAutoTask after = rows.get(0);
            if (attempt < 4) {
                assertEquals("PENDING", after.getStatus(), "次数没用完应退回等待");
                assertNull(after.getLeaseOwner());
                assertTrue(after.getErrorMsg() != null && after.getErrorMsg().contains("LEASE_EXPIRED"));
                current = new Date(after.getNextRunAt().getTime() + 1_000L);
            } else {
                assertEquals("ABANDONED", after.getStatus(), "次数用完应标放弃");
            }
        }
    }
}

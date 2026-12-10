package com.smartdock.assistant.engine.runtime;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 后台脚本任务登记簿（运行环境与工具链板 v2.3「三层时钟」，2026-12-09）。
 *
 * <p>这里钉四件事：任务号只在本会话里查得到（别人的号查不到）、输出回流会刷新「最后一次输出时间」、
 * 末尾几行有上限、结束之后结果只能写一次且等待者一定被放行。</p>
 */
@Tag("local")
class ScriptJobRegistryTest {

    @AfterEach
    void clean() {
        ScriptJobRegistry.clearForTest();
    }

    @Test
    void aJobIsVisibleOnlyInsideItsOwnThread() {
        ScriptJobRegistry.Job job = ScriptJobRegistry.create("aaaaaaaaaaaa", "thread-a", "ls", 120);

        assertNotNull(ScriptJobRegistry.find("aaaaaaaaaaaa", "thread-a"));
        assertNull(ScriptJobRegistry.find("aaaaaaaaaaaa", "thread-b"), "别人的任务号查不到，也不告诉它存在");
        assertNull(ScriptJobRegistry.find("bbbbbbbbbbbb", "thread-a"), "没登记过的任务号查不到");
        assertNull(ScriptJobRegistry.find(null, "thread-a"));
        assertNull(ScriptJobRegistry.find("aaaaaaaaaaaa", null));
        assertTrue(job.isRunning());
    }

    @Test
    void outputRefreshesTheLastActivityTimeAndKeepsOnlyTheTail() {
        ScriptJobRegistry.Job job = ScriptJobRegistry.create("aaaaaaaaaaaa", "thread-a", "ls", 120);
        long before = job.lastOutputAt();

        job.onStdout("hello");

        assertTrue(job.outputObserved(), "有输出＝能判空闲");
        assertTrue(job.lastOutputAt() >= before);
        assertEquals("hello", job.stdoutTail());

        job.onStdout("x".repeat(ScriptJobRegistry.TAIL_CHARS + 50));

        assertEquals(ScriptJobRegistry.TAIL_CHARS, job.stdoutTail().length(), "末尾输出有上限，不能把登记簿撑爆");
        assertTrue(job.stdoutTail().endsWith("x"), "留下的是最后那一段");
    }

    @Test
    void finishIsOneShotAndWakesTheWaiters() throws Exception {
        ScriptJobRegistry.Job job = ScriptJobRegistry.create("aaaaaaaaaaaa", "thread-a", "ls", 120);
        Thread waiter = new Thread(() -> {
            assertTrue(job.awaitDone(5000), "结束要放行等待者");
        });
        waiter.start();
        Thread.sleep(100);

        job.finish("{\"ok\":true}");
        job.finish("{\"ok\":false}");

        waiter.join(2000);
        assertFalse(waiter.isAlive(), "等待者要醒");
        assertFalse(job.isRunning());
        assertEquals("{\"ok\":true}", job.resultJson(), "结果只认第一份");
        assertEquals(0, job.idleSeconds(System.currentTimeMillis()), "结束的任务不再算空闲");
        assertTrue(job.elapsedSeconds(System.currentTimeMillis()) >= 0);
    }

    @Test
    void anUnfinishedJobKeepsWaitingUntilTheDeadline() {
        ScriptJobRegistry.Job job = ScriptJobRegistry.create("aaaaaaaaaaaa", "thread-a", "ls", 120);

        long started = System.currentTimeMillis();
        boolean done = job.awaitDone(120);

        assertFalse(done, "没结束就是等不到");
        assertTrue(System.currentTimeMillis() - started >= 100, "确实等到了期限");
        assertTrue(job.elapsedSeconds(System.currentTimeMillis()) >= 0);
    }

    @Test
    void sizeIsReadableForTestsAndClearEmptiesIt() {
        ScriptJobRegistry.create("aaaaaaaaaaaa", "thread-a", "ls", 120);
        ScriptJobRegistry.create("bbbbbbbbbbbb", "thread-a", "ls", 120);
        assertEquals(2, ScriptJobRegistry.sizeForTest());

        ScriptJobRegistry.clearForTest();
        assertEquals(0, ScriptJobRegistry.sizeForTest());
    }

    /**
     * Q6-1（2026-12-10）：登记 / 收尾要通知落库口；内存里没有时按任务号 + 会话从库里读回。
     * 这里用假持久化口，不连库。
     */
    @Test
    void createAndFinishNotifyThePersisterAndFindFallsBackToIt() {
        java.util.List<String> calls = new java.util.ArrayList<>();
        java.util.concurrent.atomic.AtomicReference<ScriptJobRegistry.Job> created =
            new java.util.concurrent.atomic.AtomicReference<>();
        ScriptJobRegistry.Persister fake = new ScriptJobRegistry.Persister() {
            @Override
            public void created(ScriptJobRegistry.Job job) {
                created.set(job);
                calls.add("created:" + job.jobId());
            }

            @Override
            public void finished(ScriptJobRegistry.Job job) {
                calls.add("finished:" + job.jobId());
            }

            @Override
            public ScriptJobRegistry.Job load(String jobId, String threadId) {
                calls.add("load:" + jobId);
                return ScriptJobRegistry.Job.restored("000000", 7L, jobId, threadId, "ls", 120,
                    System.currentTimeMillis() - 5000, System.currentTimeMillis() - 1000,
                    System.currentTimeMillis(), "", "", "{\"ok\":true}", false, false);
            }
        };
        ScriptJobRegistry.installPersister(fake);
        try {
            ScriptJobRegistry.Job job = ScriptJobRegistry.create("aaaaaaaaaaaa", "000000", 7L,
                "thread-a", "ls", 120);
            assertEquals("000000", created.get().tenantId(), "租户要带下去");
            assertEquals(7L, created.get().userId(), "用户要带下去");

            job.finish("{\"ok\":true}");

            ScriptJobRegistry.clearForTest();
            ScriptJobRegistry.Job restored = ScriptJobRegistry.find("aaaaaaaaaaaa", "thread-a");

            assertNotNull(restored, "内存里没有就按任务号从库里读回");
            assertFalse(restored.isRunning(), "读回的是已结束任务");
            assertTrue(restored.resultJson().contains("\"ok\":true"), restored.resultJson());
            assertTrue(calls.contains("created:aaaaaaaaaaaa"));
            assertTrue(calls.contains("finished:aaaaaaaaaaaa"));
            assertTrue(calls.contains("load:aaaaaaaaaaaa"));
        } finally {
            ScriptJobRegistry.installPersister(null);
        }
    }
}

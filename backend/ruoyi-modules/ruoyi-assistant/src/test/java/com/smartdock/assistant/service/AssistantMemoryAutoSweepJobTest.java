package com.smartdock.assistant.service;

import com.baomidou.lock.annotation.Lock4j;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/**
 * 自动记补扫 job（P1-4）：@Scheduled 只投递到本 job 专用单线程 daemon 执行器，
 * 不在共享调度线程上同步跑长模型调用；分布式锁包住真正的扫描执行而不是投递。
 */
@Tag("local")
class AssistantMemoryAutoSweepJobTest {

    private final AssistantMemoryAutoService memoryAutoService = mock(AssistantMemoryAutoService.class);
    private final AssistantMemoryAutoSweepJob job = new AssistantMemoryAutoSweepJob(memoryAutoService);

    private static void shutdownWorker(AssistantMemoryAutoSweepJob target) {
        try {
            Object worker = ReflectionTestUtils.getField(target, "worker");
            if (worker instanceof ExecutorService es) {
                es.shutdownNow();
            }
        } catch (Exception ignore) {
            // 旧实现没有 worker 字段：红测阶段忽略
        }
    }

    @Test
    void scheduledScanReturnsImmediatelyAndRunsSweepOnDedicatedDaemonWorker() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> threadName = new AtomicReference<>();
        AtomicBoolean daemon = new AtomicBoolean();
        doAnswer(inv -> {
            Thread t = Thread.currentThread();
            threadName.set(t.getName());
            daemon.set(t.isDaemon());
            started.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(memoryAutoService).sweepOnce();

        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            Future<?> future = caller.submit(job::scan);
            assertThat(started.await(5, TimeUnit.SECONDS)).as("sweepOnce 应被调用").isTrue();
            // 新语义：调度线程只投递，sweepOnce 还卡着时 scan() 必须已经返回
            future.get(1, TimeUnit.SECONDS);
            assertThat(threadName.get()).isEqualTo("assistant-memory-auto-sweep");
            assertThat(daemon.get()).isTrue();
        } finally {
            release.countDown();
            caller.shutdownNow();
            shutdownWorker(job);
        }
        verify(memoryAutoService).sweepOnce();
    }

    @Test
    void sweepFailureOnWorkerDoesNotEscapeScan() {
        doThrow(new RuntimeException("boom")).when(memoryAutoService).sweepOnce();

        assertDoesNotThrow(job::scan);

        verify(memoryAutoService, timeout(2000)).sweepOnce();
        shutdownWorker(job);
    }

    @Test
    void scanGoesThroughSelfProxySoLockAppliesOnWorker() {
        AssistantMemoryAutoSweepJob self = mock(AssistantMemoryAutoSweepJob.class);
        ReflectionTestUtils.setField(job, "self", self);
        job.setWorkerForTest(Runnable::run);

        job.scan();

        verify(self).scanLocked();
        verify(memoryAutoService, never()).sweepOnce();
        shutdownWorker(job);
    }

    @Test
    void annotationsPinScheduleAndLockWrapsExecutionNotSubmission() throws Exception {
        Method scan = AssistantMemoryAutoSweepJob.class.getMethod("scan");
        Scheduled scheduled = scan.getAnnotation(Scheduled.class);
        assertThat(scheduled).as("补扫必须挂 @Scheduled").isNotNull();
        assertThat(scheduled.fixedDelay()).isEqualTo(30_000L);
        assertThat(scheduled.initialDelay()).isEqualTo(15_000L);
        assertThat(scan.getAnnotation(Lock4j.class))
            .as("锁不能只包投递：投递方法本身不挂 @Lock4j").isNull();

        Method locked = AssistantMemoryAutoSweepJob.class.getMethod("scanLocked");
        Lock4j lock = locked.getAnnotation(Lock4j.class);
        assertThat(lock).as("多实例同时刻只扫一次").isNotNull();
        assertThat(lock.name()).isEqualTo("assistant-memory-auto-sweep");
        assertThat(lock.keys()).containsExactly("'assistant-memory-auto-sweep'");
    }
}

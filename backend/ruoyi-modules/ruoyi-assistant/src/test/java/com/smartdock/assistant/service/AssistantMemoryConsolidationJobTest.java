package com.smartdock.assistant.service;

import com.baomidou.lock.annotation.Lock4j;
import com.baomidou.lock.exception.LockFailureException;
import com.smartdock.assistant.mapper.AssistantMemoryConsolidationBatchMapper;
import com.smartdock.assistant.mapper.AssistantMemoryConsolidationBatchMapper.ConsolidationCandidate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 自动整理扫描 job（P3-2）：候选 SQL 参数（最多 20 人 / 生产不带租户过滤）、单人失败不影响其它人、
 * 锁键与调度注解钉住、启动首扫失败不阻断启动。用假 service + 假 mapper，不起 Spring。
 */
@Tag("local")
class AssistantMemoryConsolidationJobTest {

    private final AssistantMemoryConsolidationService service =
        mock(AssistantMemoryConsolidationService.class);
    private final AssistantMemoryConsolidationBatchMapper batchMapper =
        mock(AssistantMemoryConsolidationBatchMapper.class);
    private final AssistantMemoryConsolidationJob job =
        new AssistantMemoryConsolidationJob(service, batchMapper);

    @BeforeEach
    void setUp() {
        // 既有用例验证扫描逻辑本身：用直接执行器同步跑；并发/线程隔离用例另建默认 worker 的 job
        job.setWorkerForTest(Runnable::run);
    }

    private static ConsolidationCandidate candidate(String tenantId, Long userId, String reason) {
        ConsolidationCandidate c = new ConsolidationCandidate();
        c.setTenantId(tenantId);
        c.setUserId(userId);
        c.setTriggerReason(reason);
        return c;
    }

    @Test
    void scanProcessesEveryCandidateWithReasonAndAsksForAtMostTwenty() {
        when(batchMapper.listCandidates(20, null)).thenReturn(List.of(
            candidate("t1", 1L, "COUNT_40"),
            candidate("t1", 2L, "DAILY_5"),
            candidate("t2", 3L, "COUNT_40")));

        job.scan();

        verify(batchMapper).listCandidates(20, null);
        verify(service).consolidate("t1", 1L, "COUNT_40");
        verify(service).consolidate("t1", 2L, "DAILY_5");
        verify(service).consolidate("t2", 3L, "COUNT_40");
    }

    @Test
    void singleCandidateFailureDoesNotStopTheRest() {
        when(batchMapper.listCandidates(20, null)).thenReturn(List.of(
            candidate("t1", 1L, "COUNT_40"),
            candidate("t1", 2L, "DAILY_5")));
        doThrow(new RuntimeException("boom")).when(service).consolidate("t1", 1L, "COUNT_40");

        assertDoesNotThrow(job::scan);

        verify(service).consolidate("t1", 2L, "DAILY_5");
    }

    @Test
    void lockHeldForOneUserSkipsOnlyThatUser() {
        when(batchMapper.listCandidates(20, null)).thenReturn(List.of(
            candidate("t1", 1L, "COUNT_40"),
            candidate("t1", 2L, "DAILY_5")));
        doThrow(new LockFailureException("busy")).when(service).consolidate("t1", 1L, "COUNT_40");

        assertDoesNotThrow(job::scan);

        verify(service).consolidate("t1", 2L, "DAILY_5");
    }

    @Test
    void scanFailureIsSwallowedForNextRound() {
        when(batchMapper.listCandidates(anyInt(), isNull())).thenThrow(new RuntimeException("db down"));

        assertDoesNotThrow(job::scan);
        verify(service, never()).consolidate(anyString(), eq(1L), anyString());
    }

    @Test
    void startupListenerRunsOnceAndSwallowsFailure() {
        when(batchMapper.listCandidates(20, null)).thenReturn(List.of(
            candidate("t1", 1L, "COUNT_40")));

        job.scanOnStartup();
        verify(service).consolidate("t1", 1L, "COUNT_40");

        AssistantMemoryConsolidationService failing =
            mock(AssistantMemoryConsolidationService.class);
        when(batchMapper.listCandidates(anyInt(), isNull())).thenThrow(new RuntimeException("db down"));
        AssistantMemoryConsolidationJob failingJob = new AssistantMemoryConsolidationJob(failing, batchMapper);
        failingJob.setWorkerForTest(Runnable::run);
        assertDoesNotThrow(failingJob::scanOnStartup);
    }

    @Test
    void startupScanCanBeTurnedOffBySwitch() {
        AssistantMemoryConsolidationJob offJob = new AssistantMemoryConsolidationJob(service, batchMapper);
        offJob.setWorkerForTest(Runnable::run);
        ReflectionTestUtils.setField(offJob, "startupScan", false);

        offJob.scanOnStartup();

        verify(batchMapper, never()).listCandidates(anyInt(), any());
        verify(service, never()).consolidate(anyString(), eq(1L), anyString());
    }

    @Test
    void scanReclaimsStalePlannedBatchesBeforeSelectingCandidates() {
        when(batchMapper.listCandidates(20, null)).thenReturn(List.of());

        job.scan();

        ArgumentCaptor<Date> cutoff = ArgumentCaptor.forClass(Date.class);
        ArgumentCaptor<Date> now = ArgumentCaptor.forClass(Date.class);
        verify(batchMapper).recoverStalePlanned(cutoff.capture(), now.capture());
        assertThat(now.getValue().getTime() - cutoff.getValue().getTime())
            .isEqualTo(15 * 60_000L);
    }

    @Test
    void startupScanGoesThroughSelfProxySoLockApplies() {
        AssistantMemoryConsolidationJob self = mock(AssistantMemoryConsolidationJob.class);
        ReflectionTestUtils.setField(job, "self", self);

        job.scanOnStartup();

        verify(self).scanLocked();
        verify(batchMapper, never()).listCandidates(anyInt(), any());
    }

    @Test
    void scheduledScanAlsoGoesThroughSelfProxySoLockApplies() {
        AssistantMemoryConsolidationJob self = mock(AssistantMemoryConsolidationJob.class);
        ReflectionTestUtils.setField(job, "self", self);

        job.scan();

        verify(self).scanLocked();
        verify(batchMapper, never()).listCandidates(anyInt(), any());
    }

    private static void shutdownWorker(AssistantMemoryConsolidationJob target) {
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
    void scheduledScanReturnsImmediatelyAndRunsScanOnDedicatedDaemonWorker() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> workerName = new AtomicReference<>();
        AtomicBoolean workerDaemon = new AtomicBoolean();
        when(batchMapper.listCandidates(anyInt(), isNull())).thenAnswer(inv -> {
            Thread t = Thread.currentThread();
            workerName.set(t.getName());
            workerDaemon.set(t.isDaemon());
            started.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return List.of();
        });

        AssistantMemoryConsolidationJob asyncJob = new AssistantMemoryConsolidationJob(service, batchMapper);
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            Future<?> future = caller.submit(asyncJob::scan);
            assertThat(started.await(5, TimeUnit.SECONDS)).as("扫描应被调用").isTrue();
            // 新语义：@Scheduled 方法只投递，扫描还卡着时 scan() 必须已经返回
            future.get(1, TimeUnit.SECONDS);
            assertThat(workerName.get()).isEqualTo("assistant-memory-consolidate");
            assertThat(workerDaemon.get()).isTrue();
        } finally {
            release.countDown();
            caller.shutdownNow();
            shutdownWorker(asyncJob);
        }
    }

    @Test
    void startupScanReturnsImmediatelyWithoutBlockingApplicationReadyThread() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> workerName = new AtomicReference<>();
        AtomicBoolean workerDaemon = new AtomicBoolean();
        when(batchMapper.listCandidates(anyInt(), isNull())).thenAnswer(inv -> {
            Thread t = Thread.currentThread();
            workerName.set(t.getName());
            workerDaemon.set(t.isDaemon());
            started.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return List.of();
        });

        AssistantMemoryConsolidationJob asyncJob = new AssistantMemoryConsolidationJob(service, batchMapper);
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            Future<?> future = caller.submit(asyncJob::scanOnStartup);
            assertThat(started.await(5, TimeUnit.SECONDS)).as("启动首扫应被调用").isTrue();
            future.get(1, TimeUnit.SECONDS);
            assertThat(workerName.get()).isEqualTo("assistant-memory-consolidate");
            assertThat(workerDaemon.get()).isTrue();
        } finally {
            release.countDown();
            caller.shutdownNow();
            shutdownWorker(asyncJob);
        }
    }

    @Test
    void annotationsPinScheduleAndLockKeys() throws Exception {
        Method scan = AssistantMemoryConsolidationJob.class.getMethod("scan");
        Scheduled scheduled = scan.getAnnotation(Scheduled.class);
        assertThat(scheduled).as("整理扫描必须挂 @Scheduled").isNotNull();
        assertThat(scheduled.fixedDelay()).isEqualTo(10 * 60_000L);
        assertThat(scan.getAnnotation(Lock4j.class))
            .as("锁不能只包投递：投递方法本身不挂 @Lock4j").isNull();

        Method scanLocked = AssistantMemoryConsolidationJob.class.getMethod("scanLocked");
        Lock4j scanLock = scanLocked.getAnnotation(Lock4j.class);
        assertThat(scanLock).as("多实例同一时刻只扫一次").isNotNull();
        assertThat(scanLock.name()).isEqualTo("assistant-memory-consolidate");
        assertThat(scanLock.keys()).containsExactly("'assistant-memory-consolidate'");

        Method startup = AssistantMemoryConsolidationJob.class.getMethod("scanOnStartup");
        EventListener listener = startup.getAnnotation(EventListener.class);
        assertThat(listener).as("启动即先扫一次").isNotNull();
        assertThat(listener.value()).containsExactly(ApplicationReadyEvent.class);

        // 同一人同一时刻只许一个整理在跑：独立用户锁名 + SpEL 键 + 拿不到锁不等待直接失败
        Method consolidate = AssistantMemoryConsolidationService.class.getMethod(
            "consolidate", String.class, Long.class, String.class);
        Lock4j userLock = consolidate.getAnnotation(Lock4j.class);
        assertThat(userLock).as("整理执行必须挂用户级锁").isNotNull();
        assertThat(userLock.name()).isEqualTo("assistant-memory-consolidate-user");
        assertThat(userLock.keys()).containsExactly("#tenantId + ':' + #userId");
        assertThat(userLock.acquireTimeout()).isEqualTo(0L);
    }
}

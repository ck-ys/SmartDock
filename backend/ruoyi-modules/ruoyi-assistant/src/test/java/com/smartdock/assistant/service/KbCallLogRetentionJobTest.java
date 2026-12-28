package com.smartdock.assistant.service;

import com.baomidou.lock.annotation.Lock4j;
import com.smartdock.assistant.domain.model.KbCallLog;
import com.smartdock.assistant.mapper.KbCallLogMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 知识库检索日志保留期清理单测：89 天留 / 91 天删 / 恰好 90 天留、跨租户都删、
 * 分批循环与 100 轮封顶、异常不抛出、cron 与锁注解契约。
 */
@Tag("local")
class KbCallLogRetentionJobTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 28, 3, 50);
    private static final LocalDateTime CUTOFF = NOW.minusDays(90);

    private static KbCallLog row(long id, String tenantId, int daysAgo) {
        KbCallLog log = new KbCallLog();
        log.setId(id);
        log.setTenantId(tenantId);
        log.setCreateTime(NOW.minusDays(daysAgo));
        return log;
    }

    @Test
    void deletesOnlyRowsOlderThan90DaysAcrossTenants() {
        KbCallLogMapper mapper = mock(KbCallLogMapper.class);
        List<KbCallLog> db = new ArrayList<>(List.of(
            row(1L, "t1", 89),
            row(2L, "t1", 90),
            row(3L, "t1", 91),
            row(4L, "t2", 91),
            row(5L, "t2", 120)));
        when(mapper.deleteBefore(any(LocalDateTime.class), anyInt())).thenAnswer(inv -> {
            LocalDateTime cutoff = inv.getArgument(0);
            int limit = inv.getArgument(1);
            List<KbCallLog> victims = db.stream()
                .filter(r -> r.getCreateTime().isBefore(cutoff))
                .sorted(Comparator.comparing(KbCallLog::getId))
                .limit(limit)
                .toList();
            db.removeAll(victims);
            return victims.size();
        });
        KbCallLogRetentionJob job = new KbCallLogRetentionJob(mapper);

        int deleted = job.cleanup(NOW);

        assertThat(deleted).isEqualTo(3);
        assertThat(db).extracting(KbCallLog::getId).containsExactly(1L, 2L);
        verify(mapper).deleteBefore(CUTOFF, 10000);
    }

    @Test
    void loopsBatchesUntilPartialBatch() {
        KbCallLogMapper mapper = mock(KbCallLogMapper.class);
        when(mapper.deleteBefore(any(LocalDateTime.class), eq(10000))).thenReturn(10000, 10000, 3);
        KbCallLogRetentionJob job = new KbCallLogRetentionJob(mapper);

        int deleted = job.cleanup(NOW);

        assertThat(deleted).isEqualTo(20003);
        verify(mapper, times(3)).deleteBefore(CUTOFF, 10000);
    }

    @Test
    void capsAtOneHundredRounds() {
        KbCallLogMapper mapper = mock(KbCallLogMapper.class);
        when(mapper.deleteBefore(any(LocalDateTime.class), eq(10000))).thenReturn(10000);
        KbCallLogRetentionJob job = new KbCallLogRetentionJob(mapper);

        int deleted = job.cleanup(NOW);

        assertThat(deleted).isEqualTo(1_000_000);
        verify(mapper, times(100)).deleteBefore(CUTOFF, 10000);
    }

    @Test
    void exceptionIsLoggedAndNotRethrown() {
        KbCallLogMapper mapper = mock(KbCallLogMapper.class);
        when(mapper.deleteBefore(any(LocalDateTime.class), anyInt()))
            .thenThrow(new IllegalStateException("db down"));
        KbCallLogRetentionJob job = new KbCallLogRetentionJob(mapper);

        assertThatCode(() -> job.cleanup(NOW)).doesNotThrowAnyException();
        verify(mapper).deleteBefore(CUTOFF, 10000);
        assertThatCode(job::sweepExpiredCallLogs).doesNotThrowAnyException();
    }

    @Test
    void scheduledCronAndMethodContract() throws Exception {
        Method sweep = KbCallLogRetentionJob.class.getMethod("sweepExpiredCallLogs");
        Scheduled scheduled = sweep.getAnnotation(Scheduled.class);
        assertThat(scheduled).isNotNull();
        assertThat(scheduled.cron()).isEqualTo("0 50 3 * * ?");
        Lock4j lock = sweep.getAnnotation(Lock4j.class);
        assertThat(lock).as("多实例同时刻只跑一次，必须挂 @Lock4j").isNotNull();
        assertThat(lock.name()).isEqualTo("assistant-kb-call-log-sweep");
        assertThat(lock.keys()).containsExactly("'assistant-kb-call-log-sweep'");
    }
}

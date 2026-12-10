package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantScriptJob;
import com.smartdock.assistant.engine.runtime.ScriptJobRegistry;
import com.smartdock.assistant.mapper.AssistantScriptJobMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q6-1（2026-12-10）：任务登记落库与重启读回。
 *
 * <p>不连库：mapper 用假件。这里钉四件事——启动时把 running 收成中断、登记时带租户 / 用户、
 * 结果按任务号更新、读回 running 行时给出「重启过」的实话而不是当成还能跑。</p>
 */
@Tag("local")
class AssistantScriptJobPersisterTest {

    private final AssistantScriptJobMapper mapper = mock(AssistantScriptJobMapper.class);

    @AfterEach
    void uninstall() {
        ScriptJobRegistry.installPersister(null);
        ScriptJobRegistry.clearForTest();
    }

    @Test
    void installMarksPreviousRunningJobsAsInterrupted() {
        AssistantScriptJobPersister persister = new AssistantScriptJobPersister(mapper);
        when(mapper.failAllRunning(anyString())).thenReturn(2);

        persister.install();

        verify(mapper).failAllRunning(AssistantScriptJobPersister.INTERRUPTED_JSON);
        assertEquals(persister, ScriptJobRegistry.persister(), "启动就装上落库口");
    }

    @Test
    void createdWritesTenantAndUserAndTruncatesTheCommand() {
        AssistantScriptJobPersister persister = new AssistantScriptJobPersister(mapper);
        ScriptJobRegistry.installPersister(persister);
        String longCommand = "python3 " + "x".repeat(3000);

        ScriptJobRegistry.create("aaaaaaaaaaaa", "000000", 7L, "thread-a", longCommand, 120);

        org.mockito.ArgumentCaptor<AssistantScriptJob> cap =
            org.mockito.ArgumentCaptor.forClass(AssistantScriptJob.class);
        verify(mapper).insertOne(cap.capture());
        AssistantScriptJob row = cap.getValue();
        assertEquals("000000", row.getTenantId());
        assertEquals(7L, row.getUserId());
        assertEquals("thread-a", row.getThreadId());
        assertEquals("aaaaaaaaaaaa", row.getJobId());
        assertTrue(row.getCommand().length() <= AssistantScriptJobPersister.COMMAND_MAX + 1, "脚本原文要截断");
        assertTrue(row.getCommand().endsWith("…"));
        assertEquals(ScriptJobRegistry.STATUS_RUNNING, row.getStatus());
    }

    @Test
    void finishUpdatesTheRowWithTheResult() {
        AssistantScriptJobPersister persister = new AssistantScriptJobPersister(mapper);
        ScriptJobRegistry.installPersister(persister);
        ScriptJobRegistry.Job job = ScriptJobRegistry.create("aaaaaaaaaaaa", "000000", 7L, "thread-a", "ls", 120);

        job.finish("{\"ok\":true}");

        verify(mapper).finish(eq("aaaaaaaaaaaa"), eq("{\"ok\":true}"), eq(""), eq(""),
            eq(false), eq(false), any(LocalDateTime.class));
    }

    @Test
    void loadingARunningRowSaysTheBackendRestartedInsteadOfPretendingItStillRuns() {
        AssistantScriptJobPersister persister = new AssistantScriptJobPersister(mapper);
        AssistantScriptJob row = new AssistantScriptJob();
        row.setTenantId("000000");
        row.setUserId(7L);
        row.setThreadId("thread-a");
        row.setJobId("aaaaaaaaaaaa");
        row.setCommand("ls");
        row.setTimeoutSeconds(120);
        row.setStatus(ScriptJobRegistry.STATUS_RUNNING);
        row.setStartedAt(LocalDateTime.now().minusMinutes(1));
        when(mapper.selectByJobAndThread("aaaaaaaaaaaa", "thread-a")).thenReturn(row);

        ScriptJobRegistry.Job restored = persister.load("aaaaaaaaaaaa", "thread-a");

        assertNotNull(restored);
        assertFalse(restored.isRunning(), "重启后没人推进，不能当成还在跑");
        assertTrue(restored.resultJson().contains("INTERRUPTED"), restored.resultJson());
        assertTrue(restored.resultJson().contains("后端重启过"), restored.resultJson());
    }

    @Test
    void loadingAFinishedRowReturnsTheStoredResult() {
        AssistantScriptJobPersister persister = new AssistantScriptJobPersister(mapper);
        AssistantScriptJob row = new AssistantScriptJob();
        row.setTenantId("000000");
        row.setUserId(7L);
        row.setThreadId("thread-a");
        row.setJobId("aaaaaaaaaaaa");
        row.setCommand("ls");
        row.setTimeoutSeconds(120);
        row.setStatus(ScriptJobRegistry.STATUS_FINISHED);
        row.setResultJson("{\"ok\":true,\"exitCode\":0}");
        row.setStartedAt(LocalDateTime.now().minusMinutes(2));
        row.setFinishedAt(LocalDateTime.now().minusMinutes(1));
        when(mapper.selectByJobAndThread("aaaaaaaaaaaa", "thread-a")).thenReturn(row);

        ScriptJobRegistry.Job restored = persister.load("aaaaaaaaaaaa", "thread-a");

        assertEquals("{\"ok\":true,\"exitCode\":0}", restored.resultJson(), "结束的照原样给结果");
        assertFalse(restored.isRunning());
    }

    @Test
    void pruneDeletesOnlyFinishedRowsOlderThanTheRetentionWindow() {
        AssistantScriptJobPersister persister = new AssistantScriptJobPersister(mapper);
        when(mapper.deleteFinishedBefore(any(LocalDateTime.class))).thenReturn(3);

        persister.pruneFinished();

        org.mockito.ArgumentCaptor<LocalDateTime> cutoff = org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
        verify(mapper).deleteFinishedBefore(cutoff.capture());
        long days = Math.round(java.time.Duration.between(cutoff.getValue(), LocalDateTime.now()).toMillis()
            / 86_400_000.0);
        assertEquals(AssistantScriptJobPersister.RETAIN_DAYS, days, "保留期就是 7 天");
    }
}

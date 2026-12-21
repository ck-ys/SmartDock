package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.RetentionCleanupBo;
import com.smartdock.assistant.domain.vo.CleanupReportVo;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q20-1 个人内容清除：类别归一、清理报告落库（操作人/文件数/取消自动化/保留截止）、
 * 框架会话提交后清理与文件清理失败兜底。
 */
@Tag("local")
class PersonalDataCleanupServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    @TempDir
    Path tmp;

    private final PurgeService purge = mock(PurgeService.class);
    private final CleanupReportService report = mock(CleanupReportService.class);
    private final WorkspaceManager workspaceManager = mock(WorkspaceManager.class);
    private final WorkspaceTrashLedger trashLedger = mock(WorkspaceTrashLedger.class);
    private final PersonalDataCleanupService service =
        new PersonalDataCleanupService(purge, report, workspaceManager, trashLedger);

    private static PurgeService.CleanupCounts counts(int automations) {
        return new PurgeService.CleanupCounts("PERSONAL+AUDIT_ANON",
            1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, automations, 12, 0, 0);
    }

    private static CleanupReportVo vo() {
        CleanupReportVo v = new CleanupReportVo();
        v.setId(99L);
        v.setMode("PERSONAL+AUDIT_ANON");
        return v;
    }

    @Test
    void 本人清除_默认清全部个人类别_记录本人为操作人且取消数取automation数() {
        PurgeService.CleanupCounts c = counts(4);
        when(workspaceManager.getWorkspace()).thenReturn(tmp);
        when(purge.purgePersonal(eq(TENANT), eq(USER), anySet())).thenReturn(c);
        when(report.countsJson(c)).thenReturn("{\"automation\":4}");
        when(report.recordReport(eq(TENANT), eq(USER), eq(USER), eq("PERSONAL+AUDIT_ANON"),
            eq("{\"automation\":4}"), eq(0), eq(0), eq(4), any(Date.class))).thenReturn(vo());

        CleanupReportVo out = service.cleanup(TENANT, USER, null);

        assertThat(out).isNotNull();
        ArgumentCaptor<Set<String>> chosen = ArgumentCaptor.forClass(Set.class);
        verify(purge).purgePersonal(eq(TENANT), eq(USER), chosen.capture());
        assertThat(chosen.getValue()).containsExactlyInAnyOrderElementsOf(
            PersonalDataCleanupService.PERSONAL_CATEGORIES);
        ArgumentCaptor<Date> until = ArgumentCaptor.forClass(Date.class);
        verify(report).recordReport(eq(TENANT), eq(USER), eq(USER), eq("PERSONAL+AUDIT_ANON"),
            eq("{\"automation\":4}"), eq(0), eq(0), eq(4), until.capture());
        long expected = System.currentTimeMillis() + 3L * 365L * 24L * 3600L * 1000L;
        assertThat(Math.abs(until.getValue().getTime() - expected)).isLessThan(120_000L);
        // 无事务同步上下文时立即清框架会话
        verify(purge).purgeAgentscopeSessions(TENANT, USER);
    }

    @Test
    void 管理员代清_记录requestedBy操作人_按选择类别与工作区文件并返回总数() throws Exception {
        RetentionCleanupBo bo = new RetentionCleanupBo();
        bo.setCategories(List.of("conversations", "attachments"));
        PurgeService.CleanupCounts c = counts(4);
        Path sessionDir = WorkspacePaths.sessionDir(tmp, TENANT, USER, "th-1");
        Files.createDirectories(sessionDir);
        Files.writeString(sessionDir.resolve("a.txt"), "a");
        Files.writeString(sessionDir.resolve("b.txt"), "b");
        when(workspaceManager.getWorkspace()).thenReturn(tmp);
        when(purge.purgePersonal(eq(TENANT), eq(USER), anySet())).thenReturn(c);
        when(report.countsJson(c)).thenReturn("{\"automation\":4}");
        when(report.recordReport(eq(TENANT), eq(USER), eq(99L), eq("PERSONAL+AUDIT_ANON"),
            eq("{\"automation\":4}"), eq(2), eq(0), eq(4), any(Date.class))).thenReturn(vo());

        PersonalDataCleanupService.CleanupOutcome outcome =
            service.cleanupAsOutcome(TENANT, USER, 99L, bo);

        assertThat(outcome.report().getId()).isEqualTo(99L);
        assertThat(outcome.total()).isEqualTo(c.total());
        verify(report).recordReport(eq(TENANT), eq(USER), eq(99L), eq("PERSONAL+AUDIT_ANON"),
            eq("{\"automation\":4}"), eq(2), eq(0), eq(4), any(Date.class));
        verify(purge).purgeAgentscopeSessions(TENANT, USER);
    }

    @Test
    void 管理员代清_回收站物理文件与台账一并清除并计入文件数() throws Exception {
        RetentionCleanupBo bo = new RetentionCleanupBo();
        bo.setCategories(List.of("conversations"));
        PurgeService.CleanupCounts c = counts(0);
        Path trash = WorkspacePaths.userTrashRoot(tmp, TENANT, USER).resolve("th-1/k");
        Files.createDirectories(trash);
        Files.writeString(trash.resolve("a.txt"), "a");
        when(workspaceManager.getWorkspace()).thenReturn(tmp);
        when(purge.purgePersonal(eq(TENANT), eq(USER), anySet())).thenReturn(c);
        when(report.countsJson(c)).thenReturn("{\"automation\":0}");
        when(report.recordReport(eq(TENANT), eq(USER), eq(USER), eq("PERSONAL+AUDIT_ANON"),
            eq("{\"automation\":0}"), eq(1), eq(0), eq(0), any(Date.class))).thenReturn(vo());

        CleanupReportVo out = service.cleanup(TENANT, USER, bo);

        assertThat(out).isNotNull();
        verify(report).recordReport(eq(TENANT), eq(USER), eq(USER), eq("PERSONAL+AUDIT_ANON"),
            eq("{\"automation\":0}"), eq(1), eq(0), eq(0), any(Date.class));
        assertThat(Files.exists(WorkspacePaths.userTrashRoot(tmp, TENANT, USER))).isFalse();
        verify(trashLedger).deleteByUser(TENANT, USER);
    }

    @Test
    void 管理员代清cleanupAs_同样记录指定操作人() {
        PurgeService.CleanupCounts c = counts(0);
        when(workspaceManager.getWorkspace()).thenReturn(tmp);
        when(purge.purgePersonal(eq(TENANT), eq(USER), anySet())).thenReturn(c);
        when(report.countsJson(c)).thenReturn("{}");
        when(report.recordReport(eq(TENANT), eq(USER), eq(55L), anyString(), anyString(),
            anyInt(), anyInt(), anyInt(), any(Date.class))).thenReturn(vo());

        RetentionCleanupBo bo = new RetentionCleanupBo();
        bo.setCategories(List.of("memory"));
        service.cleanupAs(TENANT, USER, 55L, bo);

        ArgumentCaptor<Set<String>> chosen = ArgumentCaptor.forClass(Set.class);
        verify(purge).purgePersonal(eq(TENANT), eq(USER), chosen.capture());
        assertThat(chosen.getValue()).containsExactly("memory");
        verify(workspaceManager, never()).getWorkspace();
        verify(report).recordReport(eq(TENANT), eq(USER), eq(55L), anyString(), anyString(),
            eq(0), eq(0), eq(0), any(Date.class));
    }

    @Test
    void 文件清理抛异常_兜底0文件但报告仍落库() {
        PurgeService.CleanupCounts c = counts(1);
        when(workspaceManager.getWorkspace()).thenThrow(new IllegalStateException("disk broken"));
        when(purge.purgePersonal(eq(TENANT), eq(USER), anySet())).thenReturn(c);
        when(report.countsJson(c)).thenReturn("{}");
        when(report.recordReport(eq(TENANT), eq(USER), eq(USER), anyString(), anyString(),
            anyInt(), anyInt(), anyInt(), any(Date.class))).thenReturn(vo());

        service.cleanup(TENANT, USER, null);

        verify(report).recordReport(eq(TENANT), eq(USER), eq(USER), anyString(), anyString(),
            eq(0), eq(0), eq(1), any(Date.class));
        verify(purge).purgeAgentscopeSessions(TENANT, USER);
    }

    @Test
    void 事务同步活动中_框架会话推迟到afterCommit清理() {
        PurgeService.CleanupCounts c = counts(0);
        when(workspaceManager.getWorkspace()).thenReturn(tmp);
        when(purge.purgePersonal(eq(TENANT), eq(USER), anySet())).thenReturn(c);
        when(report.countsJson(c)).thenReturn("{}");
        when(report.recordReport(anyString(), eq(USER), eq(USER), anyString(), anyString(),
            anyInt(), anyInt(), anyInt(), any(Date.class))).thenReturn(vo());

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.cleanup(TENANT, USER, null);
            verify(purge, never()).purgeAgentscopeSessions(TENANT, USER);
            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).hasSize(1);
            syncs.get(0).afterCommit();
            verify(purge).purgeAgentscopeSessions(TENANT, USER);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 未知类别_400且不查不清() {
        RetentionCleanupBo bo = new RetentionCleanupBo();
        bo.setCategories(List.of("bogus"));
        assertThatThrownBy(() -> service.cleanup(TENANT, USER, bo))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verifyNoInteractions(purge, report, workspaceManager);
    }

    @Test
    void 类别归一_空为全部_去重去空白转小写_audit允许() {
        assertThat(PersonalDataCleanupService.normalizeCategories(null))
            .containsExactlyInAnyOrderElementsOf(PersonalDataCleanupService.PERSONAL_CATEGORIES);
        RetentionCleanupBo empty = new RetentionCleanupBo();
        empty.setCategories(List.of());
        assertThat(PersonalDataCleanupService.normalizeCategories(empty))
            .containsExactlyInAnyOrderElementsOf(PersonalDataCleanupService.PERSONAL_CATEGORIES);
        RetentionCleanupBo blanks = new RetentionCleanupBo();
        blanks.setCategories(List.of(" ", "  "));
        assertThat(PersonalDataCleanupService.normalizeCategories(blanks))
            .containsExactlyInAnyOrderElementsOf(PersonalDataCleanupService.PERSONAL_CATEGORIES);
        RetentionCleanupBo mixed = new RetentionCleanupBo();
        mixed.setCategories(List.of(" MEMORY ", "memory", "audit", " "));
        assertThat(PersonalDataCleanupService.normalizeCategories(mixed)).containsExactly("memory", "audit");
    }

    @Test
    void 清理方法均带事务与rollbackFor() throws Exception {
        java.lang.reflect.Method cleanup = PersonalDataCleanupService.class.getMethod(
            "cleanup", String.class, Long.class, RetentionCleanupBo.class);
        java.lang.reflect.Method cleanupAs = PersonalDataCleanupService.class.getMethod(
            "cleanupAs", String.class, Long.class, Long.class, RetentionCleanupBo.class);
        java.lang.reflect.Method outcome = PersonalDataCleanupService.class.getMethod(
            "cleanupAsOutcome", String.class, Long.class, Long.class, RetentionCleanupBo.class);
        for (java.lang.reflect.Method m : List.of(cleanup, cleanupAs, outcome)) {
            Transactional tx = m.getAnnotation(Transactional.class);
            assertThat(tx).as(m.getName()).isNotNull();
            assertThat(tx.rollbackFor()).contains(Exception.class);
        }
    }
}

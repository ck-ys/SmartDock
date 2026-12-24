package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.Automation;
import com.smartdock.assistant.domain.model.AssistantExpertReview;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AutomationMapper;
import com.smartdock.assistant.mapper.AutomationRunMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.mapper.AssistantSubagentEventMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.mapper.AssistantWebSearchLogMapper;
import com.smartdock.assistant.mapper.KbCallLogMapper;
import com.smartdock.assistant.mapper.KbConnectionMapper;
import com.smartdock.assistant.mapper.KbDocumentMapper;
import com.smartdock.mission.service.NoticeService;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.domain.vo.SysTenantVo;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.event.TenantLifecycleEvent;
import org.dromara.system.event.UserLifecycleEvent;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q20-1 用户/租户离场止损：停用/删除暂停与转交、待审批转交、租户注销清理落报告、
 * 负责人确认恢复与到期提醒。
 */
@Tag("local")
class TenantLifecycleServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long RECIPIENT = 8L;
    private static final Long ACTOR = 501L;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @TempDir
    Path tmp;

    private final AutomationMapper automationMapper = mock(AutomationMapper.class);
    private final AutomationRunMapper runMapper = mock(AutomationRunMapper.class);
    private final TenantAvailabilityGate tenantGate = mock(TenantAvailabilityGate.class);
    private final ISysUserService userService = mock(ISysUserService.class);
    private final PurgeService purgeService = mock(PurgeService.class);
    private final NoticeService noticeService = mock(NoticeService.class);
    private final WorkspaceManager workspaceManager = mock(WorkspaceManager.class);
    private final CleanupReportService reportService = mock(CleanupReportService.class);
    private final WorkspaceTrashLedger trashLedger = mock(WorkspaceTrashLedger.class);
    private final AssistantSubagentDefMapper subagentDefMapper = mock(AssistantSubagentDefMapper.class);
    private final AssistantSubagentRunMapper subagentRunMapper = mock(AssistantSubagentRunMapper.class);
    private final AssistantSubagentEventMapper subagentEventMapper = mock(AssistantSubagentEventMapper.class);
    private final AssistantWebSearchLogMapper webSearchLogMapper = mock(AssistantWebSearchLogMapper.class);
    private final AssistantExpertReviewMapper expertReviewMapper = mock(AssistantExpertReviewMapper.class);
    private final KbDocumentMapper kbDocumentMapper = mock(KbDocumentMapper.class);
    private final KbCallLogMapper kbCallLogMapper = mock(KbCallLogMapper.class);
    private final KbConnectionMapper kbConnectionMapper = mock(KbConnectionMapper.class);
    private final TenantLifecycleService service = new TenantLifecycleService(automationMapper, runMapper,
        tenantGate, userService, purgeService, noticeService, workspaceManager, reportService, trashLedger,
        subagentDefMapper, subagentRunMapper, subagentEventMapper, webSearchLogMapper, expertReviewMapper,
        kbDocumentMapper, kbCallLogMapper, kbConnectionMapper);

    private static SysUserVo user(String tenantId, String status) {
        SysUserVo vo = new SysUserVo();
        vo.setUserId(RECIPIENT);
        vo.setTenantId(tenantId);
        vo.setStatus(status);
        return vo;
    }

    private static PurgeService.CleanupCounts counts(int automations) {
        return new PurgeService.CleanupCounts("PERSONAL+AUDIT_ANON",
            1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, automations, 13, 0, 0);
    }

    private static UserLifecycleEvent userEvent(UserLifecycleEvent.Action action, Long transferTo) {
        return new UserLifecycleEvent(TENANT, USER, "sys_user", action, transferTo);
    }

    @Test
    void 用户停用_暂停名下自动化与作为审批人的自动化() {
        when(automationMapper.pauseByUser(TENANT, USER, "USER_DISABLED")).thenReturn(2);
        when(automationMapper.pauseByApprover(TENANT, USER, "APPROVER_DISABLED")).thenReturn(1);

        service.onUser(userEvent(UserLifecycleEvent.Action.DISABLED, null));

        verify(automationMapper).pauseByUser(TENANT, USER, "USER_DISABLED");
        verify(automationMapper).pauseByApprover(TENANT, USER, "APPROVER_DISABLED");
        verify(runMapper, never()).transferPendingOwner(anyString(), anyLong(), anyLong());
        verifyNoInteractions(reportService);
    }

    @Test
    void 用户删除转交_正常额度_转所有权待审批与审批人并落转交报告() {
        when(userService.selectUserById(RECIPIENT)).thenReturn(user(TENANT, "0"));
        when(automationMapper.countOwn(TENANT, RECIPIENT)).thenReturn(2);
        when(automationMapper.transferOwner(TENANT, USER, RECIPIENT, "TRANSFER_PENDING_CONFIRM"))
            .thenReturn(2);
        when(runMapper.transferPendingOwner(TENANT, USER, RECIPIENT)).thenReturn(1);
        when(automationMapper.transferApprover(TENANT, USER, RECIPIENT)).thenReturn(3);

        service.onUser(userEvent(UserLifecycleEvent.Action.DELETED, RECIPIENT));

        verify(automationMapper).transferOwner(TENANT, USER, RECIPIENT, "TRANSFER_PENDING_CONFIRM");
        verify(runMapper).transferPendingOwner(TENANT, USER, RECIPIENT);
        verify(automationMapper).transferApprover(TENANT, USER, RECIPIENT);
        ArgumentCaptor<Date> until = ArgumentCaptor.forClass(Date.class);
        verify(reportService).recordReportAfterCommit(eq(TENANT), eq(USER), isNull(), eq("USER_DELETED_TRANSFER"),
            eq("{}"), eq(0), eq(2), eq(0), until.capture());
        long expected = System.currentTimeMillis()
            + (long) RetentionPolicyService.AUDIT_BACKUP_RETENTION_YEARS * 365L * 24L * 3600L * 1000L;
        assertThat(Math.abs(until.getValue().getTime() - expected)).isLessThan(120_000L);
        verify(automationMapper, never()).pauseByUser(anyString(), anyLong(), anyString());
    }

    @Test
    void 用户删除转交_事务回滚时不写清理报告() {
        when(userService.selectUserById(RECIPIENT)).thenReturn(user(TENANT, "0"));
        when(automationMapper.countOwn(TENANT, RECIPIENT)).thenReturn(0);
        when(automationMapper.transferOwner(TENANT, USER, RECIPIENT, "TRANSFER_PENDING_CONFIRM")).thenReturn(1);
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.onUser(userEvent(UserLifecycleEvent.Action.DELETED, RECIPIENT));
            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).isNotEmpty();
            for (TransactionSynchronization s : syncs) {
                s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verify(reportService, never()).recordReportAfterCommit(any(), any(), any(), anyString(),
                anyString(), anyInt(), anyInt(), anyInt(), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 清理报告写失败不打断转交主流程_提交后吞异常且无同步路径也吞() {
        when(userService.selectUserById(RECIPIENT)).thenReturn(user(TENANT, "0"));
        when(automationMapper.countOwn(TENANT, RECIPIENT)).thenReturn(0);
        when(automationMapper.transferOwner(TENANT, USER, RECIPIENT, "TRANSFER_PENDING_CONFIRM")).thenReturn(1);
        doThrow(new RuntimeException("report db down")).when(reportService).recordReportAfterCommit(
            any(), any(), any(), anyString(), anyString(), anyInt(), anyInt(), anyInt(), any());

        // 无事务同步：直接写报告但吞异常，主流程正常
        service.onUser(userEvent(UserLifecycleEvent.Action.DELETED, RECIPIENT));
        verify(automationMapper).transferOwner(TENANT, USER, RECIPIENT, "TRANSFER_PENDING_CONFIRM");
        verify(reportService).recordReportAfterCommit(any(), any(), any(), anyString(),
            anyString(), anyInt(), anyInt(), anyInt(), any());

        // 有事务同步：afterCommit 抛异常不向外抛
        org.mockito.Mockito.reset(reportService);
        doThrow(new RuntimeException("report db down")).when(reportService).recordReportAfterCommit(
            any(), any(), any(), anyString(), anyString(), anyInt(), anyInt(), anyInt(), any());
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.onUser(userEvent(UserLifecycleEvent.Action.DELETED, RECIPIENT));
            for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
                org.assertj.core.api.Assertions.assertThatCode(s::afterCommit).doesNotThrowAnyException();
            }
            verify(reportService, org.mockito.Mockito.atLeastOnce()).recordReportAfterCommit(any(), any(),
                any(), anyString(), anyString(), anyInt(), anyInt(), anyInt(), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 用户删除转交_清理报告在事务提交后才落库_回滚不写() {
        when(userService.selectUserById(RECIPIENT)).thenReturn(user(TENANT, "0"));
        when(automationMapper.countOwn(TENANT, RECIPIENT)).thenReturn(0);
        when(automationMapper.transferOwner(TENANT, USER, RECIPIENT, "TRANSFER_PENDING_CONFIRM")).thenReturn(1);
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.onUser(userEvent(UserLifecycleEvent.Action.DELETED, RECIPIENT));
            verify(reportService, never()).recordReportAfterCommit(any(), any(), any(), anyString(),
                anyString(), anyInt(), anyInt(), anyInt(), any());
            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).isNotEmpty();
            for (TransactionSynchronization s : syncs) {
                s.afterCommit();
            }
            verify(reportService).recordReportAfterCommit(eq(TENANT), eq(USER), isNull(),
                eq("USER_DELETED_TRANSFER"), eq("{}"), eq(0), eq(1), eq(0), any(Date.class));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 清理报告独立事务方法声明REQUIRES_NEW() throws Exception {
        var m = CleanupReportService.class.getMethod("recordReportAfterCommit", String.class, Long.class,
            Long.class, String.class, String.class, int.class, int.class, int.class, Date.class);
        Transactional tx = m.getAnnotation(Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(tx.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
        assertThat(Arrays.asList(tx.rollbackFor())).contains(Exception.class);
    }

    @Test
    void 用户删除转交_接手人已满5条_原因记TRANSFER_PENDING_QUOTA() {
        when(userService.selectUserById(RECIPIENT)).thenReturn(user(TENANT, "0"));
        when(automationMapper.countOwn(TENANT, RECIPIENT)).thenReturn(AutomationSchedule.MAX_PER_USER);
        when(automationMapper.transferOwner(TENANT, USER, RECIPIENT, "TRANSFER_PENDING_QUOTA"))
            .thenReturn(5);

        service.onUser(userEvent(UserLifecycleEvent.Action.DELETED, RECIPIENT));

        verify(automationMapper).transferOwner(TENANT, USER, RECIPIENT, "TRANSFER_PENDING_QUOTA");
        verify(reportService).recordReportAfterCommit(eq(TENANT), eq(USER), isNull(), eq("USER_DELETED_TRANSFER"),
            eq("{}"), eq(0), eq(5), eq(0), any(Date.class));
    }

    @Test
    void 用户删除转交_接手人不存在异租户或已停用_400且不改任何自动化() {
        when(userService.selectUserById(RECIPIENT))
            .thenReturn(null)
            .thenReturn(user("t-other", "0"))
            .thenReturn(user(TENANT, "1"));

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> service.onUser(userEvent(UserLifecycleEvent.Action.DELETED, RECIPIENT)))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
        verifyNoInteractions(automationMapper, runMapper, reportService);
    }

    @Test
    void 用户删除无接手人或转交自己_暂停名下与审批相关自动化() {
        when(automationMapper.pauseByUser(TENANT, USER, "USER_DELETED")).thenReturn(2);
        when(automationMapper.pauseByApprover(TENANT, USER, "APPROVER_DELETED")).thenReturn(1);

        service.onUser(userEvent(UserLifecycleEvent.Action.DELETED, null));

        verify(automationMapper).pauseByUser(TENANT, USER, "USER_DELETED");
        verify(automationMapper).pauseByApprover(TENANT, USER, "APPROVER_DELETED");
        verify(automationMapper, never()).transferOwner(any(), any(), any(), any());
        verify(automationMapper, never()).transferApprover(any(), any(), any());
        verifyNoInteractions(runMapper, reportService);

        service.onUser(userEvent(UserLifecycleEvent.Action.DELETED, USER));
        verify(automationMapper, org.mockito.Mockito.times(2)).pauseByUser(TENANT, USER, "USER_DELETED");
        verify(automationMapper, never()).transferOwner(any(), any(), any(), any());
    }

    @Test
    void 用户启用或角色变更_不自动恢复自动化() {
        service.onUser(userEvent(UserLifecycleEvent.Action.ENABLED, null));
        service.onUser(userEvent(UserLifecycleEvent.Action.ROLE_CHANGED, null));

        verifyNoInteractions(automationMapper, runMapper, userService, reportService);
    }

    @Test
    void 空事件_忽略不抛() {
        service.onUser(null);
        service.onUser(new UserLifecycleEvent(null, USER, "sys_user", UserLifecycleEvent.Action.DISABLED));
        service.onTenant(null);
        service.onTenant(new TenantLifecycleEvent(null, TenantLifecycleEvent.Action.DISABLED));

        verifyNoInteractions(automationMapper, runMapper, userService, purgeService, reportService);
    }

    @Test
    void 租户停用_暂停全部自建自动化() {
        when(automationMapper.pauseByTenant(TENANT, "TENANT_DISABLED")).thenReturn(4);

        service.onTenant(new TenantLifecycleEvent(TENANT, TenantLifecycleEvent.Action.DISABLED));

        verify(automationMapper).pauseByTenant(TENANT, "TENANT_DISABLED");
        verifyNoInteractions(reportService, userService);
    }

    @Test
    void 租户启用或到期事件_保持暂停不操作数据() {
        service.onTenant(new TenantLifecycleEvent(TENANT, TenantLifecycleEvent.Action.ENABLED));
        service.onTenant(new TenantLifecycleEvent(TENANT, TenantLifecycleEvent.Action.EXPIRING));

        verifyNoInteractions(automationMapper, runMapper, userService, purgeService, reportService);
    }

    @Test
    void 租户注销_逐用户清个人数据工作区文件与会话_并各自落清理报告() throws Exception {
        when(userService.selectTenantUserIds(TENANT)).thenReturn(Arrays.asList(USER, 9L, null));
        when(workspaceManager.getWorkspace()).thenReturn(tmp);
        Path dir = WorkspacePaths.sessionDir(tmp, TENANT, USER, "th-1");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("a.txt"), "a");
        Files.writeString(dir.resolve("b.txt"), "b");
        Path trash = WorkspacePaths.userTrashRoot(tmp, TENANT, USER).resolve("th-1/k");
        Files.createDirectories(trash);
        Files.writeString(trash.resolve("c.txt"), "c");
        PurgeService.CleanupCounts c1 = counts(3);
        PurgeService.CleanupCounts c2 = counts(1);
        when(purgeService.purgePersonal(TENANT, USER, null)).thenReturn(c1);
        when(purgeService.purgePersonal(TENANT, 9L, null)).thenReturn(c2);
        when(reportService.countsJson(c1)).thenReturn("{\"automation\":3}");
        when(reportService.countsJson(c2)).thenReturn("{\"automation\":1}");

        service.purgeTenant(TENANT);

        verify(purgeService).purgeAgentscopeSessions(TENANT, USER);
        verify(purgeService).purgeAgentscopeSessions(TENANT, 9L);
        ArgumentCaptor<Date> until = ArgumentCaptor.forClass(Date.class);
        verify(reportService).recordReportAfterCommit(eq(TENANT), eq(USER), isNull(), eq("PERSONAL+AUDIT_ANON"),
            eq("{\"automation\":3}"), eq(3), eq(0), eq(3), until.capture());
        verify(trashLedger).deleteByUser(TENANT, USER);
        verify(reportService).recordReportAfterCommit(eq(TENANT), eq(9L), isNull(), eq("PERSONAL+AUDIT_ANON"),
            eq("{\"automation\":1}"), eq(0), eq(0), eq(1), any(Date.class));
        verify(subagentEventMapper).deleteByTenant(TENANT);
        verify(subagentRunMapper).deleteByTenant(TENANT);
        verify(webSearchLogMapper).deleteByTenant(TENANT);
        verify(subagentDefMapper).deleteByTenant(TENANT);
        verify(expertReviewMapper).deleteByTenant(TENANT);
        long expected = System.currentTimeMillis()
            + (long) RetentionPolicyService.AUDIT_BACKUP_RETENTION_YEARS * 365L * 24L * 3600L * 1000L;
        assertThat(Math.abs(until.getValue().getTime() - expected)).isLessThan(120_000L);
    }

    @Test
    void 租户注销_单用户失败不阻断下一用户() {
        when(userService.selectTenantUserIds(TENANT)).thenReturn(List.of(USER, 9L));
        when(purgeService.purgePersonal(TENANT, USER, null)).thenThrow(new RuntimeException("db down"));
        PurgeService.CleanupCounts c2 = counts(0);
        when(purgeService.purgePersonal(TENANT, 9L, null)).thenReturn(c2);
        when(workspaceManager.getWorkspace()).thenReturn(tmp);
        when(reportService.countsJson(c2)).thenReturn("{}");

        service.purgeTenant(TENANT);

        verify(purgeService, never()).purgeAgentscopeSessions(TENANT, USER);
        verify(purgeService).purgeAgentscopeSessions(TENANT, 9L);
        verify(reportService).recordReportAfterCommit(eq(TENANT), eq(9L), isNull(), eq("PERSONAL+AUDIT_ANON"),
            eq("{}"), eq(0), eq(0), eq(0), any(Date.class));
        verify(reportService, never()).recordReportAfterCommit(eq(TENANT), eq(USER), any(), anyString(),
            anyString(), anyInt(), anyInt(), anyInt(), any());
    }

    @Test
    void 租户注销_无用户也清子智能体定义与三表_不触碰清人通道() {
        when(userService.selectTenantUserIds(TENANT)).thenReturn(null);

        service.purgeTenant(TENANT);

        verify(subagentEventMapper).deleteByTenant(TENANT);
        verify(subagentRunMapper).deleteByTenant(TENANT);
        verify(webSearchLogMapper).deleteByTenant(TENANT);
        verify(subagentDefMapper).deleteByTenant(TENANT);
        verify(expertReviewMapper).deleteByTenant(TENANT);
        verifyNoInteractions(purgeService, reportService, workspaceManager);
    }

    @Test
    void 租户注销_清理审核表_本租户审核记录清零别的租户不受影响() {
        java.util.Map<String, java.util.List<AssistantExpertReview>> store = new java.util.LinkedHashMap<>();
        store.put(TENANT, new java.util.ArrayList<>(List.of(review(TENANT, 1L), review(TENANT, 2L))));
        store.put("t2", new java.util.ArrayList<>(List.of(review("t2", 3L))));
        when(userService.selectTenantUserIds(TENANT)).thenReturn(null);
        when(expertReviewMapper.deleteByTenant(anyString())).thenAnswer(inv -> {
            java.util.List<AssistantExpertReview> removed = store.remove(inv.getArgument(0));
            return removed == null ? 0 : removed.size();
        });

        service.purgeTenant(TENANT);

        verify(expertReviewMapper).deleteByTenant(TENANT);
        assertThat(store.get(TENANT)).isNull();
        assertThat(store.get("t2")).extracting(AssistantExpertReview::getExpertId).containsExactly(3L);
    }

    // ---- 2026-12-22 补：审核表先于定义删除 / 单表异常不阻断其余表 / 用户清理失败仍清租户级数据 ----

    @Test
    void 租户注销_先删专家审核记录再删定义_顺序固定() {
        when(userService.selectTenantUserIds(TENANT)).thenReturn(null);

        service.purgeTenant(TENANT);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(expertReviewMapper, subagentDefMapper);
        order.verify(expertReviewMapper).deleteByTenant(TENANT);
        order.verify(subagentDefMapper).deleteByTenant(TENANT);
    }

    @Test
    void 租户注销_审核表删除抛异常不阻断定义与其余三表清理() {
        when(userService.selectTenantUserIds(TENANT)).thenReturn(null);
        when(expertReviewMapper.deleteByTenant(TENANT)).thenThrow(new RuntimeException("review db down"));

        service.purgeTenant(TENANT);

        verify(expertReviewMapper).deleteByTenant(TENANT);
        verify(subagentDefMapper).deleteByTenant(TENANT);
        verify(subagentRunMapper).deleteByTenant(TENANT);
        verify(subagentEventMapper).deleteByTenant(TENANT);
        verify(webSearchLogMapper).deleteByTenant(TENANT);
    }

    @Test
    void 租户注销_按用户清个人数据走全类别默认通道_会话行含expert_id一并物理删() {
        when(userService.selectTenantUserIds(TENANT)).thenReturn(List.of(USER));
        when(purgeService.purgePersonal(TENANT, USER, null)).thenReturn(counts(0));
        when(workspaceManager.getWorkspace()).thenReturn(tmp);
        when(reportService.countsJson(any())).thenReturn("{}");

        service.purgeTenant(TENANT);

        // 第三个参数传 null = 默认全类别（含 conversations），由 PurgeService 走 conversationMapper.purgeUser 删行
        verify(purgeService).purgePersonal(eq(TENANT), eq(USER), isNull());
        verify(purgeService).purgeAgentscopeSessions(TENANT, USER);
        verify(expertReviewMapper).deleteByTenant(TENANT);
    }

    @Test
    void 租户注销_用户个人数据清理抛异常后仍清审核表与定义等租户级数据() {
        when(userService.selectTenantUserIds(TENANT)).thenReturn(List.of(USER));
        when(purgeService.purgePersonal(TENANT, USER, null)).thenThrow(new RuntimeException("db down"));
        when(workspaceManager.getWorkspace()).thenReturn(tmp);

        service.purgeTenant(TENANT);

        verify(purgeService).purgePersonal(TENANT, USER, null);
        verify(expertReviewMapper).deleteByTenant(TENANT);
        verify(subagentDefMapper).deleteByTenant(TENANT);
        verify(subagentRunMapper).deleteByTenant(TENANT);
        verify(subagentEventMapper).deleteByTenant(TENANT);
        verify(webSearchLogMapper).deleteByTenant(TENANT);
    }

    @Test
    void 租户注销_清理知识库三表_顺序为台账日志连接() {
        when(userService.selectTenantUserIds(TENANT)).thenReturn(null);

        service.purgeTenant(TENANT);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(
            kbDocumentMapper, kbCallLogMapper, kbConnectionMapper);
        order.verify(kbDocumentMapper).deleteByTenant(TENANT);
        order.verify(kbCallLogMapper).deleteByTenant(TENANT);
        order.verify(kbConnectionMapper).deleteByTenant(TENANT);
    }

    @Test
    void 租户注销_知识库单表异常不阻断其余表清理() {
        when(userService.selectTenantUserIds(TENANT)).thenReturn(null);
        when(kbDocumentMapper.deleteByTenant(TENANT)).thenThrow(new RuntimeException("kb doc db down"));

        service.purgeTenant(TENANT);

        verify(kbDocumentMapper).deleteByTenant(TENANT);
        verify(kbCallLogMapper).deleteByTenant(TENANT);
        verify(kbConnectionMapper).deleteByTenant(TENANT);
        verify(subagentDefMapper).deleteByTenant(TENANT);
        verify(expertReviewMapper).deleteByTenant(TENANT);
    }

    private static AssistantExpertReview review(String tenantId, Long expertId) {
        AssistantExpertReview r = new AssistantExpertReview();
        r.setId(expertId * 10);
        r.setTenantId(tenantId);
        r.setExpertId(expertId);
        r.setAction("submit");
        return r;
    }

    @Test
    void 负责人确认恢复_租户不可用403不查列表() {
        doThrow(new ServiceException("租户已停用或已到期，当前不可执行", 403))
            .when(tenantGate).assertAvailable(TENANT);

        assertThatThrownBy(() -> service.confirmTenantResume(TENANT, ACTOR))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verifyNoInteractions(automationMapper);
    }

    @Test
    void 负责人确认恢复_仅恢复租户级暂停并重算下次执行() {
        Automation a1 = new Automation();
        a1.setId(10L);
        a1.setScheduleType("DAILY");
        a1.setScheduleTime("09:00");
        Automation a2 = new Automation();
        a2.setId(11L);
        a2.setScheduleType("DAILY");
        a2.setScheduleTime("09:00");
        when(automationMapper.selectTenantPaused(TENANT)).thenReturn(List.of(a1, a2));
        when(automationMapper.resumeTenantPaused(eq(TENANT), eq(10L), any(LocalDateTime.class), eq(ACTOR)))
            .thenReturn(1);
        when(automationMapper.resumeTenantPaused(eq(TENANT), eq(11L), any(LocalDateTime.class), eq(ACTOR)))
            .thenReturn(0);

        int resumed = service.confirmTenantResume(TENANT, ACTOR);

        assertThat(resumed).isEqualTo(1);
        verify(automationMapper).selectTenantPaused(TENANT);
        verify(automationMapper).resumeTenantPaused(eq(TENANT), eq(11L), any(LocalDateTime.class), eq(ACTOR));
    }

    @Test
    void 到期提醒_只给7天内到期租户的在岗管理员_按到期日幂等_单条失败继续() {
        Date expire = Date.from(LocalDateTime.of(2026, 12, 20, 10, 0).atZone(ZONE).toInstant());
        SysTenantVo near = new SysTenantVo();
        near.setTenantId(TENANT);
        near.setStatus("0");
        near.setExpireTime(expire);
        SysTenantVo far = new SysTenantVo();
        far.setTenantId("t2");
        far.setStatus("0");
        far.setExpireTime(Date.from(LocalDateTime.of(2027, 2, 1, 10, 0).atZone(ZONE).toInstant()));
        when(tenantGate.listTenants()).thenReturn(Arrays.asList(near, null, far));
        when(tenantGate.isExpiringWithin(near)).thenReturn(true);
        when(tenantGate.isExpiringWithin(far)).thenReturn(false);
        when(userService.selectTenantAdminUserIds(TENANT)).thenReturn(List.of(101L, 102L, 103L));
        when(noticeService.notifyIdem(eq(TENANT), eq(101L), eq("TENANT_EXPIRY"), anyString(), anyString(),
            any(), anyString(), any())).thenReturn(true);
        when(noticeService.notifyIdem(eq(TENANT), eq(102L), eq("TENANT_EXPIRY"), anyString(), anyString(),
            any(), anyString(), any())).thenThrow(new RuntimeException("db"));
        when(noticeService.notifyIdem(eq(TENANT), eq(103L), eq("TENANT_EXPIRY"), anyString(), anyString(),
            any(), anyString(), any())).thenReturn(false);

        int sent = service.notifyExpiringTenants();

        assertThat(sent).isEqualTo(1);
        ArgumentCaptor<String> title = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(noticeService).notifyIdem(eq(TENANT), eq(101L), eq("TENANT_EXPIRY"), title.capture(),
            content.capture(), isNull(), key.capture(), isNull());
        assertThat(key.getValue()).isEqualTo("tenant-expiring:t1:101:2026-12-20");
        assertThat(title.getValue()).isEqualTo("单位即将到期");
        assertThat(content.getValue()).contains("2026-12-20").contains("续期");
        verify(userService, never()).selectTenantAdminUserIds("t2");
    }

    @Test
    void 到期提醒_管理员列表为空跳过() {
        SysTenantVo near = new SysTenantVo();
        near.setTenantId(TENANT);
        near.setStatus("0");
        near.setExpireTime(new Date());
        when(tenantGate.listTenants()).thenReturn(List.of(near));
        when(tenantGate.isExpiringWithin(near)).thenReturn(true);
        when(userService.selectTenantAdminUserIds(TENANT)).thenReturn(null);

        assertThat(service.notifyExpiringTenants()).isZero();
        verifyNoInteractions(noticeService);
    }

    @Test
    void 租户注销连带删除团运行团与团成员三表且单表失败不阻断() {
        org.springframework.jdbc.core.JdbcTemplate jdbc = org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.mockito.Mockito.when(jdbc.queryForObject(org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.eq(Boolean.class))).thenReturn(Boolean.TRUE);
        service.setJdbcTemplate(jdbc);
        org.mockito.Mockito.doThrow(new RuntimeException("member fail"))
            .when(jdbc).update(org.mockito.ArgumentMatchers.contains("assistant_expert_team_member"), org.mockito.ArgumentMatchers.eq(TENANT));
        service.purgeTenant(TENANT);
        verify(jdbc).update(org.mockito.ArgumentMatchers.contains("assistant_expert_team_run"), org.mockito.ArgumentMatchers.eq(TENANT));
        verify(jdbc).update(org.mockito.ArgumentMatchers.contains("assistant_expert_team_member"), org.mockito.ArgumentMatchers.eq(TENANT));
        verify(jdbc).update(org.mockito.ArgumentMatchers.eq("DELETE FROM assistant_expert_team WHERE tenant_id=?"), org.mockito.ArgumentMatchers.eq(TENANT));
    }
}

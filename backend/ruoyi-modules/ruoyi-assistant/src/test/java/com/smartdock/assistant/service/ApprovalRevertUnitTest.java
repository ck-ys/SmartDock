package com.smartdock.assistant.service;

import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.assistant.domain.gateway.TenantConfigGateway;
import com.smartdock.assistant.domain.model.Automation;
import com.smartdock.assistant.domain.model.AutomationRun;
import com.smartdock.assistant.mapper.AutomationMapper;
import com.smartdock.assistant.mapper.AutomationRunMapper;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.TenantWalletLedgerMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 计费运营闭环 Q3（2026-12-13）：审批通过但执行队列满时，运行退回待审批，
 * 不落 FAILED、不发「已通过」+「失败」两条矛盾通知。
 *
 * <p>真实链路：submit 在队列满时默认会 fail() 把 RUNNING 转 FAILED；审批入口改用
 * <code>submit(..., false)</code>，由本方法自己把 RUNNING 回退成 PENDING_APPROVAL。</p>
 */
class ApprovalRevertUnitTest {

    private final AutomationMapper automationMapper = mock(AutomationMapper.class);
    private final AutomationRunMapper runMapper = mock(AutomationRunMapper.class);
    private final TenantConfigGateway tenantConfig = mock(TenantConfigGateway.class);
    private final AutomationRunner runner = mock(AutomationRunner.class);
    private final AutomationNotifier notifier = mock(AutomationNotifier.class);
    private final AutomationFailurePolicy failurePolicy = mock(AutomationFailurePolicy.class);
    private final AutomationBudgetGuard budgetGuard = mock(AutomationBudgetGuard.class);
    private final ISysUserService userService = mock(ISysUserService.class);
    private final AiCreditLedgerMapper creditLedgerMapper = mock(AiCreditLedgerMapper.class);
    private final TenantWalletLedgerMapper walletLedgerMapper = mock(TenantWalletLedgerMapper.class);
    private final AutomationModuleGuard moduleGuard = mock(AutomationModuleGuard.class);
    private final BillingGate billingGate = mock(BillingGate.class);
    private final TenantAvailabilityGate availabilityGate = mock(TenantAvailabilityGate.class);

    private AssistantAutomationService service() {
        when(availabilityGate.isAvailable(anyString())).thenReturn(true);
        return new AssistantAutomationService(automationMapper, runMapper, tenantConfig, runner, notifier,
            failurePolicy, budgetGuard, userService, creditLedgerMapper, walletLedgerMapper, moduleGuard,
            billingGate, availabilityGate);
    }

    @Test
    @Tag("local")
    void 队列满_退回待审批_只发退回通知_不发通过通知() {
        AutomationRun run = pendingRun();
        Automation a = automation();
        when(runMapper.selectOne("t1", 5L)).thenReturn(run);
        when(automationMapper.selectOne("t1", 7L)).thenReturn(a);
        when(runMapper.approve("t1", 5L, 9L, "ok")).thenReturn(1);
        when(runner.submit("t1", 5L, false)).thenReturn(false);
        when(runMapper.revertPending(eq("t1"), eq(5L), anyString())).thenReturn(1);

        ServiceException ex = catchThrowableOfType(
            () -> service().approve("t1", 9L, 5L, "ok", false), ServiceException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(409);
        assertThat(ex.getMessage()).contains("退回待审批");
        // 必须走「队列满不落 FAILED」的三参重载：退回两参时 Mockito 对 boolean 默认返回 false，
        // 单测仍会进回退分支——这条 verify 才能把真实回归钉红（2026-12-13 多审发现）。
        verify(runner).submit("t1", 5L, false);
        verify(runMapper).revertPending(eq("t1"), eq(5L), anyString());
        verify(automationMapper).markRun(eq("t1"), eq(7L), eq("PENDING_APPROVAL"), eq(5L), any());
        verify(notifier).approvalReverted(eq(a), eq(5L), anyString());
        verify(notifier, never()).approvalDecided(any(), any(), anyBoolean(), any());
    }

    @Test
    @Tag("local")
    void 队列满_回退保留原超预算原因_通知与409仍说排队满() {
        AutomationRun run = pendingRun();
        // 转审批时 markPendingApproval 把超预算原因写进 error_message；approve SQL 会先清空，
        // 若 service 不在清空前抓住它，revertPending 的 COALESCE 永远拿不到原原因（多审 P2）
        run.setErrorMessage("这次运行超出预算：单次预算 1 积分，按上次实际消耗估 37 积分");
        Automation a = automation();
        when(runMapper.selectOne("t1", 5L)).thenReturn(run);
        when(automationMapper.selectOne("t1", 7L)).thenReturn(a);
        when(runMapper.approve("t1", 5L, 9L, "ok")).thenReturn(1);
        when(runner.submit("t1", 5L, false)).thenReturn(false);
        when(runMapper.revertPending(eq("t1"), eq(5L), anyString())).thenReturn(1);

        ServiceException ex = catchThrowableOfType(
            () -> service().approve("t1", 9L, 5L, "ok", false), ServiceException.class);

        assertThat(ex.getMessage()).contains("排队已满");
        // 落库原因 = 原超预算原因（审批人回看时看得到原委）
        verify(runMapper).revertPending("t1", 5L, "这次运行超出预算：单次预算 1 积分，按上次实际消耗估 37 积分");
        // 当下的通知与 409 仍说这次为什么退回
        verify(notifier).approvalReverted(eq(a), eq(5L), org.mockito.ArgumentMatchers.contains("排队已满"));
    }

    @Test
    @Tag("local")
    void 队列满_但状态已被并发改变_不谎称已退回待审批() {
        AutomationRun run = pendingRun();
        Automation a = automation();
        when(runMapper.selectOne("t1", 5L)).thenReturn(run);
        when(automationMapper.selectOne("t1", 7L)).thenReturn(a);
        when(runMapper.approve("t1", 5L, 9L, "ok")).thenReturn(1);
        when(runner.submit("t1", 5L, false)).thenReturn(false);
        // 极端竞态：别的操作（取消/清理）已把状态改走，revertPending 更新不到行
        when(runMapper.revertPending(eq("t1"), eq(5L), anyString())).thenReturn(0);

        ServiceException ex = catchThrowableOfType(
            () -> service().approve("t1", 9L, 5L, "ok", false), ServiceException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(409);
        assertThat(ex.getMessage()).contains("状态已被其他操作改变");
        assertThat(ex.getMessage()).doesNotContain("已退回待审批");
        // RUNNING 落库属正常前置；不该再把状态写回 PENDING_APPROVAL，也不该发退回通知
        verify(automationMapper, never()).markRun(eq("t1"), eq(7L), eq("PENDING_APPROVAL"), eq(5L), any());
        verify(notifier, never()).approvalReverted(any(), any(), anyString());
    }

    @Test
    @Tag("local")
    void 提交成功_发通过通知_不退回() {
        AutomationRun run = pendingRun();
        Automation a = automation();
        when(runMapper.selectOne("t1", 5L)).thenReturn(run);
        when(automationMapper.selectOne("t1", 7L)).thenReturn(a);
        when(runMapper.approve("t1", 5L, 9L, "ok")).thenReturn(1);
        when(runner.submit("t1", 5L, false)).thenReturn(true);

        service().approve("t1", 9L, 5L, "ok", false);

        verify(notifier).approvalDecided(a, 5L, true, "ok");
        verify(runMapper, never()).revertPending(any(), any(), anyString());
        verify(notifier, never()).approvalReverted(any(), any(), anyString());
    }

    private static AutomationRun pendingRun() {
        AutomationRun run = new AutomationRun();
        run.setId(5L);
        run.setAutomationId(7L);
        run.setStatus("PENDING_APPROVAL");
        return run;
    }

    private static Automation automation() {
        Automation a = new Automation();
        a.setId(7L);
        a.setTitle("每日未交摘要");
        a.setUserId(3L);
        a.setApproverUserId(9L);
        return a;
    }
}

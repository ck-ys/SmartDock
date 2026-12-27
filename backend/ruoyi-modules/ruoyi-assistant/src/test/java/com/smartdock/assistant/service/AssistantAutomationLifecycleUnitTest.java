package com.smartdock.assistant.service;

import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.assistant.domain.gateway.TenantConfigGateway;
import com.smartdock.assistant.domain.model.Automation;
import com.smartdock.assistant.domain.model.AutomationRun;
import com.smartdock.assistant.mapper.AutomationMapper;
import com.smartdock.assistant.mapper.AutomationRunMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q20-1 自动化生命周期联动：租户不可用暂停认领/立即运行/审批执行，暂停自动化禁止审批通过，
 * 租户级暂停只能由负责人确认恢复（toggle 拒绝）。
 */
@Tag("local")
class AssistantAutomationLifecycleUnitTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long AUTO_ID = 100L;
    private static final Long RUN_ID = 200L;

    private final AutomationMapper automationMapper = mock(AutomationMapper.class);
    private final AutomationRunMapper runMapper = mock(AutomationRunMapper.class);
    private final TenantConfigGateway tenantConfig = mock(TenantConfigGateway.class);
    private final AutomationRunner runner = mock(AutomationRunner.class);
    private final AutomationNotifier notifier = mock(AutomationNotifier.class);
    private final AutomationFailurePolicy failurePolicy = mock(AutomationFailurePolicy.class);
    private final AutomationBudgetGuard budgetGuard = mock(AutomationBudgetGuard.class);
    private final org.dromara.system.service.ISysUserService userService =
        mock(org.dromara.system.service.ISysUserService.class);
    private final com.smartdock.mapper.AiCreditLedgerMapper creditLedgerMapper =
        mock(com.smartdock.mapper.AiCreditLedgerMapper.class);
    private final com.smartdock.mapper.TenantWalletLedgerMapper walletLedgerMapper =
        mock(com.smartdock.mapper.TenantWalletLedgerMapper.class);
    private final AutomationModuleGuard moduleGuard = mock(AutomationModuleGuard.class);
    private final BillingGate billingGate = mock(BillingGate.class);
    private final TenantAvailabilityGate availabilityGate = mock(TenantAvailabilityGate.class);

    private AssistantAutomationService svc() {
        return new AssistantAutomationService(automationMapper, runMapper, tenantConfig, runner,
            notifier, failurePolicy, budgetGuard, userService, creditLedgerMapper, walletLedgerMapper,
            moduleGuard, billingGate, availabilityGate);
    }

    private static Automation automation(Long userId, String pauseReason) {
        Automation a = new Automation();
        a.setId(AUTO_ID);
        a.setTenantId(TENANT);
        a.setUserId(userId);
        a.setTitle("日报");
        a.setPrompt("汇总");
        a.setScheduleType("DAILY");
        a.setScheduleTime("09:00");
        a.setEnabled("0");
        a.setBuiltin("0");
        a.setDelFlag("0");
        a.setPauseReason(pauseReason);
        return a;
    }

    private static AutomationRun pendingRun() {
        AutomationRun r = new AutomationRun();
        r.setId(RUN_ID);
        r.setTenantId(TENANT);
        r.setUserId(USER);
        r.setAutomationId(AUTO_ID);
        r.setStatus("PENDING_APPROVAL");
        r.setErrorMessage("超预算");
        return r;
    }

    @Test
    void 启用时租户不可用_403且不改库() {
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(automation(USER, null));
        doThrow(new ServiceException("租户已停用或已到期，当前不可执行", 403))
            .when(availabilityGate).assertAvailable(TENANT);

        assertThatThrownBy(() -> svc().toggle(TENANT, USER, AUTO_ID, true))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verify(automationMapper, never()).toggleOwn(anyString(), anyLong(), anyLong(), anyString(), any());
    }

    @Test
    void 启用时租户级暂停_403且不改库() {
        Automation a = automation(USER, "TENANT_DISABLED");
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(a);

        assertThatThrownBy(() -> svc().toggle(TENANT, USER, AUTO_ID, true))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(403);
                assertThat(e.getMessage()).contains("租户负责人确认恢复");
            });
        verify(automationMapper, never()).toggleOwn(anyString(), anyLong(), anyLong(), anyString(), any());
    }

    @Test
    void 启用时用户级暂停_允许本人确认恢复并写enable1() {
        Automation a = automation(USER, "USER_DISABLED");
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(a);
        when(automationMapper.toggleOwn(eq(TENANT), eq(USER), eq(AUTO_ID), eq("1"), any(LocalDateTime.class)))
            .thenReturn(1);
        when(runMapper.countByAutomation(TENANT, AUTO_ID)).thenReturn(0);
        when(runMapper.countSuccess(TENANT, AUTO_ID)).thenReturn(0);

        var vo = svc().toggle(TENANT, USER, AUTO_ID, true);

        assertThat(vo.getId()).isEqualTo(AUTO_ID);
        verify(automationMapper).toggleOwn(eq(TENANT), eq(USER), eq(AUTO_ID), eq("1"),
            any(LocalDateTime.class));
    }

    @Test
    void 立即运行_租户不可用403且不落run() {
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(automation(USER, null));
        doThrow(new ServiceException("租户已停用或已到期，当前不可执行", 403))
            .when(availabilityGate).assertAvailable(TENANT);

        assertThatThrownBy(() -> svc().runNow(TENANT, USER, AUTO_ID))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verifyNoInteractions(runMapper);
        verify(runner, never()).submit(anyString(), anyLong());
    }

    @Test
    void 立即运行_自动化已暂停400且不落run() {
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(automation(USER, "USER_DISABLED"));

        assertThatThrownBy(() -> svc().runNow(TENANT, USER, AUTO_ID))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                assertThat(e.getMessage()).contains("自动化已暂停");
            });
        verifyNoInteractions(runMapper);
    }

    @Test
    void 审批通过_租户不可用403且不碰运行记录() {
        doThrow(new ServiceException("租户已停用或已到期，当前不可执行", 403))
            .when(availabilityGate).assertAvailable(TENANT);

        assertThatThrownBy(() -> svc().approve(TENANT, USER, RUN_ID, "ok", true))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verifyNoInteractions(runMapper, automationMapper);
    }

    @Test
    void 审批通过_自动化已暂停400_不批准不执行不通知() {
        when(runMapper.selectOne(TENANT, RUN_ID)).thenReturn(pendingRun());
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(automation(USER, "USER_DISABLED"));

        assertThatThrownBy(() -> svc().approve(TENANT, USER, RUN_ID, "ok", true))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                assertThat(e.getMessage()).contains("自动化已暂停");
            });
        verify(runMapper, never()).approve(anyString(), anyLong(), anyLong(), any());
        verify(automationMapper, never()).markRun(anyString(), anyLong(), anyString(), anyLong(), any());
        verify(runner, never()).submit(anyString(), anyLong(), anyBoolean());
        verifyNoInteractions(notifier);
    }

    @Test
    void 到期认领_租户不可用时逐条暂停且不生成run() {
        Automation a = automation(USER, null);
        a.setNextRunAt(LocalDateTime.now(ZoneId.of("Asia/Shanghai")).minusMinutes(1));
        when(automationMapper.claimDue(any(LocalDateTime.class), eq(50))).thenReturn(List.of(a));
        when(availabilityGate.isAvailable(TENANT)).thenReturn(false);

        List<AssistantAutomationService.Claimed> claimed = svc().claimDue();

        assertThat(claimed).isEmpty();
        verify(automationMapper).pauseOne(TENANT, AUTO_ID, "TENANT_UNAVAILABLE");
        verify(automationMapper, never()).advanceNextRun(anyString(), anyLong(), any());
        verifyNoInteractions(runMapper);
    }

    @Test
    void 到期认领_租户可用时正常推进并生成run() {
        Automation a = automation(USER, null);
        a.setNextRunAt(LocalDateTime.now(ZoneId.of("Asia/Shanghai")).minusMinutes(1));
        when(automationMapper.claimDue(any(LocalDateTime.class), eq(50))).thenReturn(List.of(a));
        when(availabilityGate.isAvailable(TENANT)).thenReturn(true);
        when(moduleGuard.firstClosedModule(TENANT, a.getUsedModules())).thenReturn(null);
        when(runMapper.insertIgnore(any(AutomationRun.class))).thenReturn(1);

        List<AssistantAutomationService.Claimed> claimed = svc().claimDue();

        assertThat(claimed).hasSize(1);
        assertThat(claimed.get(0).tenantId()).isEqualTo(TENANT);
        ArgumentCaptor<AutomationRun> runCap = ArgumentCaptor.forClass(AutomationRun.class);
        verify(runMapper).insertIgnore(runCap.capture());
        assertThat(runCap.getValue().getStatus()).isEqualTo("RUNNING");
        assertThat(claimed.get(0).runId()).isEqualTo(runCap.getValue().getId());
        verify(automationMapper).advanceNextRun(eq(TENANT), eq(AUTO_ID), any(LocalDateTime.class));
        verify(automationMapper).markRun(eq(TENANT), eq(AUTO_ID), eq("RUNNING"), eq(runCap.getValue().getId()),
            any(LocalDateTime.class));
        verify(automationMapper, never()).pauseOne(anyString(), anyLong(), anyString());
    }

    @Test
    void 列表模板_平台通用四项不依赖模块_全部可用() {
        var list = svc().listTemplates();
        assertThat(list).extracting(t -> t.getKey()).containsExactly("weekly", "digest", "docsync", "review");
        assertThat(list).allSatisfy(t -> {
            assertThat(t.isAvailable()).isTrue();
            assertThat(t.getDisabledReason()).isEmpty();
        });
    }
}

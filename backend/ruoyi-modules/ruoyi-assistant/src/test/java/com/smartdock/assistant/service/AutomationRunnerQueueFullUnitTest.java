package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.ReadOnlyAgentGateway;
import com.smartdock.assistant.domain.gateway.TenantConfigGateway;
import com.smartdock.assistant.domain.model.Automation;
import com.smartdock.assistant.domain.model.AutomationRun;
import com.smartdock.assistant.infrastructure.AssistantAdmissionGate;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.mapper.AutomationMapper;
import com.smartdock.assistant.mapper.AutomationRunMapper;
import org.dromara.system.service.ISysPermissionService;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 计费运营闭环 Q3（2026-12-13 多审补）：{@link AutomationRunner} 队列满分支本身。
 *
 * <p>服务层测试把 runner 换成替身，只能证明「返回 false 之后怎么回退」，证明不了
 * 「队列满不落 FAILED」。这里用真实 runner + 拒绝型执行器，把两条分支钉死：
 * false=静默（审批入口用）、true=按失败收口并通知（扫描器/手动运行用）。</p>
 */
class AutomationRunnerQueueFullUnitTest {

    private static final String TENANT = "t1";
    private static final Long RUN_ID = 5L;
    private static final Long AUTO_ID = 7L;

    private final AutomationMapper automationMapper = mock(AutomationMapper.class);
    private final AutomationRunMapper runMapper = mock(AutomationRunMapper.class);
    private final RunLedgerService runLedgerService = mock(RunLedgerService.class);
    private final MessageWriteService messageWriteService = mock(MessageWriteService.class);
    private final ReadOnlyAgentGateway agentGateway = mock(ReadOnlyAgentGateway.class);
    private final TenantConfigGateway tenantConfig = mock(TenantConfigGateway.class);
    private final AssistantUserQuotaService quotaService = mock(AssistantUserQuotaService.class);
    private final AssistantDailyQuota dailyQuota = mock(AssistantDailyQuota.class);
    private final AssistantAdmissionGate admissionGate = mock(AssistantAdmissionGate.class);
    private final AutomationNotifier notifier = mock(AutomationNotifier.class);
    private final AutomationFailurePolicy failurePolicy = mock(AutomationFailurePolicy.class);
    private final AutomationBudgetGuard budgetGuard = mock(AutomationBudgetGuard.class);
    private final ISysUserService userService = mock(ISysUserService.class);
    private final ISysPermissionService permissionService = mock(ISysPermissionService.class);
    private final AutomationModuleGuard moduleGuard = mock(AutomationModuleGuard.class);
    private final TenantAvailabilityGate availabilityGate = mock(TenantAvailabilityGate.class);

    private AutomationRunner runner(Executor executor) {
        when(availabilityGate.isAvailable(anyString())).thenReturn(true);
        return new AutomationRunner(automationMapper, runMapper, runLedgerService, messageWriteService,
            agentGateway, tenantConfig, quotaService, dailyQuota, admissionGate, notifier, failurePolicy,
            budgetGuard, moduleGuard, userService, permissionService, availabilityGate, executor);
    }

    private static Executor rejecting() {
        return command -> {
            throw new RejectedExecutionException("queue full");
        };
    }

    @Test
    @Tag("local")
    void 队列满_静默模式_不落FAILED不发失败通知() {
        assertThat(runner(rejecting()).submit(TENANT, RUN_ID, false)).isFalse();

        // 静默模式的全部意义：不碰运行状态机、不消耗这次审批
        verifyNoInteractions(runMapper, automationMapper, notifier, failurePolicy);
    }

    @Test
    @Tag("local")
    void 队列满_默认模式_按失败收口并通知但不计连续失败() {
        AutomationRun run = new AutomationRun();
        run.setId(RUN_ID);
        run.setAutomationId(AUTO_ID);
        Automation automation = new Automation();
        automation.setId(AUTO_ID);
        automation.setTitle("每日巡检");
        when(runMapper.selectOne(TENANT, RUN_ID)).thenReturn(run);
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(automation);
        when(runMapper.finish(eq(TENANT), eq(RUN_ID), eq("FAILED"), isNull(), anyString(),
            anyInt(), isNull(), isNull())).thenReturn(1);

        assertThat(runner(rejecting()).submit(TENANT, RUN_ID)).isFalse();

        verify(runMapper).finish(eq(TENANT), eq(RUN_ID), eq("FAILED"), isNull(), anyString(),
            anyInt(), isNull(), isNull());
        verify(automationMapper).markRun(eq(TENANT), eq(AUTO_ID), eq("FAILED"), eq(RUN_ID),
            org.mockito.ArgumentMatchers.any());
        // 容量失败不计连续失败，否则队列一满就被挤到自动停用
        verify(failurePolicy, never()).record(TENANT, AUTO_ID);
        verify(notifier).failure(eq(automation), eq(RUN_ID), anyString(), eq(false));
    }
}

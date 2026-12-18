package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.ReadOnlyAgentGateway;
import com.smartdock.assistant.domain.gateway.TenantConfigGateway;
import com.smartdock.assistant.domain.model.Automation;
import com.smartdock.assistant.domain.model.AutomationRun;
import com.smartdock.assistant.infrastructure.AssistantAdmissionGate;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.mapper.AutomationMapper;
import com.smartdock.assistant.mapper.AutomationRunMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.service.ISysPermissionService;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q20-1 自动化执行器止损：认领后租户不可用/自动化暂停时静默收口不计失败不发通知。
 */
@Tag("local")
class AutomationRunnerLifecycleTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long RUN_ID = 5L;
    private static final Long AUTO_ID = 9L;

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
    private final AutomationModuleGuard moduleGuard = mock(AutomationModuleGuard.class);
    private final ISysUserService userService = mock(ISysUserService.class);
    private final ISysPermissionService permissionService = mock(ISysPermissionService.class);
    private final TenantAvailabilityGate availabilityGate = mock(TenantAvailabilityGate.class);
    private final AutomationRunner runner = new AutomationRunner(automationMapper, runMapper,
        runLedgerService, messageWriteService, agentGateway, tenantConfig, quotaService, dailyQuota,
        admissionGate, notifier, failurePolicy, budgetGuard, moduleGuard, userService, permissionService,
        availabilityGate, Runnable::run);

    private static AutomationRun run() {
        AutomationRun r = new AutomationRun();
        r.setId(RUN_ID);
        r.setTenantId(TENANT);
        r.setUserId(USER);
        r.setAutomationId(AUTO_ID);
        r.setStatus("RUNNING");
        r.setThreadId("auto-" + RUN_ID);
        r.setStartedAt(LocalDateTime.now());
        return r;
    }

    private static Automation automation(String pauseReason) {
        Automation a = new Automation();
        a.setId(AUTO_ID);
        a.setTenantId(TENANT);
        a.setUserId(USER);
        a.setTitle("每日巡检");
        a.setPrompt("巡检");
        a.setDelFlag("0");
        a.setPauseReason(pauseReason);
        return a;
    }

    private static SysUserVo activeUser() {
        SysUserVo u = new SysUserVo();
        u.setUserId(USER);
        u.setTenantId(TENANT);
        u.setStatus("0");
        u.setUserName("u");
        u.setDeptId(1L);
        return u;
    }

    private void invoke(String name, Class<?>[] types, Object... args) {
        try {
            Method m = AutomationRunner.class.getDeclaredMethod(name, types);
            m.setAccessible(true);
            m.invoke(runner, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new RuntimeException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void execute() {
        invoke("execute", new Class<?>[]{String.class, Long.class}, TENANT, RUN_ID);
    }

    private void fail(String reason, boolean countFailure) {
        invoke("fail", new Class<?>[]{String.class, Long.class, Long.class, String.class, boolean.class},
            TENANT, RUN_ID, null, reason, countFailure);
    }

    @Test
    void 开跑前租户不可用_暂停自动化并静默收口_不计失败不发通知() {
        when(runMapper.selectOne(TENANT, RUN_ID)).thenReturn(run());
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(automation(null));
        when(availabilityGate.isAvailable(TENANT)).thenReturn(false);

        execute();

        verify(automationMapper).pauseOne(TENANT, AUTO_ID, "TENANT_UNAVAILABLE");
        verify(runMapper).finish(eq(TENANT), eq(RUN_ID), eq("FAILED"), isNull(),
            org.mockito.ArgumentMatchers.contains("租户已停用或已到期"), eq(0), isNull(), eq("auto-5"));
        verify(automationMapper).markRun(eq(TENANT), eq(AUTO_ID), eq("FAILED"), eq(RUN_ID),
            any(LocalDateTime.class));
        verifyNoInteractions(failurePolicy, notifier, agentGateway, userService);
    }

    @Test
    void 开跑前自动化已暂停_静默收口_不再重复pauseOne() {
        when(runMapper.selectOne(TENANT, RUN_ID)).thenReturn(run());
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(automation("USER_DISABLED"));
        when(availabilityGate.isAvailable(TENANT)).thenReturn(true);

        execute();

        verify(automationMapper, never()).pauseOne(any(), any(), any());
        verify(runMapper).finish(eq(TENANT), eq(RUN_ID), eq("FAILED"), isNull(),
            org.mockito.ArgumentMatchers.contains("自动化已暂停"), eq(0), isNull(), eq("auto-5"));
        verify(automationMapper).markRun(eq(TENANT), eq(AUTO_ID), eq("FAILED"), eq(RUN_ID),
            any(LocalDateTime.class));
        verifyNoInteractions(failurePolicy, notifier, agentGateway, userService, moduleGuard);
    }

    @Test
    void 开跑前账号已停用_静默收口_不计失败不发通知() {
        when(runMapper.selectOne(TENANT, RUN_ID)).thenReturn(run());
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(automation(null));
        when(availabilityGate.isAvailable(TENANT)).thenReturn(true);
        when(moduleGuard.firstClosedModule(TENANT, null)).thenReturn(null);
        SysUserVo disabled = activeUser();
        disabled.setStatus("1");
        when(userService.selectUserById(USER)).thenReturn(disabled);

        execute();

        verify(runMapper).finish(eq(TENANT), eq(RUN_ID), eq("FAILED"), isNull(),
            org.mockito.ArgumentMatchers.contains("账号已停用"), eq(0), isNull(), eq("auto-5"));
        verify(automationMapper).markRun(eq(TENANT), eq(AUTO_ID), eq("FAILED"), eq(RUN_ID),
            any(LocalDateTime.class));
        verifyNoInteractions(failurePolicy, notifier, agentGateway);
    }

    @Test
    void 执行中租户变不可用_暂停自动化并静默收口_不计失败不发通知() {
        when(runMapper.selectOne(TENANT, RUN_ID)).thenReturn(run());
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(automation(null));
        when(availabilityGate.isAvailable(TENANT)).thenReturn(true, false);
        when(moduleGuard.firstClosedModule(TENANT, null)).thenReturn(null);
        when(userService.selectUserById(USER)).thenReturn(activeUser());
        when(permissionService.getMenuPermission(USER)).thenReturn(Set.of("*:*:*"));
        when(permissionService.getRolePermission(USER)).thenReturn(Set.of());
        doThrow(new ServiceException("boom", 500)).when(quotaService).assertEnabled(TENANT, USER);

        execute();

        verify(automationMapper).pauseOne(TENANT, AUTO_ID, "TENANT_UNAVAILABLE");
        verify(runMapper).finish(eq(TENANT), eq(RUN_ID), eq("FAILED"), isNull(),
            org.mockito.ArgumentMatchers.contains("租户已停用或已到期"), eq(0), isNull(), eq("auto-5"));
        verifyNoInteractions(failurePolicy, notifier, agentGateway);
    }

    @Test
    void 失败收口_租户不可用改暂停且不计失败不发通知() {
        when(runMapper.selectOne(TENANT, RUN_ID)).thenReturn(run());
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(automation(null));
        when(availabilityGate.isAvailable(TENANT)).thenReturn(false);
        when(runMapper.finish(eq(TENANT), eq(RUN_ID), eq("FAILED"), isNull(), any(),
            anyInt(), isNull(), eq("auto-5"))).thenReturn(1);

        fail("运行失败", true);

        verify(automationMapper).pauseOne(TENANT, AUTO_ID, "TENANT_UNAVAILABLE");
        verify(automationMapper).markRun(eq(TENANT), eq(AUTO_ID), eq("FAILED"), eq(RUN_ID),
            any(LocalDateTime.class));
        verifyNoInteractions(failurePolicy, notifier);
    }

    @Test
    void 失败收口_自动化已暂停不计失败不发通知() {
        when(runMapper.selectOne(TENANT, RUN_ID)).thenReturn(run());
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(automation("USER_DISABLED"));
        when(availabilityGate.isAvailable(TENANT)).thenReturn(true);
        when(runMapper.finish(eq(TENANT), eq(RUN_ID), eq("FAILED"), isNull(), any(),
            anyInt(), isNull(), eq("auto-5"))).thenReturn(1);

        fail("运行失败", true);

        verify(automationMapper, never()).pauseOne(any(), any(), any());
        verify(automationMapper).markRun(eq(TENANT), eq(AUTO_ID), eq("FAILED"), eq(RUN_ID),
            any(LocalDateTime.class));
        verifyNoInteractions(failurePolicy, notifier);
    }

    @Test
    void 失败收口_正常自动化按口径计失败并发通知() {
        Automation a = automation(null);
        when(runMapper.selectOne(TENANT, RUN_ID)).thenReturn(run());
        when(automationMapper.selectOne(TENANT, AUTO_ID)).thenReturn(a);
        when(availabilityGate.isAvailable(TENANT)).thenReturn(true);
        when(runMapper.finish(eq(TENANT), eq(RUN_ID), eq("FAILED"), isNull(), any(),
            anyInt(), isNull(), eq("auto-5"))).thenReturn(1);
        when(failurePolicy.record(TENANT, AUTO_ID)).thenReturn(1);

        fail("运行失败", true);

        verify(failurePolicy).record(TENANT, AUTO_ID);
        verify(notifier).failure(a, RUN_ID, "运行失败", false);
    }

    @Test
    void 失败收口_运行已被收口或不存在_不再记录失败() {
        when(runMapper.selectOne(TENANT, RUN_ID)).thenReturn(null);

        fail("运行失败", true);

        verifyNoInteractions(automationMapper, notifier);
        verify(runMapper, never()).finish(any(), any(), any(), any(), any(), anyInt(), any(), any());
    }
}

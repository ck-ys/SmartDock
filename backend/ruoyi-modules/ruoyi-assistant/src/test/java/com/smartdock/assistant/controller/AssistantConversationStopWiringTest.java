package com.smartdock.assistant.controller;

import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.engine.core.AssistantAskUserBridge;
import com.smartdock.assistant.engine.core.AssistantInstanceContext;
import com.smartdock.assistant.engine.core.AssistantPlanSignal;
import com.smartdock.assistant.engine.persist.AssistantRunRecorder;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.AssistantActionService;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.service.ConversationMetaService;
import com.smartdock.assistant.service.ConversationResumeService;
import com.smartdock.assistant.service.PurgeService;
import com.smartdock.assistant.service.RunLedgerService;
import com.smartdock.assistant.service.SubagentRunControl;
import com.smartdock.assistant.support.ActiveScopeResolver;
import io.agentscope.spring.boot.agui.common.ThreadSessionManager;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 停止端点的接线级护栏（2026-12-01 查漏板 G1，多审 P2 补）。
 *
 * <p>{@link AssistantConversationStopTargetTest} 只钉纯函数；这里钉「控制器真的在查完最新
 * run 后、动任何会话/桥之前就按判定早退」——把 early-return 删掉，本类必红（纯函数测试仍绿，
 * 这正是多审指出的接线覆盖缺口）。</p>
 */
@Tag("local")
class AssistantConversationStopWiringTest {

    private static AssistantRun run(String runId, String status) {
        AssistantRun r = new AssistantRun();
        r.setRunId(runId);
        r.setStatus(status);
        r.setTenantId("000000");
        r.setUserId(7L);
        r.setOwnerInstance("inst-1");
        r.setLastEventAt(new Date(System.currentTimeMillis() - 60L * 60 * 1000));
        return r;
    }

    @SuppressWarnings("unchecked")
    private static AssistantConversationController controller(
        ThreadSessionManager tsm, AssistantRunMapper runMapper, AssistantAskUserBridge askUserBridge,
        RunLedgerService runLedgerService, AssistantInstanceContext instanceContext,
        AssistantUserQuotaService quotaLookup, AssistantDailyQuota dailyQuota) {
        ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);

        when(scopeResolver.resolve()).thenReturn(
            new ActiveScopeResolver.Context(ActiveScopeResolver.Scope.TENANT, "000000", 7L, false, false));
        return new AssistantConversationController(
            tsm,
            mock(PurgeService.class),
            runLedgerService,
            mock(AssistantActionService.class),
            mock(ObjectProvider.class),
            mock(AssistantRunRecorder.class),
            runMapper,
            askUserBridge,
            mock(AssistantPlanSignal.class),
            instanceContext,
            dailyQuota,
            quotaLookup,
            mock(ConversationResumeService.class),
            mock(ConversationQueryService.class),
            mock(ConversationMetaService.class),
            scopeResolver,
            mock(com.smartdock.assistant.service.PersonalDataCleanupService.class),
            mock(com.smartdock.assistant.service.AssistantFolderService.class)
        );
    }

    @Test
    void lateStopForOldRunReturnsBeforeTouchingNewRun() {
        ThreadSessionManager tsm = mock(ThreadSessionManager.class);
        AssistantRunMapper runMapper = mock(AssistantRunMapper.class);
        AssistantAskUserBridge askUserBridge = mock(AssistantAskUserBridge.class);
        RunLedgerService runLedgerService = mock(RunLedgerService.class);
        when(runMapper.selectByThread(eq("000000"), eq("thread-1"), eq(7L), anyInt()))
            .thenReturn(List.of(run("run-new", "RUNNING")));

        AssistantConversationController c = controller(tsm, runMapper, askUserBridge, runLedgerService,
            mock(AssistantInstanceContext.class), mock(AssistantUserQuotaService.class), mock(AssistantDailyQuota.class));
        SubagentRunControl subagentControl = mock(SubagentRunControl.class);
        c.setSubagentRunControl(subagentControl);

        try (MockedStatic<TenantHelper> th = Mockito.mockStatic(TenantHelper.class);
             MockedStatic<LoginHelper> lh = Mockito.mockStatic(LoginHelper.class)) {
            th.when(TenantHelper::getTenantId).thenReturn("000000");
            lh.when(LoginHelper::getUserId).thenReturn(7L);

            var resp = c.stop("thread-1", "run-old");

            assertThat(resp.getCode()).as("晚到的停旧轮请求按成功返回（幂等），但不得动新轮").isEqualTo(200);
            // 核心断言：早退发生在拿会话/打断/清桥之前——删掉 early-return 这三条全红
            verify(tsm, never()).getSession(anyString(), anyString());
            verify(askUserBridge, never()).cancelThread(anyString(), anyLong(), anyString());
            verify(runLedgerService, never()).finalizeStalledRun(anyString(), anyString());
            verify(runMapper, never()).selectByRunId(anyString());
            verify(subagentControl, never()).stopChildrenByParentThread(anyString(), anyLong(), anyString());
        }
    }

    @Test
    void matchingRunIdProceedsToRealStopPath() {
        ThreadSessionManager tsm = mock(ThreadSessionManager.class);
        AssistantRunMapper runMapper = mock(AssistantRunMapper.class);
        AssistantAskUserBridge askUserBridge = mock(AssistantAskUserBridge.class);
        RunLedgerService runLedgerService = mock(RunLedgerService.class);
        AssistantInstanceContext instanceContext = mock(AssistantInstanceContext.class);
        AssistantUserQuotaService quotaLookup = mock(AssistantUserQuotaService.class);
        when(runMapper.selectByThread(eq("000000"), eq("thread-1"), eq(7L), anyInt()))
            .thenReturn(List.of(run("run-new", "RUNNING")));
        when(instanceContext.current()).thenReturn("inst-1");
        when(tsm.getSession(anyString(), anyString())).thenReturn(Optional.empty());
        when(quotaLookup.billingAwareLimits(anyString(), anyLong()))
            .thenReturn(new AssistantUserQuotaService.BillingAwareLimits(10, 10, false, true, null, false));
        when(runLedgerService.finalizeStalledRun(anyString(), eq("run-new"))).thenReturn(List.of(run("run-new", "INTERRUPTED")));

        AssistantConversationController c = controller(tsm, runMapper, askUserBridge, runLedgerService,
            instanceContext, quotaLookup, mock(AssistantDailyQuota.class));
        SubagentRunControl subagentControl = mock(SubagentRunControl.class);
        c.setSubagentRunControl(subagentControl);

        try (MockedStatic<TenantHelper> th = Mockito.mockStatic(TenantHelper.class);
             MockedStatic<LoginHelper> lh = Mockito.mockStatic(LoginHelper.class)) {
            th.when(TenantHelper::getTenantId).thenReturn("000000");
            lh.when(LoginHelper::getUserId).thenReturn(7L);

            var resp = c.stop("thread-1", "run-new");

            assertThat(resp.getCode()).isEqualTo(200);
            // 对得上的一轮照常走：拿会话 → 本机已无在跑会话 → 条件收尾 + 清桥
            verify(tsm).getSession(anyString(), eq("thread-1"));
            verify(runLedgerService).finalizeStalledRun("000000", "run-new");
            verify(askUserBridge).cancelThread(anyString(), eq(7L), eq("thread-1"));
            verify(subagentControl).stopChildrenByParentThread("000000", 7L, "thread-1");
        }
    }
}

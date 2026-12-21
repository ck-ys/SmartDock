package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.engine.core.AssistantAskUserBridge;
import com.smartdock.assistant.engine.core.AssistantInstanceContext;
import com.smartdock.assistant.engine.core.AssistantPlanSignal;
import com.smartdock.assistant.engine.persist.AssistantRunRecorder;
import com.smartdock.assistant.domain.vo.CleanupReportVo;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.AssistantActionService;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.service.ConversationMetaService;
import com.smartdock.assistant.service.ConversationResumeService;
import com.smartdock.assistant.service.PersonalDataCleanupService;
import com.smartdock.assistant.service.PurgeService;
import com.smartdock.assistant.service.RunLedgerService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import io.agentscope.spring.boot.agui.common.ThreadSessionManager;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q20-1 管理端清除用户会话：走统一清理服务落清理报告（操作人=当前管理员），
 * 并保留原有按 thread 清缓存的内存收口。
 */
@Tag("local")
@SuppressWarnings({"unchecked", "rawtypes"})
class AssistantConversationPurgeRetentionTest {

    private static final String TENANT = "t1";
    private static final Long ADMIN = 501L;
    private static final Long TARGET = 77L;

    private final PurgeService purgeService = mock(PurgeService.class);
    private final PersonalDataCleanupService personalDataCleanupService =
        mock(PersonalDataCleanupService.class);
    private final AssistantRunRecorder runRecorder = mock(AssistantRunRecorder.class);
    private final ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);

    private final AssistantConversationController controller = new AssistantConversationController(
        mock(ThreadSessionManager.class),
        purgeService,
        mock(RunLedgerService.class),
        mock(AssistantActionService.class),
        mock(ObjectProvider.class),
        runRecorder,
        mock(AssistantRunMapper.class),
        mock(AssistantAskUserBridge.class),
        mock(AssistantPlanSignal.class),
        mock(AssistantInstanceContext.class),
        mock(AssistantDailyQuota.class),
        mock(AssistantUserQuotaService.class),
        mock(ConversationResumeService.class),
        mock(ConversationQueryService.class),
        mock(ConversationMetaService.class),
        scopeResolver,
        personalDataCleanupService,
        mock(com.smartdock.assistant.service.AssistantFolderService.class));

    @Test
    void 管理端清除_走统一清理并记录清理报告_操作人为当前管理员_不直删() {
        when(scopeResolver.resolve()).thenReturn(
            new ActiveScopeResolver.Context(ActiveScopeResolver.Scope.TENANT, TENANT, ADMIN, true, false));
        when(purgeService.threadIdsOfUser(TENANT, TARGET)).thenReturn(List.of("th-1", "th-2"));
        CleanupReportVo report = new CleanupReportVo();
        report.setId(900L);
        when(personalDataCleanupService.cleanupAsOutcome(TENANT, TARGET, ADMIN, null))
            .thenReturn(new PersonalDataCleanupService.CleanupOutcome(report, 42));

        R<Integer> r = controller.purge(TARGET);

        assertThat(r.getCode()).isEqualTo(200);
        assertThat(r.getData()).isEqualTo(42);
        verify(personalDataCleanupService).cleanupAsOutcome(TENANT, TARGET, ADMIN, null);
        // 不能再绕过清理报告直接删表，也不能二次调用框架会话清理（已在清理服务提交后处理）
        verify(purgeService, never()).purgeUser(TENANT, TARGET);
        verify(purgeService, never()).purgeAgentscopeSessions(TENANT, TARGET);
        verify(runRecorder).evictPendingInterrupts(List.of("th-1", "th-2"));
        verify(runRecorder).evictStepBuffers(List.of("th-1", "th-2"));

        InOrder order = inOrder(personalDataCleanupService, runRecorder);
        order.verify(personalDataCleanupService).cleanupAsOutcome(TENANT, TARGET, ADMIN, null);
        order.verify(runRecorder).evictPendingInterrupts(List.of("th-1", "th-2"));
    }

    @Test
    void 管理端清除_清理服务抛出时不清内存缓存() {
        when(scopeResolver.resolve()).thenReturn(
            new ActiveScopeResolver.Context(ActiveScopeResolver.Scope.TENANT, TENANT, ADMIN, true, false));
        when(purgeService.threadIdsOfUser(TENANT, TARGET)).thenReturn(List.of("th-1"));
        when(personalDataCleanupService.cleanupAsOutcome(eq(TENANT), eq(TARGET), eq(ADMIN), isNull()))
            .thenThrow(new IllegalStateException("boom"));

        try {
            controller.purge(TARGET);
        } catch (IllegalStateException expected) {
            // 事务失败如实外抛
        }
        verify(runRecorder, never()).evictPendingInterrupts(List.of("th-1"));
        verify(runRecorder, never()).evictStepBuffers(List.of("th-1"));
    }

    @Test
    void 端点契约_清除接口权限与审计类型保持() throws Exception {
        Method m = AssistantConversationController.class.getMethod("purge", Long.class);
        assertThat(m.getAnnotation(PostMapping.class).value()).containsExactly("/admin/session/purge");
        SaCheckPermission perm = m.getAnnotation(SaCheckPermission.class);
        assertThat(perm.value()).containsExactly("smartdock:assistant:session:manage");
        Log log = m.getAnnotation(Log.class);
        assertThat(log.title()).isEqualTo("AI助手-清除用户会话");
        assertThat(log.businessType()).isEqualTo(BusinessType.DELETE);
    }
}

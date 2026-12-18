package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.vo.AssistantSandboxVo;
import com.smartdock.assistant.service.AssistantSandboxConfigService;
import com.smartdock.assistant.service.AssistantSandboxMetricsService;
import com.smartdock.assistant.support.SandboxAccessResolver;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 契约 §1-A 控制器层：权限门卫沿用原读写校验；成员状态接口普通成员可调且不触达管理员 access resolver。
 */
@Tag("local")
class AssistantSandboxRuntimeEndpointsControllerTest {

    private static final long USER = 20L;

    @Test
    void statusAndRecentRequireReadAndTrialRequiresWrite() {
        AssistantSandboxConfigService configService = mock(AssistantSandboxConfigService.class);
        AssistantSandboxMetricsService metricsService = mock(AssistantSandboxMetricsService.class);
        SandboxAccessResolver access = mock(SandboxAccessResolver.class);
        when(access.resolve(USER)).thenReturn(new SandboxAccessResolver.Access(true, false, "owner 只读"));
        AssistantSandboxVo.StatusVo status = new AssistantSandboxVo.StatusVo("IDLE", "可用·空闲",
            true, true, true, 1L, "NONE", "运行环境可用");
        when(configService.status()).thenReturn(status);
        when(configService.recentTrials()).thenReturn(List.of());
        AssistantSandboxAdminController controller = new AssistantSandboxAdminController(
            configService, metricsService, access);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(USER);
            assertThat(controller.status().getData()).isEqualTo(status);
            assertThat(controller.recentTrials().getData()).isEmpty();
            assertThatThrownBy(controller::trial)
                .isInstanceOf(ServiceException.class)
                .extracting("code").isEqualTo(403);
            verify(configService, never()).trial();
        }
    }

    @Test
    void readDeniedBlocksStatusAndRecentWithoutCallingService() {
        AssistantSandboxConfigService configService = mock(AssistantSandboxConfigService.class);
        AssistantSandboxMetricsService metricsService = mock(AssistantSandboxMetricsService.class);
        SandboxAccessResolver access = mock(SandboxAccessResolver.class);
        when(access.resolve(USER)).thenReturn(new SandboxAccessResolver.Access(false, false, "无权"));
        AssistantSandboxAdminController controller = new AssistantSandboxAdminController(
            configService, metricsService, access);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(USER);
            assertThatThrownBy(controller::status).isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
            assertThatThrownBy(controller::recentTrials).isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
            verifyNoInteractions(configService);
        }
    }

    @Test
    void writerCanRunTrialAndReceivesVo() {
        AssistantSandboxConfigService configService = mock(AssistantSandboxConfigService.class);
        AssistantSandboxMetricsService metricsService = mock(AssistantSandboxMetricsService.class);
        SandboxAccessResolver access = mock(SandboxAccessResolver.class);
        when(access.resolve(USER)).thenReturn(new SandboxAccessResolver.Access(true, true, "平台管理员"));
        AssistantSandboxVo.TrialRunVo vo = new AssistantSandboxVo.TrialRunVo("trial-1", true, 0, false,
            1L, 5100L, "试跑通过", null, 12.5f, 421.0f, 0.3, 1024, "sandbox", true);
        when(configService.trial()).thenReturn(vo);
        AssistantSandboxAdminController controller = new AssistantSandboxAdminController(
            configService, metricsService, access);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(USER);
            assertThat(controller.trial().getData()).isEqualTo(vo);
            verify(configService).trial();
        }
    }

    @Test
    void memberStatusUsesUsePermissionAndAvoidsAdminAccessAndSensitiveFields() throws Exception {
        AssistantSandboxConfigService configService = mock(AssistantSandboxConfigService.class);
        AssistantSandboxMetricsService metricsService = mock(AssistantSandboxMetricsService.class);
        SandboxAccessResolver access = mock(SandboxAccessResolver.class);
        AssistantSandboxVo.MemberStatusVo vo = new AssistantSandboxVo.MemberStatusVo(
            "NOT_READY", false, "DISABLED", "运行环境未开启",
            "这项需要运行环境；管理员开启后可以运行脚本");
        when(configService.memberStatus()).thenReturn(vo);
        AssistantSandboxAdminController controller = new AssistantSandboxAdminController(
            configService, metricsService, access);

        // 普通成员直接调：不经过 LoginHelper / 管理员 accessResolver；accessResolver 即使全拒绝也不影响
        when(access.resolve(USER)).thenReturn(new SandboxAccessResolver.Access(false, false, "普通成员"));
        assertThat(controller.memberStatus().getData()).isEqualTo(vo);
        verifyNoInteractions(access, metricsService);

        String json = new ObjectMapper().writeValueAsString(controller.memberStatus().getData());
        assertThat(json).doesNotContain("/opt", "docker", "api_key", "sandbox-url", "sandbox-api-key",
            "Exception", "http://", "https://", "/work");

        Method method = AssistantSandboxAdminController.class.getMethod("memberStatus");
        SaCheckPermission permission = method.getAnnotation(SaCheckPermission.class);
        assertThat(permission).isNotNull();
        assertThat(permission.value()).containsExactly("smartdock:assistant:use");
    }
}

package com.smartdock.assistant.controller;

import com.smartdock.assistant.domain.bo.AssistantSandboxConfigBo;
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

import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("local")
class AssistantSandboxAdminControllerTest {

    private static final long USER = 20L;

    @Test
    void SoloOwner只读可看配置与指标但禁止保存() {
        AssistantSandboxConfigService configService = mock(AssistantSandboxConfigService.class);
        AssistantSandboxMetricsService metricsService = mock(AssistantSandboxMetricsService.class);
        SandboxAccessResolver access = mock(SandboxAccessResolver.class);
        when(access.resolve(USER)).thenReturn(new SandboxAccessResolver.Access(true, false, "部署 owner 只读"));
        AssistantSandboxVo.ConfigVo cfg = new AssistantSandboxVo.ConfigVo(1, 512, 1024, true, "note", true, 1L, new Date());
        AssistantSandboxVo.MetricsVo met = new AssistantSandboxVo.MetricsVo(true, true, List.of(), List.of(), 1L, null);
        when(configService.current()).thenReturn(cfg);
        when(metricsService.metrics()).thenReturn(met);
        AssistantSandboxAdminController controller = new AssistantSandboxAdminController(configService, metricsService, access);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(USER);
            assertThat(controller.config().getData()).isEqualTo(cfg);
            assertThat(controller.metrics().getData()).isEqualTo(met);
            assertThatThrownBy(() -> controller.saveConfig(new AssistantSandboxConfigBo(1, 512, 1024)))
                .isInstanceOf(ServiceException.class)
                .extracting("code").isEqualTo(403);
            verify(configService, Mockito.never()).save(Mockito.any(), Mockito.any());
        }
    }

    @Test
    void 无权用户三个接口均403且不碰service() {
        AssistantSandboxConfigService configService = mock(AssistantSandboxConfigService.class);
        AssistantSandboxMetricsService metricsService = mock(AssistantSandboxMetricsService.class);
        SandboxAccessResolver access = mock(SandboxAccessResolver.class);
        when(access.resolve(USER)).thenReturn(new SandboxAccessResolver.Access(false, false, "仅平台管理员或部署 owner 可访问"));
        AssistantSandboxAdminController controller = new AssistantSandboxAdminController(configService, metricsService, access);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(USER);
            assertThatThrownBy(controller::config).isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
            assertThatThrownBy(controller::metrics).isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
            assertThatThrownBy(() -> controller.saveConfig(new AssistantSandboxConfigBo(1, 512, 1024)))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
            verifyNoInteractions(configService, metricsService);
        }
    }

    @Test
    void 平台管理员保存时传入操作人() {
        AssistantSandboxConfigService configService = mock(AssistantSandboxConfigService.class);
        AssistantSandboxMetricsService metricsService = mock(AssistantSandboxMetricsService.class);
        SandboxAccessResolver access = mock(SandboxAccessResolver.class);
        when(access.resolve(USER)).thenReturn(new SandboxAccessResolver.Access(true, true, "平台管理员"));
        AssistantSandboxConfigBo bo = new AssistantSandboxConfigBo(2, 1024, 2048);
        AssistantSandboxVo.ConfigVo saved = new AssistantSandboxVo.ConfigVo(2, 1024, 2048, true, "note", true, USER, new Date());
        when(configService.save(bo, USER)).thenReturn(saved);
        AssistantSandboxAdminController controller = new AssistantSandboxAdminController(configService, metricsService, access);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(USER);
            assertThat(controller.saveConfig(bo).getData()).isEqualTo(saved);
            verify(configService).save(bo, USER);
        }
    }
}

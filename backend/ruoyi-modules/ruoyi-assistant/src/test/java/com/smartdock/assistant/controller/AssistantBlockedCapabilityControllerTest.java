package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.bo.BlockedCapabilityNeedBo;
import com.smartdock.assistant.domain.vo.BlockedCapabilityNeedVo;
import com.smartdock.assistant.domain.vo.BlockedCapabilityStatsVo;
import com.smartdock.assistant.service.AssistantBlockedCapabilityService;
import com.smartdock.assistant.support.PlatformAdminResolver;
import com.smartdock.assistant.support.SandboxAccessResolver;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 被挡能力接口控制器（三张板并行 Q2，2026-12-17）：权限串 / 路径映射存在、请求体校验、
 * 统计接口的读权限门卫与跨租户判定接线（平台超管跨租户，租户管理员只看本租户）。
 */
@Tag("local")
class AssistantBlockedCapabilityControllerTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;

    private final AssistantBlockedCapabilityService service = mock(AssistantBlockedCapabilityService.class);
    private final SandboxAccessResolver access = mock(SandboxAccessResolver.class);
    private final PlatformAdminResolver platform = mock(PlatformAdminResolver.class);

    private class TestController extends AssistantBlockedCapabilityController {
        TestController() {
            super(service, access, platform);
        }

        @Override
        protected String tenantId() {
            return TENANT;
        }

        @Override
        protected Long userId() {
            return USER;
        }
    }

    @Test
    void 接口路径与权限串存在() throws Exception {
        Class<?> clazz = AssistantBlockedCapabilityController.class;
        assertThat(clazz.getAnnotation(RequestMapping.class).value()).containsExactly("/assistant");

        Method need = clazz.getMethod("need", BlockedCapabilityNeedBo.class);
        assertThat(need.getAnnotation(SaCheckPermission.class).value()).containsExactly("smartdock:assistant:use");
        assertThat(need.getAnnotation(PostMapping.class).value()).containsExactly("/blocked-capability/need");

        Method stats = clazz.getMethod("stats", Integer.class);
        assertThat(stats.getAnnotation(SaCheckPermission.class).value()).containsExactly("smartdock:assistant:runtime");
        assertThat(stats.getAnnotation(GetMapping.class).value()).containsExactly("/admin/blocked-capability/stats");
    }

    @Test
    void 点我需要这个能力_请求体为空400_不碰服务() {
        TestController controller = new TestController();
        assertThatThrownBy(() -> controller.need(null))
            .isInstanceOf(ServiceException.class)
            .extracting("code").isEqualTo(400);
        verifyNoInteractions(service);
    }

    @Test
    void 点我需要这个能力_委托服务并回ok_recorded() {
        when(service.recordFromButton(TENANT, USER, "th-1", "跑脚本"))
            .thenReturn(new BlockedCapabilityNeedVo(true, true));
        BlockedCapabilityNeedBo bo = new BlockedCapabilityNeedBo();
        bo.setThreadId("th-1");
        bo.setNeed("跑脚本");

        BlockedCapabilityNeedVo data = new TestController().need(bo).getData();

        assertThat(data.isOk()).isTrue();
        assertThat(data.isRecorded()).isTrue();
        verify(service).recordFromButton(TENANT, USER, "th-1", "跑脚本");
    }

    @Test
    void 管理台统计_无读权限403且不统计() {
        when(access.resolve(USER)).thenReturn(new SandboxAccessResolver.Access(false, false, "仅平台管理员或部署 owner 可访问"));

        assertThatThrownBy(() -> new TestController().stats(7))
            .isInstanceOf(ServiceException.class)
            .extracting("code").isEqualTo(403);
        verify(service, never()).stats(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void 管理台统计_租户管理员只统计本租户不跨租户() {
        BlockedCapabilityStatsVo vo = new BlockedCapabilityStatsVo();
        when(access.resolve(USER)).thenReturn(new SandboxAccessResolver.Access(true, false, "部署 owner 只读"));
        when(platform.isPlatformAdmin(USER)).thenReturn(false);
        when(service.stats(TENANT, 7, false)).thenReturn(vo);

        BlockedCapabilityStatsVo data = new TestController().stats(7).getData();

        assertThat(data).isSameAs(vo);
        verify(service).stats(TENANT, 7, false);
    }

    @Test
    void 管理台统计_平台超管才跨租户() {
        BlockedCapabilityStatsVo vo = new BlockedCapabilityStatsVo();
        when(access.resolve(USER)).thenReturn(new SandboxAccessResolver.Access(true, true, "平台管理员"));
        when(platform.isPlatformAdmin(USER)).thenReturn(true);
        when(service.stats(TENANT, null, true)).thenReturn(vo);

        BlockedCapabilityStatsVo data = new TestController().stats(null).getData();

        assertThat(data).isSameAs(vo);
        verify(service).stats(TENANT, null, true);
    }
}

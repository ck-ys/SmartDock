package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import com.smartdock.assistant.domain.vo.AssistantExpertListVo;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantExpertService;
import com.smartdock.assistant.service.AssistantSubagentDefService;
import com.smartdock.assistant.service.AssistantSubagentQueryService;
import com.smartdock.assistant.service.AssistantSubagentRunService;
import com.smartdock.assistant.support.PlatformAdminResolver;
import org.dromara.common.core.domain.R;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * GET /assistant/subagent/experts 控制器契约：路径、use 权限、canEdit 透传与参数透传。
 */
@Tag("local")
class AssistantExpertControllerTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private final AssistantExpertService expertService = mock(AssistantExpertService.class);

    private AssistantSubagentController ctrl(boolean canEdit) {
        return ctrl(canEdit, canEdit);
    }

    private AssistantSubagentController ctrl(boolean canEdit, boolean canViewAll) {
        AssistantSubagentController c = new AssistantSubagentController(
            mock(AssistantSubagentDefService.class),
            mock(AssistantSubagentQueryService.class),
            mock(AssistantSubagentRunService.class),
            mock(AssistantConfigService.class),
            mock(PlatformAdminResolver.class)) {
            @Override
            protected String currentTenantId() {
                return TENANT;
            }

            @Override
            protected Long currentUserId() {
                return USER;
            }

            @Override
            protected boolean canEdit(Long userId) {
                return canEdit;
            }

            @Override
            protected boolean canViewAll(Long userId) {
                return canViewAll;
            }
        };
        c.setExpertService(expertService);
        return c;
    }

    @Test
    void 注解契约_路径experts与use权限() throws Exception {
        var m = AssistantSubagentController.class.getMethod("experts", String.class, String.class, String.class);
        assertThat(m.getAnnotation(GetMapping.class).value()).containsExactly("/experts");
        assertThat(m.getAnnotation(SaCheckPermission.class).value()).containsExactly("smartdock:assistant:use");
    }

    @Test
    void 委托服务并透传canEdit与过滤参数() {
        AssistantExpertListVo expected = new AssistantExpertListVo(List.of());
        when(expertService.listExperts(TENANT, true, true, "法务合规", "shared", "合同")).thenReturn(expected);

        R<AssistantExpertListVo> res = ctrl(true).experts("法务合规", "shared", "合同");

        assertThat(res.getData()).isSameAs(expected);
        verify(expertService).listExperts(TENANT, true, true, "法务合规", "shared", "合同");

        when(expertService.listExperts(TENANT, false, false, null, null, null)).thenReturn(expected);
        assertThat(ctrl(false).experts(null, null, null).getData()).isSameAs(expected);
        verify(expertService).listExperts(TENANT, false, false, null, null, null);
    }

    @Test
    void 只读管理员_透传canEdit为false且canViewAll为true() {
        AssistantExpertListVo expected = new AssistantExpertListVo(List.of());
        when(expertService.listExperts(TENANT, false, true, null, "pending", null)).thenReturn(expected);

        R<AssistantExpertListVo> res = ctrl(false, true).experts(null, "pending", null);

        assertThat(res.getData()).isSameAs(expected);
        verify(expertService).listExperts(TENANT, false, true, null, "pending", null);
    }

    @Test
    void canViewAll判定_平台管理员为真_否则无SaToken上下文按无权处理() {
        PlatformAdminResolver resolver = mock(PlatformAdminResolver.class);
        AssistantSubagentController c = new AssistantSubagentController(
            mock(AssistantSubagentDefService.class),
            mock(AssistantSubagentQueryService.class),
            mock(AssistantSubagentRunService.class),
            mock(AssistantConfigService.class),
            resolver);
        when(resolver.isPlatformAdmin(USER)).thenReturn(true);
        assertThat(c.canViewAll(USER)).isTrue();

        when(resolver.isPlatformAdmin(USER)).thenReturn(false);
        assertThat(c.canViewAll(USER)).isFalse();
        assertThat(c.canViewAll(null)).isFalse();
    }

    @Test
    void canViewAll判定_只读管理员按expertReview或config权限串放行_其余为假() {
        PlatformAdminResolver resolver = mock(PlatformAdminResolver.class);
        AssistantSubagentController c = new AssistantSubagentController(
            mock(AssistantSubagentDefService.class),
            mock(AssistantSubagentQueryService.class),
            mock(AssistantSubagentRunService.class),
            mock(AssistantConfigService.class),
            resolver);

        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            assertThat(c.canViewAll(USER)).isFalse();
            stp.when(() -> StpUtil.hasPermission("smartdock:assistant:expert:review")).thenReturn(true);
            assertThat(c.canViewAll(USER)).isTrue();
        }
        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            stp.when(() -> StpUtil.hasPermission("smartdock:assistant:config")).thenReturn(true);
            assertThat(c.canViewAll(USER)).isTrue();
        }
        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            stp.when(() -> StpUtil.hasPermission("smartdock:assistant:subagent:edit")).thenReturn(true);
            assertThat(c.canViewAll(USER)).isTrue();
        }
        assertThat(c.canViewAll(null)).isFalse();
    }
}

package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.service.AssistantBillingDisableGuard;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.support.AssistantTenantMemberGuard;
import com.smartdock.assistant.support.PlatformAdminResolver;
import com.smartdock.shared.tenant.support.TenantContext;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.service.ISysUserService;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q21（2026-12-16）：POST /assistant/quota/unlimited 权限/二次确认/撤销/审计契约。
 */
@Tag("local")
class AssistantQuotaControllerUnlimitedTest {

    private static final String TENANT = "111111";
    private static final long OPERATOR = 66L;
    private static final long USER = 7001L;

    private AssistantUserQuotaService quotaService;
    private PlatformAdminResolver resolver;
    private AssistantBillingDisableGuard guard;
    private TenantContext tenantContext;
    private ISysUserService userService;
    private AssistantQuotaController controller;

    private void setUp(boolean platformAdmin) {
        quotaService = mock(AssistantUserQuotaService.class);
        resolver = mock(PlatformAdminResolver.class);
        guard = mock(AssistantBillingDisableGuard.class);
        tenantContext = mock(TenantContext.class);
        userService = mock(ISysUserService.class);
        when(resolver.isPlatformAdmin(OPERATOR)).thenReturn(platformAdmin);
        when(tenantContext.resolveTenantId()).thenReturn(TENANT);
        SysUserVo member = new SysUserVo();
        member.setUserId(USER);
        member.setTenantId(TENANT);
        when(userService.selectUserById(USER)).thenReturn(member);
        controller = new AssistantQuotaController(quotaService, resolver, guard, tenantContext,
            new AssistantTenantMemberGuard(userService));
    }

    private static Map<String, Object> body(Long userId, Object unlimited, Object confirm) {
        Map<String, Object> m = new HashMap<>();
        if (userId != null) {
            m.put("userId", userId);
        }
        if (unlimited != null) {
            m.put("unlimited", unlimited);
        }
        if (confirm != null) {
            m.put("confirm", confirm);
        }
        return m;
    }

    @Test
    void 非平台管理员开启与撤销均403且不调用service() {
        setUp(false);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(OPERATOR);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT);
            assertThatThrownBy(() -> controller.unlimited(body(USER, true, true)))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
            assertThatThrownBy(() -> controller.unlimited(body(USER, false, null)))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
            assertThatThrownBy(() -> controller.unlimited(null))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
            verifyNoInteractions(quotaService);
        }
    }

    @Test
    void 开启必须二次确认_平台管理员确认后才调用service() {
        setUp(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(OPERATOR);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT);
            // 缺 confirm / confirm=false 都拒
            assertThatThrownBy(() -> controller.unlimited(body(USER, true, null)))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
            assertThatThrownBy(() -> controller.unlimited(body(USER, true, false)))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
            verifyNoInteractions(quotaService);

            controller.unlimited(body(USER, true, true));
            verify(quotaService).setUnlimited(TENANT, USER, true, OPERATOR);
            // 字符串 "true" 同样接受（前端 JSON 布尔归一）
            controller.unlimited(body(USER, true, "true"));
            verify(quotaService, Mockito.times(2)).setUnlimited(TENANT, USER, true, OPERATOR);
        }
    }

    @Test
    void 撤销可逆且无需确认() {
        setUp(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(OPERATOR);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT);
            controller.unlimited(body(USER, false, null));
            verify(quotaService).setUnlimited(TENANT, USER, false, OPERATOR);
        }
    }

    @Test
    void 缺成员或非法布尔参数返回400() {
        setUp(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(OPERATOR);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT);
            assertThatThrownBy(() -> controller.unlimited(body(null, true, true)))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
            assertThatThrownBy(() -> controller.unlimited(body(USER, null, true)))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
            assertThatThrownBy(() -> controller.unlimited(body(null, null, null)))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
            assertThatThrownBy(() -> controller.unlimited(body(USER, "maybe", true)))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
            assertThatThrownBy(() -> controller.unlimited(body(USER, true, "maybe")))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
            assertThatThrownBy(() -> controller.unlimited(null))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
            verifyNoInteractions(quotaService);
        }
    }

    @Test
    void 额度操作使用统一租户上下文_平台管理员切租户时不用登录租户() {
        setUp(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(OPERATOR);
            login.when(LoginHelper::getTenantId).thenReturn("login-tenant");
            when(tenantContext.resolveTenantId()).thenReturn("selected-tenant");
            SysUserVo member = new SysUserVo();
            member.setUserId(USER);
            member.setTenantId("selected-tenant");
            when(userService.selectUserById(USER)).thenReturn(member);

            controller.unlimited(body(USER, true, true));
            verify(quotaService).setUnlimited("selected-tenant", USER, true, OPERATOR);
        }
    }

    @Test
    void 目标成员属于其它租户或无此人_400且不调用service() {
        setUp(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(OPERATOR);
            SysUserVo other = new SysUserVo();
            other.setUserId(USER);
            other.setTenantId("other-tenant");
            when(userService.selectUserById(USER)).thenReturn(other);
            assertThatThrownBy(() -> controller.unlimited(body(USER, true, true)))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
            when(userService.selectUserById(USER)).thenReturn(null);
            assertThatThrownBy(() -> controller.unlimited(body(USER, false, null)))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
            assertThatThrownBy(() -> controller.reset(body(USER, null, null)))
                .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
            verifyNoInteractions(quotaService);
        }
    }

    @Test
    void 接口权限串固定为额度编辑三段式_并写审计日志() throws Exception {
        Method m = AssistantQuotaController.class.getMethod("unlimited", Map.class);
        SaCheckPermission perm = m.getAnnotation(SaCheckPermission.class);
        assertThat(perm).isNotNull();
        assertThat(perm.value()).containsExactly("smartdock:assistant:quota:edit");
        Log audit = m.getAnnotation(Log.class);
        assertThat(audit).isNotNull();
        assertThat(audit.title()).contains("额度不限");
        assertThat(audit.businessType()).isEqualTo(BusinessType.UPDATE);
    }
}

package com.smartdock.assistant.support;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q22/03C activeScope 后端契约：X-Active-Scope（缺省 tenant）+ X-Active-Tenant 必须与
 * 生效租户一致；非法报 400，租户不一致报 403；普通成员不可借 tenant 作用域管理配置。
 */
@Tag("local")
class ActiveScopeResolverTest {

    private static final String TENANT_A = "t-a";
    private static final String TENANT_B = "t-b";
    private static final long MEMBER_ID = 1001L;
    private static final long ADMIN_ID = 3001L;

    private final com.smartdock.shared.tenant.support.TenantContext tenantContext =
        mock(com.smartdock.shared.tenant.support.TenantContext.class);
    private final ActiveScopeResolver resolver = new ActiveScopeResolver(tenantContext);

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private MockedStatic<LoginHelper> loginAs(long userId, String loginTenant) {
        MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
        login.when(LoginHelper::getUserId).thenReturn(userId);
        login.when(LoginHelper::getTenantId).thenReturn(loginTenant);
        return login;
    }

    private void memberContext() {
        when(tenantContext.resolveTenantId(null)).thenReturn(TENANT_A);
        when(tenantContext.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        when(tenantContext.hasMenuPermission(MEMBER_ID, "*:*:*")).thenReturn(false);
        when(tenantContext.hasMenuPermission(MEMBER_ID, "smartdock:assistant:config")).thenReturn(false);
    }

    @Test
    void 缺省头_按tenant作用域和生效租户() {
        memberContext();
        try (MockedStatic<LoginHelper> ignored = loginAs(MEMBER_ID, TENANT_A)) {
            ActiveScopeResolver.Context ctx = resolver.resolve(null, null);

            assertThat(ctx.scope()).isEqualTo(ActiveScopeResolver.Scope.TENANT);
            assertThat(ctx.tenantId()).isEqualTo(TENANT_A);
            assertThat(ctx.userId()).isEqualTo(MEMBER_ID);
            assertThat(ctx.platformAdmin()).isFalse();
            assertThat(ctx.configManager()).isFalse();
        }
    }

    @Test
    void 三个合法作用域_都返回同一生效租户() {
        memberContext();
        try (MockedStatic<LoginHelper> ignored = loginAs(MEMBER_ID, TENANT_A)) {
            for (String raw : new String[]{"personal", "company", "tenant"}) {
                ActiveScopeResolver.Context ctx = resolver.resolve(raw, TENANT_A);
                assertThat(ctx.scope().wireValue()).isEqualTo(raw);
                assertThat(ctx.tenantId()).isEqualTo(TENANT_A);
            }
        }
    }

    @Test
    void 大小写空格归一_空白缺省tenant() {
        memberContext();
        try (MockedStatic<LoginHelper> ignored = loginAs(MEMBER_ID, TENANT_A)) {
            assertThat(resolver.resolve(" COMPANY ", TENANT_A).scope())
                .isEqualTo(ActiveScopeResolver.Scope.COMPANY);
            assertThat(resolver.resolve("   ", TENANT_A).scope())
                .isEqualTo(ActiveScopeResolver.Scope.TENANT);
        }
    }

    @Test
    void 非法作用域_400() {
        try (MockedStatic<LoginHelper> ignored = loginAs(MEMBER_ID, TENANT_A)) {
            assertThatThrownBy(() -> resolver.resolve("team", TENANT_A))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
    }

    @Test
    void 租户头不一致_403() {
        memberContext();
        try (MockedStatic<LoginHelper> ignored = loginAs(MEMBER_ID, TENANT_A)) {
            assertThatThrownBy(() -> resolver.resolve("tenant", TENANT_B))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
    }

    @Test
    void 普通成员_租户作用域也不能管理配置() {
        memberContext();
        try (MockedStatic<LoginHelper> ignored = loginAs(MEMBER_ID, TENANT_A)) {
            ActiveScopeResolver.Context ctx = resolver.resolve("tenant", TENANT_A);
            assertThat(ctx.configManager()).isFalse();
            assertThatThrownBy(ctx::requireConfigPermission)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
    }

    @Test
    void 普通成员_有config权限可管理配置_但平台管理员仍为false() {
        when(tenantContext.resolveTenantId(null)).thenReturn(TENANT_A);
        when(tenantContext.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        when(tenantContext.hasMenuPermission(MEMBER_ID, "*:*:*")).thenReturn(false);
        when(tenantContext.hasMenuPermission(MEMBER_ID, "smartdock:assistant:config")).thenReturn(true);
        try (MockedStatic<LoginHelper> ignored = loginAs(MEMBER_ID, TENANT_A)) {
            ActiveScopeResolver.Context ctx = resolver.resolve("company", TENANT_A);
            assertThat(ctx.configManager()).isTrue();
            assertThat(ctx.platformAdmin()).isFalse();
            ctx.requireConfigPermission();
        }
    }

    @Test
    void 平台管理员_跟随动态选中租户_头一致放行_不一致403() {
        when(tenantContext.isPlatformAdmin(ADMIN_ID)).thenReturn(true);
        when(tenantContext.resolveTenantId(null)).thenReturn(TENANT_B);
        when(tenantContext.hasMenuPermission(ADMIN_ID, "*:*:*")).thenReturn(true);
        try (MockedStatic<LoginHelper> ignored = loginAs(ADMIN_ID, "000000")) {
            ActiveScopeResolver.Context ctx = resolver.resolve("personal", TENANT_B);
            assertThat(ctx.scope()).isEqualTo(ActiveScopeResolver.Scope.PERSONAL);
            assertThat(ctx.tenantId()).isEqualTo(TENANT_B);
            assertThat(ctx.platformAdmin()).isTrue();
            assertThat(ctx.configManager()).isTrue();

            assertThatThrownBy(() -> resolver.resolve("personal", "000000"))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
    }

    @Test
    void 从当前请求读头_并能识别非法头() {
        memberContext();
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Active-Scope", "company");
        req.addHeader("X-Active-Tenant", TENANT_A);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
        try (MockedStatic<LoginHelper> ignored = loginAs(MEMBER_ID, TENANT_A)) {
            ActiveScopeResolver.Context ctx = resolver.resolve();
            assertThat(ctx.scope()).isEqualTo(ActiveScopeResolver.Scope.COMPANY);
            assertThat(ctx.tenantId()).isEqualTo(TENANT_A);
        }

        MockHttpServletRequest bad = new MockHttpServletRequest();
        bad.addHeader("X-Active-Scope", "bad-scope");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(bad));
        try (MockedStatic<LoginHelper> ignored = loginAs(MEMBER_ID, TENANT_A)) {
            assertThatThrownBy(resolver::resolve)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
    }

    @Test
    void 租户停用_在个人和公司作用域也都403() {
        when(tenantContext.resolveTenantId(null))
            .thenThrow(new ServiceException("租户已停用", 403));
        try (MockedStatic<LoginHelper> ignored = loginAs(MEMBER_ID, TENANT_A)) {
            for (String scope : new String[]{"personal", "company", "tenant"}) {
                assertThatThrownBy(() -> resolver.resolve(scope, TENANT_A))
                    .isInstanceOf(ServiceException.class)
                    .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
            }
            verify(tenantContext, Mockito.atLeastOnce()).resolveTenantId(null);
        }
    }

    @Test
    void 未登录_401() {
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(null);
            assertThatThrownBy(() -> resolver.resolve("personal", TENANT_A))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(401));
        }
    }
}

package com.smartdock.shared.tenant.support;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.vo.SysTenantVo;
import org.dromara.system.service.ISysTenantService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q22-1 统一租户上下文：动态租户优先、登录租户回退、校验租户启用；
 * 非平台管理员强制本租户，传其它租户 403。
 */
@Tag("local")
class TenantContextTest {

    private static final String TENANT_A = "t-a";
    private static final String TENANT_B = "t-b";
    private static final long MEMBER_ID = 1001L;
    private static final long PLATFORM_ADMIN_ID = 3001L;
    private static final long TENANT_ADMIN_ID = 2001L;

    private final ISysTenantService tenantService = mock(ISysTenantService.class);
    private final PermissionService permissionService = mock(PermissionService.class);
    private final TenantContext context = new TenantContext(tenantService, permissionService);

    private static SysTenantVo tenant(String tenantId, String status, Date expireTime) {
        SysTenantVo vo = new SysTenantVo();
        vo.setTenantId(tenantId);
        vo.setStatus(status);
        vo.setExpireTime(expireTime);
        return vo;
    }

    private void stubAllTenantsLoginable() {
        when(tenantService.queryByTenantId(anyString())).thenAnswer(inv ->
            tenant(inv.getArgument(0), "0", null));
    }

    @Test
    void 平台管理员_传选中租户_按选中租户返回并校验启用() {
        stubAllTenantsLoginable();
        when(permissionService.isPlatformAdmin(PLATFORM_ADMIN_ID)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");

            assertThat(context.resolveTenantId(TENANT_B)).isEqualTo(TENANT_B);
            verify(tenantService).queryByTenantId(TENANT_B);
        }
    }

    @Test
    void 平台管理员_未传选中租户_动态租户优先() {
        stubAllTenantsLoginable();
        when(permissionService.isPlatformAdmin(PLATFORM_ADMIN_ID)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            tenant.when(TenantHelper::getTenantId).thenReturn(TENANT_B);

            assertThat(context.resolveTenantId()).isEqualTo(TENANT_B);
            verify(tenantService).queryByTenantId(TENANT_B);
        }
    }

    @Test
    void 平台管理员_动态租户为空_回退登录租户() {
        when(permissionService.isPlatformAdmin(PLATFORM_ADMIN_ID)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            tenant.when(TenantHelper::getTenantId).thenReturn(null);

            assertThat(context.resolveTenantId()).isEqualTo("000000");
            verify(tenantService, never()).queryByTenantId(anyString());
        }
    }

    @Test
    void 非平台管理员_强制登录租户_忽略动态租户() {
        stubAllTenantsLoginable();
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            tenant.when(TenantHelper::getTenantId).thenReturn(TENANT_B);

            assertThat(context.resolveTenantId()).isEqualTo(TENANT_A);
            assertThat(context.resolveTenantId(TENANT_A)).isEqualTo(TENANT_A);
            verify(tenantService, org.mockito.Mockito.atLeastOnce()).queryByTenantId(TENANT_A);
            verify(tenantService, never()).queryByTenantId(TENANT_B);
        }
    }

    @Test
    void 非平台管理员_传其它租户_403且不查租户表() {
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            tenant.when(TenantHelper::getTenantId).thenReturn(null);

            assertThatThrownBy(() -> context.resolveTenantId(TENANT_B))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
            verify(tenantService, never()).queryByTenantId(anyString());
        }
    }

    @Test
    void 租户管理员_非平台_同样强制本租户() {
        stubAllTenantsLoginable();
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            tenant.when(TenantHelper::getTenantId).thenReturn(TENANT_B);

            assertThatThrownBy(() -> context.resolveTenantId(TENANT_B))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
    }

    @Test
    void 租户已停用_无论哪个入口都403() {
        when(tenantService.queryByTenantId(TENANT_B)).thenReturn(tenant(TENANT_B, "1", null));
        when(permissionService.isPlatformAdmin(PLATFORM_ADMIN_ID)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            tenant.when(TenantHelper::getTenantId).thenReturn(TENANT_B);

            assertThatThrownBy(() -> context.resolveTenantId())
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
            assertThatThrownBy(() -> context.resolveTenantId(TENANT_B))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
    }

    @Test
    void 租户已过期_403() {
        when(tenantService.queryByTenantId(TENANT_B))
            .thenReturn(tenant(TENANT_B, "0", new Date(System.currentTimeMillis() - 60_000L)));
        when(permissionService.isPlatformAdmin(PLATFORM_ADMIN_ID)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");

            assertThatThrownBy(() -> context.resolveTenantId(TENANT_B))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
    }

    @Test
    void 租户不存在_403() {
        when(tenantService.queryByTenantId(TENANT_B)).thenReturn(null);
        when(permissionService.isPlatformAdmin(PLATFORM_ADMIN_ID)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            tenant.when(TenantHelper::getTenantId).thenReturn("000000");

            assertThatThrownBy(() -> context.resolveTenantId(TENANT_B))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
    }

    @Test
    void 默认租户000000_豁免启用校验() {
        when(permissionService.isPlatformAdmin(PLATFORM_ADMIN_ID)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            tenant.when(TenantHelper::getTenantId).thenReturn(null);

            assertThat(context.resolveTenantId()).isEqualTo("000000");
            verify(tenantService, never()).queryByTenantId(anyString());
        }
    }

    @Test
    void 未登录_401() {
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(null);

            assertThatThrownBy(() -> context.resolveTenantId())
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(401));
        }
    }

    @Test
    void allowSelectedTenant_true_成本看板等跨租户权限串可显式选租户并校验启用() {
        stubAllTenantsLoginable();
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            tenant.when(TenantHelper::getTenantId).thenReturn(TENANT_B);

            assertThat(context.resolveTenantId(TENANT_B, true)).isEqualTo(TENANT_B);
            verify(tenantService).queryByTenantId(TENANT_B);
        }
    }

    @Test
    void allowSelectedTenant_false_非平台传其它租户仍403() {
        stubAllTenantsLoginable();
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            tenant.when(TenantHelper::getTenantId).thenReturn(TENANT_B);

            assertThatThrownBy(() -> context.resolveTenantId(TENANT_B, false))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
            assertThat(context.resolveTenantId(null, false)).isEqualTo(TENANT_A);
            verify(tenantService, never()).queryByTenantId(TENANT_B);
            verify(tenantService, org.mockito.Mockito.atLeastOnce()).queryByTenantId(TENANT_A);
        }
    }

    @Test
    void allowSelectedTenant_true_未显式传租户时动态租户优先登录回退() {
        stubAllTenantsLoginable();
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            tenant.when(TenantHelper::getTenantId).thenReturn(TENANT_B);
            assertThat(context.resolveTenantId(null, true)).isEqualTo(TENANT_B);

            tenant.when(TenantHelper::getTenantId).thenReturn(null);
            assertThat(context.resolveTenantId(null, true)).isEqualTo(TENANT_A);
        }
    }

    @Test
    void allowSelectedTenant_true_选中停用租户仍403() {
        when(tenantService.queryByTenantId(TENANT_B)).thenReturn(tenant(TENANT_B, "1", null));
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            tenant.when(TenantHelper::getTenantId).thenReturn(null);

            assertThatThrownBy(() -> context.resolveTenantId(TENANT_B, true))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
    }

    @Test
    void 未登录租户上下文缺失_403() {
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(null);
            tenant.when(TenantHelper::getTenantId).thenReturn(null);

            assertThatThrownBy(() -> context.resolveTenantId())
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
    }
}

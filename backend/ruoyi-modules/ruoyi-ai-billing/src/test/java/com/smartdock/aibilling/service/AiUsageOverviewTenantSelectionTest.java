package com.smartdock.aibilling.service;

import com.smartdock.mapper.AiUsageAnalysisMapper;
import com.smartdock.shared.tenant.support.TenantContext;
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

import java.util.HashMap;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("local")
class AiUsageOverviewTenantSelectionTest {

    private static final String TENANT_A = "t-a";
    private static final String TENANT_B = "t-b";
    private static final long MEMBER_ID = 1001L;
    private static final long ADMIN_ID = 3001L;

    private final AiUsageAnalysisMapper mapper = mock(AiUsageAnalysisMapper.class);
    private final PermissionService permissionService = mock(PermissionService.class);
    private final BillingGate billingGate = mock(BillingGate.class);
    private final ISysTenantService tenantService = mock(ISysTenantService.class);
    private final TenantContext tenantContext = new TenantContext(tenantService, permissionService);
    private final AiUsageOverviewService service =
        new AiUsageOverviewService(mapper, permissionService, billingGate, tenantContext);

    private static SysTenantVo tenant(String id, String status) {
        SysTenantVo vo = new SysTenantVo();
        vo.setTenantId(id);
        vo.setStatus(status);
        return vo;
    }

    @Test
    void platformAdminFollowsDynamicSelectedTenantForOverviewAndByOperator() {
        when(permissionService.isPlatformAdmin(ADMIN_ID)).thenReturn(true);
        when(permissionService.getMenuPermission(ADMIN_ID)).thenReturn(Set.of("*:*:*"));
        when(tenantService.queryByTenantId(TENANT_B)).thenReturn(tenant(TENANT_B, "0"));
        when(mapper.selectUsageOverview(eq(TENANT_B), isNull(), any(), any(), any(), any()))
            .thenReturn(new HashMap<>());
        when(mapper.selectUsageByOperator(eq(TENANT_B), isNull(), any(), any())).thenReturn(java.util.List.of());

        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            tenant.when(TenantHelper::getTenantId).thenReturn(TENANT_B);

            service.overview(null);
            service.byOperator(null, null, null, null);
        }

        verify(mapper).selectUsageOverview(eq(TENANT_B), isNull(), any(), any(), any(), any());
        verify(mapper).selectUsageByOperator(eq(TENANT_B), isNull(), any(), any());
    }

    @Test
    void ordinaryMemberCrossTenantRequestIsRejected403() {
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        when(permissionService.getMenuPermission(MEMBER_ID)).thenReturn(Set.of("smartdock:usage:view"));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            tenant.when(TenantHelper::getTenantId).thenReturn(null);

            assertThatThrownBy(() -> service.overview(TENANT_B))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(mapper, never()).selectUsageOverview(any(), any(), any(), any(), any(), any());
        verify(mapper, never()).selectUsageByOperator(any(), any(), any(), any());
    }

    @Test
    void disabledTenantIsRejected403BeforeMapperQuery() {
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        when(permissionService.getMenuPermission(MEMBER_ID)).thenReturn(Set.of("smartdock:usage:view"));
        when(tenantService.queryByTenantId(TENANT_A)).thenReturn(tenant(TENANT_A, "1"));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            tenant.when(TenantHelper::getTenantId).thenReturn(null);

            assertThatThrownBy(() -> service.overview(null))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(mapper, never()).selectUsageOverview(any(), any(), any(), any(), any(), any());
    }
}

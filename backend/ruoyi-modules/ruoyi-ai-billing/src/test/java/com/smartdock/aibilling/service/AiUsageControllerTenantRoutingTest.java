package com.smartdock.aibilling.service;

import com.smartdock.aibilling.domain.vo.AiUsageByOperatorVo;
import com.smartdock.aibilling.domain.vo.AiUsageOverviewVo;
import com.smartdock.controller.AiUsageController;
import com.smartdock.domain.bo.AiUsageQueryBo;
import com.smartdock.service.support.AiUsageAnalysisService;
import com.smartdock.shared.tenant.support.TenantContext;
import jakarta.servlet.http.HttpServletResponse;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.excel.utils.ExcelUtil;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("local")
class AiUsageControllerTenantRoutingTest {

    private static final long PLATFORM_USER_ID = 9001L;
    private static final long MEMBER_USER_ID = 1001L;
    private static final String PERM_PLATFORM = "smartdock:usage:platform";

    private final AiUsageQueryService usageQueryService = mock(AiUsageQueryService.class);
    private final AiUsageAnalysisService analysisService = mock(AiUsageAnalysisService.class);
    private final AiUsageOverviewService overviewService = mock(AiUsageOverviewService.class);
    private final TenantContext tenantContext = mock(TenantContext.class);
    private final AiUsageController controller =
        new AiUsageController(usageQueryService, analysisService, overviewService, tenantContext);

    private static void assert403(ThrowingCallable call) {
        assertThatThrownBy(call)
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
    }

    @Test
    void selectedTenantBFlowsToDetailSummaryAnalysisAndExports() {
        when(tenantContext.isPlatformAdmin(PLATFORM_USER_ID)).thenReturn(true);
        when(tenantContext.resolveTenantId("t-b", true)).thenReturn("t-b");
        AiUsageQueryBo bo = new AiUsageQueryBo();
        bo.setTenantId("t-b");
        PageQuery pageQuery = new PageQuery(1, 10);
        when(usageQueryService.usagePage("t-b", bo, pageQuery)).thenReturn(null);
        when(usageQueryService.usageSummary("t-b")).thenReturn(Map.of());
        when(usageQueryService.usageExportList("t-b", bo)).thenReturn(List.of());
        when(analysisService.analysis("t-b", "2026-01-01", "2026-01-31")).thenReturn(Map.of());
        when(analysisService.dailyModelRows("t-b", "2026-01-01", "2026-01-31")).thenReturn(List.of());
        HttpServletResponse response = mock(HttpServletResponse.class);

        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_USER_ID);
            controller.list(bo, pageQuery);
            controller.summary("t-b");
            controller.analysis("2026-01-01", "2026-01-31", "t-b");
            try (MockedStatic<ExcelUtil> ignored = Mockito.mockStatic(ExcelUtil.class)) {
                controller.export(response, bo);
                controller.exportAnalysis(response, "2026-01-01", "2026-01-31", "t-b");
            }
        }

        verify(tenantContext, org.mockito.Mockito.times(5)).resolveTenantId("t-b", true);
        verify(tenantContext, org.mockito.Mockito.times(5)).isPlatformAdmin(PLATFORM_USER_ID);
        verify(usageQueryService).usagePage("t-b", bo, pageQuery);
        verify(usageQueryService).usageSummary("t-b");
        verify(usageQueryService).usageExportList("t-b", bo);
        verify(analysisService).analysis("t-b", "2026-01-01", "2026-01-31");
        verify(analysisService).dailyModelRows("t-b", "2026-01-01", "2026-01-31");
    }

    /** 与 AiUsageOverviewService 同口径：持有 smartdock:usage:platform 也按跨租户能力放行 */
    @Test
    void usagePlatformPermissionWithoutPlatformAdminStillRoutesSelectedTenant() {
        when(tenantContext.isPlatformAdmin(MEMBER_USER_ID)).thenReturn(false);
        when(tenantContext.hasMenuPermission(MEMBER_USER_ID, PERM_PLATFORM)).thenReturn(true);
        when(tenantContext.resolveTenantId("t-b", true)).thenReturn("t-b");
        when(usageQueryService.usageSummary("t-b")).thenReturn(Map.of());

        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_USER_ID);
            controller.summary("t-b");
        }

        verify(tenantContext).hasMenuPermission(MEMBER_USER_ID, PERM_PLATFORM);
        verify(tenantContext).resolveTenantId("t-b", true);
        verify(usageQueryService).usageSummary("t-b");
    }

    @Test
    void overviewAndByOperatorForwardSelectedTenantToOverviewService() {
        AiUsageOverviewVo overview = new AiUsageOverviewVo();
        AiUsageByOperatorVo byOperator = new AiUsageByOperatorVo();
        when(overviewService.overview("t-b")).thenReturn(overview);
        when(overviewService.byOperator("t-b", 9L, "2026-01-01", "2026-01-31")).thenReturn(byOperator);

        assertThat(controller.overview("t-b").getData()).isSameAs(overview);
        assertThat(controller.byOperator("t-b", 9L, "2026-01-01", "2026-01-31").getData())
            .isSameAs(byOperator);
        verify(overviewService).overview("t-b");
        verify(overviewService).byOperator("t-b", 9L, "2026-01-01", "2026-01-31");
    }

    @Test
    void ordinaryMemberCrossTenantIsRejectedWith403BeforeAnyQuery() {
        when(tenantContext.isPlatformAdmin(MEMBER_USER_ID)).thenReturn(false);
        when(tenantContext.resolveTenantId("t-b", false))
            .thenThrow(new ServiceException("无权访问其它租户", 403));
        AiUsageQueryBo bo = new AiUsageQueryBo();
        bo.setTenantId("t-b");
        HttpServletResponse response = mock(HttpServletResponse.class);

        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_USER_ID);
            assert403(() -> controller.list(bo, new PageQuery(1, 10)));
            assert403(() -> controller.summary("t-b"));
            assert403(() -> controller.analysis("2026-01-01", "2026-01-31", "t-b"));
            assert403(() -> controller.export(response, bo));
            assert403(() -> controller.exportAnalysis(response, "2026-01-01", "2026-01-31", "t-b"));
        }

        verify(tenantContext, org.mockito.Mockito.times(5)).resolveTenantId("t-b", false);
        verifyNoInteractions(usageQueryService, analysisService);
    }
}

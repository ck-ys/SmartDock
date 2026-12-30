package com.smartdock.controller;

import com.smartdock.aibilling.domain.bo.StandardRoundCostBo;
import com.smartdock.aibilling.service.BillingMetricsService;
import com.smartdock.aibilling.service.IAiModelRateService;
import com.smartdock.aibilling.service.PricingCenterService;
import com.smartdock.service.IAiCreditService;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 模型倍率展示（2026-12-17 模型倍率板 Q1-1）：标准轮成本是全平台一个值，
 * 仅平台管理员可改。即使租户管理员被误授 smartdock:aicredit:plan-edit，也必须 403 且不落库。
 */
@Tag("local")
class AiCreditControllerStandardRoundCostGuardTest {

    private static final long TENANT_ADMIN_USER_ID = 6101L;
    private static final long PLATFORM_ADMIN_USER_ID = 1L;

    private final IAiCreditService creditService = mock(IAiCreditService.class);
    private final BillingMetricsService metricsService = mock(BillingMetricsService.class);
    private final PermissionService permissionService = mock(PermissionService.class);
    private final IAiModelRateService modelRateService = mock(IAiModelRateService.class);
    private final PricingCenterService pricingCenterService = mock(PricingCenterService.class);
    private final AiCreditController controller = new AiCreditController(
        creditService, metricsService, permissionService, modelRateService, pricingCenterService);

    private static StandardRoundCostBo costBo(String value) {
        StandardRoundCostBo bo = new StandardRoundCostBo();
        bo.setStandardRoundCost(new BigDecimal(value));
        return bo;
    }

    @Test
    void 租户管理员改标准轮成本_403且不调用服务() {
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);

            assertThatThrownBy(() -> controller.updateStandardRoundCost(costBo("0.08")))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(modelRateService, never()).updateStandardRoundCost(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void 平台管理员改标准轮成本_放行并落库() {
        when(permissionService.isPlatformAdmin(PLATFORM_ADMIN_USER_ID)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_USER_ID);

            controller.updateStandardRoundCost(costBo("0.08"));
        }
        verify(modelRateService).updateStandardRoundCost(new BigDecimal("0.08"));
    }
}

package com.smartdock.controller;

import com.baomidou.lock.annotation.Lock4j;
import com.smartdock.aibilling.service.BillingMetricsService;
import com.smartdock.aibilling.service.IAiModelRateService;
import com.smartdock.aibilling.service.PricingCenterService;
import com.smartdock.domain.bo.AiCreditPlanBo;
import com.smartdock.service.IAiCreditService;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Method;
import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * D14（2026-12-31 定价优化）：三个旧写接口的平台管理员硬闸与 {@code @Lock4j} 结构守卫。
 *
 * <p>旧页面下线后这三个接口仍挂在网关下：只要角色被误授 {@code smartdock:aicredit:plan-edit}，
 * 租户管理员就能改全租户扣分口径；且它们没有跨节点互斥，两个运维同时保存会互相覆盖。
 * 本测试用「非平台管理员直接调 controller」复现越权（旧实现放行，红），并要求三个方法
 * 都带 {@code @Lock4j(key='pricing-center-write')}（与定价中心写入口同锁，跨入口写 ai_credit_plan 互斥）——
 * 删锁或另起新键都会当场红，而不是靠 review 记得。</p>
 *
 * @author smartdock
 */
@Tag("local")
class AiCreditControllerLegacyWriteGuardTest {

    private static final long TENANT_ADMIN_USER_ID = 6201L;
    private static final long PLATFORM_ADMIN_USER_ID = 1L;
    /** 与 PricingCenterService 写入口（save/publish/plan/applyPending）同一把锁：两入口并发改套餐必须互斥 */
    private static final String LEGACY_LOCK_KEY = "'pricing-center-write'";

    private final IAiCreditService creditService = mock(IAiCreditService.class);
    private final BillingMetricsService metricsService = mock(BillingMetricsService.class);
    private final PermissionService permissionService = mock(PermissionService.class);
    private final IAiModelRateService modelRateService = mock(IAiModelRateService.class);
    private final PricingCenterService pricingCenterService = mock(PricingCenterService.class);
    private final AiCreditController controller = new AiCreditController(
        creditService, metricsService, permissionService, modelRateService, pricingCenterService);

    private static AiCreditPlanBo planBo() {
        AiCreditPlanBo bo = new AiCreditPlanBo();
        bo.setPlanCode("PRO4");
        bo.setKind("SUBSCRIBE");
        bo.setPlanName("专业版");
        bo.setPriceYuan(new BigDecimal("200"));
        bo.setWeeklyCredits(5000);
        return bo;
    }

    @Test
    void 租户管理员调旧套餐保存_403且不落库() {
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);

            assertThatThrownBy(() -> controller.savePlan(planBo()))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(creditService, never()).savePlan(any(), anyLong());
    }

    @Test
    void 租户管理员调旧套餐上下架_403且不落库() {
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);

            assertThatThrownBy(() -> controller.changePlanStatus(2L, "0"))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(creditService, never()).changePlanStatus(anyLong(), anyString(), anyLong());
    }

    @Test
    void 租户管理员调旧模型倍率_403且不落库() {
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);

            assertThatThrownBy(() -> controller.updateModelMultiplier(9L, new BigDecimal("1.2")))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(creditService, never()).updateModelMultiplier(anyString(), anyLong(), any());
    }

    @Test
    void 平台管理员调旧写接口_放行() {
        when(permissionService.isPlatformAdmin(PLATFORM_ADMIN_USER_ID)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_USER_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");

            assertThatCode(() -> controller.savePlan(planBo())).doesNotThrowAnyException();
            assertThatCode(() -> controller.changePlanStatus(2L, "0")).doesNotThrowAnyException();
            assertThatCode(() -> controller.updateModelMultiplier(9L, new BigDecimal("1.2")))
                .doesNotThrowAnyException();
        }
        verify(creditService).savePlan(any(), anyLong());
        verify(creditService).changePlanStatus(anyLong(), anyString(), anyLong());
        verify(creditService).updateModelMultiplier(anyString(), anyLong(), any());
    }

    @Test
    void 三个旧写接口都必须带统一旧写锁() throws Exception {
        assertLegacyLock(AiCreditController.class.getMethod("savePlan", AiCreditPlanBo.class));
        assertLegacyLock(AiCreditController.class.getMethod("changePlanStatus", Long.class, String.class));
        assertLegacyLock(AiCreditController.class.getMethod("updateModelMultiplier", Long.class, BigDecimal.class));
    }

    private static void assertLegacyLock(Method method) {
        Lock4j lock = method.getAnnotation(Lock4j.class);
        assertThat(lock).as(method.getName() + " 缺少 @Lock4j：旧写接口必须跨节点互斥").isNotNull();
        assertThat(lock.keys()).as(method.getName() + " 的锁键")
            .containsExactly(LEGACY_LOCK_KEY);
    }
}

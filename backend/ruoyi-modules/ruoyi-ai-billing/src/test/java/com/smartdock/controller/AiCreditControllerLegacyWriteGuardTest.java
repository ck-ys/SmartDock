package com.smartdock.controller;

import com.baomidou.lock.DefaultLockFailureStrategy;
import com.baomidou.lock.DefaultLockKeyBuilder;
import com.baomidou.lock.LockInfo;
import com.baomidou.lock.LockTemplate;
import com.baomidou.lock.annotation.Lock4j;
import com.baomidou.lock.aop.LockInterceptor;
import com.baomidou.lock.executor.LockExecutor;
import com.baomidou.lock.spring.boot.autoconfigure.Lock4jProperties;
import com.smartdock.aibilling.service.BillingMetricsService;
import com.smartdock.aibilling.service.IAiModelRateService;
import com.smartdock.aibilling.service.PricingCenterService;
import com.smartdock.domain.bo.AiCreditPlanBo;
import com.smartdock.service.IAiCreditService;
import org.aopalliance.intercept.MethodInvocation;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.handle.TenantKeyPrefixHandler;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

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
 * 本测试用「非平台管理员直接调 controller」复现越权（旧实现放行，红），并要求三个旧接口、
 * 定价中心六个写入口和模型新增、编辑共用同一把锁。只比对 keys 会漏掉 Lock4j 的默认类名和方法名前缀。</p>
 *
 * @author smartdock
 */
@Tag("local")
class AiCreditControllerLegacyWriteGuardTest {

    private static final long TENANT_ADMIN_USER_ID = 6201L;
    private static final long PLATFORM_ADMIN_USER_ID = 1L;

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
    void 定价和模型新增编辑经真实拦截器生成同一个锁名() throws Throwable {
        List<String> names = new ArrayList<>();
        LockTemplate capture = new LockTemplate() {
            @Override
            public LockInfo lock(String key, long expire, long wait, Class<? extends LockExecutor> executor) {
                names.add(key);
                return new LockInfo(key, "test", expire, wait, 1, null, null);
            }

            @Override
            public boolean releaseLock(LockInfo info) {
                return true;
            }
        };
        LockInterceptor interceptor = new LockInterceptor(capture,
            new ArrayList<>(List.of(new DefaultLockKeyBuilder(new DefaultListableBeanFactory()))),
            new ArrayList<>(List.of(new DefaultLockFailureStrategy())), new Lock4jProperties());
        interceptor.afterPropertiesSet();
        List<String> methods = new ArrayList<>();
        for (Object target : List.of(controller, pricingCenterService, mock(AiConfigController.class))) {
            for (Method method : target.getClass().getDeclaredMethods()) {
                if (!method.isAnnotationPresent(Lock4j.class)) {
                    continue;
                }
                methods.add(method.getName());
                MethodInvocation invocation = mock(MethodInvocation.class);
                when(invocation.getThis()).thenReturn(target);
                when(invocation.getMethod()).thenReturn(method);
                when(invocation.getArguments()).thenReturn(new Object[method.getParameterCount()]);
                interceptor.invoke(invocation);
            }
        }
        assertThat(methods).containsExactlyInAnyOrder("savePlan", "changePlanStatus", "updateModelMultiplier",
            "save", "cancelPending", "publish", "applyPending", "savePlan", "changePlanStatus", "add", "edit");
        assertThat(names).hasSize(11).allMatch(key -> key.contains("pricing-center-write"));
        assertThat(names.stream().distinct()).hasSize(1);
        // Redisson 还会经过租户前缀映射。后台切租户、旧接口和无登录调度必须拿到同一把锁。
        TenantKeyPrefixHandler mapper = new TenantKeyPrefixHandler("app");
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            String scheduler = mapper.map(names.getFirst());
            for (String tenantId : List.of("t-a", "t-b")) {
                tenant.when(TenantHelper::getTenantId).thenReturn(tenantId);
                assertThat(mapper.map("ordinary")).isEqualTo("app:" + tenantId + ":ordinary");
                assertThat(names).extracting(mapper::map).containsOnly(scheduler);
            }
        }
    }
}

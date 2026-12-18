package com.smartdock.assistant.service;

import org.dromara.common.core.constant.TenantConstants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.bo.SysTenantBo;
import org.dromara.system.domain.vo.SysTenantVo;
import org.dromara.system.service.ISysTenantService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q20-1 租户可用状态闸：默认租户豁免、停用/到期判不可用、授权查询走 TenantHelper.ignore。
 */
@Tag("local")
@SuppressWarnings({"unchecked", "rawtypes"})
class TenantAvailabilityGateTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final ISysTenantService tenantService = mock(ISysTenantService.class);
    private final TenantAvailabilityGate gate = new TenantAvailabilityGate(tenantService);

    private static SysTenantVo tenant(String id, String status, Date expire) {
        SysTenantVo vo = new SysTenantVo();
        vo.setTenantId(id);
        vo.setStatus(status);
        vo.setExpireTime(expire);
        return vo;
    }

    private static Date daysFromNow(long days) {
        return Date.from(LocalDateTime.now(ZONE).plusDays(days).atZone(ZONE).toInstant());
    }

    private void runWithIgnore(ThrowingRunnable body) {
        try (MockedStatic<TenantHelper> th = Mockito.mockStatic(TenantHelper.class)) {
            th.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
            try {
                body.run();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    @Test
    void 默认租户000000豁免_不查库也判可用() {
        runWithIgnore(() -> {
            assertThat(gate.isAvailable(TenantConstants.DEFAULT_TENANT_ID)).isTrue();
            gate.assertAvailable(TenantConstants.DEFAULT_TENANT_ID);
        });
        verifyNoInteractions(tenantService);
    }

    @Test
    void 启用且未过期可用_停用或到期或查不到不可用() {
        runWithIgnore(() -> {
            when(tenantService.queryByTenantId("active"))
                .thenReturn(tenant("active", "0", daysFromNow(10)));
            when(tenantService.queryByTenantId("disabled"))
                .thenReturn(tenant("disabled", "1", daysFromNow(10)));
            when(tenantService.queryByTenantId("expired"))
                .thenReturn(tenant("expired", "0", daysFromNow(-1)));
            when(tenantService.queryByTenantId("missing")).thenReturn(null);

            assertThat(gate.isAvailable("active")).isTrue();
            assertThat(gate.isAvailable("disabled")).isFalse();
            assertThat(gate.isAvailable("expired")).isFalse();
            assertThat(gate.isAvailable("missing")).isFalse();
            assertThat(gate.isAvailable(null)).isFalse();
        });
        verify(tenantService).queryByTenantId("active");
    }

    @Test
    void 查询异常按不可用处理_assertAvailable抛403() {
        runWithIgnore(() -> {
            when(tenantService.queryByTenantId("boom")).thenThrow(new RuntimeException("db down"));
            when(tenantService.queryByTenantId("disabled")).thenReturn(tenant("disabled", "1", null));

            assertThat(gate.isAvailable("boom")).isFalse();
            assertThatThrownBy(() -> gate.assertAvailable("disabled"))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    assertThat(((ServiceException) e).getCode()).isEqualTo(403);
                    assertThat(e.getMessage()).contains("租户已停用或已到期");
                });
            assertThatThrownBy(() -> gate.assertAvailable("boom"))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        });
    }

    @Test
    void tenant查询_空ID直接null_异常吞掉返回null() {
        runWithIgnore(() -> {
            assertThat(gate.tenant(" ")).isNull();
            assertThat(gate.tenant(null)).isNull();
            when(tenantService.queryByTenantId("t1")).thenReturn(tenant("t1", "0", null));
            assertThat(gate.tenant("t1").getTenantId()).isEqualTo("t1");
            when(tenantService.queryByTenantId("boom")).thenThrow(new RuntimeException("db"));
            assertThat(gate.tenant("boom")).isNull();
        });
    }

    @Test
    void 到期前七天内判true_已过期停用默认租户或无到期判false() {
        SysTenantVo near = tenant("t1", "0", daysFromNow(3));
        SysTenantVo far = tenant("t1", "0", daysFromNow(10));
        SysTenantVo disabled = tenant("t1", "1", daysFromNow(3));
        SysTenantVo defaultTenant = tenant("000000", "0", daysFromNow(3));
        @SuppressWarnings("unchecked")
        var helper = mock(org.dromara.system.service.SysTenantLoginChecker.class);
        // 直接测真实纯函数口径，不依赖 mock 静态方法
        assertThat(gate.isExpiringWithin(near)).isTrue();
        assertThat(gate.isExpiringWithin(far)).isFalse();
        assertThat(gate.isExpiringWithin(disabled)).isFalse();
        assertThat(gate.isExpiringWithin(defaultTenant)).isFalse();
        assertThat(gate.isExpiringWithin(tenant("t1", "0", null))).isFalse();
        assertThat(gate.isExpiringWithin(tenant("t1", "0", daysFromNow(-1)))).isFalse();
    }

    @Test
    void listTenants_忽略租户插件查询_异常返回空列表() {
        SysTenantVo t1 = tenant("t1", "0", daysFromNow(3));
        runWithIgnore(() -> {
            when(tenantService.queryList(any(SysTenantBo.class))).thenReturn(List.of(t1));
            assertThat(gate.listTenants()).containsExactly(t1);
        });
        runWithIgnore(() -> {
            when(tenantService.queryList(any(SysTenantBo.class))).thenThrow(new RuntimeException("db"));
            assertThat(gate.listTenants()).isEmpty();
        });
    }
}

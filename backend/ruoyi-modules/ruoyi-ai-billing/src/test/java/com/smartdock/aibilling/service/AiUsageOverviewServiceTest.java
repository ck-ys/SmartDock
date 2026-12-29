package com.smartdock.aibilling.service;

import com.smartdock.aibilling.domain.vo.AiUsageByOperatorRowVo;
import com.smartdock.aibilling.domain.vo.AiUsageByOperatorVo;
import com.smartdock.aibilling.domain.vo.AiUsageOverviewVo;
import com.smartdock.mapper.AiUsageAnalysisMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q4-1 成本可见性：overview / by-operator 三角色矩阵、空 operator 桶、缺价格行、计费关闭仍可读、越权 403。
 */
@Tag("local")
class AiUsageOverviewServiceTest {

    private static final String TENANT_A = "t-a";
    private static final String TENANT_B = "t-b";
    private static final long MEMBER_ID = 1001L;
    private static final long TENANT_ADMIN_ID = 2001L;
    private static final long PLATFORM_ADMIN_ID = 3001L;

    private final AiUsageAnalysisMapper mapper = mock(AiUsageAnalysisMapper.class);
    private final PermissionService permissionService = mock(PermissionService.class);
    private final BillingGate billingGate = mock(BillingGate.class);
    private final AiUsageOverviewService service =
        new AiUsageOverviewService(mapper, permissionService, billingGate);

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private void memberSession() {
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        when(permissionService.getMenuPermission(MEMBER_ID))
            .thenReturn(Set.of("smartdock:usage:view"));
    }

    private void tenantAdminSession() {
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_ID)).thenReturn(false);
        when(permissionService.getMenuPermission(TENANT_ADMIN_ID))
            .thenReturn(Set.of("smartdock:usage:view", "smartdock:usage:tenant"));
    }

    private void platformSession() {
        when(permissionService.isPlatformAdmin(PLATFORM_ADMIN_ID)).thenReturn(true);
        when(permissionService.getMenuPermission(PLATFORM_ADMIN_ID)).thenReturn(Set.of("*:*:*"));
    }

    @Test
    void 普通成员_概览只统计本人_不含他人() {
        memberSession();
        when(mapper.selectUsageOverview(eq(TENANT_A), eq(MEMBER_ID), any(), any(), any(), any()))
            .thenReturn(map(
                "today_tokens", 500L,
                "today_known_cost", new BigDecimal("0.12340000"),
                "today_unknown_count", 0L,
                "month_known_cost", new BigDecimal("1.50000000"),
                "month_unknown_count", 0L));
        when(billingGate.isOpen(TENANT_A)).thenReturn(true);

        AiUsageOverviewVo vo;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            vo = service.overview(null);
        }

        assertThat(vo.getTodayTokens()).isEqualTo(500L);
        assertThat(vo.getTodayCostAmount()).isEqualByComparingTo("0.1234");
        assertThat(vo.isTodayCostKnown()).isTrue();
        assertThat(vo.getMonthCostAmount()).isEqualByComparingTo("1.5000");
        assertThat(vo.isMonthCostKnown()).isTrue();
        assertThat(vo.isBillingEnabled()).isTrue();
        verify(mapper).selectUsageOverview(eq(TENANT_A), eq(MEMBER_ID), any(), any(), any(), any());
    }

    @Test
    void 普通成员_查别人按人汇总_403且不查库() {
        memberSession();
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);

            assertThatThrownBy(() -> service.byOperator(null, 9999L, null, null))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(mapper, never()).selectUsageByOperator(any(), any(), any(), any());
    }

    @Test
    void 普通成员_跨租户查询_403() {
        memberSession();
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);

            assertThatThrownBy(() -> service.overview(TENANT_B))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
            assertThatThrownBy(() -> service.byOperator(TENANT_B, null, null, null))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(mapper, never()).selectUsageOverview(any(), any(), any(), any(), any(), any());
        verify(mapper, never()).selectUsageByOperator(any(), any(), any(), any());
    }

    @Test
    void 租户管理员_概览看本租户全员() {
        tenantAdminSession();
        when(mapper.selectUsageOverview(eq(TENANT_A), isNull(), any(), any(), any(), any()))
            .thenReturn(map(
                "today_tokens", 900L,
                "today_known_cost", new BigDecimal("0.5000"),
                "today_unknown_count", 0L,
                "month_known_cost", new BigDecimal("9.0000"),
                "month_unknown_count", 0L));
        when(billingGate.isOpen(TENANT_A)).thenReturn(true);

        AiUsageOverviewVo vo;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            vo = service.overview(null);
        }

        assertThat(vo.getTodayTokens()).isEqualTo(900L);
        verify(mapper).selectUsageOverview(eq(TENANT_A), isNull(), any(), any(), any(), any());
        assertThatThrownBy(() -> {
            try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
                login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
                login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
                service.byOperator(TENANT_B, null, null, null);
            }
        }).isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
    }

    @Test
    void 租户管理员_按人汇总含系统空桶_保留原顺序与总数() {
        tenantAdminSession();
        when(mapper.selectUsageByOperator(eq(TENANT_A), isNull(), any(), any()))
            .thenReturn(List.of(
                map("operator_id", null, "operator_name", "系统/未归属",
                    "calls", 2L, "tokens", 100L, "known_cost", new BigDecimal("0.0300"),
                    "unknown_count", 0L),
                map("operator_id", 3003L, "operator_name", "成员甲",
                    "calls", 4L, "tokens", 400L, "known_cost", new BigDecimal("0.0800"),
                    "unknown_count", 0L)));

        AiUsageByOperatorVo vo;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            vo = service.byOperator(null, null, null, null);
        }

        assertThat(vo.getTotal()).isEqualTo(2L);
        assertThat(vo.getRows()).hasSize(2);
        AiUsageByOperatorRowVo system = vo.getRows().get(0);
        assertThat(system.getOperatorId()).isNull();
        assertThat(system.getOperatorName()).isEqualTo("系统/未归属");
        assertThat(system.getCalls()).isEqualTo(2L);
        assertThat(system.getTokens()).isEqualTo(100L);
        assertThat(system.getCostAmount()).isEqualByComparingTo("0.0300");
        assertThat(system.isCostKnown()).isTrue();
        AiUsageByOperatorRowVo user = vo.getRows().get(1);
        assertThat(user.getOperatorId()).isEqualTo(3003L);
        assertThat(user.getOperatorName()).isEqualTo("成员甲");
        assertThat(user.getCalls()).isEqualTo(4L);
        assertThat(user.getTokens()).isEqualTo(400L);
        verify(mapper).selectUsageByOperator(eq(TENANT_A), isNull(), any(), any());
    }

    @Test
    void 平台管理员_按选中租户查看同一汇总() {
        platformSession();
        when(mapper.selectUsageByOperator(eq(TENANT_B), isNull(), any(), any()))
            .thenReturn(List.of(map("operator_id", 4004L, "operator_name", "成员乙",
                "calls", 1L, "tokens", 20L, "known_cost", new BigDecimal("0.0100"),
                "unknown_count", 0L)));

        AiUsageByOperatorVo vo;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            vo = service.byOperator(TENANT_B, null, null, null);
        }

        assertThat(vo.getTotal()).isEqualTo(1L);
        assertThat(vo.getRows().get(0).getOperatorId()).isEqualTo(4004L);
        verify(mapper).selectUsageByOperator(eq(TENANT_B), isNull(), any(), any());
    }

    @Test
    void 平台管理员_概览按选中租户且计费开关取选中租户() {
        platformSession();
        when(mapper.selectUsageOverview(eq(TENANT_B), isNull(), any(), any(), any(), any()))
            .thenReturn(map(
                "today_tokens", 1L,
                "today_known_cost", new BigDecimal("0.0100"),
                "today_unknown_count", 0L,
                "month_known_cost", new BigDecimal("0.0100"),
                "month_unknown_count", 0L));
        when(billingGate.isOpen(TENANT_B)).thenReturn(false);

        AiUsageOverviewVo vo;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            vo = service.overview(TENANT_B);
        }

        assertThat(vo.isBillingEnabled()).isFalse();
        verify(billingGate).isOpen(TENANT_B);
    }

    @Test
    void 缺价格行_概览金额null且costKnown为false() {
        tenantAdminSession();
        when(mapper.selectUsageOverview(eq(TENANT_A), isNull(), any(), any(), any(), any()))
            .thenReturn(map(
                "today_tokens", 700L,
                "today_known_cost", new BigDecimal("0.0500"),
                "today_unknown_count", 1L,
                "month_known_cost", new BigDecimal("0.5500"),
                "month_unknown_count", 2L));
        when(billingGate.isOpen(TENANT_A)).thenReturn(true);

        AiUsageOverviewVo vo;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            vo = service.overview(null);
        }

        assertThat(vo.getTodayCostAmount()).isNull();
        assertThat(vo.isTodayCostKnown()).isFalse();
        assertThat(vo.getMonthCostAmount()).isNull();
        assertThat(vo.isMonthCostKnown()).isFalse();
        assertThat(vo.getTodayTokens()).isEqualTo(700L);
    }

    @Test
    void 缺价格行_按人汇总该行金额null且costKnown为false() {
        tenantAdminSession();
        when(mapper.selectUsageByOperator(eq(TENANT_A), isNull(), any(), any()))
            .thenReturn(List.of(
                map("operator_id", 5005L, "operator_name", "成员丙",
                    "calls", 3L, "tokens", 30L, "known_cost", new BigDecimal("0.2000"),
                    "unknown_count", 1L),
                map("operator_id", 5006L, "operator_name", "成员丁",
                    "calls", 1L, "tokens", 10L, "known_cost", new BigDecimal("0.0100"),
                    "unknown_count", 0L)));

        AiUsageByOperatorVo vo;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            vo = service.byOperator(null, null, null, null);
        }

        assertThat(vo.getRows().get(0).getCostAmount()).isNull();
        assertThat(vo.getRows().get(0).isCostKnown()).isFalse();
        assertThat(vo.getRows().get(1).getCostAmount()).isEqualByComparingTo("0.0100");
        assertThat(vo.getRows().get(1).isCostKnown()).isTrue();
    }

    @Test
    void 计费关闭_概览统计照常返回且billingEnabled为false() {
        memberSession();
        when(mapper.selectUsageOverview(eq(TENANT_A), eq(MEMBER_ID), any(), any(), any(), any()))
            .thenReturn(map(
                "today_tokens", 42L,
                "today_known_cost", new BigDecimal("0.0042"),
                "today_unknown_count", 0L,
                "month_known_cost", new BigDecimal("0.4200"),
                "month_unknown_count", 0L));
        when(billingGate.isOpen(TENANT_A)).thenReturn(false);

        AiUsageOverviewVo vo;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            vo = service.overview(null);
        }

        assertThat(vo.isBillingEnabled()).isFalse();
        assertThat(vo.getTodayTokens()).isEqualTo(42L);
        assertThat(vo.getTodayCostAmount()).isEqualByComparingTo("0.0042");
        assertThat(vo.isTodayCostKnown()).isTrue();
        assertThat(vo.getMonthCostAmount()).isEqualByComparingTo("0.4200");
    }

    @Test
    void 无任何用量权限_403() {
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        when(permissionService.getMenuPermission(MEMBER_ID)).thenReturn(Set.of());
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);

            assertThatThrownBy(() -> service.overview(null))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(mapper, never()).selectUsageOverview(any(), any(), any(), any(), any(), any());
    }

    @Test
    void 按人汇总_回显近30天窗口与调用合计数() {
        tenantAdminSession();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        when(mapper.selectUsageByOperator(eq(TENANT_A), isNull(), any(), any()))
            .thenReturn(List.of(
                map("operator_id", 1L, "operator_name", "成员甲",
                    "calls", 400L, "tokens", 100L, "known_cost", new BigDecimal("1.0000"),
                    "unknown_count", 0L),
                map("operator_id", 2L, "operator_name", "成员乙",
                    "calls", 74L, "tokens", 20L, "known_cost", new BigDecimal("0.2000"),
                    "unknown_count", 0L)));

        AiUsageByOperatorVo vo;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            vo = service.byOperator(null, null, null, null);
        }

        assertThat(vo.getBeginDate()).isEqualTo(today.minusDays(29).toString());
        assertThat(vo.getEndDate()).isEqualTo(today.toString());
        assertThat(vo.getWindowDays()).isEqualTo(30L);
        assertThat(vo.getCallsTotal()).isEqualTo(474L);
        assertThat(vo.getTotal()).isEqualTo(2L);
    }

    @Test
    void 按人汇总_自定义窗口回显起止日期与天数() {
        tenantAdminSession();
        when(mapper.selectUsageByOperator(eq(TENANT_A), isNull(), any(), any()))
            .thenReturn(List.of(map("operator_id", 3L, "operator_name", "成员丙",
                "calls", 7L, "tokens", 10L, "known_cost", new BigDecimal("0.0100"),
                "unknown_count", 0L)));

        AiUsageByOperatorVo vo;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            vo = service.byOperator(null, null, "2026-12-01", "2026-12-07");
        }

        assertThat(vo.getBeginDate()).isEqualTo("2026-12-01");
        assertThat(vo.getEndDate()).isEqualTo("2026-12-07");
        assertThat(vo.getWindowDays()).isEqualTo(7L);
        assertThat(vo.getCallsTotal()).isEqualTo(7L);
    }
}

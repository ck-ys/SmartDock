package com.smartdock.service.support;

import com.smartdock.aibilling.domain.vo.AiOverviewMetricsVo;
import com.smartdock.aibilling.service.BillingMetricsService;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiUsageMapper;
import com.smartdock.mapper.TenantWalletLedgerMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 计费运营闭环 Q2（2026-12-13）：总览四张本周卡的聚合口径。
 *
 * <p>钉三件事：套餐消耗=周池+加油包两列；金额缺列按 0；周起点必须是周一。</p>
 */
class BillingMetricsUnitTest {

    private final AiCreditLedgerMapper creditLedgerMapper = mock(AiCreditLedgerMapper.class);
    private final TenantWalletLedgerMapper walletLedgerMapper = mock(TenantWalletLedgerMapper.class);
    private final AiUsageMapper usageMapper = mock(AiUsageMapper.class);

    private BillingMetricsService service() {
        return new BillingMetricsService(creditLedgerMapper, walletLedgerMapper, usageMapper);
    }

    @Test
    @Tag("local")
    void 四张卡按自然周聚合_套餐消耗含周池与加油包() {
        Map<String, Object> credits = new HashMap<>();
        credits.put("weekly", 1000L);
        credits.put("tank", 284L);
        when(creditLedgerMapper.sumDeductSince(eq("t1"), any())).thenReturn(credits);
        Map<String, Object> fallback = new HashMap<>();
        fallback.put("amount", new BigDecimal("12.40"));
        fallback.put("count", 6L);
        when(walletLedgerMapper.sumAiOutSince(eq("t1"), any())).thenReturn(fallback);
        Map<String, Object> recharge = new HashMap<>();
        recharge.put("amount", new BigDecimal("200.00"));
        recharge.put("count", 1L);
        when(walletLedgerMapper.sumRechargeSince(eq("t1"), any())).thenReturn(recharge);
        when(usageMapper.countSuccessSince(eq("t1"), any())).thenReturn(318L);

        AiOverviewMetricsVo vo = service().overview("t1");

        assertThat(vo.getWeekCreditsUsed()).isEqualTo(1284L);
        assertThat(vo.getWeekWalletFallbackYuan()).isEqualByComparingTo("12.4000");
        assertThat(vo.getWeekWalletFallbackCount()).isEqualTo(6L);
        assertThat(vo.getWeekRechargeYuan()).isEqualByComparingTo("200.0000");
        assertThat(vo.getWeekRechargeCount()).isEqualTo(1L);
        assertThat(vo.getWeekCalls()).isEqualTo(318L);
        assertThat(LocalDate.parse(vo.getWeekStart()).getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
    }

    @Test
    @Tag("local")
    void 空结果按0_不抛空指针() {
        when(creditLedgerMapper.sumDeductSince(eq("t1"), any())).thenReturn(null);
        when(walletLedgerMapper.sumAiOutSince(eq("t1"), any())).thenReturn(null);
        when(walletLedgerMapper.sumRechargeSince(eq("t1"), any())).thenReturn(null);
        when(usageMapper.countSuccessSince(eq("t1"), any())).thenReturn(0L);

        AiOverviewMetricsVo vo = service().overview("t1");

        assertThat(vo.getWeekCreditsUsed()).isZero();
        assertThat(vo.getWeekWalletFallbackYuan()).isEqualByComparingTo("0.0000");
        assertThat(vo.getWeekRechargeYuan()).isEqualByComparingTo("0.0000");
        assertThat(vo.getWeekCalls()).isZero();
    }

    @Test
    @Tag("local")
    void 数值类型混用_统一折算不丢精度() {
        Map<String, Object> credits = new HashMap<>();
        credits.put("weekly", 1000); // Integer
        credits.put("tank", new BigDecimal("284.00")); // BigDecimal
        when(creditLedgerMapper.sumDeductSince(eq("t1"), any())).thenReturn(credits);
        when(walletLedgerMapper.sumAiOutSince(eq("t1"), any())).thenReturn(Map.of());
        when(walletLedgerMapper.sumRechargeSince(eq("t1"), any())).thenReturn(Map.of());
        when(usageMapper.countSuccessSince(eq("t1"), any())).thenReturn(0L);

        assertThat(service().overview("t1").getWeekCreditsUsed()).isEqualTo(1284L);
    }
}

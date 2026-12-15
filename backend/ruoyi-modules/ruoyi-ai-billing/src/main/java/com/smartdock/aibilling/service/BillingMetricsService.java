package com.smartdock.aibilling.service;

import com.smartdock.aibilling.domain.vo.AiOverviewMetricsVo;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiUsageMapper;
import com.smartdock.mapper.TenantWalletLedgerMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Map;

/**
 * 账户总览「本周钱花在哪」四张卡（计费运营闭环 Q2，2026-12-13）。
 *
 * <p>口径固定为<b>自然周</b>：周一 00:00（GMT+8）起。它与套餐周池按订阅开始时刻
 * 滚动 7 天的口径不同，前端卡片必须写「自然周」，不能混着解释。</p>
 *
 * <p>只读聚合，不改账、不新增埋点；异常由全局异常处理器统一转 R 错误。</p>
 */
@Service
@RequiredArgsConstructor
public class BillingMetricsService {

    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final AiCreditLedgerMapper creditLedgerMapper;
    private final TenantWalletLedgerMapper walletLedgerMapper;
    private final AiUsageMapper usageMapper;

    public AiOverviewMetricsVo overview(String tenantId) {
        Date since = weekStartDate();
        AiOverviewMetricsVo vo = new AiOverviewMetricsVo();
        vo.setWeekStart(LocalDate.now(ZONE).with(DayOfWeek.MONDAY).format(DateTimeFormatter.ISO_LOCAL_DATE));

        Map<String, Object> credits = creditLedgerMapper.sumDeductSince(tenantId, since);
        vo.setWeekCreditsUsed(longOf(credits, "weekly") + longOf(credits, "tank"));

        Map<String, Object> fallback = walletLedgerMapper.sumAiOutSince(tenantId, since);
        vo.setWeekWalletFallbackYuan(decimalOf(fallback, "amount"));
        vo.setWeekWalletFallbackCount(longOf(fallback, "count"));

        Map<String, Object> recharge = walletLedgerMapper.sumRechargeSince(tenantId, since);
        vo.setWeekRechargeYuan(decimalOf(recharge, "amount"));
        vo.setWeekRechargeCount(longOf(recharge, "count"));

        vo.setWeekCalls(usageMapper.countSuccessSince(tenantId, since));
        return vo;
    }

    static Date weekStartDate() {
        return Date.from(LocalDate.now(ZONE).with(DayOfWeek.MONDAY)
            .atStartOfDay(ZONE).toInstant());
    }

    /** JDBC 可能回 Long/Integer/BigDecimal，统一成 long；缺列/空值按 0。 */
    static long longOf(Map<String, Object> row, String key) {
        Object v = row == null ? null : row.get(key);
        if (v == null) {
            return 0L;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        return new BigDecimal(v.toString()).longValue();
    }

    /** 金额统一成 4 位小数的 BigDecimal；缺列/空值按 0。 */
    static BigDecimal decimalOf(Map<String, Object> row, String key) {
        Object v = row == null ? null : row.get(key);
        if (v == null) {
            return BigDecimal.ZERO.setScale(4);
        }
        if (v instanceof BigDecimal d) {
            return d.setScale(4, java.math.RoundingMode.HALF_UP);
        }
        return new BigDecimal(v.toString()).setScale(4, java.math.RoundingMode.HALF_UP);
    }
}

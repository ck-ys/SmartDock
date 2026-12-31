package com.smartdock.service.support;

import com.smartdock.domain.AiCreditLedger;
import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.aibilling.domain.vo.TankDeductionVo;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiCreditSubscriptionMapper;
import com.smartdock.service.IAiCreditService;
import com.smartdock.shared.module.domain.ModuleGate;
import org.dromara.common.core.utils.SpringUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-12-31 定价优化 Q1/Q4：到期口径统一 + 14/7/1 天提醒去重 + 到期与额度用尽文案拆分 + 加油包 30 天临期提醒。
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
class CreditAlertSchedulerPricingOptimizationTest {

    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    @Mock
    private AiCreditSubscriptionMapper subscriptionMapper;
    @Mock
    private IAiCreditService creditService;
    @Mock
    private WalletAlertService walletAlertService;
    @Mock
    private AiBillingResolver billingResolver;
    @Mock
    private ModuleGate moduleGate;
    @Mock
    private AiCreditLedgerMapper ledgerMapper;

    @BeforeAll
    static void seedTenantHelperContext() {
        org.springframework.context.ConfigurableApplicationContext ctx =
            org.mockito.Mockito.mock(org.springframework.context.ConfigurableApplicationContext.class);
        org.springframework.core.env.ConfigurableEnvironment env =
            org.mockito.Mockito.mock(org.springframework.core.env.ConfigurableEnvironment.class);
        org.mockito.Mockito.when(env.getProperty("tenant.enable")).thenReturn("true");
        org.mockito.Mockito.when(ctx.getEnvironment()).thenReturn(env);
        org.mockito.Mockito.when(ctx.getBean(org.springframework.core.env.Environment.class)).thenReturn(env);
        new SpringUtils().setApplicationContext(ctx);
    }

    private CreditAlertScheduler scheduler() {
        return new CreditAlertScheduler(subscriptionMapper, creditService, walletAlertService,
            billingResolver, moduleGate, ledgerMapper);
    }

    private void scan(String... openTenants) {
        scheduler().scanNow(List.of(openTenants), "test");
    }

    private static Date atDate(LocalDate d) {
        return Date.from(d.atStartOfDay(BEIJING).toInstant());
    }

    private static Date plusDays(Date base, int days) {
        return new Date(base.getTime() + days * 24L * 3600 * 1000);
    }

    private static AiCreditSubscription sub(long id, String tenantId, LocalDate endDate) {
        AiCreditSubscription s = new AiCreditSubscription();
        s.setId(id);
        s.setTenantId(tenantId);
        s.setPlanCode("PRO4");
        s.setPlanName("专业版");
        s.setStartTime(atDate(endDate.minusDays(28)));
        s.setEndTime(atDate(endDate));
        s.setStatus("1");
        return s;
    }

    private static IAiCreditService.CreditSummary summary(long weeklyUsed, long weeklyCap,
                                                          long tankBalance, Date weekStart) {
        return new IAiCreditService.CreditSummary(true, "PRO4", "专业版",
            atDate(LocalDate.now(BEIJING).plusDays(20)), weeklyUsed, weeklyCap, 0, 100, 5,
            tankBalance, weekStart, null, weeklyUsed, weeklyUsed, 0, 0);
    }

    private static AiCreditLedger grant(long id, long credits, Date createTime, Date expiresAt) {
        AiCreditLedger row = new AiCreditLedger();
        row.setId(id);
        row.setTenantId("T1");
        row.setBizType("BOOST");
        row.setCredits((int) credits);
        row.setCreateTime(createTime);
        row.setExpiresAt(expiresAt);
        return row;
    }

    private static TankDeductionVo deduction(Date createTime, long credits) {
        TankDeductionVo row = new TankDeductionVo();
        row.setCreateTime(createTime);
        row.setCredits(credits);
        return row;
    }

    @Test
    void 到期提醒_命中14_7_1天_键按天数区分且文案不再说自动切钱包() {
        for (long days : new long[]{14, 7, 1}) {
            clearInvocations(walletAlertService);
            AiCreditSubscription s = sub(500L + days, "T1", LocalDate.now(BEIJING).plusDays(days));
            when(subscriptionMapper.selectList(any()))
                .thenReturn(List.of(s))
                .thenReturn(Collections.emptyList());
            scan("T1");

            ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
            verify(walletAlertService).publishCreditAlert(eq("T1"), eq("CREDIT_SUBSCRIPTION_EXPIRING"),
                eq("AI 套餐即将到期"), content.capture(), eq("/tenant/ai-credit"), any(),
                eq("creditSubExpiring:" + s.getId() + ":" + s.getEndTime().getTime() + ":" + days));
            assertThat(content.getValue())
                .contains("到期即停止套餐积分")
                .contains("续费")
                .contains("自动扣余额")
                .doesNotContain("按量计费");
        }
    }

    @Test
    void 到期提醒_非14_7_1天不重复打扰() {
        for (long days : new long[]{2, 3, 6, 8, 13, 15}) {
            clearInvocations(walletAlertService);
            AiCreditSubscription s = sub(600L + days, "T1", LocalDate.now(BEIJING).plusDays(days));
            when(subscriptionMapper.selectList(any()))
                .thenReturn(List.of(s))
                .thenReturn(Collections.emptyList());
            when(ledgerMapper.selectBoostGrants("T1")).thenReturn(Collections.emptyList());
            scan("T1");
            verify(walletAlertService, times(0)).publishCreditAlert(anyString(), anyString(), anyString(),
                anyString(), anyString(), any(), anyString());
        }
    }

    @Test
    void 今日到期与已到期_去重键带本期结束时刻_文案区分到期而非额度用尽() {
        AiCreditSubscription today = sub(200L, "T1", LocalDate.now(BEIJING));
        when(subscriptionMapper.selectList(any()))
            .thenReturn(List.of(today))
            .thenReturn(Collections.emptyList());
        scan("T1");
        ArgumentCaptor<String> todayContent = ArgumentCaptor.forClass(String.class);
        verify(walletAlertService).publishCreditAlert(eq("T1"), eq("CREDIT_SUBSCRIPTION_EXPIRING"),
            eq("AI 套餐今日到期"), todayContent.capture(), eq("/tenant/ai-credit"), any(),
            eq("creditSubExpired:200:" + today.getEndTime().getTime()));
        assertThat(todayContent.getValue())
            .contains("到期即停止套餐积分")
            .contains("自动扣余额")
            .doesNotContain("按量计费");

        clearInvocations(walletAlertService);
        AiCreditSubscription past = sub(201L, "T1", LocalDate.now(BEIJING).minusDays(4));
        when(subscriptionMapper.selectList(any()))
            .thenReturn(List.of(past))
            .thenReturn(Collections.emptyList());
        scan("T1");
        ArgumentCaptor<String> pastContent = ArgumentCaptor.forClass(String.class);
        verify(walletAlertService).publishCreditAlert(eq("T1"), eq("CREDIT_SUBSCRIPTION_EXPIRING"),
            eq("AI 套餐已到期"), pastContent.capture(), eq("/tenant/ai-credit"), any(),
            eq("creditSubExpired:201:" + past.getEndTime().getTime()));
        assertThat(pastContent.getValue())
            .contains("已停止套餐积分")
            .contains("自动扣余额")
            .doesNotContain("按量计费");
    }

    @Test
    void 同档续费原地顺延_新一期去重键不同_可再次提醒() {
        Date period1End = atDate(LocalDate.now(BEIJING).plusDays(14));
        Date period2End = atDate(LocalDate.now(BEIJING).plusDays(42));
        // 同一订阅行 id、不同 end_time：两期键必须不同，否则续费后新一期 14/7/1 与到期提醒被旧键永久占位
        assertThat(CreditAlertScheduler.expiringDedupKey(123L, period1End, 14))
            .isNotEqualTo(CreditAlertScheduler.expiringDedupKey(123L, period2End, 14));
        assertThat(CreditAlertScheduler.expiredDedupKey(123L, period1End))
            .isNotEqualTo(CreditAlertScheduler.expiredDedupKey(123L, period2End));
        // 同一期同一天重复扫描：键相同，由通知去重保证不重复打扰
        assertThat(CreditAlertScheduler.expiringDedupKey(123L, period1End, 7))
            .isEqualTo(CreditAlertScheduler.expiringDedupKey(123L, period1End, 7));
    }

    @Test
    void 周池用完_文案明确本周额度用尽与恢复时间_而非套餐到期() {
        Date weekStart = atDate(LocalDate.now(BEIJING).minusDays(3));
        AiCreditSubscription s = sub(300L, "T9", LocalDate.now(BEIJING).plusDays(20));
        when(subscriptionMapper.selectList(any()))
            .thenReturn(Collections.emptyList())
            .thenReturn(List.of(s));
        when(billingResolver.walletFallbackEnabled("T9")).thenReturn(false);
        when(creditService.summary("T9")).thenReturn(summary(500, 500, 0, weekStart));
        scan("T9");

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        String weekKey = LocalDate.now(BEIJING).minusDays(3).format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        verify(walletAlertService).publishCreditAlert(eq("T9"), eq("CREDIT_WEEK_EXHAUSTED"),
            eq("AI 本周套餐额度已用尽"), content.capture(), eq("/tenant/ai-credit"), any(),
            eq("creditWeekExhausted:T9:" + weekKey));
        assertThat(content.getValue())
            .contains("本周额度用尽，将于 " + CreditAlertScheduler.weeklyRecoveryText(weekStart) + " 恢复")
            .contains("每 7 天")
            .doesNotContain("套餐到期");
    }

    @Test
    void 加油包临期30天_按批次提醒一次_过期与30天外及NULL不发() {
        when(subscriptionMapper.selectList(any())).thenReturn(Collections.emptyList());
        Date now = new Date();
        AiCreditLedger expiring = grant(701L, 100, plusDays(now, -350), plusDays(now, 10));
        AiCreditLedger far = grant(702L, 100, plusDays(now, -300), plusDays(now, 45));
        AiCreditLedger expired = grant(703L, 100, plusDays(now, -400), plusDays(now, -1));
        AiCreditLedger legacyNoExpiry = grant(704L, 100, plusDays(now, -500), null);
        when(ledgerMapper.selectBoostGrants("T1"))
            .thenReturn(List.of(expiring, far, expired, legacyNoExpiry));
        when(ledgerMapper.selectTankDeductions("T1")).thenReturn(Collections.emptyList());

        scan("T1");

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(walletAlertService).publishCreditAlert(eq("T1"), eq("CREDIT_BOOST_EXPIRING"),
            eq("AI 加油包即将过期"), content.capture(), eq("/tenant/ai-credit"), any(),
            eq("creditBoostExpiring:T1:701"));
        assertThat(content.getValue()).contains("剩余 100 积分").contains("12 个月");
        verify(walletAlertService, times(1)).publishCreditAlert(eq("T1"), eq("CREDIT_BOOST_EXPIRING"),
            anyString(), anyString(), anyString(), any(), anyString());
    }

    @Test
    void 加油包临期_批次剩余为0不提醒() {
        when(subscriptionMapper.selectList(any())).thenReturn(Collections.emptyList());
        Date now = new Date();
        AiCreditLedger expiring = grant(801L, 100, plusDays(now, -350), plusDays(now, 10));
        when(ledgerMapper.selectBoostGrants("T1")).thenReturn(List.of(expiring));
        when(ledgerMapper.selectTankDeductions("T1"))
            .thenReturn(List.of(deduction(plusDays(now, -1), 100)));

        scan("T1");

        verify(walletAlertService, times(0)).publishCreditAlert(eq("T1"), eq("CREDIT_BOOST_EXPIRING"),
            anyString(), anyString(), anyString(), any(), anyString());
    }
}

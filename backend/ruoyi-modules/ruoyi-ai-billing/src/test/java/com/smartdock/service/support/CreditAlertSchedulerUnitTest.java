package com.smartdock.service.support;

import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiCreditSubscriptionMapper;
import com.smartdock.service.IAiCreditService;
import com.smartdock.shared.module.domain.ModuleGate;
import org.dromara.common.core.utils.SpringUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 积分侧告警扫描单测（AI 缺口批 Q1/Q2，2026-10-14 拍板全A；2026-12-31 定价优化 Q1 改 14/7/1 天档）：
 * ① 到期分档纯函数（命中 14/7/1 才告 / ≤0 到期）；
 * ② 即将到期与到期各一次（键 creditSubExpiring:{subId}:{endEpochMs}:{daysLeft} / creditSubExpired:{subId}:{endEpochMs}）；
 * ③ 周池用完每周一告（weeklyUsed&gt;0 且周池余 0；旧 consume_mode 二选一已废）；
 * ④ 加油包将罄每月一告（0&lt;余额&lt;10）；充足/有余额不告；
 * ⑤ 单租户失败不断当日扫描（per-tenant 兜底）。
 */
@ExtendWith(MockitoExtension.class)
class CreditAlertSchedulerUnitTest {

    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    @Mock
    private AiCreditSubscriptionMapper subscriptionMapper;
    @Mock
    private IAiCreditService creditService;
    @Mock
    private WalletAlertService walletAlertService;
    /** 计费批 Q10：兜底开关决定「用完会不会扣余额」文案 */
    @Mock
    private AiBillingResolver billingResolver;
    /** 平台转向 §4：入口层用 openTenantIds 取「计费开着的租户」；本文件直接喂名单，不经过入口 */
    @Mock
    private ModuleGate moduleGate;
    /** 2026-12-31 Q4：加油包临期扫描需要的批次查询 */
    @Mock
    private AiCreditLedgerMapper ledgerMapper;

    @BeforeAll
    static void seedTenantHelperContext() {
        // TenantHelper.dynamic 要 tenant.enable 上下文才生效（无 Spring 环境下会抛 NPE 被吞）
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

    /** 直接喂「计费开着的租户」名单（入口层的 openTenantIds 过滤由 ruoyi-admin 的 B3 单测覆盖）。 */
    private void scan(String... openTenants) {
        scheduler().scanNow(List.of(openTenants), "test");
    }

    private static Date atDate(LocalDate d) {
        return Date.from(d.atStartOfDay(BEIJING).toInstant());
    }

    private static AiCreditSubscription sub(long id, String tenantId, LocalDate endDate) {
        AiCreditSubscription s = new AiCreditSubscription();
        s.setId(id);
        s.setTenantId(tenantId);
        s.setPlanCode("STD");
        s.setPlanName("标准档");
        s.setStartTime(atDate(endDate.minusDays(28)));
        s.setEndTime(atDate(endDate));
        s.setStatus("1");
        return s;
    }

    private static IAiCreditService.CreditSummary summary(long weeklyUsed, long weeklyCap,
                                                             long tankBalance, Date weekStart) {
        // 业务反馈批1015b Q12：CreditSummary 加 totalQuota/termUsed 两尾参（总额展示口径，预警调度不消费 → 0 占位）
        return new IAiCreditService.CreditSummary(true, "STD", "标准档",
            atDate(LocalDate.now(BEIJING).plusDays(20)), weeklyUsed, weeklyCap, 0, 100, 5,
            tankBalance, weekStart, null, weeklyUsed, weeklyUsed, 0, 0);
    }

    @Test
    @Tag("dev")
    void 到期分档纯函数_窗口内外各归其位() {
        assertThat(CreditAlertScheduler.classifyExpiry(15)).isNull();
        assertThat(CreditAlertScheduler.classifyExpiry(14)).isEqualTo("EXPIRING");
        assertThat(CreditAlertScheduler.classifyExpiry(8)).isNull();
        assertThat(CreditAlertScheduler.classifyExpiry(7)).isEqualTo("EXPIRING");
        assertThat(CreditAlertScheduler.classifyExpiry(6)).isNull();
        assertThat(CreditAlertScheduler.classifyExpiry(3)).isNull();
        assertThat(CreditAlertScheduler.classifyExpiry(2)).isNull();
        assertThat(CreditAlertScheduler.classifyExpiry(1)).isEqualTo("EXPIRING");
        assertThat(CreditAlertScheduler.classifyExpiry(0)).isEqualTo("EXPIRED");
        assertThat(CreditAlertScheduler.classifyExpiry(-2)).isEqualTo("EXPIRED");
    }

    @Test
    @Tag("dev")
    void 即将到期_每订阅一次_键与文案落位() {
        AiCreditSubscription s = sub(123L, "T1", LocalDate.now(BEIJING).plusDays(7));
        when(subscriptionMapper.selectList(any()))
            .thenReturn(List.of(s))
            .thenReturn(Collections.emptyList()); // 第二次查询(活跃池扫描)为空
        scan("T1");
        verify(walletAlertService).publishCreditAlert(eq("T1"), eq("CREDIT_SUBSCRIPTION_EXPIRING"),
            eq("AI 套餐即将到期"), anyString(), eq("/tenant/ai-credit"), any(),
            eq("creditSubExpiring:123:" + s.getEndTime().getTime() + ":7"));
    }

    @Test
    @Tag("dev")
    void 今日到期与已过期共用一键_每订阅至多两告() {
        AiCreditSubscription today = sub(200L, "T1", LocalDate.now(BEIJING));
        when(subscriptionMapper.selectList(any()))
            .thenReturn(List.of(today))
            .thenReturn(Collections.emptyList());
        scan("T1");
        verify(walletAlertService).publishCreditAlert(eq("T1"), eq("CREDIT_SUBSCRIPTION_EXPIRING"),
            eq("AI 套餐今日到期"), anyString(), anyString(), any(),
            eq("creditSubExpired:200:" + today.getEndTime().getTime()));

        AiCreditSubscription past = sub(201L, "T1", LocalDate.now(BEIJING).minusDays(4));
        org.mockito.Mockito.clearInvocations(walletAlertService);
        when(subscriptionMapper.selectList(any()))
            .thenReturn(List.of(past))
            .thenReturn(Collections.emptyList());
        scan("T1");
        verify(walletAlertService).publishCreditAlert(eq("T1"), eq("CREDIT_SUBSCRIPTION_EXPIRING"),
            eq("AI 套餐已到期"), anyString(), anyString(), any(),
            eq("creditSubExpired:201:" + past.getEndTime().getTime()));
    }

    @Test
    @Tag("dev")
    void 周池用完_每周一告_键含weekStart() {
        LocalDate weekStart = LocalDate.now(BEIJING).minusDays(3);
        AiCreditSubscription s = sub(300L, "T9", LocalDate.now(BEIJING).plusDays(20));
        when(subscriptionMapper.selectList(any()))
            .thenReturn(Collections.emptyList()) // 到期扫描为空
            .thenReturn(List.of(s));
        when(billingResolver.walletFallbackEnabled("T9")).thenReturn(false);
        when(creditService.summary("T9")).thenReturn(summary(500, 500, 0, atDate(weekStart)));
        scan("T9");
        String weekKey = weekStart.format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        verify(walletAlertService).publishCreditAlert(eq("T9"), eq("CREDIT_WEEK_EXHAUSTED"),
            eq("AI 本周套餐额度已用尽"), anyString(), anyString(), any(),
            eq("creditWeekExhausted:T9:" + weekKey));
    }

    @Test
    @Tag("dev")
    void 兜底关闭_用完文案写明不会自动扣余额_两层都空再告停用() {
        AiCreditSubscription s = sub(301L, "T9", LocalDate.now(BEIJING).plusDays(20));
        when(subscriptionMapper.selectList(any()))
            .thenReturn(Collections.emptyList())
            .thenReturn(List.of(s));
        when(billingResolver.walletFallbackEnabled("T9")).thenReturn(false);
        when(creditService.summary("T9")).thenReturn(summary(500, 500, 0, atDate(LocalDate.now(BEIJING))));
        scan("T9");
        // 周池用完 + 两层都空：本周各一条
        verify(walletAlertService, org.mockito.Mockito.times(1)).publishCreditAlert(eq("T9"),
            eq("CREDIT_WEEK_EXHAUSTED"), eq("AI 本周套餐额度已用尽"),
            org.mockito.ArgumentMatchers.contains("不会自动扣余额"), anyString(), any(), anyString());
        verify(walletAlertService, org.mockito.Mockito.times(1)).publishCreditAlert(eq("T9"),
            eq("CREDIT_BOTH_ZERO"), eq("AI 本周额度与加油包均已用尽"),
            org.mockito.ArgumentMatchers.contains("会被拦截"), anyString(), any(), anyString());
        assertThat(CreditAlertScheduler.weeklyLowLine(500)).isEqualTo(1000);
        assertThat(CreditAlertScheduler.weeklyLowLine(20000)).isEqualTo(2000);
    }

    @Test
    @Tag("dev")
    void 加油包将罄_每月一告_充足或有周池余额不告() {
        AiCreditSubscription s = sub(302L, "T9", LocalDate.now(BEIJING).plusDays(20));
        when(subscriptionMapper.selectList(any()))
            .thenReturn(Collections.emptyList())
            .thenReturn(List.of(s));
        when(billingResolver.walletFallbackEnabled("T9")).thenReturn(false);
        when(creditService.summary("T9")).thenReturn(summary(100, 500, 5, atDate(LocalDate.now(BEIJING))));
        scan("T9");
        String monthKey = LocalDate.now(BEIJING).format(DateTimeFormatter.ofPattern("yyyyMM"));
        verify(walletAlertService).publishCreditAlert(eq("T9"), eq("CREDIT_TANK_LOW"),
            eq("AI 加油包余额将罄"), anyString(), anyString(), any(),
            eq("creditTankLow:T9:" + monthKey));

        // 健康(周池充足+加油包充足)→零告警
        org.mockito.Mockito.clearInvocations(walletAlertService);
        when(creditService.summary("T9")).thenReturn(summary(0, 5000, 300, atDate(LocalDate.now(BEIJING))));
        scan("T9");
        verify(walletAlertService, never()).publishCreditAlert(anyString(), anyString(), anyString(),
            anyString(), anyString(), any(), anyString());
    }

    @Test
    @Tag("dev")
    void 单租户失败不断扫_其余租户照告() {
        AiCreditSubscription bad = sub(400L, "T_BAD", LocalDate.now(BEIJING).plusDays(20));
        AiCreditSubscription good = sub(401L, "T_OK", LocalDate.now(BEIJING).plusDays(20));
        when(subscriptionMapper.selectList(any()))
            .thenReturn(Collections.emptyList())
            .thenReturn(List.of(bad, good));
        when(billingResolver.walletFallbackEnabled(anyString())).thenReturn(false);
        when(creditService.summary("T_BAD")).thenThrow(new RuntimeException("db down"));
        LocalDate ws = LocalDate.now(BEIJING);
        when(creditService.summary("T_OK")).thenReturn(summary(999, 999, 0, atDate(ws)));
        scan("T_BAD", "T_OK");
        verify(walletAlertService).publishCreditAlert(eq("T_OK"), eq("CREDIT_WEEK_EXHAUSTED"),
            anyString(), anyString(), anyString(), any(), anyString());
    }
}

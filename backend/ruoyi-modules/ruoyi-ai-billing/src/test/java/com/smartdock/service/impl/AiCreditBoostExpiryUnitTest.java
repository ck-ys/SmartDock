package com.smartdock.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.aibilling.service.PricingConfigStore;
import com.smartdock.domain.AiCreditLedger;
import com.smartdock.domain.AiCreditPlan;
import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.aibilling.domain.vo.TankDeductionVo;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiCreditPlanMapper;
import com.smartdock.mapper.AiCreditSubscriptionMapper;
import com.smartdock.mapper.TenantBillingModeMapper;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.TenantWalletService;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-12-31 定价优化 Q4：加油包 12 个月有效期（实体字段 + 发放写入 + 可用余额只计未过期批次）。
 */
@Tag("local")
class AiCreditBoostExpiryUnitTest {

    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    private final AiCreditPlanMapper planMapper = mock(AiCreditPlanMapper.class);
    private final AiCreditSubscriptionMapper subscriptionMapper = mock(AiCreditSubscriptionMapper.class);
    private final AiCreditLedgerMapper ledgerMapper = mock(AiCreditLedgerMapper.class);
    private final TenantBillingModeMapper billingModeMapper = mock(TenantBillingModeMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
    private final TenantWalletService tenantWalletService = mock(TenantWalletService.class);
    private final IAiModelPriceService priceService = mock(IAiModelPriceService.class);
    private final ConfigService configService = mock(ConfigService.class);
    private final PricingConfigStore pricingConfigStore = mock(PricingConfigStore.class);

    @BeforeAll
    static void initLambdaCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, AiCreditSubscription.class);
        TableInfoHelper.initTableInfo(assistant, AiCreditPlan.class);
    }

    private AiCreditServiceImpl service() {
        return new AiCreditServiceImpl(planMapper, subscriptionMapper, ledgerMapper, billingModeMapper,
            aiConfigMapper, tenantWalletService, priceService, configService, pricingConfigStore);
    }

    private static Date plusDays(Date base, int days) {
        return new Date(base.getTime() + days * 24L * 3600 * 1000);
    }

    private static AiCreditLedger grant(long id, long credits, Date createTime, Date expiresAt) {
        AiCreditLedger row = new AiCreditLedger();
        row.setId(id);
        row.setTenantId("t1");
        row.setBizType("BOOST");
        row.setCredits((int) credits);
        row.setCreateTime(createTime);
        row.setExpiresAt(expiresAt);
        return row;
    }

    private void stubActiveSubscriptionAndPlan() {
        Date now = new Date();
        AiCreditSubscription sub = new AiCreditSubscription();
        sub.setId(1L);
        sub.setTenantId("t1");
        sub.setPlanId(10L);
        sub.setPlanCode("PRO4");
        sub.setPlanName("专业版");
        sub.setStatus("1");
        sub.setStartTime(plusDays(now, -1));
        sub.setEndTime(plusDays(now, 27));
        when(subscriptionMapper.selectOne(any())).thenReturn(sub);

        AiCreditPlan plan = new AiCreditPlan();
        plan.setId(10L);
        plan.setPlanCode("PRO4");
        plan.setKind("SUBSCRIBE");
        plan.setPlanName("专业版");
        plan.setEnabled("1");
        plan.setWeeklyCredits(5000);
        plan.setWindowCredits(1000);
        plan.setWindowHours(5);
        plan.setDurationWeeks(4);
        plan.setTotalCredits(20000L);
        when(planMapper.selectById(10L)).thenReturn(plan);
    }

    private static TankDeductionVo deduction(Date createTime, long credits) {
        TankDeductionVo row = new TankDeductionVo();
        row.setCreateTime(createTime);
        row.setCredits(credits);
        return row;
    }

    private void stubSummaryDeductSums(long tankUsed) {
        Map<String, Object> row = new HashMap<>();
        row.put("weekly", 0L);
        row.put("tank", tankUsed);
        row.put("oldest", null);
        when(ledgerMapper.sumDeductSince(eq("t1"), any())).thenReturn(row);
    }

    private void stubTankDeductions(TankDeductionVo... rows) {
        when(ledgerMapper.selectTankDeductions("t1")).thenReturn(List.of(rows));
    }

    @Test
    void 加油包到期时间_按北京时间发放时刻加12个月() {
        Date granted = Date.from(LocalDateTime.of(2026, 1, 31, 10, 30).atZone(BEIJING).toInstant());
        Date expires = AiCreditServiceImpl.boostExpiresAt(granted);
        assertThat(LocalDateTime.ofInstant(expires.toInstant(), BEIJING))
            .isEqualTo(LocalDateTime.of(2027, 1, 31, 10, 30));

        Date leap = Date.from(LocalDateTime.of(2024, 2, 29, 8, 0).atZone(BEIJING).toInstant());
        assertThat(LocalDateTime.ofInstant(AiCreditServiceImpl.boostExpiresAt(leap).toInstant(), BEIJING))
            .isEqualTo(LocalDateTime.of(2025, 2, 28, 8, 0));

        assertThat(AiCreditServiceImpl.boostExpiresAt(null)).isNull();
    }

    @Test
    void 购买加油包_BOOST账本行写入发放时间加12个月到期() {
        AiCreditPlan boost = new AiCreditPlan();
        boost.setId(20L);
        boost.setPlanCode("BOOST24");
        boost.setKind("BOOST");
        boost.setPlanName("加油包 2000 积分");
        boost.setEnabled("1");
        boost.setWeeklyCredits(2000);
        when(planMapper.selectOne(any())).thenReturn(boost);

        service().boost("t1", "BOOST24", 9L, true);

        ArgumentCaptor<AiCreditLedger> cap = ArgumentCaptor.forClass(AiCreditLedger.class);
        verify(ledgerMapper).insert(cap.capture());
        AiCreditLedger row = cap.getValue();
        assertThat(row.getBizType()).isEqualTo("BOOST");
        assertThat(row.getCredits()).isEqualTo(2000);
        assertThat(row.getExpiresAt()).isNotNull();
        assertThat(row.getCreateTime()).isNotNull();
        assertThat(row.getExpiresAt()).isEqualTo(AiCreditServiceImpl.boostExpiresAt(row.getCreateTime()));
        assertThat(LocalDateTime.ofInstant(row.getExpiresAt().toInstant(), BEIJING))
            .isEqualTo(LocalDateTime.ofInstant(row.getCreateTime().toInstant(), BEIJING).plusMonths(12));
    }

    @Test
    void 幂等插入显式列_必须带expires_at且占位符对齐() throws Exception {
        Insert insert = AiCreditLedgerMapper.class
            .getMethod("insertIgnoreIdem", AiCreditLedger.class)
            .getAnnotation(Insert.class);
        String sql = String.join(" ", insert.value());
        assertThat(sql)
            .as("insertIgnoreIdem 是显式列 INSERT：新增 expires_at 必须同步列名与 #{expiresAt} 占位符")
            .contains("unit_price, expires_at)")
            .contains("#{unitPrice}, #{expiresAt})");
    }

    @Test
    void 可用余额_过期批次不计入_未过期按FIFO扣减() {
        stubActiveSubscriptionAndPlan();
        Date now = new Date();
        AiCreditLedger expired = grant(11L, 300, plusDays(now, -400), plusDays(now, -1));
        AiCreditLedger valid = grant(12L, 200, plusDays(now, -30), plusDays(now, 335));
        when(ledgerMapper.selectBoostGrants("t1")).thenReturn(List.of(expired, valid));

        stubSummaryDeductSums(0);
        stubTankDeductions();
        assertThat(service().summary("t1").tankBalance()).isEqualTo(200);

        // 到期前发生 350 分扣费：FIFO 先扣过期批次 300，再扣未过期批次 50 -> 可用 150（过期批次剩余不参与）
        stubTankDeductions(deduction(plusDays(now, -2), 350));
        IAiCreditService.CreditSummary summary = service().summary("t1");
        assertThat(summary.tankBalance()).isEqualTo(150);
    }

    @Test
    void 可用余额_全部批次过期_加油包为零() {
        stubActiveSubscriptionAndPlan();
        Date now = new Date();
        when(ledgerMapper.selectBoostGrants("t1")).thenReturn(List.of(
            grant(21L, 100, plusDays(now, -400), plusDays(now, -10)),
            grant(22L, 200, plusDays(now, -380), plusDays(now, 0))));
        stubSummaryDeductSums(0);
        stubTankDeductions();

        assertThat(service().summary("t1").tankBalance()).isZero();
    }

    @Test
    void 可用余额_历史NULL到期批次按不过期处理() {
        stubActiveSubscriptionAndPlan();
        Date now = new Date();
        when(ledgerMapper.selectBoostGrants("t1")).thenReturn(List.of(
            grant(31L, 100, plusDays(now, -500), null),
            grant(32L, 200, plusDays(now, -400), plusDays(now, -1))));
        stubSummaryDeductSums(0);

        // 到期前扣 120：先扣 NULL 批次 100，再扣（未过期时）批次 32 的 20 -> 批次 31 剩 0，可用 0
        stubTankDeductions(deduction(plusDays(now, -2), 120));
        assertThat(service().summary("t1").tankBalance()).isZero();

        // 到期前扣 30：只扣 NULL 批次 -> 剩 70 可用；过期批次全部作废
        stubTankDeductions(deduction(plusDays(now, -2), 30));
        assertThat(service().summary("t1").tankBalance()).isEqualTo(70);
    }
}

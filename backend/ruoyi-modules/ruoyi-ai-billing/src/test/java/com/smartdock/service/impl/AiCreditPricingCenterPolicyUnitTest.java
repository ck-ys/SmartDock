package com.smartdock.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.aibilling.domain.vo.PlanProfitVo;
import com.smartdock.aibilling.service.PricingConfigStore;
import com.smartdock.domain.AiCreditLedger;
import com.smartdock.domain.AiCreditPlan;
import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.domain.bo.AiCreditPlanBo;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiCreditPlanMapper;
import com.smartdock.mapper.AiCreditSubscriptionMapper;
import com.smartdock.mapper.TenantBillingModeMapper;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.TenantWalletService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-12-30 定价中心 Q3/Q4/Q5：套餐双利润护栏、续费顺延、到期判定、加油包加锁。
 */
@Tag("local")
class AiCreditPricingCenterPolicyUnitTest {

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

    private void stubProfit(BigDecimal floorProfit, String level, long activeSubscribers) {
        PricingConfigStore.Snapshot snap = new PricingConfigStore.Snapshot(
            PricingConfigStore.PricingCatalog.empty(), Map.of());
        when(pricingConfigStore.snapshot()).thenReturn(snap);
        when(pricingConfigStore.listAllConfigs()).thenReturn(List.of());
        when(pricingConfigStore.buildProviders(any(), anyList())).thenReturn(List.of());
        when(pricingConfigStore.computeMin(anyList(), any()))
            .thenReturn(new PricingConfigStore.MinResult(new BigDecimal("1.30"),
                new BigDecimal("1.30"), false, "test"));
        when(pricingConfigStore.activeSubscriberCounts()).thenReturn(Map.of());
        when(pricingConfigStore.toPlanProfitVo(any(), any(), any(), any())).thenAnswer(inv -> {
            PlanProfitVo vo = new PlanProfitVo();
            vo.setFloorProfit(floorProfit);
            vo.setProfitLevel(level);
            vo.setActiveSubscribers(activeSubscribers);
            return vo;
        });
    }

    @Test
    void 同档续费原地顺延_保留开始时间_不插新行() {
        AiCreditPlan plan = plan(1L, "PRO4", "标准版", "200.00", "1");
        plan.setDurationWeeks(4);
        plan.setWeeklyCredits(5000);
        plan.setTotalCredits(20000L);
        long now = System.currentTimeMillis();
        AiCreditSubscription current = new AiCreditSubscription();
        current.setId(11L);
        current.setTenantId("t1");
        current.setPlanId(1L);
        current.setPlanCode("PRO4");
        current.setPlanName("旧名");
        current.setStartTime(new Date(now - TimeUnit.DAYS.toMillis(10)));
        Date oldEnd = new Date(now + TimeUnit.DAYS.toMillis(5));
        current.setEndTime(oldEnd);
        current.setStatus("1");
        when(subscriptionMapper.selectOne(any())).thenReturn(current);
        when(planMapper.selectOne(any())).thenReturn(plan);

        AiCreditSubscription out = service().subscribe("t1", "PRO4", 9L, true);

        assertThat(out.getId()).isEqualTo(11L);
        assertThat(out.getStartTime()).isEqualTo(current.getStartTime());
        assertThat(out.getEndTime()).isAfter(oldEnd);
        long delta = out.getEndTime().getTime() - oldEnd.getTime();
        assertThat(TimeUnit.MILLISECONDS.toDays(delta)).isEqualTo(28L);
        assertThat(out.getPlanName()).isEqualTo("标准版");
        verify(subscriptionMapper, never()).insert(any(AiCreditSubscription.class));
        verify(subscriptionMapper).update(isNull(), any());
        verify(ledgerMapper).insert(any(AiCreditLedger.class));
    }

    @Test
    void 深审P0_同档续费付费路径_扣钱包用本次账本行新幂等键不复用订阅ID() {
        AiCreditPlan plan = plan(1L, "PRO4", "标准版", "200.00", "1");
        plan.setDurationWeeks(4);
        plan.setWeeklyCredits(5000);
        plan.setTotalCredits(20000L);
        long now = System.currentTimeMillis();
        AiCreditSubscription current = new AiCreditSubscription();
        current.setId(11L);
        current.setTenantId("t1");
        current.setPlanId(1L);
        current.setPlanCode("PRO4");
        current.setPlanName("标准版");
        current.setStartTime(new Date(now - TimeUnit.DAYS.toMillis(10)));
        current.setEndTime(new Date(now + TimeUnit.DAYS.toMillis(5)));
        current.setStatus("1");
        when(subscriptionMapper.selectOne(any())).thenReturn(current);
        when(planMapper.selectOne(any())).thenReturn(plan);

        service().subscribe("t1", "PRO4", 9L, false);

        ArgumentCaptor<AiCreditLedger> ledgerCap = ArgumentCaptor.forClass(AiCreditLedger.class);
        verify(ledgerMapper).insert(ledgerCap.capture());
        ArgumentCaptor<Long> bizIdCap = ArgumentCaptor.forClass(Long.class);
        verify(tenantWalletService).deductForAiUsageJoinTx(
            eq("t1"), eq(new BigDecimal("200.0000")), eq("AI_CREDIT_SUBSCRIBE"),
            bizIdCap.capture(), startsWith("credit-plan:t1:"));
        assertThat(bizIdCap.getValue()).isNotEqualTo(11L);
        assertThat(bizIdCap.getValue()).isEqualTo(ledgerCap.getValue().getId());
    }

    @Test
    void 深审P1_订阅中不能购买其他档_409且不翻旧行不扣款() {
        AiCreditPlan lite = plan(1L, "LITE4", "轻量版", "40.00", "1");
        lite.setDurationWeeks(4);
        lite.setWeeklyCredits(1000);
        AiCreditPlan pro = plan(2L, "PRO4", "标准版", "200.00", "1");
        pro.setDurationWeeks(4);
        pro.setWeeklyCredits(5000);
        AiCreditSubscription current = new AiCreditSubscription();
        current.setId(11L);
        current.setTenantId("t1");
        current.setPlanId(1L);
        current.setPlanCode("LITE4");
        current.setStartTime(new Date(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(3)));
        current.setEndTime(new Date(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(25)));
        current.setStatus("1");
        when(subscriptionMapper.selectOne(any())).thenReturn(current);
        when(planMapper.selectOne(any())).thenReturn(pro);

        ServiceException ex = catchThrowableOfType(
            () -> service().subscribe("t1", "PRO4", 9L, false), ServiceException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(409);
        assertThat(ex.getMessage()).contains("不能直接改买其他套餐");
        verify(subscriptionMapper, never()).update(isNull(), any());
        verify(subscriptionMapper, never()).insert(any(AiCreditSubscription.class));
        verify(ledgerMapper, never()).insert(any(AiCreditLedger.class));
        verify(tenantWalletService, never()).deductForAiUsageJoinTx(any(), any(), any(), any(), any());
    }

    @Test
    void 套餐到期判定_有生效订阅false_从未订阅false_过期true() {
        AiCreditSubscription active = new AiCreditSubscription();
        active.setId(1L);
        active.setTenantId("t1");
        active.setStatus("1");
        active.setEndTime(new Date(System.currentTimeMillis() + 86400000L));
        when(subscriptionMapper.selectOne(any())).thenReturn(active);
        assertThat(service().subscriptionExpired("t1")).isFalse();

        when(subscriptionMapper.selectOne(any())).thenReturn(null, null);
        assertThat(service().subscriptionExpired("t1")).isFalse();

        AiCreditSubscription expired = new AiCreditSubscription();
        expired.setId(2L);
        expired.setTenantId("t1");
        expired.setStatus("1");
        expired.setEndTime(new Date(System.currentTimeMillis() - 86400000L));
        when(subscriptionMapper.selectOne(any())).thenReturn(null, expired);
        assertThat(service().subscriptionExpired("t1")).isTrue();
    }

    @Test
    void 深审P2_到期判定查询只取status1_旧停用行不参与() {
        when(subscriptionMapper.selectOne(any())).thenReturn(null);
        service().subscriptionExpired("t1");
        @SuppressWarnings("rawtypes")
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper> cap =
            ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(subscriptionMapper, atLeast(2)).selectOne(cap.capture());
        String lastSql = cap.getAllValues().get(cap.getAllValues().size() - 1).getSqlSegment();
        assertThat(lastSql).contains("status").contains("tenant_id");
    }

    @Test
    void 钱包余额委托租户钱包服务() {
        when(tenantWalletService.availableBalanceOf("t1")).thenReturn(new BigDecimal("88.50"));
        assertThat(service().walletAvailable("t1")).isEqualByComparingTo("88.50");
    }

    @Test
    void 买加油包先拿租户锁再落账() {
        AiCreditPlan boost = plan(2L, "BOOST24", "加油包 2000 积分", "24.00", "1");
        boost.setKind("BOOST");
        boost.setWeeklyCredits(2000);
        when(planMapper.selectOne(any())).thenReturn(boost);

        service().boost("t1", "BOOST24", 9L, true);

        InOrder order = inOrder(ledgerMapper);
        order.verify(ledgerMapper).lockTenantCredit("t1");
        order.verify(ledgerMapper).insert(any(AiCreditLedger.class));
    }

    @Test
    void 保存套餐_保底利润为负409且不落库() {
        stubProfit(new BigDecimal("-0.026"), "RED", 0L);
        when(planMapper.selectCount(any())).thenReturn(0L);
        AiCreditPlanBo bo = bo("PRO4", "标准版", "200.00", 26667L, 4);

        assertThatThrownBy(() -> service().savePlan(bo, 9L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("低于 0")
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(409);
        verify(planMapper, never()).insert(any(AiCreditPlan.class));
    }

    @Test
    void 保存套餐_保底0到20需确认_确认后落库并派生每周与窗口() {
        stubProfit(new BigDecimal("0.154"), "YELLOW", 0L);
        when(planMapper.selectCount(any())).thenReturn(0L);
        when(planMapper.insert(any(AiCreditPlan.class))).thenReturn(1);
        AiCreditPlanBo bo = bo("PRO4", "标准版", "200.00", 22000L, 4);

        assertThatThrownBy(() -> service().savePlan(bo, 9L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("低于 20%");
        verify(planMapper, never()).insert(any(AiCreditPlan.class));

        bo.setConfirmLowMargin(true);
        AiCreditPlan saved = service().savePlan(bo, 9L);
        assertThat(saved.getTotalCredits()).isEqualTo(22000L);
        assertThat(saved.getWeeklyCredits()).isEqualTo(5500);
        assertThat(saved.getWindowCredits()).isEqualTo(1100);
        assertThat(saved.getWindowHours()).isEqualTo(5);
        verify(planMapper).insert(any(AiCreditPlan.class));
    }

    @Test
    void 编辑已有套餐_条款变化且有在订租户_未确认409_确认后保存() {
        stubProfit(new BigDecimal("0.30"), "GREEN", 3L);
        AiCreditPlan existing = plan(5L, "PRO4", "标准版", "200.00", "1");
        existing.setDurationWeeks(4);
        existing.setWeeklyCredits(5000);
        existing.setTotalCredits(20000L);
        existing.setWindowCredits(1000);
        existing.setWindowHours(5);
        existing.setDescription("原说明");
        when(planMapper.selectById(5L)).thenReturn(existing);
        when(planMapper.updateById(any(AiCreditPlan.class))).thenReturn(1);
        AiCreditPlanBo bo = bo("PRO4", "标准版", "200.00", 22000L, 4);
        bo.setId(5L);

        assertThatThrownBy(() -> service().savePlan(bo, 9L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("3 个租户");
        verify(planMapper, never()).updateById(any(AiCreditPlan.class));

        bo.setConfirmExistingSubscribers(true);
        AiCreditPlan saved = service().savePlan(bo, 9L);
        assertThat(saved.getTotalCredits()).isEqualTo(22000L);
        // 深审 P2-1：编辑弹窗不传 description 时保留原说明
        assertThat(saved.getDescription()).isEqualTo("原说明");
        verify(planMapper).updateById(any(AiCreditPlan.class));
    }

    @Test
    void 深审P2_订阅套餐每周上限0拒绝_不落库() {
        AiCreditPlanBo bo = bo("PRO4", "标准版", "200.00", 20000L, 4);
        bo.setWeeklyCredits(0);

        assertThatThrownBy(() -> service().savePlan(bo, 9L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("每周上限必须大于 0")
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(400);
        verify(planMapper, never()).insert(any(AiCreditPlan.class));
    }

    @Test
    void 套餐上架_保底为负409_0到20需确认_确认后上架() {
        AiCreditPlan existing = plan(6L, "PRO4", "标准版", "200.00", "0");
        existing.setDurationWeeks(4);
        existing.setWeeklyCredits(5000);
        existing.setTotalCredits(20000L);
        when(planMapper.selectById(6L)).thenReturn(existing);
        when(planMapper.updateById(any(AiCreditPlan.class))).thenReturn(1);

        stubProfit(new BigDecimal("-0.01"), "RED", 0L);
        assertThatThrownBy(() -> service().changePlanStatus(6L, "1", 9L, false))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("低于 0");

        stubProfit(new BigDecimal("0.10"), "YELLOW", 0L);
        assertThatThrownBy(() -> service().changePlanStatus(6L, "1", 9L, false))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("低于 20%");
        verify(planMapper, never()).updateById(any(AiCreditPlan.class));

        service().changePlanStatus(6L, "1", 9L, true);
        verify(planMapper).updateById(any(AiCreditPlan.class));
    }

    private static AiCreditPlanBo bo(String code, String name, String price, long total, int weeks) {
        AiCreditPlanBo bo = new AiCreditPlanBo();
        bo.setPlanCode(code);
        bo.setKind("SUBSCRIBE");
        bo.setPlanName(name);
        bo.setPriceYuan(new BigDecimal(price));
        bo.setTotalCredits(total);
        bo.setDurationWeeks(weeks);
        return bo;
    }

    private static AiCreditPlan plan(Long id, String code, String name, String price, String enabled) {
        AiCreditPlan plan = new AiCreditPlan();
        plan.setId(id);
        plan.setPlanCode(code);
        plan.setPlanName(name);
        plan.setKind("SUBSCRIBE");
        plan.setEnabled(enabled);
        plan.setPriceYuan(new BigDecimal(price));
        return plan;
    }
}

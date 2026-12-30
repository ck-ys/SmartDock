package com.smartdock.service.impl;

import com.smartdock.aibilling.service.PricingConfigStore;
import com.smartdock.domain.AiCreditPlan;
import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiCreditPlanMapper;
import com.smartdock.mapper.AiCreditSubscriptionMapper;
import com.smartdock.mapper.TenantBillingModeMapper;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.TenantWalletService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 计费批 Q13 升配策略回归（OCR 审核 2026-12-13）。
 *
 * <p>Q6 起周池从订阅开始时刻滚动 7 天；若 changePlan 接受「同套餐 / 同价」调用，
 * 它会把旧订阅翻 0 并以 start_time=now 插新行——本周已用瞬间归零，等于免费重置额度。
 * 所以入口只允许「严格更高价」的升级；同套餐请走续订（按完整周期收费）。</p>
 */
class AiCreditChangePlanPolicyUnitTest {

    private final AiCreditPlanMapper planMapper = mock(AiCreditPlanMapper.class);
    private final AiCreditSubscriptionMapper subscriptionMapper = mock(AiCreditSubscriptionMapper.class);
    private final AiCreditLedgerMapper ledgerMapper = mock(AiCreditLedgerMapper.class);
    private final TenantBillingModeMapper billingModeMapper = mock(TenantBillingModeMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
    private final TenantWalletService tenantWalletService = mock(TenantWalletService.class);
    private final IAiModelPriceService priceService = mock(IAiModelPriceService.class);
    private final ConfigService configService = mock(ConfigService.class);
    private final PricingConfigStore pricingConfigStore = mock(PricingConfigStore.class);

    /** LambdaUpdateWrapper.set(...) 会立即解析列名，纯单测没有 MyBatis 启动流程，先注册表元数据 */
    @BeforeAll
    static void initLambdaCache() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
            AiCreditSubscription.class);
    }

    private AiCreditServiceImpl service() {
        return new AiCreditServiceImpl(planMapper, subscriptionMapper, ledgerMapper, billingModeMapper,
            aiConfigMapper, tenantWalletService, priceService, configService, pricingConfigStore);
    }

    @Test
    @Tag("local")
    void 同套餐调用被拒_不能免费重置本周额度() {
        AiCreditSubscription current = subscription("LITE");
        AiCreditPlan lite = plan(1L, "LITE", "轻量版", "199.00");
        when(subscriptionMapper.selectOne(any())).thenReturn(current);
        when(planMapper.selectOne(any())).thenReturn(lite);
        when(planMapper.selectById(1L)).thenReturn(lite);

        ServiceException ex = catchThrowableOfType(
            () -> service().changePlan("t1", "LITE", 9L, false), ServiceException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(409);
        assertThat(ex.getMessage()).contains("已在该套餐");
        verify(subscriptionMapper, never()).insert(any(AiCreditSubscription.class));
    }

    @Test
    @Tag("local")
    void 同价套餐不算升配_拒绝() {
        AiCreditSubscription current = subscription("LITE");
        AiCreditPlan lite = plan(1L, "LITE", "轻量版", "199.00");
        AiCreditPlan samePrice = plan(2L, "LITE_PLUS", "同价档", "199.00");
        when(subscriptionMapper.selectOne(any())).thenReturn(current);
        when(planMapper.selectOne(any())).thenReturn(samePrice);
        when(planMapper.selectById(1L)).thenReturn(lite);

        ServiceException ex = catchThrowableOfType(
            () -> service().changePlan("t1", "LITE_PLUS", 9L, false), ServiceException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(409);
        assertThat(ex.getMessage()).contains("更高档");
        verify(subscriptionMapper, never()).insert(any(AiCreditSubscription.class));
    }

    @Test
    @Tag("local")
    void 更高价升配_沿用原到期时间并落新订阅() {
        AiCreditSubscription current = subscription("LITE");
        AiCreditPlan lite = plan(1L, "LITE", "轻量版", "199.00");
        AiCreditPlan pro = plan(2L, "PRO", "专业版", "899.00");
        when(subscriptionMapper.selectOne(any())).thenReturn(current);
        when(planMapper.selectOne(any())).thenReturn(pro);
        when(planMapper.selectById(1L)).thenReturn(lite);

        AiCreditSubscription out = service().changePlan("t1", "PRO", 9L, true);

        assertThat(out.getPlanCode()).isEqualTo("PRO");
        assertThat(out.getEndTime()).isEqualTo(current.getEndTime());
        verify(ledgerMapper).lockTenantCredit("t1");
        verify(subscriptionMapper).insert(any(AiCreditSubscription.class));
    }

    private static AiCreditPlan plan(Long id, String code, String name, String price) {
        AiCreditPlan plan = new AiCreditPlan();
        plan.setId(id);
        plan.setPlanCode(code);
        plan.setPlanName(name);
        plan.setKind("SUBSCRIBE");
        plan.setEnabled("1");
        plan.setPriceYuan(new BigDecimal(price));
        return plan;
    }

    private static AiCreditSubscription subscription(String planCode) {
        long now = System.currentTimeMillis();
        AiCreditSubscription sub = new AiCreditSubscription();
        sub.setId(11L);
        sub.setTenantId("t1");
        sub.setPlanId(1L);
        sub.setPlanCode(planCode);
        sub.setPlanName("轻量版");
        sub.setStartTime(new Date(now - 2L * 24 * 3600 * 1000));
        sub.setEndTime(new Date(now + 30L * 24 * 3600 * 1000));
        sub.setStatus("1");
        return sub;
    }
}

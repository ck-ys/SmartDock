package com.smartdock.aibilling.support;

import com.smartdock.domain.AiModelPrice;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 选模型/调模型统一价格闸的双轨判定（2026-12-29 拍板方案 A）。
 */
@Tag("local")
class AiPricingGateTest {

    @Test
    void creditTenantCanUseExplicitTokenCreditPriceWithoutCnyPrice() {
        AiPricingGate.Decision d = AiPricingGate.evaluate(
            "OFFICIAL_TOKEN", null, AiCreditPricing.MODE_TOKEN,
            new BigDecimal("100000"), new BigDecimal("500000"), null, true, null);
        assertThat(d.selectable()).isTrue();
        assertThat(d.source()).isEqualTo(AiCreditPricing.SOURCE_CREDIT_PRICE);
        assertThat(d.blockReasonCode()).isNull();
    }

    @Test
    void creditTenantCanUseExplicitPerCallCreditPrice() {
        AiPricingGate.Decision d = AiPricingGate.evaluate(
            "OFFICIAL_TOKEN", null, AiCreditPricing.MODE_PER_CALL,
            null, null, new BigDecimal("5"), true, null);
        assertThat(d.selectable()).isTrue();
        assertThat(d.source()).isEqualTo(AiCreditPricing.SOURCE_CREDIT_PRICE);
    }

    @Test
    void creditTenantCanUseExplicitFreeWithoutPrices() {
        AiPricingGate.Decision d = AiPricingGate.evaluate(
            "OFFICIAL_TOKEN", null, AiCreditPricing.MODE_FREE,
            null, null, null, true, null);
        assertThat(d.selectable()).isTrue();
        assertThat(d.free()).isTrue();
        assertThat(d.source()).isEqualTo(AiCreditPricing.SOURCE_FREE);
    }

    @Test
    void creditTenantFallsBackToLegacyCnyPrice() {
        AiPricingGate.Decision d = AiPricingGate.evaluate(
            "OFFICIAL_TOKEN", null, null, null, null, null, true, cnyPrice());
        assertThat(d.selectable()).isTrue();
        assertThat(d.source()).isEqualTo(AiCreditPricing.SOURCE_CNY_FALLBACK);
    }

    @Test
    void creditTenantWithoutCreditPriceOrCnyPriceIsBlockedWithCreditMessage() {
        AiPricingGate.Decision d = AiPricingGate.evaluate(
            "OFFICIAL_TOKEN", null, null, null, null, null, true, null);
        assertThat(d.selectable()).isFalse();
        assertThat(d.source()).isEqualTo(AiCreditPricing.SOURCE_MISSING);
        assertThat(d.blockReasonCode()).isEqualTo(AiCreditPricing.BLOCK_CREDIT_PRICE_MISSING);
        assertThat(d.blockReasonText()).contains("缺积分价");
    }

    @Test
    void walletTenantStillRequiresCnyPrice() {
        assertThat(AiPricingGate.evaluate("OFFICIAL_TOKEN", null, null, null, null, null,
            false, cnyPrice()).selectable()).isTrue();
        AiPricingGate.Decision blocked = AiPricingGate.evaluate(
            "OFFICIAL_TOKEN", null, AiCreditPricing.MODE_TOKEN,
            new BigDecimal("100000"), new BigDecimal("500000"), null, false, null);
        assertThat(blocked.selectable()).isFalse();
        assertThat(blocked.blockReasonCode()).isEqualTo(AiCreditPricing.BLOCK_CNY_PRICE_MISSING);
        assertThat(blocked.blockReasonText()).contains("缺人民币价");
    }

    @Test
    void walletTenantCanUseExplicitFreeAndLegacyFixedFree() {
        assertThat(AiPricingGate.evaluate("OFFICIAL_TOKEN", null, AiCreditPricing.MODE_FREE,
            null, null, null, false, null).selectable()).isTrue();
        assertThat(AiPricingGate.evaluate("FIXED_PER_CALL", BigDecimal.ZERO, null,
            null, null, null, false, null).source()).isEqualTo(AiCreditPricing.SOURCE_FREE);
    }

    @Test
    void creditTenantLegacyFixedFreeWithExplicitPerCallPriceIsNotFree() {
        AiPricingGate.Decision d = AiPricingGate.evaluate("FIXED_PER_CALL", BigDecimal.ZERO,
            AiCreditPricing.MODE_PER_CALL, null, null, new BigDecimal("15"), true, null);
        assertThat(d.selectable()).isTrue();
        assertThat(d.free()).isFalse();
        assertThat(d.source()).isEqualTo(AiCreditPricing.SOURCE_CREDIT_PRICE);
    }

    @Test
    void walletTenantLegacyFixedFreeStaysFreeWithExplicitCreditPrice() {
        AiPricingGate.Decision d = AiPricingGate.evaluate("FIXED_PER_CALL", BigDecimal.ZERO,
            AiCreditPricing.MODE_PER_CALL, null, null, new BigDecimal("15"), false, null);
        assertThat(d.selectable()).isTrue();
        assertThat(d.free()).isTrue();
        assertThat(d.source()).isEqualTo(AiCreditPricing.SOURCE_FREE);
    }

    private static AiModelPrice cnyPrice() {
        AiModelPrice p = new AiModelPrice();
        p.setCurrency("CNY");
        p.setInputPricePerMillion(new BigDecimal("1"));
        p.setOutputPricePerMillion(new BigDecimal("2"));
        return p;
    }
}

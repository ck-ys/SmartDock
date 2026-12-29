package com.smartdock.aibilling.support;

import com.smartdock.domain.AiConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 积分优先定价纯算术（2026-12-29 拍板 20261229-credit-pricing-board v2.0 + v3.0 简化板）。
 *
 * <p>钉死：按量（未命中输入 + 缓存输入 + 输出）、缓存价缺省回落输入价、按次、免费、
 * <b>显式积分价即最终价（不乘平台系数 / 手工倍率）</b>、四舍五入与正数保底 1、
 * 以及「不完整积分价视为未填」的判定。</p>
 */
@Tag("local")
class AiCreditPricingTest {

    @Test
    void tokenModeUsesUncachedInputCachedInputAndOutputRates() {
        BigDecimal raw = AiCreditPricing.rawUsageCredits(
            AiCreditPricing.MODE_TOKEN,
            new BigDecimal("100000"), new BigDecimal("20000"), new BigDecimal("500000"), null,
            20000, 5000, 800);
        // 15000×100000/1e6=1500；5000×20000/1e6=100；800×500000/1e6=400
        assertThat(raw).isEqualByComparingTo("2000.000000");
    }

    @Test
    void cachedInputRateFallsBackToInputRateWhenBlank() {
        BigDecimal raw = AiCreditPricing.rawUsageCredits(
            AiCreditPricing.MODE_TOKEN,
            new BigDecimal("100000"), null, new BigDecimal("500000"), null,
            20000, 5000, 800);
        // 15000×100000/1e6=1500；20000×100000/1e6=2000；400 -> 2400
        assertThat(raw).isEqualByComparingTo("2400.000000");
    }

    @Test
    void perCallModeChargesConfiguredCreditsPerCall() {
        BigDecimal raw = AiCreditPricing.rawUsageCredits(
            AiCreditPricing.MODE_PER_CALL,
            null, null, null, new BigDecimal("15.5"),
            999999, 0, 999999);
        assertThat(raw).isEqualByComparingTo("15.5");
        assertThat(AiCreditPricing.perRoundCredits(AiCreditPricing.MODE_PER_CALL, null, null, null,
            new BigDecimal("15.5"))).isEqualTo(16L); // 最终价：15.5 -> 16，不乘倍率
    }

    @Test
    void freeModeAlwaysReturnsZeroCreditsAndIsRecognizedAsFree() {
        AiConfig config = tokenConfig();
        config.setCreditPricingMode(AiCreditPricing.MODE_FREE);
        assertThat(AiCreditPricing.hasExplicitPricing(config)).isTrue();
        assertThat(AiCreditPricing.isFree(config.getCreditPricingMode(), config.getBillingMode(),
            config.getUnitPricePerCall())).isTrue();
        assertThat(AiCreditPricing.usageCredits(config, 20000, 0, 800)).isZero();
        assertThat(AiCreditPricing.perRoundCredits(AiCreditPricing.MODE_FREE, null, null, null, null)).isZero();
    }

    @Test
    void incompleteTokenOrPerCallPricingIsTreatedAsNotConfigured() {
        assertThat(AiCreditPricing.hasExplicitPricing(AiCreditPricing.MODE_TOKEN, new BigDecimal("10"),
            null, null)).isFalse();
        assertThat(AiCreditPricing.hasExplicitPricing(AiCreditPricing.MODE_PER_CALL, null, null,
            null)).isFalse();
        assertThat(AiCreditPricing.hasExplicitPricing("  ", null, null, null)).isFalse();
        assertThat(AiCreditPricing.hasExplicitPricing("unknown", null, null, null)).isFalse();
    }

    @Test
    void finalCreditsRoundHalfUpAndPositiveCreditsFloorAtOne() {
        AiConfig config = tokenConfig();
        // 原始 0.232 分（10 / 40 价目）→ 四舍五入 0，但正数最低 1 分
        assertThat(AiCreditPricing.usageCredits(config, 20000, 0, 800)).isEqualTo(1L);
        // 原始 2400 分：最终价就是 2400，不乘任何倍率（旧口径 ×1.5 才得 3600）
        AiConfig big = tokenConfig();
        big.setCreditInputPerMillion(new BigDecimal("100000"));
        big.setCreditOutputPerMillion(new BigDecimal("500000"));
        assertThat(AiCreditPricing.usageCredits(big, 20000, 0, 800)).isEqualTo(2400L);
        // 实验库样例：输入 5000 / 缓存 1000 / 输出 10000 每百万 → 一轮 20000×5000/1e6 + 800×10000/1e6 = 108
        AiConfig sample = tokenConfig();
        sample.setCreditInputPerMillion(new BigDecimal("5000"));
        sample.setCreditCachedInputPerMillion(new BigDecimal("1000"));
        sample.setCreditOutputPerMillion(new BigDecimal("10000"));
        assertThat(AiCreditPricing.usageCredits(sample, 20000, 0, 800)).isEqualTo(108L);
        assertThat(AiCreditPricing.perRoundCredits(AiCreditPricing.MODE_TOKEN,
            new BigDecimal("5000"), new BigDecimal("1000"), new BigDecimal("10000"), null)).isEqualTo(108L);
        // 零积分不强行抬到 1
        assertThat(AiCreditPricing.finalCredits(BigDecimal.ZERO)).isZero();
        assertThat(AiCreditPricing.finalCredits(null)).isZero();
    }

    @Test
    void rawRoundCreditsUses20000InputAnd800OutputShape() {
        assertThat(AiCreditPricing.rawRoundCredits(AiCreditPricing.MODE_TOKEN,
            new BigDecimal("100000"), null, new BigDecimal("500000"), null))
            .isEqualByComparingTo("2400.000000");
    }

    @Test
    void legacyFixedFreeIsAlsoFreeButExplicitPricingDoesNotCountLegacyFree() {
        assertThat(AiCreditPricing.isFree(null, "FIXED_PER_CALL", BigDecimal.ZERO)).isTrue();
        assertThat(AiCreditPricing.isFree(null, "FIXED_PER_CALL", new BigDecimal("0.01"))).isFalse();
        AiConfig legacy = new AiConfig();
        legacy.setBillingMode("FIXED_PER_CALL");
        legacy.setUnitPricePerCall(BigDecimal.ZERO);
        assertThat(AiCreditPricing.hasExplicitPricing(legacy)).isFalse();
    }

    @Test
    void explicitCreditPricingOverridesLegacyFixedFree() {
        assertThat(AiCreditPricing.isFree(AiCreditPricing.MODE_PER_CALL, "FIXED_PER_CALL", BigDecimal.ZERO)).isFalse();
        assertThat(AiCreditPricing.isFree(AiCreditPricing.MODE_TOKEN, "FIXED_PER_CALL", BigDecimal.ZERO)).isFalse();
        assertThat(AiCreditPricing.isFree(AiCreditPricing.MODE_FREE, "FIXED_PER_CALL", BigDecimal.ZERO)).isTrue();
    }

    @Test
    void normalizeModeTrimsAndUppercasesBlankToNull() {
        assertThat(AiCreditPricing.normalizeMode(null)).isNull();
        assertThat(AiCreditPricing.normalizeMode("  ")).isNull();
        assertThat(AiCreditPricing.normalizeMode(" token ")).isEqualTo("TOKEN");
        assertThat(AiCreditPricing.isKnownMode("free")).isTrue();
        assertThat(AiCreditPricing.isKnownMode("bogus")).isFalse();
    }

    private static AiConfig tokenConfig() {
        AiConfig c = new AiConfig();
        c.setBillingMode("OFFICIAL_TOKEN");
        c.setCreditPricingMode(AiCreditPricing.MODE_TOKEN);
        c.setCreditInputPerMillion(new BigDecimal("10"));
        c.setCreditOutputPerMillion(new BigDecimal("40"));
        return c;
    }
}

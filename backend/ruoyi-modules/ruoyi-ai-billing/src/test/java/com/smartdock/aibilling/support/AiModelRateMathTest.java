package com.smartdock.aibilling.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 模型倍率纯算术单测（2026-12-17 模型倍率板 Q1-1 / Q2-1）。
 *
 * <p>口径：一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计；
 * 模型倍率 = 一轮成本 ÷ 平台标准轮成本（两位小数）；最终倍率 = 厂商倍率 × 模型倍率。</p>
 */
@Tag("local")
class AiModelRateMathTest {

    @Test
    void 一轮成本按两万输入加八百输出算() {
        // 入价 2 元/百万 + 出价 8 元/百万 → 0.04 + 0.0064 = 0.0464
        BigDecimal cost = AiModelRateMath.roundCostOfPrices(
            new BigDecimal("2.0"), new BigDecimal("8.0"));
        assertThat(cost).isEqualByComparingTo(new BigDecimal("0.0464"));
    }

    @Test
    void 价目缺一项当零_两项都缺是零成本不是空() {
        assertThat(AiModelRateMath.roundCostOfPrices(new BigDecimal("3.0"), null))
            .isEqualByComparingTo(new BigDecimal("0.06"));
        assertThat(AiModelRateMath.roundCostOfPrices(null, new BigDecimal("10.0")))
            .isEqualByComparingTo(new BigDecimal("0.008"));
        assertThat(AiModelRateMath.roundCostOfPrices(null, null))
            .isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void 模型倍率等于一轮成本除以标准轮成本_两位小数四舍五入() {
        // 0.0464 ÷ 0.05 = 0.928 → 0.93
        assertThat(AiModelRateMath.modelMultiplierOf(
            new BigDecimal("0.0464"), new BigDecimal("0.05")))
            .isEqualByComparingTo(new BigDecimal("0.93"));
        // 标准成本改 0.10：0.0464 ÷ 0.10 = 0.464 → 0.46
        assertThat(AiModelRateMath.modelMultiplierOf(
            new BigDecimal("0.0464"), new BigDecimal("0.10")))
            .isEqualByComparingTo(new BigDecimal("0.46"));
    }

    @Test
    void 模型倍率缺成本或标准成本非法返回空_不编零() {
        assertThat(AiModelRateMath.modelMultiplierOf(null, new BigDecimal("0.05"))).isNull();
        assertThat(AiModelRateMath.modelMultiplierOf(new BigDecimal("0.0464"), null)).isNull();
        assertThat(AiModelRateMath.modelMultiplierOf(new BigDecimal("0.0464"), BigDecimal.ZERO)).isNull();
        assertThat(AiModelRateMath.modelMultiplierOf(new BigDecimal("0.0464"), new BigDecimal("-1"))).isNull();
    }

    @Test
    void 最终倍率等于厂商倍率乘模型倍率_两位小数() {
        // 0.93 × 1.20 = 1.116 → 1.12
        assertThat(AiModelRateMath.finalMultiplierOf(
            new BigDecimal("0.93"), new BigDecimal("1.20")))
            .isEqualByComparingTo(new BigDecimal("1.12"));
        // 默认厂商倍率 1.00 时保持模型倍率
        assertThat(AiModelRateMath.finalMultiplierOf(
            new BigDecimal("0.93"), new BigDecimal("1.00")))
            .isEqualByComparingTo(new BigDecimal("0.93"));
        // 免费 0.00 × 任意厂商倍率 = 0.00
        assertThat(AiModelRateMath.finalMultiplierOf(
            new BigDecimal("0.00"), new BigDecimal("2.00")))
            .isEqualByComparingTo(new BigDecimal("0.00"));
    }

    @Test
    void 最终倍率任一缺失返回空() {
        assertThat(AiModelRateMath.finalMultiplierOf(null, new BigDecimal("1.20"))).isNull();
        assertThat(AiModelRateMath.finalMultiplierOf(new BigDecimal("0.93"), null)).isNull();
    }

    @Test
    void 标准轮成本解析_空与坏值回落默认005() {
        assertThat(AiModelRateMath.parseStandardRoundCost(null))
            .isEqualByComparingTo(new BigDecimal("0.05"));
        assertThat(AiModelRateMath.parseStandardRoundCost("  "))
            .isEqualByComparingTo(new BigDecimal("0.05"));
        assertThat(AiModelRateMath.parseStandardRoundCost("abc"))
            .isEqualByComparingTo(new BigDecimal("0.05"));
        assertThat(AiModelRateMath.parseStandardRoundCost("0"))
            .isEqualByComparingTo(new BigDecimal("0.05"));
        assertThat(AiModelRateMath.parseStandardRoundCost("-0.1"))
            .isEqualByComparingTo(new BigDecimal("0.05"));
        assertThat(AiModelRateMath.parseStandardRoundCost("1000.01"))
            .isEqualByComparingTo(new BigDecimal("0.05"));
    }

    @Test
    void 标准轮成本解析_合法值原样返回_含边界() {
        assertThat(AiModelRateMath.parseStandardRoundCost("0.08"))
            .isEqualByComparingTo(new BigDecimal("0.08"));
        assertThat(AiModelRateMath.parseStandardRoundCost("0.0001"))
            .isEqualByComparingTo(new BigDecimal("0.0001"));
        assertThat(AiModelRateMath.parseStandardRoundCost("1000"))
            .isEqualByComparingTo(new BigDecimal("1000"));
    }

    @Test
    void 厂商倍率归一_空与越界回落100() {
        assertThat(AiModelRateMath.normalizeProviderMultiplier(null))
            .isEqualByComparingTo(new BigDecimal("1.00"));
        assertThat(AiModelRateMath.normalizeProviderMultiplier(new BigDecimal("0.001")))
            .isEqualByComparingTo(new BigDecimal("1.00"));
        assertThat(AiModelRateMath.normalizeProviderMultiplier(new BigDecimal("100.01")))
            .isEqualByComparingTo(new BigDecimal("1.00"));
    }

    @Test
    void 厂商倍率归一_合法值原样返回_含边界() {
        assertThat(AiModelRateMath.normalizeProviderMultiplier(new BigDecimal("0.01")))
            .isEqualByComparingTo(new BigDecimal("0.01"));
        assertThat(AiModelRateMath.normalizeProviderMultiplier(new BigDecimal("1.20")))
            .isEqualByComparingTo(new BigDecimal("1.20"));
        assertThat(AiModelRateMath.normalizeProviderMultiplier(new BigDecimal("100")))
            .isEqualByComparingTo(new BigDecimal("100"));
    }

    @Test
    void 免费档判定_按次固定且单价零() {
        assertThat(AiModelRateMath.isFreeTier("FIXED_PER_CALL", BigDecimal.ZERO)).isTrue();
        assertThat(AiModelRateMath.isFreeTier("fixed_per_call", new BigDecimal("0.00"))).isTrue();
        assertThat(AiModelRateMath.isFreeTier("FIXED_PER_CALL", new BigDecimal("0.01"))).isFalse();
        assertThat(AiModelRateMath.isFreeTier("OFFICIAL_TOKEN", BigDecimal.ZERO)).isFalse();
        assertThat(AiModelRateMath.isFreeTier(null, BigDecimal.ZERO)).isFalse();
        assertThat(AiModelRateMath.isFreeTier("FIXED_PER_CALL", null)).isFalse();
    }

    @Test
    void 模型倍率负成本返回空_不显示负倍率() {
        assertThat(AiModelRateMath.modelMultiplierOf(new BigDecimal("-0.01"), new BigDecimal("0.05"))).isNull();
    }

    @Test
    void 按次成本_空与负按计费默认001_零与正数原样() {
        assertThat(AiModelRateMath.perCallCostOf(null)).isEqualByComparingTo(new BigDecimal("0.01"));
        assertThat(AiModelRateMath.perCallCostOf(new BigDecimal("-1"))).isEqualByComparingTo(new BigDecimal("0.01"));
        assertThat(AiModelRateMath.perCallCostOf(BigDecimal.ZERO)).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(AiModelRateMath.perCallCostOf(new BigDecimal("0.02"))).isEqualByComparingTo(new BigDecimal("0.02"));
    }

    @Test
    void 厂商键归一_去空白转大写_空串返回空() {
        assertThat(AiModelRateMath.normalizeProviderKey(" deepseek ")).isEqualTo("DEEPSEEK");
        assertThat(AiModelRateMath.normalizeProviderKey("OpenRouter")).isEqualTo("OPENROUTER");
        assertThat(AiModelRateMath.normalizeProviderKey("   ")).isNull();
        assertThat(AiModelRateMath.normalizeProviderKey(null)).isNull();
    }

    @Test
    void 正成本被舍成0标记低于001_零成本与缺值不标() {
        assertThat(AiModelRateMath.isUnderflow(new BigDecimal("0.0464"), BigDecimal.ZERO, BigDecimal.ZERO)).isTrue();
        assertThat(AiModelRateMath.isUnderflow(new BigDecimal("0.02"), new BigDecimal("0.40"), BigDecimal.ZERO)).isTrue();
        assertThat(AiModelRateMath.isUnderflow(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)).isFalse();
        assertThat(AiModelRateMath.isUnderflow(new BigDecimal("0.0464"), null, null)).isFalse();
        assertThat(AiModelRateMath.isUnderflow(new BigDecimal("0.0464"), new BigDecimal("0.93"), new BigDecimal("1.12"))).isFalse();
    }
}

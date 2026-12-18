package com.smartdock.aibilling.support;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * 模型倍率纯算术（2026-12-17 模型倍率板 Q1-1 / Q2-1）。
 *
 * <p>口径：一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计（与计费侧同源）。
 * 模型倍率 = 该模型一轮成本 ÷ 平台标准轮成本（两位小数，HALF_UP）；
 * 最终显示倍率 = 厂商倍率 × 模型倍率（两位小数，HALF_UP）。</p>
 *
 * <p>缺价（没有 CNY 价目行）返回 {@code null}，界面显示「—」——不许编 0，
 * 编 0 会被读成免费；免费档（FIXED_PER_CALL 且单价 0）才是真正的 0.00x。</p>
 */
public final class AiModelRateMath {

    /** 一轮 token 形状（写进倍率页说明，免得与计费口径对不上） */
    public static final long ROUND_INPUT_TOKENS = 20_000L;
    public static final long ROUND_OUTPUT_TOKENS = 800L;

    /** 平台统一标准轮成本默认值（元/轮）；管理员可在「模型倍率」页改 */
    public static final BigDecimal DEFAULT_STANDARD_ROUND_COST = new BigDecimal("0.05");
    public static final BigDecimal MIN_STANDARD_ROUND_COST = new BigDecimal("0.0001");
    public static final BigDecimal MAX_STANDARD_ROUND_COST = new BigDecimal("1000");

    /** 厂商倍率默认 1.00，允许范围 0.01–100 */
    public static final BigDecimal DEFAULT_PROVIDER_MULTIPLIER = new BigDecimal("1.00");
    public static final BigDecimal MIN_PROVIDER_MULTIPLIER = new BigDecimal("0.01");
    public static final BigDecimal MAX_PROVIDER_MULTIPLIER = new BigDecimal("100");

    /** 按次计费缺省单价（与 AiBillingCalculator.resolveUnitPrice 同口径：空/负按 0.01 防免费敞口） */
    public static final BigDecimal DEFAULT_UNIT_PRICE_PER_CALL = new BigDecimal("0.01");

    private AiModelRateMath() {
    }

    /**
     * 一轮成本（元）：输入 2 万 token + 输出 800 token，缓存折扣不计。
     * 价目缺项当 0；两位价都缺 = 0 成本（不是 null——null 只表示连价目行都没有）。
     */
    public static BigDecimal roundCostOfPrices(BigDecimal inputPricePerMillion, BigDecimal outputPricePerMillion) {
        BigDecimal in = inputPricePerMillion == null ? BigDecimal.ZERO : inputPricePerMillion;
        BigDecimal out = outputPricePerMillion == null ? BigDecimal.ZERO : outputPricePerMillion;
        return BigDecimal.valueOf(ROUND_INPUT_TOKENS).multiply(in)
            .add(BigDecimal.valueOf(ROUND_OUTPUT_TOKENS).multiply(out))
            .divide(BigDecimal.valueOf(1_000_000), 6, RoundingMode.HALF_UP);
    }

    /**
     * 解析标准轮成本：空/非数字/≤0/超过上限一律回落默认值 0.05。
     * 读侧宽进严出——配置写坏不能把全平台模型倍率算成 0 或负数。
     */
    public static BigDecimal parseStandardRoundCost(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_STANDARD_ROUND_COST;
        }
        try {
            BigDecimal value = new BigDecimal(raw.trim());
            if (value.compareTo(MIN_STANDARD_ROUND_COST) < 0
                || value.compareTo(MAX_STANDARD_ROUND_COST) > 0) {
                return DEFAULT_STANDARD_ROUND_COST;
            }
            return value;
        } catch (NumberFormatException e) {
            return DEFAULT_STANDARD_ROUND_COST;
        }
    }

    /**
     * 厂商倍率读侧归一：空/越界回落 1.00。
     * 写侧由服务层先校验并拒绝越界值，这里只防库里脏数据把显示算乱。
     */
    public static BigDecimal normalizeProviderMultiplier(BigDecimal raw) {
        if (raw == null
            || raw.compareTo(MIN_PROVIDER_MULTIPLIER) < 0
            || raw.compareTo(MAX_PROVIDER_MULTIPLIER) > 0) {
            return DEFAULT_PROVIDER_MULTIPLIER;
        }
        return raw;
    }

    /**
     * 按次计费模式下的一次调用成本：空/负值按计费侧缺省 0.01 兜底（与 AiBillingCalculator 同口径），
     * 0 表示真免费（由 {@link #isFreeTier} 单独标记）。
     */
    public static BigDecimal perCallCostOf(BigDecimal unitPricePerCall) {
        if (unitPricePerCall == null || unitPricePerCall.signum() < 0) {
            return DEFAULT_UNIT_PRICE_PER_CALL;
        }
        return unitPricePerCall;
    }

    /** 模型倍率 = 一轮成本 ÷ 标准轮成本，两位小数；任一缺失或负成本返回 null（显示「—」） */
    public static BigDecimal modelMultiplierOf(BigDecimal roundCost, BigDecimal standardRoundCost) {
        if (roundCost == null || roundCost.signum() < 0
            || standardRoundCost == null || standardRoundCost.signum() <= 0) {
            return null;
        }
        return roundCost.divide(standardRoundCost, 2, RoundingMode.HALF_UP);
    }

    /** 最终倍率 = 厂商倍率 × 模型倍率，两位小数；任一缺失返回 null（显示「—」） */
    public static BigDecimal finalMultiplierOf(BigDecimal modelMultiplier, BigDecimal providerMultiplier) {
        if (modelMultiplier == null || providerMultiplier == null) {
            return null;
        }
        return modelMultiplier.multiply(providerMultiplier).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * 正成本被两位小数舍成 0.00 的「低于 0.01」标记：避免与免费档 0.00x 混淆。
     * 成本严格大于 0 且模型/最终倍率舍入后为 0 时返回 true；免费档由调用方单独处理，不走这里。
     */
    public static boolean isUnderflow(BigDecimal roundCost, BigDecimal modelMultiplier,
                                      BigDecimal finalMultiplier) {
        if (roundCost == null || roundCost.signum() <= 0
            || modelMultiplier == null || finalMultiplier == null) {
            return false;
        }
        return modelMultiplier.signum() == 0 || finalMultiplier.signum() == 0;
    }

    /** 免费档：按次固定计费且单价为 0（与选择器/倍率表既有判定同口径） */
    public static boolean isFreeTier(String billingMode, BigDecimal unitPricePerCall) {
        return "FIXED_PER_CALL".equalsIgnoreCase(billingMode == null ? "" : billingMode)
            && unitPricePerCall != null && unitPricePerCall.signum() == 0;
    }

    /** 厂商键统一口径：去空白 + 转大写（ai_config.provider 存的是枚举大写） */
    public static String normalizeProviderKey(String provider) {
        if (provider == null) {
            return null;
        }
        String trimmed = provider.trim();
        return trimmed.isEmpty() ? null : trimmed.toUpperCase(Locale.ROOT);
    }
}

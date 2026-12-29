package com.smartdock.aibilling.support;

import com.smartdock.domain.AiConfig;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * 积分优先定价纯算术（2026-12-29 拍板 20261229-credit-pricing-board v2.0 方案 A）。
 *
 * <p>积分价是独立价目，不再依赖人民币成本换算：按量（每百万 token 积分）、按次（每次积分）
 * 或免费。显式积分价就是<b>最终价</b>，不再乘平台系数或手工倍率（2026-12-29 拍板
 * 20261229-credit-pricing-simplify-board v3.0 Q1-1）。没有填积分价的老模型继续走旧人民币价
 * 换算（1 元 = 100 积分），由调用方用 CNY 成本 × 100 × 平台系数 × 手工系数算。</p>
 *
 * <p>本类只做纯函数换算，不查库、不碰 Spring，方便单测钉死口径。</p>
 */
public final class AiCreditPricing {

    /** 按量积分：输入/缓存输入/输出 每百万 token 多少积分 */
    public static final String MODE_TOKEN = "TOKEN";
    /** 按次积分：每次调用多少积分 */
    public static final String MODE_PER_CALL = "PER_CALL";
    /** 明确免费：不耗积分 */
    public static final String MODE_FREE = "FREE";

    /** 来源：独立积分价 */
    public static final String SOURCE_CREDIT_PRICE = "CREDIT_PRICE";
    /** 来源：旧人民币价换算（1 元 = 100 积分） */
    public static final String SOURCE_CNY_FALLBACK = "CNY_FALLBACK";
    /** 来源：人民币价（纯钱包选模型） */
    public static final String SOURCE_CNY_PRICE = "CNY_PRICE";
    /** 来源：免费 */
    public static final String SOURCE_FREE = "FREE";
    /** 来源：缺价 */
    public static final String SOURCE_MISSING = "MISSING";

    /** 缺积分价（积分租户既无积分价也无人民币价可换算） */
    public static final String BLOCK_CREDIT_PRICE_MISSING = "CREDIT_PRICE_MISSING";
    /** 缺人民币价（纯钱包租户） */
    public static final String BLOCK_CNY_PRICE_MISSING = "CNY_PRICE_MISSING";

    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private AiCreditPricing() {
    }

    /** 规范化积分定价方式：空/空白=null（未填，走旧人民币价换算）；其余去空白转大写 */
    public static String normalizeMode(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed.toUpperCase(Locale.ROOT);
    }

    /** 是否是已知的积分定价方式（TOKEN / PER_CALL / FREE） */
    public static boolean isKnownMode(String raw) {
        String mode = normalizeMode(raw);
        return MODE_TOKEN.equals(mode) || MODE_PER_CALL.equals(mode) || MODE_FREE.equals(mode);
    }

    /** 是否是显式免费（credit_pricing_mode=FREE） */
    public static boolean isExplicitFree(String raw) {
        return MODE_FREE.equals(normalizeMode(raw));
    }

    /** 旧免费档：按次固定计费且按次单价 0（历史真免费口径，两个模式都认它） */
    public static boolean isLegacyFixedFree(String billingMode, BigDecimal unitPricePerCall) {
        return "FIXED_PER_CALL".equalsIgnoreCase(billingMode == null ? "" : billingMode)
            && unitPricePerCall != null && unitPricePerCall.signum() == 0;
    }

    /** 任意口径下的免费：显式 FREE，或未填独立积分价时的旧 FIXED_PER_CALL 单价 0。
     *  显式 TOKEN / PER_CALL 优先于旧免费（例如旧 0 元模型新配了按次积分价，积分租户照价扣分）。 */
    public static boolean isFree(String creditMode, String billingMode, BigDecimal unitPricePerCall) {
        String mode = normalizeMode(creditMode);
        if (MODE_FREE.equals(mode)) {
            return true;
        }
        if (MODE_TOKEN.equals(mode) || MODE_PER_CALL.equals(mode)) {
            return false;
        }
        return isLegacyFixedFree(billingMode, unitPricePerCall);
    }

    /**
     * 是否填了可用的独立积分价：按量必须有输入/输出（非负），按次必须有每次积分（非负），免费恒可用。
     * 缓存输入可选；未填/不完整一律当「没填积分价」，走旧人民币价换算兜底。
     */
    public static boolean hasExplicitPricing(String creditMode, BigDecimal inputPerMillion,
                                             BigDecimal outputPerMillion, BigDecimal perCall) {
        String mode = normalizeMode(creditMode);
        if (MODE_FREE.equals(mode)) {
            return true;
        }
        if (MODE_TOKEN.equals(mode)) {
            return nonNegative(inputPerMillion) && nonNegative(outputPerMillion);
        }
        if (MODE_PER_CALL.equals(mode)) {
            return nonNegative(perCall);
        }
        return false;
    }

    /** AiConfig 重载：是否填了可用独立积分价 */
    public static boolean hasExplicitPricing(AiConfig config) {
        if (config == null) {
            return false;
        }
        return hasExplicitPricing(config.getCreditPricingMode(), config.getCreditInputPerMillion(),
            config.getCreditOutputPerMillion(), config.getCreditPerCall());
    }

    /** 一轮（输入 2 万 + 输出 800，缓存折扣不计）的原始积分（显式价最终价取整前） */
    public static BigDecimal rawRoundCredits(String creditMode, BigDecimal inputPerMillion,
                                             BigDecimal cachedInputPerMillion, BigDecimal outputPerMillion,
                                             BigDecimal perCall) {
        String mode = normalizeMode(creditMode);
        if (MODE_FREE.equals(mode)) {
            return ZERO;
        }
        if (MODE_PER_CALL.equals(mode)) {
            return nonNeg(perCall);
        }
        if (MODE_TOKEN.equals(mode)) {
            BigDecimal in = nonNeg(inputPerMillion);
            BigDecimal out = nonNeg(outputPerMillion);
            return BigDecimal.valueOf(20000L).multiply(in)
                .add(BigDecimal.valueOf(800L).multiply(out))
                .divide(ONE_MILLION, 6, RoundingMode.HALF_UP);
        }
        return null;
    }

    /**
     * 按实际 token 用量算原始积分（未乘倍率）：缓存输入命中按缓存价，未填缓存价同输入价。
     * 返回 null 表示没有独立积分价（调用方走旧人民币价换算）。
     */
    public static BigDecimal rawUsageCredits(String creditMode, BigDecimal inputPerMillion,
                                             BigDecimal cachedInputPerMillion, BigDecimal outputPerMillion,
                                             BigDecimal perCall, int promptTokens, int cachedTokens,
                                             int completionTokens) {
        String mode = normalizeMode(creditMode);
        if (MODE_FREE.equals(mode)) {
            return ZERO;
        }
        if (MODE_PER_CALL.equals(mode)) {
            return nonNeg(perCall);
        }
        if (!MODE_TOKEN.equals(mode)) {
            return null;
        }
        int prompt = Math.max(promptTokens, 0);
        int cached = Math.min(Math.max(cachedTokens, 0), prompt);
        int uncached = prompt - cached;
        int completion = Math.max(completionTokens, 0);
        BigDecimal inRate = nonNeg(inputPerMillion);
        BigDecimal cachedRate = cachedInputPerMillion != null && cachedInputPerMillion.signum() >= 0
            ? cachedInputPerMillion : inRate;
        BigDecimal outRate = nonNeg(outputPerMillion);
        return BigDecimal.valueOf(uncached).multiply(inRate)
            .add(BigDecimal.valueOf(cached).multiply(cachedRate))
            .add(BigDecimal.valueOf(completion).multiply(outRate))
            .divide(ONE_MILLION, 6, RoundingMode.HALF_UP);
    }

    /** 按实际 token 用量算原始积分（AiConfig 重载） */
    public static BigDecimal rawUsageCredits(AiConfig config, int promptTokens, int cachedTokens,
                                             int completionTokens) {
        if (config == null) {
            return null;
        }
        return rawUsageCredits(config.getCreditPricingMode(), config.getCreditInputPerMillion(),
            config.getCreditCachedInputPerMillion(), config.getCreditOutputPerMillion(),
            config.getCreditPerCall(), promptTokens, cachedTokens, completionTokens);
    }

    /**
     * 显式积分价的最终扣分：原始积分四舍五入到整数；正数最低 1 分（与旧 creditsOf 保底同口径）。
     * 原始积分为 0 / null 时返回 0（免费就是真 0，不强行抬到 1）。
     * 不再乘平台系数或手工倍率——积分价就是最终价（v3.0 Q1-1）。
     */
    public static long finalCredits(BigDecimal rawCredits) {
        if (rawCredits == null || rawCredits.signum() <= 0) {
            return 0L;
        }
        long rounded = rawCredits.setScale(0, RoundingMode.HALF_UP).longValue();
        return Math.max(1L, rounded);
    }

    /** 一轮约扣多少积分（模型倍率表展示用；显式价即最终价，与真实扣费一致） */
    public static long perRoundCredits(String creditMode, BigDecimal inputPerMillion,
                                       BigDecimal cachedInputPerMillion, BigDecimal outputPerMillion,
                                       BigDecimal perCall) {
        return finalCredits(rawRoundCredits(creditMode, inputPerMillion, cachedInputPerMillion,
            outputPerMillion, perCall));
    }

    /** 实际用量积分（显式价即最终价，四舍五入并对正数保底 1） */
    public static long usageCredits(AiConfig config, int promptTokens, int cachedTokens,
                                    int completionTokens) {
        if (config == null || !hasExplicitPricing(config)) {
            return 0L;
        }
        return finalCredits(rawUsageCredits(config, promptTokens, cachedTokens, completionTokens));
    }

    private static boolean nonNegative(BigDecimal value) {
        return value != null && value.signum() >= 0;
    }

    private static BigDecimal nonNeg(BigDecimal value) {
        return value == null || value.signum() < 0 ? ZERO : value;
    }
}

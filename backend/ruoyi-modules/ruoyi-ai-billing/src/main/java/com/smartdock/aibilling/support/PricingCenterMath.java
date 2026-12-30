package com.smartdock.aibilling.support;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 定价中心纯算术（2026-12-30 定价中心计划 §4.1–§4.3）。
 *
 * <p>口径：三层倍率只取一层（模型 &gt; 厂商 &gt; 默认，绝不相乘）；积分价 =
 * {@code ROUND_HALF_UP(未取整 CNY 成本 × 生效倍率 × 100)}（积分/百万 token）；
 * 套餐利润与倍率折扣分离：折扣只看价格与一期积分，利润同时看参考倍率 K 与最低生效倍率 minM。</p>
 *
 * <p>纯函数不依赖 Spring，也不替调用方做持久化/免费模型筛选：minM 由调用方算好传入，
 * 预约字符串里的时间格式（ISO 带偏移）由调用方校验。</p>
 */
public final class PricingCenterMath {

    /** 缺省标准倍率 K：1 元成本对应 1.666667 元基准售价（毛利 40%） */
    public static final String DEFAULT_MULTIPLIER = "1.666667";

    private static final BigDecimal ONE = BigDecimal.ONE;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal YELLOW_FLOOR = new BigDecimal("0.20");
    /** 中间除法保留 10 位小数，够百分比展示且避免无限循环小数报错 */
    private static final int DIV_SCALE = 10;

    private PricingCenterMath() {
    }

    /** 倍率归一：null 返回 null；小于 1 抛 IllegalArgumentException；去尾零不丢精度 */
    public static BigDecimal normalizeMultiplier(BigDecimal value) {
        if (value == null) {
            return null;
        }
        if (value.compareTo(ONE) < 0) {
            throw new IllegalArgumentException("倍率必须大于等于 1：" + value);
        }
        return value.stripTrailingZeros();
    }

    /** 生效倍率：模型有值取模型，否则厂商有值取厂商，否则默认 K；只取一层绝不相乘 */
    public static BigDecimal effectiveMultiplier(BigDecimal defaultK, BigDecimal providerM, BigDecimal modelM) {
        if (modelM != null) {
            return modelM;
        }
        if (providerM != null) {
            return providerM;
        }
        return defaultK;
    }

    /** 生效来源：MODEL / PROVIDER / DEFAULT（供界面展示与提示） */
    public static String effectiveSource(BigDecimal providerM, BigDecimal modelM) {
        if (modelM != null) {
            return "MODEL";
        }
        if (providerM != null) {
            return "PROVIDER";
        }
        return "DEFAULT";
    }

    /** 积分价（积分/百万 token）= ROUND_HALF_UP(cost × multiplier × 100)；cost null 按 0 */
    public static long creditRate(BigDecimal costCnyPerMillion, BigDecimal multiplier) {
        BigDecimal cost = costCnyPerMillion == null ? BigDecimal.ZERO : costCnyPerMillion;
        BigDecimal m = multiplier == null ? new BigDecimal(DEFAULT_MULTIPLIER) : multiplier;
        return cost.multiply(m).multiply(HUNDRED).setScale(0, RoundingMode.HALF_UP).longValue();
    }

    public record PackageMetrics(BigDecimal discount, BigDecimal kpStd, BigDecimal referenceProfit,
                                 BigDecimal kpMin, BigDecimal floorProfit, String profitLevel) {
    }

    /**
     * 套餐指标：discount=price×100/total；kpStd=price×100×K/total；referenceProfit=1−1/kpStd；
     * kpMin/floorProfit 同理用 minM。total&lt;=0 属非法套餐（服务层亦拒绝保存），返回全 0 + RED
     * 阻断，不能给 YELLOW 静默放行；kp&lt;=0 利润返回 0 不除零。
     */
    public static PackageMetrics packageMetrics(BigDecimal priceYuan, long totalCredits,
                                                BigDecimal defaultK, BigDecimal minM) {
        if (totalCredits <= 0) {
            return new PackageMetrics(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, "RED");
        }
        BigDecimal price = priceYuan == null ? BigDecimal.ZERO : priceYuan;
        BigDecimal total = BigDecimal.valueOf(totalCredits);
        BigDecimal k = defaultK == null ? new BigDecimal(DEFAULT_MULTIPLIER) : defaultK;
        BigDecimal m = minM == null ? k : minM;

        BigDecimal discount = price.multiply(HUNDRED).divide(total, DIV_SCALE, RoundingMode.HALF_UP);
        BigDecimal kpStd = price.multiply(HUNDRED).multiply(k).divide(total, DIV_SCALE, RoundingMode.HALF_UP);
        BigDecimal kpMin = price.multiply(HUNDRED).multiply(m).divide(total, DIV_SCALE, RoundingMode.HALF_UP);
        BigDecimal referenceProfit = profitOf(kpStd);
        BigDecimal floorProfit = profitOf(kpMin);
        return new PackageMetrics(discount, kpStd, referenceProfit, kpMin, floorProfit, profitLevel(floorProfit));
    }

    /** 利润率 = 1 − 1/kp；kp 为空或 ≤0（除零安全）返回 0 */
    private static BigDecimal profitOf(BigDecimal kp) {
        if (kp == null || kp.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return ONE.subtract(ONE.divide(kp, DIV_SCALE, RoundingMode.HALF_UP));
    }

    /** 保底利润等级：&lt;0 RED（拦截），&lt;0.20 YELLOW（需确认），其余 GREEN */
    public static String profitLevel(BigDecimal floorProfit) {
        if (floorProfit == null || floorProfit.signum() < 0) {
            return "RED";
        }
        return floorProfit.compareTo(YELLOW_FLOOR) < 0 ? "YELLOW" : "GREEN";
    }

    public record CostValue(BigDecimal input, BigDecimal cachedInput, BigDecimal output) {
    }

    /** 解析 {@code CNY|in|cached|out}；cached 空串用 input；非法抛 IllegalArgumentException */
    public static CostValue parseCost(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("成本串不能为空");
        }
        String[] parts = raw.trim().split("\\|", -1);
        if (parts.length != 4 || !"CNY".equals(parts[0].trim())) {
            throw new IllegalArgumentException("成本串格式必须为 CNY|in|cached|out：" + raw);
        }
        BigDecimal in = parseNonNegative(parts[1]);
        BigDecimal cached = parts[2].trim().isEmpty() ? in : parseNonNegative(parts[2]);
        BigDecimal out = parseNonNegative(parts[3]);
        return new CostValue(in, cached, out);
    }

    /** 格式化为 {@code CNY|in|cached|out}：最多 6 位小数、去尾零、toPlainString 避免科学计数法 */
    public static String formatCost(CostValue cost) {
        if (cost == null || cost.input() == null || cost.output() == null) {
            throw new IllegalArgumentException("成本值不能为空");
        }
        BigDecimal in = nonNegativeScaled(cost.input());
        BigDecimal cached = cost.cachedInput() == null ? in : nonNegativeScaled(cost.cachedInput());
        BigDecimal out = nonNegativeScaled(cost.output());
        return "CNY|" + plain(in) + "|" + plain(cached) + "|" + plain(out);
    }

    private static BigDecimal parseNonNegative(String s) {
        String t = s == null ? "" : s.trim();
        if (t.isEmpty()) {
            throw new IllegalArgumentException("成本数值不能为空");
        }
        try {
            return nonNegativeScaled(new BigDecimal(t));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("成本数值非法：" + s, e);
        }
    }

    private static BigDecimal nonNegativeScaled(BigDecimal v) {
        if (v.signum() < 0) {
            throw new IllegalArgumentException("成本不能为负数：" + v);
        }
        return v.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    private static String plain(BigDecimal v) {
        return v.toPlainString();
    }

    public record PendingValue(String newValue, String effectiveAt, String reason) {
    }

    /** 解析 {@code newValue|effectiveAtIso|reason}：按前两段切分，reason 可含竖线 */
    public static PendingValue parsePending(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("预约串不能为空");
        }
        String[] parts = raw.split("\\|", 3);
        if (parts.length != 3 || parts[0].isBlank() || parts[1].isBlank()) {
            throw new IllegalArgumentException("预约串格式必须为 newValue|effectiveAtIso|reason：" + raw);
        }
        return new PendingValue(parts[0], parts[1], parts[2]);
    }

    public static String formatPending(String newValue, String effectiveAtIso, String reason) {
        if (newValue == null || newValue.isBlank() || effectiveAtIso == null || effectiveAtIso.isBlank() || reason == null) {
            throw new IllegalArgumentException("预约值、生效时间与原因不能为空");
        }
        return newValue + "|" + effectiveAtIso + "|" + reason;
    }

    public record CostPending(CostValue cost, String effectiveAt, String reason) {
    }

    /** 解析 {@code CNY|in|cached|out|effectiveAtIso|reason}：前 4 段是成本，第 5 段是时间，剩余全是原因 */
    public static CostPending parseCostPending(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("成本预约串不能为空");
        }
        String[] parts = raw.split("\\|", 6);
        if (parts.length != 6 || parts[4].isBlank()) {
            throw new IllegalArgumentException("成本预约串格式非法：" + raw);
        }
        String costRaw = String.join("|", parts[0], parts[1], parts[2], parts[3]);
        return new CostPending(parseCost(costRaw), parts[4], parts[5]);
    }

    public static String formatCostPending(CostValue cost, String effectiveAtIso, String reason) {
        if (effectiveAtIso == null || effectiveAtIso.isBlank() || reason == null) {
            throw new IllegalArgumentException("成本预约生效时间与原因不能为空");
        }
        return formatCost(cost) + "|" + effectiveAtIso + "|" + reason;
    }
}

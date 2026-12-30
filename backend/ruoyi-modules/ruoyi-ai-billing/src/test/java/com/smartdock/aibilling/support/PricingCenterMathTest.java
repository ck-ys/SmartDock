package com.smartdock.aibilling.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 定价中心纯函数与随包参考价资源单测（定价中心计划 §7.1）。
 *
 * <p>纯 JUnit + Jackson ObjectMapper，不启 Spring（不用 JsonUtils）。</p>
 */
@Tag("local")
class PricingCenterMathTest {

    private static final BigDecimal K_DEFAULT = new BigDecimal(PricingCenterMath.DEFAULT_MULTIPLIER);
    private static final BigDecimal K_130 = new BigDecimal("1.30");

    @Test
    void 三层倍率只取一层且来源标识正确() {
        BigDecimal providerM = new BigDecimal("1.40");
        BigDecimal modelM = new BigDecimal("1.50");

        // 模型覆盖时忽略厂商与默认，绝不相乘（不是 1.666667*1.40*1.50）
        assertThat(PricingCenterMath.effectiveMultiplier(K_DEFAULT, providerM, modelM))
            .isEqualByComparingTo(modelM);
        assertThat(PricingCenterMath.effectiveSource(providerM, modelM)).isEqualTo("MODEL");

        // 厂商覆盖时忽略默认
        assertThat(PricingCenterMath.effectiveMultiplier(K_DEFAULT, providerM, null))
            .isEqualByComparingTo(providerM);
        assertThat(PricingCenterMath.effectiveSource(providerM, null)).isEqualTo("PROVIDER");

        // 都为空回退默认 K
        assertThat(PricingCenterMath.effectiveMultiplier(K_DEFAULT, null, null))
            .isEqualByComparingTo(K_DEFAULT);
        assertThat(PricingCenterMath.effectiveSource(null, null)).isEqualTo("DEFAULT");
    }

    @Test
    void 倍率归一_空返回空_小于1抛错_合法去尾零不丢精度() {
        assertThat(PricingCenterMath.normalizeMultiplier(null)).isNull();
        assertThat(PricingCenterMath.normalizeMultiplier(new BigDecimal("1.50"))).isEqualByComparingTo("1.5");
        assertThat(PricingCenterMath.normalizeMultiplier(new BigDecimal("1.000000")))
            .isEqualByComparingTo(BigDecimal.ONE);
        assertThat(PricingCenterMath.normalizeMultiplier(new BigDecimal("1.666667"))).isEqualByComparingTo("1.666667");

        assertThatThrownBy(() -> PricingCenterMath.normalizeMultiplier(new BigDecimal("0.99")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PricingCenterMath.normalizeMultiplier(new BigDecimal("0")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PricingCenterMath.normalizeMultiplier(new BigDecimal("-1")))
            .isInstanceOf(IllegalArgumentException.class);
        // 边界 1 允许
        assertThat(PricingCenterMath.normalizeMultiplier(BigDecimal.ONE)).isEqualByComparingTo(BigDecimal.ONE);
    }

    @Test
    void 参考价积分价六组算例与四舍五入() throws Exception {
        JsonNode providers = loadReferencePrices().get("providers");

        assertModelCredit(providers, "ZHIPU", "glm-5.3", K_130, 1103, 276, 3861);
        assertModelCredit(providers, "ZHIPU", "glm-5.3-flash", K_130, 110, 32, 386);
        assertModelCredit(providers, "DEEPSEEK", "deepseek-v4-flash", new BigDecimal("1.50"), 300, 6, 1200);
        assertModelCredit(providers, "KIMI", "kimi-k2.6", K_DEFAULT, 1149, 194, 4773);
        assertModelCredit(providers, "ANTHROPIC", "claude-sonnet-5-5", new BigDecimal("1.40"), 1988, 99, 9940);
        assertModelCredit(providers, "ANTHROPIC", "claude-opus-5-5", new BigDecimal("1.40"), 3976, 199, 19880);

        // 四舍五入边界与 null 成本按 0
        assertThat(PricingCenterMath.creditRate(new BigDecimal("0.005"), BigDecimal.ONE)).isEqualTo(1L);
        assertThat(PricingCenterMath.creditRate(new BigDecimal("0.004"), BigDecimal.ONE)).isEqualTo(0L);
        assertThat(PricingCenterMath.creditRate(null, K_130)).isZero();
        assertThat(PricingCenterMath.creditRate(BigDecimal.ZERO, K_130)).isZero();
    }

    @Test
    void 套餐双利润标准促销亏本与降倍率拦截() {
        // 标准：¥40 / 4,000 积分，K=1.666667，minM=1.30 → 参考 40.0%、保底 23.1% 绿，折扣 1.00 不受倍率影响
        PricingCenterMath.PackageMetrics std =
            PricingCenterMath.packageMetrics(new BigDecimal("40"), 4000L, K_DEFAULT, K_130);
        assertThat(std.referenceProfit().multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP))
            .isEqualByComparingTo("40.0");
        assertThat(std.floorProfit().multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP))
            .isEqualByComparingTo("23.1");
        assertThat(std.discount()).isEqualByComparingTo("1.00");
        assertThat(std.profitLevel()).isEqualTo("GREEN");

        // 促销：¥40 / 4,400 积分 → 折扣 40*100/4400≈0.909，参考 34.0%、保底 15.4% 黄
        PricingCenterMath.PackageMetrics promo =
            PricingCenterMath.packageMetrics(new BigDecimal("40"), 4400L, K_DEFAULT, K_130);
        assertThat(promo.discount().doubleValue()).isCloseTo(0.9091, org.assertj.core.data.Offset.offset(0.0001));
        assertThat(promo.referenceProfit().multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP))
            .isEqualByComparingTo("34.0");
        assertThat(promo.floorProfit().multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP))
            .isEqualByComparingTo("15.4");
        assertThat(promo.profitLevel()).isEqualTo("YELLOW");

        // 亏本：¥30 / 4,000 积分 → 参考 20.0%、保底 −2.6% 红
        PricingCenterMath.PackageMetrics loss =
            PricingCenterMath.packageMetrics(new BigDecimal("30"), 4000L, K_DEFAULT, K_130);
        assertThat(loss.referenceProfit().multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP))
            .isEqualByComparingTo("20.0");
        assertThat(loss.floorProfit().multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP))
            .isEqualByComparingTo("-2.6");
        assertThat(loss.profitLevel()).isEqualTo("RED");

        // glm-5.3-flash 模型倍率从 1.30 改成 0.90（用 minM=0.90 模拟全平台最低掉到 0.90）→ 保底 −11.1% 红
        PricingCenterMath.PackageMetrics afterDrop =
            PricingCenterMath.packageMetrics(new BigDecimal("40"), 4000L, K_DEFAULT, new BigDecimal("0.90"));
        assertThat(afterDrop.floorProfit().multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP))
            .isEqualByComparingTo("-11.1");
        assertThat(afterDrop.profitLevel()).isEqualTo("RED");

        // 除零安全：totalCredits<=0 返回 0 安全值不抛异常，且必须 RED 阻断（不能 YELLOW 静默放行）
        PricingCenterMath.PackageMetrics zero = PricingCenterMath.packageMetrics(new BigDecimal("40"), 0L, K_DEFAULT, K_130);
        assertThat(zero.discount().signum()).isZero();
        assertThat(zero.kpStd().signum()).isZero();
        assertThat(zero.referenceProfit().signum()).isZero();
        assertThat(zero.kpMin().signum()).isZero();
        assertThat(zero.floorProfit().signum()).isZero();
        assertThat(zero.profitLevel()).isEqualTo("RED");
        assertThat(PricingCenterMath.packageMetrics(BigDecimal.ZERO, 4000L, K_DEFAULT, K_130).floorProfit().signum()).isZero();

        // profitLevel 三档边界
        assertThat(PricingCenterMath.profitLevel(new BigDecimal("-0.0001"))).isEqualTo("RED");
        assertThat(PricingCenterMath.profitLevel(BigDecimal.ZERO)).isEqualTo("YELLOW");
        assertThat(PricingCenterMath.profitLevel(new BigDecimal("0.1999"))).isEqualTo("YELLOW");
        assertThat(PricingCenterMath.profitLevel(new BigDecimal("0.20"))).isEqualTo("GREEN");
    }

    @Test
    void minM由调用方排除免费成本模型与全免费回退默认K后传入Math() {
        BigDecimal defaultK = K_DEFAULT;
        BigDecimal providerM = new BigDecimal("1.50");
        // 模拟调用方筛选：正成本模型 1.30、1.50；免费成本模型模型倍率虽配 1.10 但因成本 0 被排除
        BigDecimal positiveModelM1 = new BigDecimal("1.30");
        BigDecimal positiveModelM2 = new BigDecimal("1.50");
        BigDecimal minFromPositive = positiveModelM1.min(PricingCenterMath.effectiveMultiplier(defaultK, providerM, positiveModelM2));

        PricingCenterMath.PackageMetrics m =
            PricingCenterMath.packageMetrics(new BigDecimal("40"), 4000L, defaultK, minFromPositive);
        assertThat(m.floorProfit().multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP))
            .isEqualByComparingTo("23.1");

        // 全免费：调用方回退 minM = defaultK 后，保底利润等于参考利润
        BigDecimal minFallback = defaultK;
        PricingCenterMath.PackageMetrics fallback =
            PricingCenterMath.packageMetrics(new BigDecimal("40"), 4000L, defaultK, minFallback);
        assertThat(fallback.floorProfit()).isEqualByComparingTo(fallback.referenceProfit());
    }

    @Test
    void 成本串解析与格式化往返及非法输入() {
        PricingCenterMath.CostValue full = new PricingCenterMath.CostValue(
            new BigDecimal("8.485636"), new BigDecimal("2.121409"), new BigDecimal("29.699726"));
        String formatted = PricingCenterMath.formatCost(full);
        assertThat(formatted).isEqualTo("CNY|8.485636|2.121409|29.699726");
        PricingCenterMath.CostValue parsed = PricingCenterMath.parseCost(formatted);
        assertThat(parsed.input()).isEqualByComparingTo(full.input());
        assertThat(parsed.cachedInput()).isEqualByComparingTo(full.cachedInput());
        assertThat(parsed.output()).isEqualByComparingTo(full.output());

        // cached 留空时解析取 input；格式化时 null cached 也回退 input
        assertThat(PricingCenterMath.parseCost("CNY|14.2||71"))
            .isEqualTo(new PricingCenterMath.CostValue(new BigDecimal("14.2"), new BigDecimal("14.2"), new BigDecimal("71")));
        assertThat(PricingCenterMath.formatCost(
            new PricingCenterMath.CostValue(new BigDecimal("14.200000"), null, new BigDecimal("71.0"))))
            .isEqualTo("CNY|14.2|14.2|71");

        // 免费 0 成本与 6 位小数截断
        assertThat(PricingCenterMath.formatCost(PricingCenterMath.parseCost("CNY|0|0|0"))).isEqualTo("CNY|0|0|0");
        assertThat(PricingCenterMath.formatCost(PricingCenterMath.parseCost("CNY|1.1234567|1|2"))).isEqualTo("CNY|1.123457|1|2");

        assertThatThrownBy(() -> PricingCenterMath.parseCost("USD|1|1|1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PricingCenterMath.parseCost("CNY|1|2")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PricingCenterMath.parseCost("CNY|-1|0|1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PricingCenterMath.parseCost("CNY|abc|0|1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PricingCenterMath.parseCost(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 通用预约串与成本预约串往返含竖线原因() {
        String at = "2026-12-31T10:00:00+08:00";
        String rawPending = PricingCenterMath.formatPending("1.5", at, "春节活动|限时促销");
        assertThat(rawPending).isEqualTo("1.5|2026-12-31T10:00:00+08:00|春节活动|限时促销");
        PricingCenterMath.PendingValue pv = PricingCenterMath.parsePending(rawPending);
        assertThat(pv.newValue()).isEqualTo("1.5");
        assertThat(pv.effectiveAt()).isEqualTo(at);
        assertThat(pv.reason()).isEqualTo("春节活动|限时促销");

        PricingCenterMath.CostValue cost = PricingCenterMath.parseCost("CNY|2.00|0.04|8.00");
        String rawCostPending = PricingCenterMath.formatCostPending(cost, at, "官方调价|含缓存");
        assertThat(rawCostPending).isEqualTo("CNY|2|0.04|8|2026-12-31T10:00:00+08:00|官方调价|含缓存");
        PricingCenterMath.CostPending cp = PricingCenterMath.parseCostPending(rawCostPending);
        assertThat(cp.cost().input()).isEqualByComparingTo("2");
        assertThat(cp.cost().cachedInput()).isEqualByComparingTo("0.04");
        assertThat(cp.cost().output()).isEqualByComparingTo("8");
        assertThat(cp.effectiveAt()).isEqualTo(at);
        assertThat(cp.reason()).isEqualTo("官方调价|含缓存");

        // 成本预约 cache 留空的特殊格式同样兼容（CNY|in||out|at|reason）
        PricingCenterMath.CostPending emptyCache = PricingCenterMath.parseCostPending("CNY|2||8|2026-12-31T10:00:00+08:00|ok");
        assertThat(emptyCache.cost().cachedInput()).isEqualByComparingTo("2");

        assertThatThrownBy(() -> PricingCenterMath.parsePending("1.5|2026-12-31")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PricingCenterMath.parseCostPending("CNY|2|0|8|at")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 参考价JSON资源结构与样例断言() throws Exception {
        JsonNode root = loadReferencePrices();
        assertThat(root.get("snapshotDate").asText()).isEqualTo("2026-12-29");
        assertThat(root.get("currency").asText()).isEqualTo("CNY");
        assertThat(root.get("exchangeRate").decimalValue()).isEqualByComparingTo("7.1");

        JsonNode providers = root.get("providers");
        Set<String> expectedKeys = Set.of(
            "QWEN", "ANTHROPIC", "DEEPSEEK", "MINIMAX", "KIMI", "OPENAI", "SILICONFLOW",
            "STEPFUN", "TENCENT_TOKENHUB", "VOLCENGINE", "XAI", "XIAOMI_MIMO", "ZHIPU");
        Set<String> actualKeys = new HashSet<>();
        providers.fieldNames().forEachRemaining(actualKeys::add);
        assertThat(actualKeys).isEqualTo(expectedKeys);
        assertThat(providers.size()).isEqualTo(13);

        int totalModels = 0;
        for (JsonNode p : providers) {
            assertThat(p.get("source").asText()).isNotBlank();
            assertThat(p.get("label").asText()).isNotBlank();
            totalModels += p.get("models").size();
        }
        assertThat(totalModels).isEqualTo(278);

        // DeepSeek 快照 0.15/0.003/0.6 的 3 个 flash 模型全部覆盖为官方 CNY 2.00/0.04/8.00
        JsonNode dsModels = providers.get("DEEPSEEK").get("models");
        assertThat(dsModels.size()).isEqualTo(4);
        for (String id : new String[]{"deepseek-v4-flash", "deepseek-flash", "deepseek-v4-flash-vision-exp"}) {
            JsonNode m = dsModels.get(id);
            assertThat(m.get("input").decimalValue()).isEqualByComparingTo("2.00");
            assertThat(m.get("cachedInput").decimalValue()).isEqualByComparingTo("0.04");
            assertThat(m.get("output").decimalValue()).isEqualByComparingTo("8.00");
        }
        assertThat(dsModels.get("deepseek-v4-pro").get("input").decimalValue()).isEqualByComparingTo("4.686");

        // 缓存价缺失时回退 input 价（存在这类模型则抽查其性质，且全量校验 cost 均 >0）
        for (JsonNode p : providers) {
            for (JsonNode m : p.get("models")) {
                assertThat(m.get("input").decimalValue()).isPositive();
                assertThat(m.get("cachedInput").decimalValue()).isPositive();
                assertThat(m.get("output").decimalValue()).isPositive();
            }
        }

        assertRefCost(providers, "ZHIPU", "glm-5.3", "8.485636", "2.121409", "29.699726");
        assertRefCost(providers, "ZHIPU", "glm-5.3-flash", "0.848592", "0.243956", "2.970001");
        assertRefCost(providers, "KIMI", "kimi-k2.6", "6.89481", "1.16653", "28.63927");
        assertRefCost(providers, "ANTHROPIC", "claude-sonnet-5-5", "14.2", "0.71", "71");
        assertRefCost(providers, "ANTHROPIC", "claude-opus-5-5", "28.4", "1.42", "142");
    }

    private static JsonNode loadReferencePrices() throws Exception {
        try (InputStream in = PricingCenterMathTest.class.getResourceAsStream("/pricing/reference-prices.json")) {
            assertThat(in).as("classpath /pricing/reference-prices.json 必须存在").isNotNull();
            return new ObjectMapper().readTree(in);
        }
    }

    private static void assertModelCredit(JsonNode providers, String provider, String model, BigDecimal multiplier,
                                          long inputCredits, long cachedCredits, long outputCredits) {
        PricingCenterMath.CostValue cost = refCost(providers, provider, model);
        assertThat(PricingCenterMath.creditRate(cost.input(), multiplier)).isEqualTo(inputCredits);
        assertThat(PricingCenterMath.creditRate(cost.cachedInput(), multiplier)).isEqualTo(cachedCredits);
        assertThat(PricingCenterMath.creditRate(cost.output(), multiplier)).isEqualTo(outputCredits);
    }

    private static void assertRefCost(JsonNode providers, String provider, String model,
                                      String input, String cached, String output) {
        PricingCenterMath.CostValue cost = refCost(providers, provider, model);
        assertThat(cost.input()).isEqualByComparingTo(input);
        assertThat(cost.cachedInput()).isEqualByComparingTo(cached);
        assertThat(cost.output()).isEqualByComparingTo(output);
    }

    private static PricingCenterMath.CostValue refCost(JsonNode providers, String provider, String model) {
        JsonNode m = providers.get(provider).get("models").get(model);
        assertThat(m).as("参考价必须包含 %s/%s", provider, model).isNotNull();
        return new PricingCenterMath.CostValue(
            m.get("input").decimalValue(), m.get("cachedInput").decimalValue(), m.get("output").decimalValue());
    }
}

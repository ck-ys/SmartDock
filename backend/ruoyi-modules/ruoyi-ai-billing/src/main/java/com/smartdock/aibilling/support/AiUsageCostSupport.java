package com.smartdock.aibilling.support;

import cn.hutool.core.util.StrUtil;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiModelPrice;
import com.smartdock.service.support.AiBillingCalculator;

import java.math.BigDecimal;

/**
 * 成本可见性口径（Q4-1 成本看板）。
 *
 * <p>缺模型价格行时（官方 token 计费 / 官方价＋服务费，但价格行不存在），
 * 计费器仍会按既有兜底记固定单价，这是「未知估算成本」而不是真实成本：
 * 快照里打 {@code "priceMissing":true}，成本看板看到该标记后返回
 * {@code costAmount=null, costKnown=false}，前端显示 {@code --}。</p>
 */
public final class AiUsageCostSupport {

    /** 快照里的缺价格标记（前端/概览/分页共用同一口径） */
    public static final String PRICE_MISSING_MARKER = "\"priceMissing\":true";

    private AiUsageCostSupport() {
    }

    /** 本次配置模式是否依赖模型价格行 */
    public static boolean requiresPriceRow(AiConfig config) {
        if (config == null) {
            return false;
        }
        String mode = StrUtil.blankToDefault(config.getBillingMode(),
            AiBillingCalculator.BILLING_MODE_OFFICIAL_TOKEN);
        return AiBillingCalculator.BILLING_MODE_OFFICIAL_TOKEN.equals(mode)
            || AiBillingCalculator.BILLING_MODE_OFFICIAL_PLUS_FEE.equals(mode);
    }

    /** 依赖价格行且没有取到价格行 = 缺价格行 */
    public static boolean isPriceMissing(AiConfig config, AiModelPrice price) {
        return price == null && requiresPriceRow(config);
    }

    /** 在计费快照 JSON 顶层并入 priceMissing:true（保持合法 JSON，不覆盖已有键） */
    public static String markPriceMissing(String snapshot) {
        if (snapshot == null || snapshot.length() < 2 || snapshot.charAt(0) != '{') {
            return "{" + PRICE_MISSING_MARKER + "}";
        }
        String rest = snapshot.substring(1).trim();
        if (rest.isEmpty() || rest.equals("}")) {
            return "{" + PRICE_MISSING_MARKER + "}";
        }
        if (snapshot.contains(PRICE_MISSING_MARKER)) {
            return snapshot;
        }
        return "{" + PRICE_MISSING_MARKER + "," + rest;
    }

    /** 成本是否已知：金额为空或快照带缺价格标记都算未知 */
    public static boolean isCostKnown(BigDecimal costAmount, String pricingSnapshot) {
        if (costAmount == null) {
            return false;
        }
        return pricingSnapshot == null || !pricingSnapshot.contains(PRICE_MISSING_MARKER);
    }
}

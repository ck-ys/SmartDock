package com.smartdock.aibilling.support;

import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiModelPrice;
import com.smartdock.domain.vo.AiConfigVo;

import java.math.BigDecimal;

/**
 * 选模型/调模型前的统一价格闸（2026-12-29 拍板 20261229-credit-pricing-board v2.0 方案 A）。
 *
 * <p>双轨：有生效订阅的租户（积分模式）看「独立积分价 / 免费 / 旧人民币价可换算」；
 * 纯钱包租户仍看人民币价。两种租户都保留旧口径的两条豁免：显式 FREE、或按次固定计费且单价 0
 * 的真免费模型。</p>
 */
public final class AiPricingGate {

    private AiPricingGate() {
    }

    public record Decision(boolean selectable, boolean free, String source,
                           String blockReasonCode, String blockReasonText) {

        static Decision selectable(boolean free, String source) {
            return new Decision(true, free, source, null, null);
        }

        static Decision blocked(String code, String text) {
            return new Decision(false, false, AiCreditPricing.SOURCE_MISSING, code, text);
        }
    }

    /** 统一判定：入参来自 AiConfig 或 AiConfigVo；price 为当前生效人民币价目（可空） */
    public static Decision evaluate(String billingMode, BigDecimal unitPricePerCall,
                                    String creditPricingMode, BigDecimal creditInputPerMillion,
                                    BigDecimal creditOutputPerMillion, BigDecimal creditPerCall,
                                    boolean creditTenant, AiModelPrice price) {
        if (AiCreditPricing.isFree(creditPricingMode, billingMode, unitPricePerCall)) {
            return Decision.selectable(true, AiCreditPricing.SOURCE_FREE);
        }
        boolean cnyPrice = price != null && "CNY".equalsIgnoreCase(price.getCurrency());
        if (creditTenant) {
            if (AiCreditPricing.hasExplicitPricing(creditPricingMode, creditInputPerMillion,
                creditOutputPerMillion, creditPerCall)) {
                return Decision.selectable(false, AiCreditPricing.SOURCE_CREDIT_PRICE);
            }
            if (AiCreditPricing.isLegacyFixedFree(billingMode, unitPricePerCall)) {
                return Decision.selectable(true, AiCreditPricing.SOURCE_FREE);
            }
            if (cnyPrice) {
                return Decision.selectable(false, AiCreditPricing.SOURCE_CNY_FALLBACK);
            }
            return Decision.blocked(AiCreditPricing.BLOCK_CREDIT_PRICE_MISSING,
                "缺积分价：没有独立积分价，也没有人民币价可换算");
        }
        // 纯钱包租户：显式积分价不改变钱包的旧人民币口径；旧按次 0 元仍是真免费
        if (AiCreditPricing.isLegacyFixedFree(billingMode, unitPricePerCall)) {
            return Decision.selectable(true, AiCreditPricing.SOURCE_FREE);
        }
        if (cnyPrice) {
            return Decision.selectable(false, AiCreditPricing.SOURCE_CNY_PRICE);
        }
        return Decision.blocked(AiCreditPricing.BLOCK_CNY_PRICE_MISSING,
            "缺人民币价：钱包按人民币扣费，需要管理员补人民币价");
    }

    /** AiConfig 重载 */
    public static Decision evaluate(AiConfig config, boolean creditTenant, AiModelPrice price) {
        if (config == null) {
            return Decision.blocked(AiCreditPricing.BLOCK_CNY_PRICE_MISSING, "模型配置不存在");
        }
        return evaluate(config.getBillingMode(), config.getUnitPricePerCall(),
            config.getCreditPricingMode(), config.getCreditInputPerMillion(),
            config.getCreditOutputPerMillion(), config.getCreditPerCall(), creditTenant, price);
    }

    /** AiConfigVo 重载（列表/详情展示用） */
    public static Decision evaluate(AiConfigVo vo, boolean creditTenant, AiModelPrice price) {
        if (vo == null) {
            return Decision.blocked(AiCreditPricing.BLOCK_CNY_PRICE_MISSING, "模型配置不存在");
        }
        return evaluate(vo.getBillingMode(), vo.getUnitPricePerCall(),
            vo.getCreditPricingMode(), vo.getCreditInputPerMillion(),
            vo.getCreditOutputPerMillion(), vo.getCreditPerCall(), creditTenant, price);
    }
}

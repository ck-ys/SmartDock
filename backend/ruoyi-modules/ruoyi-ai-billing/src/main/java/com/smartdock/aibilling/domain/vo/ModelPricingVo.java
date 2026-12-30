package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 定价中心-单个模型的定价视图。
 *
 * @author smartdock
 */
@Data
public class ModelPricingVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String provider;

    private String modelName;

    private String displayName;

    /** 当前租户 ai_config 是否有该模型 */
    private Boolean configured;

    /** CUSTOM / REFERENCE / MISSING */
    private String costSource;

    /** 随包参考价（可空） */
    private CostVo referenceCost;

    /** 当前成本（自定义优先，否则参考价；可空=缺成本） */
    private CostVo cost;

    /** 模型倍率（null=继承厂商/默认） */
    private BigDecimal modelMultiplier;

    /** 生效倍率（模型 > 厂商 > 默认，只取一层） */
    private BigDecimal effectiveMultiplier;

    /** 生效来源：MODEL / PROVIDER / DEFAULT */
    private String effectiveFrom;

    /** 积分价（缺成本时为空） */
    private CreditPriceVo creditPrice;
}

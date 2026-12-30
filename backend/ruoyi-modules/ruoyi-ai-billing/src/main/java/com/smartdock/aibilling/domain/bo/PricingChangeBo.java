package com.smartdock.aibilling.domain.bo;

import com.smartdock.aibilling.domain.vo.CostVo;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 定价变更入参（preview / save 共用）。
 *
 * <p>scope：DEFAULT=默认倍率 K / PROVIDER=厂商倍率 / MODEL=模型倍率 / COST=模型成本价。
 * effectiveAt 为空=立即生效，否则为带偏移的 ISO 时间且必须晚于当前时间。</p>
 *
 * @author smartdock
 */
@Data
public class PricingChangeBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** DEFAULT / PROVIDER / MODEL / COST */
    private String scope;

    private String provider;

    private String modelName;

    /** 新倍率（DEFAULT / PROVIDER / MODEL；必须 ≥ 1） */
    private BigDecimal newMultiplier;

    /** 新成本价（COST；三项 ≥ 0） */
    private CostVo newCost;

    /** 预约生效时间（ISO 带时区偏移；空=立即） */
    private String effectiveAt;

    /** 变更原因（必填） */
    private String reason;

    /** 0–20% 黄条确认（save 用） */
    private Boolean confirmLowMargin;
}

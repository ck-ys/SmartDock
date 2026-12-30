package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 预览-受影响模型的旧/新生效倍率与积分价。
 *
 * @author smartdock
 */
@Data
public class AffectedModelVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String provider;

    private String modelName;

    private String displayName;

    private BigDecimal oldEffectiveMultiplier;

    private BigDecimal newEffectiveMultiplier;

    private CreditPriceVo oldCreditPrice;

    private CreditPriceVo newCreditPrice;
}

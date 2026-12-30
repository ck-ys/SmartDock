package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 当前租户已配置模型的旧/新显式积分价差异。
 *
 * @author smartdock
 */
@Data
public class TenantPriceDiffVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long configId;

    private String provider;

    private String modelName;

    private String oldMode;

    private String newMode;

    private BigDecimal oldInput;

    private BigDecimal oldCachedInput;

    private BigDecimal oldOutput;

    private BigDecimal newInput;

    private BigDecimal newCachedInput;

    private BigDecimal newOutput;

    private Boolean changed;
}

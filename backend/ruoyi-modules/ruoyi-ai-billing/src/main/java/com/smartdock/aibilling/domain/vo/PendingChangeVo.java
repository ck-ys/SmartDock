package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 待生效预约变更视图（sys_config 的 ...pending 键）。
 *
 * @author smartdock
 */
@Data
public class PendingChangeVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** DEFAULT / PROVIDER / MODEL / COST */
    private String scope;

    private String provider;

    private String modelName;

    /** 新值（倍率数字串或 CNY|in|cached|out） */
    private String newValue;

    /** 新倍率（倍率类范围） */
    private BigDecimal newMultiplier;

    /** 新成本（COST 范围） */
    private CostVo newCost;

    /** 生效时间 ISO 带偏移 */
    private String effectiveAt;

    private String reason;
}

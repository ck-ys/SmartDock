package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 预览-在售 SUBSCRIBE 套餐旧/新双利润与拦截。
 *
 * @author smartdock
 */
@Data
public class PlanImpactVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String planCode;

    private String planName;

    private BigDecimal oldReferenceProfit;

    private BigDecimal newReferenceProfit;

    private BigDecimal oldFloorProfit;

    private BigDecimal newFloorProfit;

    private String oldProfitLevel;

    private String newProfitLevel;

    private Boolean oldBlocking;

    private Boolean newBlocking;
}

package com.smartdock.aibilling.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 套餐上下架入参（定价中心包装接口）。
 *
 * @author smartdock
 */
@Data
public class PricingPlanStatusBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;

    /** 上架 true / 下架 false */
    private Boolean enabled;

    /** 保底 0–20% 确认 */
    private Boolean confirmLowMargin;
}

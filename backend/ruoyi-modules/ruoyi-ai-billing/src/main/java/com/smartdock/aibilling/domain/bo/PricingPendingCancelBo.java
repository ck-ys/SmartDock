package com.smartdock.aibilling.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 取消预约变更入参（按范围定位 pending 键）。
 *
 * @author smartdock
 */
@Data
public class PricingPendingCancelBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String scope;

    private String provider;

    private String modelName;
}

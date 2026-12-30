package com.smartdock.aibilling.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 发布当前租户显式积分价入参：confirm=false 只看差异，true 才覆盖。
 *
 * @author smartdock
 */
@Data
public class PricingPublishBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Boolean confirm;
}

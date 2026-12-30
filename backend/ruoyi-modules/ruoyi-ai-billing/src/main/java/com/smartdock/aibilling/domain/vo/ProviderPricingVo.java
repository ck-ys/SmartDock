package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 定价中心-按厂商分组的定价视图。
 *
 * @author smartdock
 */
@Data
public class ProviderPricingVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String provider;

    private String label;

    /** 厂商倍率（null=继承默认 K） */
    private BigDecimal providerMultiplier;

    /** 厂商当前生效倍率（厂商有值取厂商，否则默认 K） */
    private BigDecimal effectiveProviderMultiplier;

    private List<ModelPricingVo> models = new ArrayList<>();
}

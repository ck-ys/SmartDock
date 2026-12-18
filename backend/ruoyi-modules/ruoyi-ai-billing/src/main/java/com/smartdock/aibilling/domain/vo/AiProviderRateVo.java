package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 厂商倍率视图对象（2026-12-17 模型倍率板 Q2-1）。
 *
 * @author smartdock
 */
@Data
public class AiProviderRateVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 租户编号 */
    private String tenantId;

    /** 模型厂商 */
    private String provider;

    /** 厂商倍率（未配置时回 1.00） */
    private BigDecimal providerMultiplier;
}

package com.smartdock.aibilling.domain.bo;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 厂商倍率保存入参（2026-12-17 模型倍率板 Q2-1）。
 *
 * @author smartdock
 */
@Data
public class AiProviderRateBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 租户编号（平台管理员可指定；非平台管理员由 TenantContext 强制登录租户） */
    @Size(max = 20, message = "租户编号长度不能超过 20")
    private String tenantId;

    /** 模型厂商 */
    @NotBlank(message = "模型厂商不能为空")
    @Size(max = 32, message = "模型厂商长度不能超过 32")
    private String provider;

    /** 厂商倍率（0.01–100） */
    @NotNull(message = "厂商倍率不能为空")
    @DecimalMin(value = "0.01", message = "厂商倍率须在 0.01 到 100 之间")
    @DecimalMax(value = "100", message = "厂商倍率须在 0.01 到 100 之间")
    private BigDecimal providerMultiplier;
}

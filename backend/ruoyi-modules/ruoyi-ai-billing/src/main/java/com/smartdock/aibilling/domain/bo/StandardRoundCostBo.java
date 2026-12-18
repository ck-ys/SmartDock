package com.smartdock.aibilling.domain.bo;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 标准轮成本保存入参（2026-12-17 模型倍率板 Q1-1）。
 *
 * @author smartdock
 */
@Data
public class StandardRoundCostBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 标准轮成本（元/轮；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计） */
    @NotNull(message = "标准轮成本不能为空")
    @DecimalMin(value = "0.0001", message = "标准轮成本须在 0.0001 到 1000 元/轮之间")
    @DecimalMax(value = "1000", message = "标准轮成本须在 0.0001 到 1000 元/轮之间")
    private BigDecimal standardRoundCost;
}

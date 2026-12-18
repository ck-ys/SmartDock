package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 标准轮成本视图对象（2026-12-17 模型倍率板 Q1-1）。
 *
 * @author smartdock
 */
@Data
public class StandardRoundCostVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 当前生效值（元/轮） */
    private BigDecimal standardRoundCost;

    /** 平台默认值（元/轮） */
    private BigDecimal defaultStandardRoundCost;

    /** 一轮形状：输入 token 数（说明用） */
    private Long roundInputTokens;

    /** 一轮形状：输出 token 数（说明用） */
    private Long roundOutputTokens;
}

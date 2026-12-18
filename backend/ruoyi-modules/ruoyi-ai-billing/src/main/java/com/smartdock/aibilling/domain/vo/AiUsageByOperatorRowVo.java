package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * Q4-1 成本看板：按人汇总行；operatorId 为 null 表示「系统/未归属」桶（必须原样保留）。
 */
@Data
public class AiUsageByOperatorRowVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 操作人 ID（null=系统/未归属桶） */
    private Long operatorId;
    /** 操作人显示名 */
    private String operatorName;
    /** 调用次数 */
    private long calls;
    /** tokens 合计 */
    private long tokens;
    /** 估算成本（该人窗口内存在缺价格行时为 null） */
    private BigDecimal costAmount;
    /** 成本是否已知 */
    private boolean costKnown;
}

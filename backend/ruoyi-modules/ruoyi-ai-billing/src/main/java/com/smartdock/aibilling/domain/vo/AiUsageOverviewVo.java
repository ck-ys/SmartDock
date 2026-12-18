package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * Q4-1 成本看板：本人 / 本租户今日与本月概览（GET /ai-usage/overview）。
 *
 * <p>缺模型价格行时金额为 null 且 costKnown=false（前端显示 --，绝不显示 ¥0.00）；
 * billingEnabled 取自计费模块实际开关，计费关闭时统计照常返回。</p>
 */
@Data
public class AiUsageOverviewVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 今日 tokens 合计 */
    private long todayTokens;
    /** 今日估算成本（缺价格行时为 null） */
    private BigDecimal todayCostAmount;
    /** 今日成本是否已知 */
    private boolean todayCostKnown;
    /** 本自然月估算成本（缺价格行时为 null） */
    private BigDecimal monthCostAmount;
    /** 本自然月成本是否已知 */
    private boolean monthCostKnown;
    /** 计费模块是否开启（与统计接口可用性解耦） */
    private boolean billingEnabled;
}

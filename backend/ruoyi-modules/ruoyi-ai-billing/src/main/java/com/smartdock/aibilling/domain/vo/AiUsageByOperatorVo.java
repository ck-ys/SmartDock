package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * Q4-1 成本看板：按人汇总响应（GET /ai-usage/by-operator）。
 */
@Data
public class AiUsageByOperatorVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 按人汇总行（含 operatorId 为空的系统桶） */
    private List<AiUsageByOperatorRowVo> rows = new ArrayList<>();
    /** 行数（人数） */
    private long total;
    /** Q5.7：统计窗口起始日（yyyy-MM-dd，含） */
    private String beginDate;
    /** Q5.7：统计窗口结束日（yyyy-MM-dd，含） */
    private String endDate;
    /** Q5.7：统计窗口天数（含首尾，缺省近 30 天） */
    private long windowDays;
    /** Q5.7：各操作人调用次数合计（与调用明细对账用） */
    private long callsTotal;
}

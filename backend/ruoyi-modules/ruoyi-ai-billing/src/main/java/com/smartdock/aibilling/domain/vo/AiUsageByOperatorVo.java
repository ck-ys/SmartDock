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
}

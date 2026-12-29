package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 知识库检索日志分页出参（Q4-1）：retentionDays 固定 90（与清理 job 一致）。
 */
public record KbCallLogPageVo(
    long total,
    int pageNum,
    int pageSize,
    int retentionDays,
    List<KbCallLogVo> items,
    KbCallLogSummaryVo summary
) {

    public KbCallLogPageVo {
        items = items == null ? List.of() : List.copyOf(items);
    }
}

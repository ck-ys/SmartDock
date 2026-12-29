package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 专家包版本更新记录（质量记录内 updates 数组条目）。
 */
public record ExpertPackageUpdateRecordVo(
    String version,
    String date,
    String acceptance,
    String selfCheck,
    List<String> changes
) {
    public ExpertPackageUpdateRecordVo {
        changes = changes == null ? List.of() : List.copyOf(changes);
    }
}

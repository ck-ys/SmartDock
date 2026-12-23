package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;

/**
 * 版本快照摘要（详情页版本列表）。
 */
public record ExpertPackageVersionVo(
    Long id,
    String version,
    String contentHash,
    LocalDateTime createdAt,
    Long createdBy,
    boolean current,
    boolean localModified,
    int findingCount,
    int hardCount,
    int warnCount,
    String note
) {
}

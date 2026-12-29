package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;

/**
 * 已安装专家包列表条目（成员只读；不返回内部存储路径）。
 */
public record ExpertPackageInstalledVo(
    String packageId,
    String name,
    String displayName,
    String description,
    String license,
    String sourceKind,
    String sourceUrl,
    String sourceRef,
    String currentVersion,
    String contentHash,
    String latestVersion,
    int expertCount,
    int skillCount,
    boolean hasUpdate,
    boolean localModified,
    Long installedBy,
    LocalDateTime installedAt,
    LocalDateTime updateTime,
    String certification
) {
}

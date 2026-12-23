package com.smartdock.assistant.domain.vo;

/**
 * 推荐专家包卡片（随应用提供、按需安装，不自动写入租户）。
 */
public record ExpertPackageRecommendedVo(
    String packageId,
    String name,
    String displayName,
    String description,
    String version,
    String license,
    int expertCount,
    int skillCount,
    boolean installed,
    String installedVersion,
    String currentVersion,
    boolean hasUpdate,
    boolean cautious
) {
}

package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 推荐专家包卡片（随应用提供、按需安装，不自动写入租户）。
 *
 * <p>来源分级（certification=official/verified/self）与质量记录来自唯一推荐目录
 * {@code expert-packs/catalog.json} + {@code quality/<id>.json}；审慎包带 disclaimer /
 * prohibited / kbBindingRequired（板 Q2-1 / Q5-1 / Q7-1）。</p>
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
    boolean cautious,
    String certification,
    String sourceRepo,
    String sourceCommit,
    String sourcePath,
    String qualityCheckedAt,
    ExpertPackageQualityVo quality,
    String disclaimer,
    List<String> prohibited,
    boolean kbBindingRequired
) {
    public ExpertPackageRecommendedVo {
        prohibited = prohibited == null ? List.of() : List.copyOf(prohibited);
    }
}

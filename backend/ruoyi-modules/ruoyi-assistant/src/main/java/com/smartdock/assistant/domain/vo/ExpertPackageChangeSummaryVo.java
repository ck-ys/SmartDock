package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 更新变更摘要（新增 / 修改 / 移除 / 本地修改 / 已发布专家）。
 */
public record ExpertPackageChangeSummaryVo(
    List<String> addedSkills,
    List<String> modifiedSkills,
    List<String> removedSkills,
    List<String> localModifiedSkills,
    List<String> addedExperts,
    List<String> modifiedExperts,
    List<String> removedExperts,
    List<String> publishedExperts
) {
    public static ExpertPackageChangeSummaryVo empty() {
        return new ExpertPackageChangeSummaryVo(List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of());
    }
}

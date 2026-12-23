package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 专家包详情（GET /assistant/expert-package/detail）。
 */
public record ExpertPackageDetailVo(
    String packageId,
    String name,
    String displayName,
    String description,
    String sourceKind,
    String sourceUrl,
    String sourceRef,
    String currentVersion,
    String contentHash,
    String license,
    Long installedBy,
    LocalDateTime installedAt,
    LocalDateTime updateTime,
    boolean localModified,
    List<String> localModifiedSkills,
    int expertCount,
    int skillCount,
    String latestBuiltinVersion,
    boolean hasUpdate,
    List<ExpertPackageVersionVo> versions,
    List<ExpertPackageSkillVo> skills,
    List<ExpertPackageExpertVo> experts,
    List<ExpertPackageFindingVo> findings
) {
}

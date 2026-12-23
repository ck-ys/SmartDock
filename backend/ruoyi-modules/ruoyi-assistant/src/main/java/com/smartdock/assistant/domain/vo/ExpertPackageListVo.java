package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 专家包总览出参（GET /assistant/expert-package/list）。
 */
public record ExpertPackageListVo(
    ExpertPackageBuiltinSkillsVo builtinSkills,
    List<ExpertPackageRecommendedVo> recommendedPackages,
    List<ExpertPackageInstalledVo> installedPackages
) {
}

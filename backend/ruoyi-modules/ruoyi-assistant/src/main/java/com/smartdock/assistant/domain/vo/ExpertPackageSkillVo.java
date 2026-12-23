package com.smartdock.assistant.domain.vo;

/**
 * 包内技能条目（含本地修改标记）。
 */
public record ExpertPackageSkillVo(
    String skillId,
    String displayName,
    String description,
    String minRole,
    String version,
    boolean locallyModified,
    boolean disabled,
    boolean hasScripts,
    boolean builtin
) {
}

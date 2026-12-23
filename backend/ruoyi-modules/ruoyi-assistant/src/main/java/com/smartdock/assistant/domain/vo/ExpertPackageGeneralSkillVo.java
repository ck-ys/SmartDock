package com.smartdock.assistant.domain.vo;

/**
 * 内置通用技能分组条目（jar 内置只读层，租户可停用）。
 */
public record ExpertPackageGeneralSkillVo(
    String skillId,
    String name,
    String displayName,
    String description,
    String version,
    String minRole,
    boolean enabled,
    boolean disabled
) {
}

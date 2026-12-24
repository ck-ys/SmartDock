package com.smartdock.assistant.domain.vo;

/**
 * 专家团成员视图（第三期，契约 §6.1）：主理人与成员共用；不可用时带原因（已停用 / 已删除 / 未共享）。
 */
public record AssistantExpertTeamMemberVo(
    Long expertId,
    String name,
    String color,
    String icon,
    String category,
    String description,
    Integer sort,
    boolean available,
    String unavailableReason,
    String modelName,
    String toolsMode,
    Integer toolsCount,
    String kbName
) {
}

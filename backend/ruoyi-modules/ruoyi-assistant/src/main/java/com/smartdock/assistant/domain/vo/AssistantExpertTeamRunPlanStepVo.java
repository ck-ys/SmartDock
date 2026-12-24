package com.smartdock.assistant.domain.vo;

/** 开团计划里的一位成员（第三期，契约 §6.2）。 */
public record AssistantExpertTeamRunPlanStepVo(
    String expertId,
    String name,
    String color,
    String icon,
    String task,
    Integer version
) {
}

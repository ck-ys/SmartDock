package com.smartdock.assistant.domain.vo;

/** 开团成员运行视图（第三期，契约 §6.2）：状态以运行器落库终态为准。 */
public record AssistantExpertTeamRunMemberVo(
    String runId,
    String expertId,
    String name,
    String color,
    String icon,
    String task,
    String status,
    String resultSummary,
    String errorMessage,
    Long elapsedMs,
    AssistantExpertTeamRunUsageVo usage
) {
}

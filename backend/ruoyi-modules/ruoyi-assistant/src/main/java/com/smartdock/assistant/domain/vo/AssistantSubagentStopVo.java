package com.smartdock.assistant.domain.vo;

/** 停止子智能体出参（POST /runs/{runId}/stop，幂等）：runId + 当前状态 + 人话说明。 */
public record AssistantSubagentStopVo(String runId, String status, String message) {
}

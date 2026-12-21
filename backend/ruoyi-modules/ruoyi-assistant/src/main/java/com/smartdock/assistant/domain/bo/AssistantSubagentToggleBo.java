package com.smartdock.assistant.domain.bo;

/** 子智能体定义行内启停开关（POST /defs/{id}/toggle）。 */
public record AssistantSubagentToggleBo(Boolean enabled) {
}

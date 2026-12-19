package com.smartdock.assistant.domain.bo;

/** 行为与工具设置入参（PUT /assistant/subagent/behavior）：子智能体总在后台开关。 */
public record AssistantSubagentBehaviorBo(Boolean alwaysBackground) {
}

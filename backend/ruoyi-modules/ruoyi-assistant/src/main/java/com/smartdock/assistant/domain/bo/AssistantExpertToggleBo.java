package com.smartdock.assistant.domain.bo;

/**
 * 专家单条启停入参（专家模式一期）：enabled=true 启用 / false 停用；仅 shared ↔ disabled 合法。
 */
public record AssistantExpertToggleBo(
    Boolean enabled
) {
}

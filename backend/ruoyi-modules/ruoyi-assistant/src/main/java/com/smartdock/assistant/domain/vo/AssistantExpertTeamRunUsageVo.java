package com.smartdock.assistant.domain.vo;

/** 成员用量（第三期，契约 §6.2）：只认真实回传字段，缺失保留 null 不编造 0。 */
public record AssistantExpertTeamRunUsageVo(
    Long inputTokens,
    Long outputTokens,
    Long totalTokens,
    Long modelCalls
) {
}

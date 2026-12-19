package com.smartdock.assistant.engine.subagent;

import java.time.Instant;

/**
 * 子智能体事件行（对应 {@code assistant_subagent_event}，计划 §3.3）。
 * payloadJson 为已序列化的 JSON 字符串，adapter 以 {@code ::jsonb} 落库。
 */
public record SubagentEventRow(
    Long id,
    String tenantId,
    Long userId,
    String parentThreadId,
    String runId,
    int seq,
    String type,
    String payloadJson,
    Instant createTime
) {
}

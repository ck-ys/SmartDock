package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;
import java.util.Map;

/** 子会话事件（GET /runs/{runId}/events，EventVo：seq,type,payload,createdAt）。 */
public record AssistantSubagentEventVo(
    int seq,
    String type,
    Map<String, Object> payload,
    LocalDateTime createdAt
) {
}

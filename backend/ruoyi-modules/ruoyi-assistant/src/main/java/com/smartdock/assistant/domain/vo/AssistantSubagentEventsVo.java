package com.smartdock.assistant.domain.vo;

import java.util.List;

/** 事件增量出参（GET /runs/{runId}/events）：无新事件时 events=[]，nextSeq 保持 afterSeq。 */
public record AssistantSubagentEventsVo(
    List<AssistantSubagentEventVo> events,
    long nextSeq,
    String status,
    boolean done
) {
}

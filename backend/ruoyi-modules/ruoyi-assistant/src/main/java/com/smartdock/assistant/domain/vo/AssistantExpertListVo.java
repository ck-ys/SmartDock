package com.smartdock.assistant.domain.vo;

import java.util.List;

/** 专家列表出参（GET /assistant/subagent/experts）。 */
public record AssistantExpertListVo(
    List<AssistantExpertVo> items
) {
}

package com.smartdock.assistant.domain.vo;

import java.util.List;

/** 定义列表（GET /assistant/subagent/defs）：本租户自定义与内置两组。 */
public record AssistantSubagentDefListVo(
    List<AssistantSubagentDefVo> custom,
    List<AssistantSubagentDefVo> builtin
) {
}

package com.smartdock.assistant.domain.vo;

import java.util.List;

/** 专家团列表（第三期，契约 §6.1）。 */
public record AssistantExpertTeamListVo(
    List<AssistantExpertTeamVo> items,
    int total,
    boolean canEdit
) {
}

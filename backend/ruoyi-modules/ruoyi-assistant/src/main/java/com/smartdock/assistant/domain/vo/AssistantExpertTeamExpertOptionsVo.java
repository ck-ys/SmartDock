package com.smartdock.assistant.domain.vo;

import java.util.List;

/** 专家团可选专家清单（第三期，契约 §6.1）。 */
public record AssistantExpertTeamExpertOptionsVo(
    List<AssistantExpertTeamExpertOptionVo> experts,
    boolean canEdit
) {
}

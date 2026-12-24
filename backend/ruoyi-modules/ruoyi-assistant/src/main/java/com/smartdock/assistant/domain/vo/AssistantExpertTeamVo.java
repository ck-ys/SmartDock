package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 专家团视图（第三期，契约 §6.1）：同一形状用于列表与新建/修改返回。
 */
public record AssistantExpertTeamVo(
    Long id,
    String name,
    String description,
    Long leadExpertId,
    AssistantExpertTeamMemberVo lead,
    List<AssistantExpertTeamMemberVo> members,
    int memberCount,
    int sort,
    boolean available,
    List<String> warnings,
    LocalDateTime createTime,
    LocalDateTime updateTime
) {
}

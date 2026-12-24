package com.smartdock.assistant.domain.bo;

import java.util.List;

/**
 * 专家团新建/修改入参（第三期，契约 §6.1）：全部字段由 service 统一校验并给中文错误文案。
 */
public record AssistantExpertTeamBo(
    String name,
    String description,
    Long leadExpertId,
    List<Long> memberExpertIds
) {
}

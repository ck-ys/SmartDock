package com.smartdock.assistant.domain.vo;

/** 专家团可选专家项（第三期，契约 §6.1）：只暴露展示字段，不含地址/密钥。 */
public record AssistantExpertTeamExpertOptionVo(
    Long id,
    String name,
    String color,
    String icon,
    String category,
    String description,
    String publishStatus,
    boolean enabled,
    boolean available,
    String unavailableReason,
    Integer version,
    String modelName,
    String toolsMode,
    Integer toolsCount,
    String kbName
) {
}

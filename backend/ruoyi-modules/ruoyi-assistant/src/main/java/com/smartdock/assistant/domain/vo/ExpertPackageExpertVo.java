package com.smartdock.assistant.domain.vo;

/**
 * 包内专家条目（导入后为草稿，需沿用现有审核发布流程）。
 */
public record ExpertPackageExpertVo(
    String slug,
    String name,
    String description,
    String publishStatus,
    String packageVersion,
    boolean published
) {
}

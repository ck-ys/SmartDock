package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 专家列表条目（专家模式一期）：不含系统提示词正文（全文走详情接口）。
 *
 * <p>{@code publishStatus} 原样回库值（shared/draft/pending/rejected/disabled）；
 * {@code canEdit} 为当前查看者是否具备编辑权（成员恒 false）。{@code ownerId} / {@code ownerName}
 * 只对有编辑权的管理员条目回填，成员条目这两个字段为 null。</p>
 */
public record AssistantExpertVo(
    Long id,
    String slug,
    String name,
    String color,
    String icon,
    String category,
    List<String> tags,
    List<String> quickPrompts,
    String description,
    String publishStatus,
    String sourceKind,
    boolean builtin,
    boolean enabled,
    boolean canEdit,
    Long ownerId,
    String ownerName,
    String packageId,
    String packageVersion,
    String packageDisplayName
) {
}

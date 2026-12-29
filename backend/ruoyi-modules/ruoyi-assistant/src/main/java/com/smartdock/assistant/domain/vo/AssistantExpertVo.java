package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 专家列表条目（专家模式一期）：不含系统提示词正文（全文走详情接口）。
 *
 * <p>{@code publishStatus} 原样回库值（shared/draft/pending/rejected/disabled）；
 * {@code canEdit} 为当前查看者是否具备编辑权（成员恒 false）。{@code ownerId} / {@code ownerName}
 * 只对有编辑权的管理员条目回填，成员条目这两个字段为 null。</p>
 *
 * <p>{@code cautious} 来自专家包推荐目录（手工 / ZIP 来源为 false）；{@code kbEnforced} 为库内
 * {@code kb_enforced=1}（审慎包新装/升级专家，发布与会话绑定强制知识库且不可用时拒绝回答）。</p>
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
    String packageDisplayName,
    boolean cautious,
    boolean kbEnforced
) {
}

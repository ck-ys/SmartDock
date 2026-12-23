package com.smartdock.assistant.domain.bo;

import java.util.List;

/**
 * 专家新建 / 编辑入参（专家模式一期）。
 *
 * <p>{@code ownerId} / {@code sourceKind} / {@code version} / {@code publishStatus} / {@code builtin} /
 * {@code enabled} 不在入参里：这些字段一律由服务端按当前登录人与状态机写入，不信请求体。</p>
 *
 * <p>{@code color} 是头像颜色（表单上的 8 个预设色块，2026-12-22 前后端终审 R5 补上——此前界面能选、
 * 请求体不带、服务端恒写默认色）：只收 {@code #rrggbb}，为空 = 新建用默认色、编辑保留原色。</p>
 */
public record AssistantExpertBo(
    String name,
    String category,
    List<String> tags,
    List<String> quickPrompts,
    String description,
    String systemPrompt,
    Long modelConfigId,
    String thinkTier,
    String toolsMode,
    List<String> allowedTools,
    Boolean injectConventions,
    Integer lockVersion,
    String color
) {
}

package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 子智能体定义出参（执行计划 §4.1）。
 *
 * <p>{@code modelName} 按 modelConfigId 解析（失效/继承=null）；成员只读列表时
 * {@code systemPrompt} 不下发正文（null）。</p>
 */
public record AssistantSubagentDefVo(
    Long id,
    String slug,
    String name,
    String color,
    Long modelConfigId,
    String modelName,
    String thinkTier,
    String description,
    String toolsMode,
    List<String> allowedTools,
    String systemPrompt,
    boolean injectConventions,
    boolean enabled,
    boolean builtin,
    int sort,
    boolean canEdit
) {
}

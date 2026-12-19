package com.smartdock.assistant.domain.bo;

import java.util.List;

/**
 * 子智能体定义新建/更新入参（执行计划 §4.2，2026-12-19）。
 *
 * <p>字段与前端表单一一对应；{@code modelConfigId}/{@code thinkTier} 为 null=继承父会话，
 * 其余字段 null 表示「更新时不改」（新建时走默认值）。</p>
 */
public record AssistantSubagentDefBo(
    String slug,
    String name,
    String color,
    Long modelConfigId,
    String thinkTier,
    String description,
    String toolsMode,
    List<String> allowedTools,
    String systemPrompt,
    Boolean injectConventions,
    Boolean enabled
) {
}

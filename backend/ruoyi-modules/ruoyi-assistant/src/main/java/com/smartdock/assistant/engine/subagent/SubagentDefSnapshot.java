package com.smartdock.assistant.engine.subagent;

import java.util.Set;

/**
 * 子智能体定义的不可变快照（派活时读取一次；运行期使用快照，不受管理员随后改定义影响）。
 * 对应 {@code assistant_subagent_def}（计划 §3.1）。
 */
public record SubagentDefSnapshot(
    Long id,
    String tenantId,
    String slug,
    String name,
    String color,
    Long modelConfigId,
    String thinkTier,
    String description,
    String toolsMode,
    Set<String> allowedTools,
    String systemPrompt,
    boolean injectConventions,
    boolean enabled,
    boolean builtin
) {
    public SubagentDefSnapshot {
        allowedTools = allowedTools == null ? Set.of() : Set.copyOf(allowedTools);
    }
}

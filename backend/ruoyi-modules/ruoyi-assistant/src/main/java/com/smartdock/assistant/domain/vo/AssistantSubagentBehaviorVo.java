package com.smartdock.assistant.domain.vo;

/**
 * 行为与工具读/写出参（GET/PUT /assistant/subagent/behavior，执行计划 §4.3）。
 *
 * <p>{@code limits.perDay} 是租户每用户每日联网搜索上限（读 assistant_config.websearch_limit_per_user，
 * -1=不限、0=未开放）；其余 3 项是代码常量（每回合 8 / 每会话 40 / 缓存 10 分钟）。</p>
 */
public record AssistantSubagentBehaviorVo(
    boolean alwaysBackground,
    boolean canEdit,
    Limits limits
) {

    public record Limits(int perTurn, int perSession, int cacheMinutes, int perDay) {
    }
}

package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.domain.model.AssistantTodoItem;
import lombok.Builder;

import java.time.Instant;
import java.util.List;

/**
 * 运行器视角的一条子智能体运行快照（对应 {@code assistant_subagent_run}，计划 §3.2）。
 *
 * <p>引擎层不直接依赖 MyBatis 实体：生产由 {@link JdbcSubagentRunStore} 映射落库，单测用内存实现；
 * 字段与表列一一对应（jsonb 列在引擎内用 Java 结构表达，adapter 负责 JSON 编解码）。</p>
 */
@Builder(toBuilder = true)
public record SubagentRunRow(
    Long id,
    String tenantId,
    Long userId,
    String parentThreadId,
    String parentRunId,
    String subagentRunId,
    Long defId,
    String defSlug,
    String defName,
    String status,
    String taskText,
    String latestAction,
    String resultSummary,
    String usageJson,
    List<AssistantTodoItem> todoItems,
    boolean cancelRequested,
    String ownerInstance,
    Instant lastHeartbeatAt,
    long seq,
    Instant startedAt,
    Instant endedAt,
    Long elapsedMs,
    String errorMessage,
    Instant createTime,
    Instant updateTime,
    /** 专家团开团记录 id（无团队为 null；团队子体运行按此归组） */
    Long teamRunId
) {
}

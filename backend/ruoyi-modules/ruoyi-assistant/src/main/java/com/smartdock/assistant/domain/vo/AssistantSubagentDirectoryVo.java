package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 子智能体目录出参（GET /assistant/subagent/runs，执行计划 §4.4）。
 *
 * <p>{@code running} 含 running/waiting/blocked（按 startedAt 倒序，不分页）；
 * {@code ended} 为终态按 ended_at 倒序分页（默认 20、封顶 100），{@code hasMoreEnded} 表示还有下一页。
 * 单查 {@code runId} 时完整详情放在 {@code detail}，其余分组为空。</p>
 */
public record AssistantSubagentDirectoryVo(
    List<AssistantSubagentRunVo> running,
    List<AssistantSubagentRunVo> ended,
    long endedTotal,
    boolean hasMoreEnded,
    int page,
    int pageSize,
    AssistantSubagentRunVo detail
) {
}

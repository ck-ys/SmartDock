package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 子会话运行视图（执行计划 §4.4 RunVo）：目录行、详情、单查都用同一形状。
 * 待办与已编辑文件由事件流（todo / file_edit）组装，缺失时回退 run.todo_items。
 */
public record AssistantSubagentRunVo(
    String runId,
    Long defId,
    String slug,
    String name,
    String color,
    String parentThreadId,
    String parentRunId,
    String teamRunId,
    String status,
    String taskText,
    String latestAction,
    String resultSummary,
    String errorMessage,
    List<AssistantSubagentTodoItemVo> todoItems,
    List<AssistantSubagentEditedFileVo> editedFiles,
    LocalDateTime startedAt,
    LocalDateTime endedAt,
    Long elapsedMs,
    LocalDateTime updatedAt
) {
}

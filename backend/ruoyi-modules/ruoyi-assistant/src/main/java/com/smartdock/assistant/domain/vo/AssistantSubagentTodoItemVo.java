package com.smartdock.assistant.domain.vo;

/** 子会话待办条目（RunVo.todoItems[]；字段与事件 payload {content,status,priority} 一致）。 */
public record AssistantSubagentTodoItemVo(String content, String status, String priority) {
}

package com.smartdock.assistant.domain.vo;

/** 已编辑文件 diff 预览行（type=add|del|same）。 */
public record AssistantSubagentDiffLineVo(String type, String text) {
}

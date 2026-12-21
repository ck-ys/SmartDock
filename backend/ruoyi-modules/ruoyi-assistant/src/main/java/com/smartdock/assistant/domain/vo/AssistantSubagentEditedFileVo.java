package com.smartdock.assistant.domain.vo;

import java.util.List;

/** 已编辑文件卡片数据（RunVo.editedFiles[]）：同路径多次 file_edit 累加 added/removed，diff/version 取最新一条。 */
public record AssistantSubagentEditedFileVo(
    String path,
    int added,
    int removed,
    int version,
    List<AssistantSubagentDiffLineVo> diff
) {
}

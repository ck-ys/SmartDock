package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 项目任务数批量统计投影（内部使用，不直接返回前端）：{@code countTasksByFolderIds} 的 GROUP BY 结果。
 */
@Data
public class AssistantFolderTaskCountVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 项目 id */
    private Long folderId;

    /** 该项目下的任务数（含归档任务） */
    private Long taskCount;
}

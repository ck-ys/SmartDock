package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 项目列表 / 改名 / 改图标出参（契约 §3.1、§3.4、§3.6）。
 * 不暴露 {@code workspace_key} 与任何磁盘路径。
 */
@Data
public class AssistantFolderVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 项目 id */
    private Long id;

    /** 项目名称 */
    private String name;

    /** 图标；null 表示默认文件夹图标 */
    private String icon;

    /** 是否置顶 */
    private boolean pinned;

    /** 是否归档 */
    private boolean archived;

    /** 项目任务数（含归档任务，不含草稿 / 已删） */
    private long taskCount;

    /** 更新时间（仅项目元数据操作更新）；取 {@code update_time}，为空回落到 {@code create_time} */
    private Date updatedAt;
}

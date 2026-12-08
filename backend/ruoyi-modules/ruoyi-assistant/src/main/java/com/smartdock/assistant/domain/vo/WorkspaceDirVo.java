package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 会话目录清单一行（运行环境与文档工具链板 R6-1，2026-12-08）：前端树形渲染与
 * 「刚由助手新建」徽章的数据源。计数都<b>含嵌套</b>；空目录也在清单里（files=0）。
 */
@Data
public class WorkspaceDirVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 相对会话文件夹的目录路径（正斜杠，如 scripts、scripts/sub） */
    private String path;

    /** 目录里的文件数（含嵌套） */
    private int files;

    /** 目录里的子目录数（含嵌套） */
    private int dirs;

    /** 是不是助手 write_file / edit_file 自动建的（用户上传不建目录，永远 false） */
    private boolean createdByAssistant;

    /** 建立时间（毫秒字符串）：助手建的取记录；用户建的取目录自己的修改时间 */
    private String createdAt;
}

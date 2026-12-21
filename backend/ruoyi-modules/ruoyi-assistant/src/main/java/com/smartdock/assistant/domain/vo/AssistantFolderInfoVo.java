package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 项目信息卡出参（契约 §3.2）。文件数 / 总字节来自真实工作区扫描；读盘失败报错、不回假 0。
 * {@code locationLabel} 固定「项目文件夹」，不伪造本地绝对路径。
 */
@Data
public class AssistantFolderInfoVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 项目 id */
    private Long id;

    /** 项目名称 */
    private String name;

    /** 图标；null 表示默认文件夹图标 */
    private String icon;

    /** 磁盘位置文案（固定「项目文件夹」） */
    private String locationLabel;

    /** 可见文件数（与文件面板同口径：不含留底 / 子体 / 系统目录） */
    private int fileCount;

    /** 可见文件总字节数 */
    private long totalBytes;

    /** 更新时间（{@code update_time}，为空回落 {@code create_time}） */
    private Date updatedAt;
}

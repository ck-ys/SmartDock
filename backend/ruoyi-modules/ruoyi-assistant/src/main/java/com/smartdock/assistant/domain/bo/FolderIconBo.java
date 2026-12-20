package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 更改项目图标入参（契约 §3.6）：{@code icon} 为 null/"" 恢复默认文件夹图标；
 * 合法值时原样存库（emoji 或 {@code lucide:<name>}）。校验在服务层，非法值报 400。
 */
@Data
public class FolderIconBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 项目 id */
    private Long folderId;

    /** 图标值（null / "" / emoji / lucide:<name>） */
    private String icon;
}

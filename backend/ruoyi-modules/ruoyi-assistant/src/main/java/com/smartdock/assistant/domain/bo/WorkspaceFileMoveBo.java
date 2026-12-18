package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 移动入参（会话文件整理 Q1，2026-12-17）：{@code targetDir} 为空串表示会话根，否则必须是会话里已存在的文件夹。
 */
@Data
public class WorkspaceFileMoveBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String threadId;

    private String path;

    private String targetDir;
}

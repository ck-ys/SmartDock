package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 软删除入参（会话文件整理 Q1，2026-12-17）：文件或整棵目录移入回收站（30 天可恢复）。
 */
@Data
public class WorkspaceFileDeleteBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String threadId;

    private String path;
}

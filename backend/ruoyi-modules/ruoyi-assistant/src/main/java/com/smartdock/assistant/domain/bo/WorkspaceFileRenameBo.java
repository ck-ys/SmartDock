package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 改名入参（会话文件整理 Q1，2026-12-17）：{@code newName} 只能是单段名字（不含 /、..），
 * 只改这一层名字、不换目录。
 */
@Data
public class WorkspaceFileRenameBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String threadId;

    private String path;

    private String newName;
}

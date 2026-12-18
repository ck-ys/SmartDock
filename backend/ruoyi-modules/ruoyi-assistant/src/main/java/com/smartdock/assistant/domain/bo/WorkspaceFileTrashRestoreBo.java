package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 回收站恢复入参（会话文件整理 Q1，2026-12-17）：{@code trashId} 即台账的 {@code trash_key}（UUID）。
 */
@Data
public class WorkspaceFileTrashRestoreBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String threadId;

    private String trashId;
}

package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 新建文件夹入参（会话文件整理 Q1，2026-12-17）：{@code path} 相对会话根，最多两层（如 {@code 归档/2026}）。
 */
@Data
public class WorkspaceFileMkdirBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String threadId;

    private String path;
}

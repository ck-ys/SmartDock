package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 会话文件历史版本一行（写文件拍板板 Q14，2026-12-04）。
 */
@Data
public class WorkspaceFileVersionVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private int version;

    private long writtenAt;

    private long bytes;

    private int lines;
}

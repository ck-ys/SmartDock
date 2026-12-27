package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 消息回退预检中的文件项（Q8-E，2026-12-27 契约 §5）。
 */
@Data
public class RewindFileVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 文件路径 */
    private String path;

    /** 是否可以安全回退 */
    private boolean safe;

    /** 状态原因 */
    private String reason;
}

package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 消息回退执行结果（Q8-E，2026-12-27 契约 §5）：append-only 标记成功与退出消息条数。
 */
@Data
public class RewindResultVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 是否成功 */
    private boolean ok;

    /** 被标记为 superseded 的消息条数 */
    private int cutCount;
}

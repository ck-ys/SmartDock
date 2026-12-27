package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 公开分享中的一条消息（Q8-S，2026-12-27 契约 §5）。
 */
@Data
public class PublicShareTurnVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 回合编号（从 0 起） */
    private Integer index;

    /** user / assistant */
    private String role;

    /** 消息正文 */
    private String content;

    /** 消息时间 */
    private Date createTime;
}

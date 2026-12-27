package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 分享可选回合（Q8-S 契约 P1，2026-12-27）：服务端权威回合序号 + 摘要，前端勾选面板直接使用。
 */
@Data
public class ShareTurnOptionVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 会话内回合序号（0 基，按未 superseded 的活跃 user 回合编号；与公开页/分享过滤同一口径） */
    private Integer index;

    /** 该回合用户消息行 id（前端用来把服务端回合对回界面回合做「定位」） */
    private Long messageId;

    /** 用户提问原文 */
    private String prompt;

    /** 回答摘要（最多 120 字） */
    private String summary;

    /** 是否已完成（有非 partial 的 assistant 回复）；未完成不可勾选 */
    private Boolean completed;
}

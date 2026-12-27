package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 会话置顶入参（Q10，2026-12-27 契约 §5）。
 */
@Data
public class ConversationPinBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** true=置顶，false=取消置顶 */
    private Boolean pinned;
}

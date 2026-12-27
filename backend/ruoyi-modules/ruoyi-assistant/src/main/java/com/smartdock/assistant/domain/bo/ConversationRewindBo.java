package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 消息回退入参（Q8-E，2026-12-27 契约 §5）：messageId 必须是会话最后一条用户消息；
 * workspaceMode 空=preserve（保留文件），rewind=同时回退文件（当前平台不支持）。
 */
@Data
public class ConversationRewindBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 要编辑/重新发送的最后一条用户消息 id */
    private Long messageId;

    /** 工作区模式：preserve（默认）/ rewind；rewind 当前会被拒绝 */
    private String workspaceMode;
}

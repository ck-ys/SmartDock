package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 分享导入结果（Q8-S，2026-12-27 契约 §5）：导入者在本人空间得到的新会话 id。
 */
@Data
public class ShareImportVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 导入后新建的会话 id */
    private Long conversationId;

    /** 新会话的 threadId（前端按 ?thread= 深链直接打开这段对话） */
    private String threadId;
}

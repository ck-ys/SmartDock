package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 会话批量操作入参（Q6，2026-12-27 契约 §5）：批量恢复 / 批量删除共用。
 */
@Data
public class ConversationBatchIdsBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 会话 id 列表（最多 200 个，去重后校验） */
    private List<Long> ids;
}

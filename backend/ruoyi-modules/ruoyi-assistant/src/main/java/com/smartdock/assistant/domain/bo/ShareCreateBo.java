package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 创建会话分享入参（Q8-S，2026-12-27 契约 §5）。
 */
@Data
public class ShareCreateBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 被分享的会话 id（仅本人会话） */
    private Long conversationId;

    /** 分享标题；空则回落会话标题（≤200 码点） */
    private String title;

    /** 访问权限：view=仅查看，import=可导入继续 */
    private String permission;

    /** 有效天数：1 / 7 / 30 / 90；null=永久有效 */
    private Integer expiresInDays;

    /** 选中的回合编号（从 0 起）；null/空=全部已完成回合 */
    private List<Integer> turnIndexes;

    /** 必须显式确认为 true：已确认分享内容不含敏感信息 */
    private Boolean confirmedNoSensitive;
}

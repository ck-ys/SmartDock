package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * 我的分享列表项（Q8-S，2026-12-27 契约 §5）：revoked/expired 为服务端计算布尔，便于前端直接分流。
 */
@Data
public class AssistantConversationShareVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 分享记录 id */
    private Long id;

    /** 被分享的会话 id */
    private Long conversationId;

    /** 分享标题 */
    private String title;

    /** 32 位分享 token */
    private String token;

    /** 访问权限：view / import */
    private String permission;

    /** 选中的回合编号；空=全部已完成回合 */
    private List<Integer> turnIndexes;

    /** 过期时间；null=永久有效 */
    private Date expiresAt;

    /** 撤销时间；null=未撤销 */
    private Date revokedAt;

    /** 最近访问时间 */
    private Date lastAccessTime;

    /** 累计访问/导入次数 */
    private Integer accessCount;

    /** 创建时间 */
    private Date createTime;

    /** 是否已撤销 */
    private boolean revoked;

    /** 是否已过期 */
    private boolean expired;
}

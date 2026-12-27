package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * 公开分享页面出参（Q8-S，2026-12-27 契约 §5）：仅暴露 title/permission/expiresAt/ownerNickname/turns，
 * 绝不带 tenant/user/conversation/token 等归属信息。
 */
@Data
public class PublicShareVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 分享标题 */
    private String title;

    /** 访问权限：view / import */
    private String permission;

    /** 过期时间；null=永久有效 */
    private Date expiresAt;

    /** 分享者昵称（无昵称回落用户名，再回落「用户」） */
    private String ownerNickname;

    /** 选中的已完成回合消息 */
    private List<PublicShareTurnVo> turns;
}

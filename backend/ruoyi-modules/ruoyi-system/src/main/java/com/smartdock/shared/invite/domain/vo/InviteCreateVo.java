package com.smartdock.shared.invite.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 创建邀请的响应（Q5-1）：token 明文只在这一次响应里出现，不落库、不写操作日志。
 *
 * @author smartdock
 */
@Data
public class InviteCreateVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;

    /** 明文邀请令牌（只返回一次） */
    private String token;

    /** 过期时间（DB 时钟 +24 小时） */
    private Date expireAt;

    /** 前端直接拼站点 origin 的邀请路径 */
    private String invitePath;
}

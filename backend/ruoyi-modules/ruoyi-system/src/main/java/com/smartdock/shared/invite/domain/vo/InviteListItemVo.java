package com.smartdock.shared.invite.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 邀请记录行（Q5-1）：严禁包含 token / token_hash 字段。
 *
 * @author smartdock
 */
@Data
public class InviteListItemVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;

    private String inviterName;

    private String roleName;

    /** PENDING / USED / EXPIRED / REVOKED */
    private String status;

    private Date expireAt;

    private Date usedAt;

    private Date createdAt;
}

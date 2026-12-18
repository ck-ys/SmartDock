package com.smartdock.shared.invite.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 匿名查看邀请信息的响应（Q5-1）。
 *
 * <p>无效 / 过期 / 已用 / 已撤销 / 不存在统一返回 {@code valid=false} 且其余字段为空，
 * 不区分原因，防止用链接打探有效邀请。</p>
 *
 * @author smartdock
 */
@Data
public class InviteInfoVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private boolean valid;

    private String tenantName;

    private String roleName;

    private Date expireAt;

    public static InviteInfoVo invalid() {
        return new InviteInfoVo();
    }
}

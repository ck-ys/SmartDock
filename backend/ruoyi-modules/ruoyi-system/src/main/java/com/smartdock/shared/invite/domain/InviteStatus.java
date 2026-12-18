package com.smartdock.shared.invite.domain;

/**
 * 邀请状态（接口返回值与前端逐字一致）。
 *
 * @author smartdock
 */
public enum InviteStatus {

    /** 待使用：未使用、未撤销、未过期 */
    PENDING,

    /** 已使用：已消费注册 */
    USED,

    /** 已过期：到达 expire_at 且未使用 */
    EXPIRED,

    /** 已撤销：管理员主动撤销 */
    REVOKED
}

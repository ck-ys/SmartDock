package com.smartdock.shared.invite.domain;

/**
 * 邀请注册成功的结果（事务提交后用于写注册审计日志）。
 *
 * @param tenantId 邀请绑定的租户（忽略客户端传入的 tenantId）
 * @param userId   新账号 ID
 * @param roleId   绑定的角色 ID
 * @param userName 新账号登录名
 * @author smartdock
 */
public record InviteRegistration(String tenantId, Long userId, Long roleId, String userName) {
}

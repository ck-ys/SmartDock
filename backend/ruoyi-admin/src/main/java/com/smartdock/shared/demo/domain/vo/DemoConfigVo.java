package com.smartdock.shared.demo.domain.vo;

/**
 * 登录页用的演示配置（简化板 v2.0 Q2/Q4，2026-12-25 回执）。
 *
 * @param enabled  演示模式开没开
 * @param username 演示账号登录名（开关关着时为空串）
 * @author smartdock
 */
public record DemoConfigVo(boolean enabled, String username) {
}

package com.smartdock.market.support;

/**
 * 市场权限问口（平台转向 B6，2026-12-14）。
 *
 * <p>收在一个接口后面有两个原因：①服务层不直接摸 Sa-Token 静态门面，纯 Mockito 单测
 * 可以换替身（静态门面在没有登录上下文的测试里一调就炸）；②「超管 + 配置权限」这类
 * 组合判断只写一遍。实现用 Sa-Token（StpUtil / LoginHelper），与
 * {@code @SaCheckPermission} 注解读同一份权限数据。</p>
 *
 * @author smartdock
 */
public interface MarketAccessChecker {

    /** 当前登录人是否有技能编辑权限（smartdock:assistant:skill:edit） */
    boolean hasSkillEditPermission();

    /** 当前登录人是否有外部服务配置权限（smartdock:assistant:config） */
    boolean hasMcpConfigPermission();

    /** 指定用户是否平台超管 */
    boolean isSuperAdmin(Long userId);
}

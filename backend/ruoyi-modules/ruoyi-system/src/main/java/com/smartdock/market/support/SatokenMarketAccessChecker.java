package com.smartdock.market.support;

import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.service.PermissionService;
import org.springframework.stereotype.Component;

/**
 * {@link MarketAccessChecker} 的 Sa-Token 实现：与 {@code @SaCheckPermission} 注解读同一份权限数据。
 *
 * @author smartdock
 */
@Component
@RequiredArgsConstructor
public class SatokenMarketAccessChecker implements MarketAccessChecker {

    private final PermissionService permissionService;

    /** 技能在线层的编辑权限（管理台保存 / 市场装技能包与主题共用） */
    static final String SKILL_EDIT_PERM = "smartdock:assistant:skill:edit";

    /** 外部服务（MCP）配置权限 */
    static final String MCP_CONFIG_PERM = "smartdock:assistant:config";

    @Override
    public boolean hasSkillEditPermission() {
        return StpUtil.hasPermission(SKILL_EDIT_PERM);
    }

    @Override
    public boolean hasMcpConfigPermission() {
        return StpUtil.hasPermission(MCP_CONFIG_PERM);
    }

    /** 平台管理员（账号 1 或部署 owner）：方法名沿用旧称，口径与菜单/权限下发统一 */
    @Override
    public boolean isSuperAdmin(Long userId) {
        return permissionService.isPlatformAdmin(userId);
    }
}

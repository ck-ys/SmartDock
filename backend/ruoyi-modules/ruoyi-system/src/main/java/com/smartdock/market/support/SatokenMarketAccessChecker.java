package com.smartdock.market.support;

import cn.dev33.satoken.stp.StpUtil;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.stereotype.Component;

/**
 * {@link MarketAccessChecker} 的 Sa-Token 实现：与 {@code @SaCheckPermission} 注解读同一份权限数据。
 *
 * @author smartdock
 */
@Component
public class SatokenMarketAccessChecker implements MarketAccessChecker {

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

    @Override
    public boolean isSuperAdmin(Long userId) {
        return LoginHelper.isSuperAdmin(userId);
    }
}

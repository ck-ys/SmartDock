package com.smartdock.assistant.support;

import com.smartdock.assistant.engine.tools.ToolIdentity;

/**
 * MCP 外部服务的默认档位（平台转向 B2，2026-12-14；计划 §3.7「权限口径」）。
 *
 * <p><b>外部服务 = 高风险：默认只有 owner / 管理员档能用；成员要用，owner 必须显式改成
 * member。</b>挂载处、成员可见清单、能力矩阵页三处一律调用本类，不许再各写各的字面量——
 * 以前三处都按「未配 = member」实现，与「外部服务高风险」的注释自相矛盾。</p>
 *
 * <p>老租户升级后 {@code tool_gate} 里没配的服务自然落到 admin（owner-only）；owner 想放给
 * 成员，在「能力与权限 / 工具开关」矩阵页把该服务显式选成 member。</p>
 *
 * @author smartdock
 */
public final class McpGateTiers {

    /** 未配置时的生效档：admin = 仅管理员 / owner */
    public static final String DEFAULT = "admin";

    public static final String OFF = "off";
    public static final String MEMBER = "member";
    public static final String ADMIN = "admin";

    private McpGateTiers() {
    }

    /**
     * 生效档位：空/未配 → {@link #DEFAULT}；值域外（手工改库产物）同样按默认档（收紧方向）。
     */
    public static String effectiveTier(String override) {
        if (override == null || override.isBlank()) {
            return DEFAULT;
        }
        String value = ToolGateTiers.normalize(override);
        return value == null ? DEFAULT : value;
    }

    /** 该档位下某角色能不能用（off=谁都不行；admin=管理员；member=全员） */
    public static boolean allows(int roleLevel, String override) {
        String tier = effectiveTier(override);
        if (OFF.equals(tier)) {
            return false;
        }
        if (ADMIN.equals(tier)) {
            return roleLevel >= ToolIdentity.LEVEL_ADMIN;
        }
        return true;
    }

    /** 生效最低角色档：-1=关闭，0=成员，2=管理员（矩阵页/清单页展示用） */
    public static int minRole(String override) {
        String tier = effectiveTier(override);
        if (OFF.equals(tier)) {
            return -1;
        }
        return ADMIN.equals(tier) ? ToolIdentity.LEVEL_ADMIN : ToolIdentity.LEVEL_MEMBER;
    }

    /**
     * 带作用域的最低角色档（Q8/Q19）：租户显式「停用 / 仅管理员」三作用域都生效；
     * 个人 / 团队·公司未显式设置时随平台全开（不套 MCP 默认仅管理员），显式 member/admin 照常。
     */
    public static int minRoleForScope(String scope, String override) {
        boolean personalOrTeam = ToolGateTiers.skipsRoleTier(scope);
        String tier = override == null || override.isBlank()
            ? (personalOrTeam ? MEMBER : DEFAULT)
            : effectiveTier(override);
        if (OFF.equals(tier)) {
            return -1;
        }
        return ADMIN.equals(tier) ? ToolIdentity.LEVEL_ADMIN : ToolIdentity.LEVEL_MEMBER;
    }

    public static boolean allowsForScope(String scope, int roleLevel, String override) {
        int min = minRoleForScope(scope, override);
        return min >= 0 && roleLevel >= min;
    }
}

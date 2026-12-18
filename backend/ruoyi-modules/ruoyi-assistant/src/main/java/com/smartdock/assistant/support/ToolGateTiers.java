package com.smartdock.assistant.support;

import com.smartdock.assistant.engine.tools.ToolIdentity;

/**
 * 能力权限「三档人话开关」的统一口径（2026-12-16 设置与作用域 Q8/Q19）：
 * 只保留三档——成员可用 / 仅管理员 / 停用；存量 tool_gate 里的英文值
 * （off / member / admin）照旧存库，读时映射成人话标签，不迁移存量数据。
 *
 * <p><b>作用域优先级（Q19-1）</b>：租户「停用 / 仅管理员」三个作用域都生效；
 * 个人 / 团队·公司只取消成员/发布人/管理员这种角色档，平台内置能力默认全开，
 * 但不能越过租户的显式锁。业务菜单权限、关闭模块 DENY、危险写确认不在本类范围。</p>
 */
public final class ToolGateTiers {

    public static final String OFF = "off";
    public static final String MEMBER = "member";
    public static final String ADMIN = "admin";

    public static final String SCOPE_TENANT = "tenant";
    public static final String SCOPE_PERSONAL = "personal";
    public static final String SCOPE_TEAM = "team";
    public static final String SCOPE_COMPANY = "company";

    private ToolGateTiers() {
    }

    /**
     * 值域归一：兼容存量英文值与中文三档标签；非法值返回 null（读侧 fail-closed 按 off 处理，
     * 写侧拒绝保存）。
     */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        return switch (raw.trim()) {
            case "off", "停用" -> OFF;
            case "member", "成员可用" -> MEMBER;
            case "admin", "仅管理员" -> ADMIN;
            default -> null;
        };
    }

    /** 档位人话标签；空/未设置/非法返回空串（表示跟随平台默认，不制造「覆盖」概念）。 */
    public static String label(String raw) {
        String tier = normalize(raw);
        if (tier == null) {
            return "";
        }
        return switch (tier) {
            case OFF -> "停用";
            case ADMIN -> "仅管理员";
            default -> "成员可用";
        };
    }

    /** 个人 / 团队·公司作用域：跳过角色档，平台内置能力默认全开。 */
    public static boolean skipsRoleTier(String scope) {
        if (scope == null) {
            return false;
        }
        String s = scope.trim().toLowerCase();
        return SCOPE_PERSONAL.equals(s) || SCOPE_TEAM.equals(s) || SCOPE_COMPANY.equals(s);
    }

    /**
     * 带作用域的能力最低角色档（-1=停用，0=成员，2=管理员）。
     *
     * <p>个人/团队·公司：未显式设置 = 成员可用（忽略 builtin 角色档）；显式 off/admin 仍生效
     * （租户硬底线）。租户作用域：普通内置档按原「内置档 + 覆盖只升不降」语义，
     * 高危能力未覆盖时默认仅管理员（见四参重载）。</p>
     */
    public static int minRole(String scope, int builtinLevel, String override) {
        return minRole(scope, builtinLevel, override, false);
    }

    /**
     * 带作用域与风险档的能力最低角色档（-1=停用，0=成员，2=管理员）。
     *
     * <p><b>租户高危默认仅管理员（2026-12-16 一致性预审修正）</b>：{@code highRisk=true}
     * 且未保存覆盖时生效档=仅管理员；管理员显式保存「成员可用」后，成员即可用
     * （高危不能靠只升不降把内置 LEVEL_MEMBER 直接改成 ADMIN，否则管理页会 locked）。
     * 个人/团队·公司仍跳过角色档：未显式设置=成员可用，租户显式 off/admin 仍硬底线。</p>
     */
    public static int minRole(String scope, int builtinLevel, String override, boolean highRisk) {
        String tier = normalize(override);
        if (skipsRoleTier(scope)) {
            if (tier == null) {
                return ToolIdentity.LEVEL_MEMBER;
            }
            return switch (tier) {
                case OFF -> -1;
                case ADMIN -> ToolIdentity.LEVEL_ADMIN;
                default -> ToolIdentity.LEVEL_MEMBER;
            };
        }
        if (tier == null) {
            return highRisk ? Math.max(builtinLevel, ToolIdentity.LEVEL_ADMIN) : builtinLevel;
        }
        return switch (tier) {
            case OFF -> -1;
            case MEMBER -> highRisk
                ? ToolIdentity.LEVEL_MEMBER
                : Math.max(builtinLevel, ToolIdentity.LEVEL_MEMBER);
            case ADMIN -> Math.max(builtinLevel, ToolIdentity.LEVEL_ADMIN);
            default -> highRisk ? Math.max(builtinLevel, ToolIdentity.LEVEL_ADMIN) : builtinLevel;
        };
    }

    /** 当前角色在该作用域能否调用（按 {@link #minRole} 判定）。 */
    public static boolean allowed(String scope, int roleLevel, int builtinLevel, String override) {
        return allowed(scope, roleLevel, builtinLevel, override, false);
    }

    /** 带风险档的放行判定（租户高危默认仅管理员，显式成员可用后放行）。 */
    public static boolean allowed(String scope, int roleLevel, int builtinLevel, String override,
                                  boolean highRisk) {
        int min = minRole(scope, builtinLevel, override, highRisk);
        return min >= 0 && roleLevel >= min;
    }
}

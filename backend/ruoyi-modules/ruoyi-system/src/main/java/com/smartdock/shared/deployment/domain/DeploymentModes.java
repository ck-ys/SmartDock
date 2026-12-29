package com.smartdock.shared.deployment.domain;

/**
 * 部署形态的三个取值（sys_deployment.mode 的值域）。
 *
 * <p>形态只决定「展示与配置复杂度」，不决定「有没有安全底线」：登录、写操作确认、沙箱、审计在哪种形态下都保留。</p>
 *
 * @author smartdock
 */
public final class DeploymentModes {

    /** 单人：1 租户 / 1 人 */
    public static final String SOLO = "solo";

    /** 小团队：1 租户 / 多人，只分 owner 与 member 两级 */
    public static final String SHARED = "shared";

    /** 组织：多租户 / 多人，完整 RBAC */
    public static final String ORG = "org";

    /** Org 下除平台超管之外，能管平台配置的角色 key */
    public static final String PLATFORM_ADMIN_ROLE = "platform_admin";

    /** 小团队里「普通成员」那一级的角色 key：回退检查里只有它不算「owner 之外的角色」 */
    public static final String MEMBER_ROLE = "member";

    private DeploymentModes() {
    }

    public static boolean isKnown(String mode) {
        return SOLO.equals(mode) || SHARED.equals(mode) || ORG.equals(mode);
    }

    /** Solo / Shared 下「谁说了算」只看 owner_user_id，不从角色名或权限串推 */
    public static boolean isOwnerOnly(String mode) {
        return SOLO.equals(mode) || SHARED.equals(mode);
    }

    /** 由用户数 / 租户数推断的建议形态（新装预选 Solo；已初始化的库用这个给建议值） */
    public static String suggest(long tenantCount, long userCount) {
        if (tenantCount > 1) {
            return ORG;
        }
        return userCount > 1 ? DeploymentModes.SHARED : SOLO;
    }

    /** 三种形态的先后：Solo < Shared < Org。升级 = 往后走（随时可以），回退 = 往前走（要先过降级检查） */
    public static int rank(String mode) {
        return switch (mode == null ? "" : mode) {
            case SOLO -> 0;
            case SHARED -> 1;
            case ORG -> 2;
            default -> throw new IllegalArgumentException("未知的部署形态：" + mode);
        };
    }

    /** 往前走一级的目标：org → shared、shared → solo；solo 已经是最低一级，没有目标 */
    public static String previous(String mode) {
        return switch (mode == null ? "" : mode) {
            case SHARED -> SOLO;
            case ORG -> SHARED;
            default -> null;
        };
    }

    /** 从 from 改到 to 是不是回退（目标比现在低一级） */
    public static boolean isDowngrade(String from, String to) {
        return rank(to) < rank(from);
    }

    public static String label(String mode) {
        return switch (mode == null ? "" : mode) {
            case SOLO -> "单人部署";
            case SHARED -> "团队部署";
            case ORG -> "组织部署";
            default -> "未设置";
        };
    }
}

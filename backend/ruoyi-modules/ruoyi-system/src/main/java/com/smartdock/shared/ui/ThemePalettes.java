package com.smartdock.shared.ui;

/**
 * 外观色板（平台转向 Q4，2026-12-14）。
 *
 * <p>优先级写死：包默认 → 租户默认 → 用户选择（用户胜）。包默认 = 暖纸 {@link #WARM}；
 * 租户默认放在参数配置 {@code ui.theme.palette}（sys_config，按租户隔离）；
 * 用户选择落在 sys_user.theme_palette，空 = 跟随租户默认。</p>
 *
 * <p>取值只有 warm / cool 两个。认不出的值一律当「没配」处理，不抛异常——
 * 配置写错时退回上一级，别把人锁在坏样式里。</p>
 */
public final class ThemePalettes {

    /** 暖纸（包默认） */
    public static final String WARM = "warm";

    /** 冷灰（升级前的老观感） */
    public static final String COOL = "cool";

    /** 租户默认色板的配置键（参数配置页按租户维护） */
    public static final String TENANT_CONFIG_KEY = "ui.theme.palette";

    private ThemePalettes() {
    }

    /**
     * 认得出的色板返回原值，空 / 认不出返回 null（表示「没选」）。
     */
    public static String normalize(String palette) {
        if (palette == null) {
            return null;
        }
        String value = palette.trim();
        if (WARM.equals(value)) {
            return WARM;
        }
        if (COOL.equals(value)) {
            return COOL;
        }
        return null;
    }

    /**
     * 生效值：用户选择 → 租户默认 → 包默认暖纸。
     */
    public static String effective(String userChoice, String tenantDefault) {
        String user = normalize(userChoice);
        if (user != null) {
            return user;
        }
        String tenant = normalize(tenantDefault);
        return tenant != null ? tenant : WARM;
    }
}

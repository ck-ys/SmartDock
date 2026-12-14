package com.smartdock.shared.ui;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 外观色板优先级（平台转向 Q4）：包默认暖纸 → 租户默认 → 用户选择（用户胜）。
 *
 * <p>纯函数单测，不碰库；重点是「认不出的值当没配」这条——配置写错时不能把人锁在坏样式里。</p>
 */
@Tag("local")
class ThemePalettesTest {

    @Test
    void normalizeOnlyAcceptsTwoValuesAndTreatsEverythingElseAsNotChosen() {
        assertEquals("warm", ThemePalettes.normalize("warm"));
        assertEquals("warm", ThemePalettes.normalize("  warm "));
        assertEquals("cool", ThemePalettes.normalize("cool"));
        assertNull(ThemePalettes.normalize(null));
        assertNull(ThemePalettes.normalize(""));
        assertNull(ThemePalettes.normalize("blue"));
        assertNull(ThemePalettes.normalize("WARM"));
    }

    @Test
    void effectivePrefersUserThenTenantThenPackageDefault() {
        assertEquals("cool", ThemePalettes.effective("cool", "warm"));
        assertEquals("warm", ThemePalettes.effective("warm", "cool"));
        assertEquals("cool", ThemePalettes.effective(null, "cool"));
        assertEquals("cool", ThemePalettes.effective("blue", "cool"));
        assertEquals("warm", ThemePalettes.effective(null, null));
        assertEquals("warm", ThemePalettes.effective("", ""));
    }
}

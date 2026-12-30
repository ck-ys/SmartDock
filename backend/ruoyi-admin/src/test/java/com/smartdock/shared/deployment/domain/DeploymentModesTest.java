package com.smartdock.shared.deployment.domain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 部署形态的三个取值与推断规则。
 *
 * @author smartdock
 */
@Tag("local")
class DeploymentModesTest {

    @Test
    void 值只有三种() {
        assertTrue(DeploymentModes.isKnown("solo"));
        assertTrue(DeploymentModes.isKnown("shared"));
        assertTrue(DeploymentModes.isKnown("org"));
        assertFalse(DeploymentModes.isKnown("team"));
        assertFalse(DeploymentModes.isKnown(null));
        assertFalse(DeploymentModes.isKnown(""));
    }

    @Test
    void 单人和小团队_只有owner说了算_组织走角色() {
        assertTrue(DeploymentModes.isOwnerOnly("solo"));
        assertTrue(DeploymentModes.isOwnerOnly("shared"));
        assertFalse(DeploymentModes.isOwnerOnly("org"));
        assertFalse(DeploymentModes.isOwnerOnly(null));
        assertFalse(DeploymentModes.isOwnerOnly("bogus"), "不认识的形态不能当成「owner 说了算」");
    }

    @Test
    void 由租户数和人数推断_多租户优先判成组织() {
        assertEquals("solo", DeploymentModes.suggest(1, 1), "新装预选单人");
        assertEquals("shared", DeploymentModes.suggest(1, 2));
        assertEquals("shared", DeploymentModes.suggest(1, 30));
        assertEquals("org", DeploymentModes.suggest(2, 1), "有第二个租户就已经是组织");
        assertEquals("org", DeploymentModes.suggest(2, 40));
        assertEquals("solo", DeploymentModes.suggest(0, 0), "全新空库：首启向导预选单人");
    }

    @Test
    void 显示名() {
        assertEquals("单人部署", DeploymentModes.label("solo"));
        assertEquals("团队部署", DeploymentModes.label("shared"));
        assertEquals("组织部署", DeploymentModes.label("org"));
        assertEquals("未设置", DeploymentModes.label(null));
        assertEquals("未设置", DeploymentModes.label("bogus"));
    }

    @Test
    void 回退目标只有上一级_单人没有() {
        assertEquals("shared", DeploymentModes.previous("org"));
        assertEquals("solo", DeploymentModes.previous("shared"));
        assertNull(DeploymentModes.previous("solo"));
    }

    @Test
    void 往前走才是降级_同级和往后走都不是() {
        assertTrue(DeploymentModes.isDowngrade("org", "shared"));
        assertTrue(DeploymentModes.isDowngrade("org", "solo"), "跨两级也是降级，服务层另外挡「只能回一级」");
        assertTrue(DeploymentModes.isDowngrade("shared", "solo"));
        assertFalse(DeploymentModes.isDowngrade("shared", "org"));
        assertFalse(DeploymentModes.isDowngrade("shared", "shared"));
        assertFalse(DeploymentModes.isDowngrade("solo", "org"));
    }

    @Test
    void 先后顺序_单人在前小团队居中组织在后_不认识的不能排() {
        assertTrue(DeploymentModes.rank("solo") < DeploymentModes.rank("shared"));
        assertTrue(DeploymentModes.rank("shared") < DeploymentModes.rank("org"));
        assertThrows(IllegalArgumentException.class, () -> DeploymentModes.rank("bogus"));
        assertThrows(IllegalArgumentException.class, () -> DeploymentModes.rank(null));
    }
}

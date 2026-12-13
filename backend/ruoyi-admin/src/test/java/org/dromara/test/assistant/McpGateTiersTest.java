package org.dromara.test.assistant;

import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.support.McpGateTiers;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 平台转向 B2（2026-12-14）：MCP 默认档 owner-only。
 *
 * <p>外部服务 = 高风险：未配置时默认 admin（仅 owner / 管理员），成员要用必须显式配 member。
 * 本用例钉住挂载判定与矩阵/清单页共用的同一函数，防止三处再漂回「未配=全员」。</p>
 */
@Tag("local")
class McpGateTiersTest {

    @Test
    void 未配置时默认档是管理员且成员不可用() {
        assertEquals(McpGateTiers.ADMIN, McpGateTiers.effectiveTier(null), "null=默认档");
        assertEquals(McpGateTiers.ADMIN, McpGateTiers.effectiveTier("  "), "空白=默认档");
        assertEquals(McpGateTiers.ADMIN, McpGateTiers.effectiveTier("bogus"), "值域外按默认档（收紧）");
        assertFalse(McpGateTiers.allows(ToolIdentity.LEVEL_MEMBER, null), "未配 + 成员 → 不挂载");
        assertFalse(McpGateTiers.allows(ToolIdentity.LEVEL_PUBLISHER, null), "未配 + 发布人 → 不挂载");
        assertTrue(McpGateTiers.allows(ToolIdentity.LEVEL_ADMIN, null), "未配 + 管理员 → 挂载");
        assertEquals(ToolIdentity.LEVEL_ADMIN, McpGateTiers.minRole(null), "矩阵页未配服务生效档显示 admin");
    }

    @Test
    void 显式member后成员可用且off谁都不行() {
        assertTrue(McpGateTiers.allows(ToolIdentity.LEVEL_MEMBER, McpGateTiers.MEMBER), "显式 member → 成员可用");
        assertTrue(McpGateTiers.allows(ToolIdentity.LEVEL_ADMIN, McpGateTiers.MEMBER));
        assertFalse(McpGateTiers.allows(ToolIdentity.LEVEL_MEMBER, McpGateTiers.OFF), "off → 成员不可用");
        assertFalse(McpGateTiers.allows(ToolIdentity.LEVEL_ADMIN, McpGateTiers.OFF), "off → 管理员也不可用");
        assertEquals(-1, McpGateTiers.minRole(McpGateTiers.OFF));
        assertEquals(ToolIdentity.LEVEL_MEMBER, McpGateTiers.minRole(McpGateTiers.MEMBER));
    }
}

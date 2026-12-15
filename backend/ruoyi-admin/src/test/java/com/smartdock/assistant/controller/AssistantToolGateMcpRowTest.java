package com.smartdock.assistant.controller;

import com.smartdock.assistant.domain.model.McpServer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 权限矩阵页里「外部服务」那一行的档位，必须和挂载处、成员清单用同一把尺子（{@code McpGateTiers}）。
 *
 * <p>平台转向主审回修（2026-12-14）：B2 把「没配过 = 谁能用」从成员收紧成仅管理员，
 * 挂载处和成员清单都改了，矩阵页这一行还留着老写法「没配 = 成员」。活体实测：同一个外部服务，
 * 成员清单写「管理员限定」，矩阵页写「成员及以上」，顶部还提示「高危能力对全员开放」——
 * owner 照着矩阵页理解，会以为成员已经能用了。计划门禁 13：矩阵页显示与实际挂载一致。</p>
 *
 * @author smartdock
 */
@Tag("local")
class AssistantToolGateMcpRowTest {

    private static McpServer server(String name) {
        McpServer s = new McpServer();
        s.setServerName(name);
        s.setDisplayName("外部服务 " + name);
        s.setTransportType("SSE");
        s.setReadOnly("1");
        s.setEnabled("1");
        return s;
    }

    @Test
    void 没配过的外部服务_矩阵页按仅管理员显示_与挂载处和成员清单一致() {
        AssistantToolGateController.ToolGateRow row = AssistantToolGateController.mcpRow(server("crm"), Map.of());

        assertThat(row.toolNames()).containsExactly("mcp:crm");
        assertThat(row.builtinLevel()).isEqualTo(2);
        assertThat(row.effective()).isEqualTo(2);
        assertThat(row.override()).isNull();
        assertThat(row.category()).isEqualTo("外部工具");
        assertThat(row.riskLevel()).isEqualTo("high");
    }

    @Test
    void 租户配置被手工改坏时_按收紧方向落回仅管理员() {
        AssistantToolGateController.ToolGateRow row =
            AssistantToolGateController.mcpRow(server("crm"), Map.of("mcp:crm", "everyone"));

        assertThat(row.effective()).isEqualTo(2);
    }

    @Test
    void 显式配置的三档照常生效() {
        assertThat(AssistantToolGateController.mcpRow(server("crm"), Map.of("mcp:crm", "member")).effective()).isZero();
        assertThat(AssistantToolGateController.mcpRow(server("crm"), Map.of("mcp:crm", "admin")).effective()).isEqualTo(2);
        AssistantToolGateController.ToolGateRow off =
            AssistantToolGateController.mcpRow(server("crm"), Map.of("mcp:crm", "off"));
        assertThat(off.effective()).isEqualTo(-1);
        assertThat(off.override()).isEqualTo("off");
    }

    @Test
    void 矩阵页的档位与挂载处的判定逐档对得上() {
        McpServer s = server("crm");
        for (String override : new String[] {null, "", "off", "member", "admin", "everyone"}) {
            Map<String, String> gate = override == null ? Map.of() : Map.of("mcp:crm", override);
            int shown = AssistantToolGateController.mcpRow(s, gate).effective();
            int mounted = com.smartdock.assistant.support.McpGateTiers.minRole(override);
            assertThat(shown)
                .as("覆盖档「%s」时：矩阵页显示 %s，挂载处按 %s 判", override, shown, mounted)
                .isEqualTo(mounted);
        }
    }
}

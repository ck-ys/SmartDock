package com.smartdock.assistant.controller;

import com.smartdock.assistant.domain.model.McpServer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 成员可见清单里「哪些外部服务要列出来」，必须和挂载处考虑的是同一批行。
 *
 * <p>平台转向主审回修（2026-12-14，活体实测）：挂载处用的是「全平台启用的行」按本租户的档位判，
 * 清单却把非超管收窄成「只看本租户的行」。外部服务又恒存在平台租户（000000）名下，
 * 于是别的租户的管理员对话里挂上了平台配的服务，清单里却一个都没有——显示 ≠ 挂载。
 * 收窄（2026-11-26）要防的是「别家租户自己的行露出来」，那部分照旧；平台级的行（000000、没写租户的历史行）放回来。</p>
 *
 * @author smartdock
 */
@Tag("local")
class AssistantMcpMemberListVisibilityTest {

    private static McpServer row(String tenantId) {
        McpServer s = new McpServer();
        s.setServerName("crm");
        s.setTenantId(tenantId);
        return s;
    }

    @Test
    void 别的租户的成员_看得到平台配的外部服务_因为挂载处会考虑它() {
        assertThat(AssistantMcpController.listedFor(row("000000"), "066073", false)).isTrue();
        assertThat(AssistantMcpController.listedFor(row(null), "066073", false)).isTrue();
    }

    @Test
    void 别家租户自己的行_照旧不露() {
        assertThat(AssistantMcpController.listedFor(row("979000"), "066073", false)).isFalse();
        assertThat(AssistantMcpController.listedFor(row("979000"), "000000", false)).isFalse();
    }

    @Test
    void 自己租户的行看得到_拿不到租户时什么都不放行() {
        assertThat(AssistantMcpController.listedFor(row("066073"), "066073", false)).isTrue();
        assertThat(AssistantMcpController.listedFor(row("000000"), null, false)).isFalse();
        assertThat(AssistantMcpController.listedFor(row(null), "", false)).isFalse();
    }

    @Test
    void 超管全看() {
        assertThat(AssistantMcpController.listedFor(row("979000"), "000000", true)).isTrue();
        assertThat(AssistantMcpController.listedFor(row(null), null, true)).isTrue();
    }
}

package com.smartdock.assistant.support;

import com.smartdock.assistant.engine.core.ToolRegistry;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.infrastructure.ToolCatalogGatewayImpl;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q8/Q19 能力权限三档 + 作用域优先级 + 高危默认仅管理员（2026-12-16 一致性预审修正）。
 */
@Tag("local")
class ToolGateTiersHighRiskTest {

    private static ToolRegistry.ToolSpec specOf(String toolName) {
        return ToolRegistry.SPECS.stream()
            .filter(s -> s.toolNames().contains(toolName))
            .findFirst().orElseThrow();
    }

    @Test
    void 存量值与中文三档归一及标签映射() {
        assertThat(ToolGateTiers.normalize("off")).isEqualTo("off");
        assertThat(ToolGateTiers.normalize("停用")).isEqualTo("off");
        assertThat(ToolGateTiers.normalize("member")).isEqualTo("member");
        assertThat(ToolGateTiers.normalize("成员可用")).isEqualTo("member");
        assertThat(ToolGateTiers.normalize("admin")).isEqualTo("admin");
        assertThat(ToolGateTiers.normalize("仅管理员")).isEqualTo("admin");
        assertThat(ToolGateTiers.normalize("bad")).isNull();
        assertThat(ToolGateTiers.label("off")).isEqualTo("停用");
        assertThat(ToolGateTiers.label("member")).isEqualTo("成员可用");
        assertThat(ToolGateTiers.label("admin")).isEqualTo("仅管理员");
        assertThat(ToolGateTiers.label("bad")).isEmpty();
    }

    @Test
    void 租户作用域高危能力未覆盖默认仅管理员_显式成员可用可降档() {
        assertThat(ToolGateTiers.minRole("tenant", ToolIdentity.LEVEL_MEMBER, null, true))
            .isEqualTo(ToolIdentity.LEVEL_ADMIN);
        assertThat(ToolGateTiers.minRole("tenant", ToolIdentity.LEVEL_MEMBER, "member", true))
            .isEqualTo(ToolIdentity.LEVEL_MEMBER);
        assertThat(ToolGateTiers.minRole("tenant", ToolIdentity.LEVEL_MEMBER, "admin", true))
            .isEqualTo(ToolIdentity.LEVEL_ADMIN);
        assertThat(ToolGateTiers.minRole("tenant", ToolIdentity.LEVEL_MEMBER, "off", true))
            .isEqualTo(-1);
        // 非高危保持旧语义：未覆盖=内置成员档
        assertThat(ToolGateTiers.minRole("tenant", ToolIdentity.LEVEL_MEMBER, null, false))
            .isEqualTo(ToolIdentity.LEVEL_MEMBER);
    }

    @Test
    void 个人与团队公司作用域跳过角色档_但租户显式停用仅管理员仍是硬底线() {
        for (String scope : new String[]{"personal", "team", "company"}) {
            assertThat(ToolGateTiers.minRole(scope, ToolIdentity.LEVEL_ADMIN, null, true))
                .as(scope + " 无限状态跳过角色档")
                .isEqualTo(ToolIdentity.LEVEL_MEMBER);
            assertThat(ToolGateTiers.minRole(scope, ToolIdentity.LEVEL_ADMIN, "off", true))
                .as(scope + " 租户停用硬底线")
                .isEqualTo(-1);
            assertThat(ToolGateTiers.minRole(scope, ToolIdentity.LEVEL_MEMBER, "admin", true))
                .as(scope + " 租户仅管理员硬底线")
                .isEqualTo(ToolIdentity.LEVEL_ADMIN);
        }
    }

    @Test
    public void 注册表高危工具生效档与覆盖联动() {
        ToolRegistry.ToolSpec search = specOf("web_search");
        ToolRegistry.ToolSpec execute = specOf("execute");
        assertThat(ToolRegistry.effectiveMinRole(search, Map.of())).isEqualTo(ToolIdentity.LEVEL_ADMIN);
        assertThat(ToolRegistry.effectiveMinRole(execute, Map.of())).isEqualTo(ToolIdentity.LEVEL_ADMIN);
        assertThat(ToolRegistry.effectiveMinRole(search, Map.of("web_search", "member")))
            .isEqualTo(ToolIdentity.LEVEL_MEMBER);
        assertThat(ToolRegistry.effectiveMinRole(execute, Map.of("execute", "off"))).isEqualTo(-1);
        // 非高危工具空闸仍为成员档
        assertThat(ToolRegistry.effectiveMinRole(specOf("read_file"), Map.of()))
            .isEqualTo(ToolIdentity.LEVEL_MEMBER);
        // 作用域版：个人/团队·公司跳过角色档；租户显式锁仍生效
        assertThat(ToolRegistry.effectiveMinRoleForScope(search, Map.of(), "personal"))
            .isEqualTo(ToolIdentity.LEVEL_MEMBER);
        assertThat(ToolRegistry.effectiveMinRoleForScope(search, Map.of("web_search", "admin"), "personal"))
            .isEqualTo(ToolIdentity.LEVEL_ADMIN);
        assertThat(ToolRegistry.effectiveMinRoleForScope(search, Map.of("web_search", "off"), "company"))
            .isEqualTo(-1);
        assertThat(ToolRegistry.effectiveMinRoleForScope(search, Map.of(), "tenant"))
            .isEqualTo(ToolIdentity.LEVEL_ADMIN);
    }

    @Test
    void 工具目录网关与全景使用同一生效档_高危默认仅管理员() {
        ToolCatalogGatewayImpl gateway = new ToolCatalogGatewayImpl(null, null, null, null, null);
        var tools = gateway.platformTools(Map.of());
        var search = tools.stream().filter(t -> "web_search".equals(t.key())).findFirst().orElseThrow();
        assertThat(search.effective()).isEqualTo(ToolIdentity.LEVEL_ADMIN);
        var memberOverride = gateway.platformTools(Map.of("web_search", "member"));
        assertThat(memberOverride.stream().filter(t -> "web_search".equals(t.key())).findFirst().orElseThrow().effective())
            .isEqualTo(ToolIdentity.LEVEL_MEMBER);
        var read = tools.stream().filter(t -> "read_file".equals(t.key())).findFirst().orElseThrow();
        assertThat(read.effective()).isEqualTo(ToolIdentity.LEVEL_MEMBER);
        // 运行时 registerAll(scope=tenant) 与目录/全景对每一条工具、每一种覆盖算出的档位必须逐项相等
        for (ToolRegistry.ToolSpec spec : ToolRegistry.SPECS) {
            String name = spec.toolNames().iterator().next();
            for (String override : new String[]{null, "member", "admin", "off", "bad"}) {
                Map<String, String> gate = override == null ? Map.of() : Map.of(name, override);
                assertThat(ToolRegistry.effectiveMinRoleForScope(spec, gate, "tenant"))
                    .as("工具 %s 覆盖 %s 运行时/目录同档", name, override)
                    .isEqualTo(ToolRegistry.effectiveMinRole(spec, gate));
            }
        }
    }
}

package org.dromara.test.assistant;

import com.smartdock.assistant.engine.core.BizToolAgentAdapter;
import com.smartdock.assistant.engine.core.ProviderToolRegistry;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.spi.BizToolProvider;
import com.smartdock.assistant.spi.BizToolResult;
import com.smartdock.assistant.spi.BizToolSpec;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.Toolkit;
import org.dromara.common.core.domain.model.LoginUser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 平台转向 B2（2026-12-14）：助手业务工具的两层模块闸。
 *
 * <ul>
 *   <li>注册闸（计划 §3.4.3 第一层）：模块关闭 → provider 整组不注册 + 工具名登记 DENY；</li>
 *   <li>执行闸（第二层）：装配时模块开、执行前关 → provider.execute 零调用，
 *       走的是 HITL 确认后同一个执行入口（{@code callAsync}）；</li>
 *   <li>fail-closed：模块状态读不出来 / 租户为空 → 按关闭；</li>
 *   <li>回归红线：五个模块全开时工具集合与改动前完全一致。</li>
 * </ul>
 */
@Tag("local")
class BizToolModuleGateTest {

    private static final String TENANT = "t-b2";

    @BeforeAll
    static void swapSerializer() {
        // 与 BizToolAgentAdapterProgressTest 同款纪律：JsonUtils 静态依赖 Spring 上下文，纯单测换原生 Jackson
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        BizToolAgentAdapter.serializer = o -> {
            try {
                return mapper.writeValueAsString(o);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };
    }

    @AfterAll
    static void restoreSerializer() {
        BizToolAgentAdapter.serializer = org.dromara.common.json.utils.JsonUtils::toJsonString;
    }

    private static final List<BizToolSpec> PROFILE_TOOLS = List.of(
        BizToolSpec.readOnly("profile_query_subject", "查画像", "测试"),
        BizToolSpec.readOnly("profile_segment_members", "圈人", "测试"),
        BizToolSpec.readOnly("profile_segment_overview", "分群概况", "测试"),
        BizToolSpec.readOnly("profile_review_overview", "复核概况", "测试"));

    private static final List<BizToolSpec> ANALYTICS_TOOLS = List.of(
        BizToolSpec.readOnly("analytics_overview", "数据总览", "测试"),
        BizToolSpec.readOnly("analytics_trend", "趋势", "测试"),
        BizToolSpec.readOnly("analytics_funnel", "漏斗", "测试"),
        BizToolSpec.readOnly("analytics_retention", "留存", "测试"),
        BizToolSpec.readOnly("analytics_paths", "页面路径", "测试"),
        BizToolSpec.readOnly("analytics_custom", "自定义组查", "测试"));

    private static final List<BizToolSpec> MISSION_TOOLS = List.of(
        BizToolSpec.readOnly("query_tasks", "查询任务", "测试"),
        BizToolSpec.readOnly("query_my_todos", "我的待办", "测试"),
        readOnlyPublisher("query_submissions", "待审列表"),
        writePublisher("create_task", "建任务"));

    private static BizToolSpec readOnlyPublisher(String name, String displayName) {
        BizToolSpec spec = BizToolSpec.readOnly(name, displayName, "测试");
        spec.setMinRoleLevel(ToolIdentity.LEVEL_PUBLISHER);
        spec.setRequiredPermission("smartdock:audit:audit");
        return spec;
    }

    private static BizToolSpec writePublisher(String name, String displayName) {
        BizToolSpec spec = BizToolSpec.write(name, displayName, "测试", "确认建任务吗");
        spec.setMinRoleLevel(ToolIdentity.LEVEL_PUBLISHER);
        spec.setRequiredPermission("smartdock:task:add");
        return spec;
    }

    private static BizToolProvider provider(String namespace, String moduleKey, List<BizToolSpec> tools) {
        BizToolProvider provider = mock(BizToolProvider.class);
        when(provider.namespace()).thenReturn(namespace);
        when(provider.moduleKey()).thenReturn(moduleKey);
        when(provider.tools()).thenReturn(tools);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static ProviderToolRegistry registryOf(BizToolProvider... providers) {
        ObjectProvider<BizToolProvider> objectProvider = mock(ObjectProvider.class);
        when(objectProvider.stream()).thenReturn(Stream.of(providers));
        return new ProviderToolRegistry(objectProvider);
    }

    @SuppressWarnings("unchecked")
    private static ProviderToolRegistry registryOf(ModuleGate gate, BizToolProvider... providers) {
        ObjectProvider<BizToolProvider> objectProvider = mock(ObjectProvider.class);
        when(objectProvider.stream()).thenReturn(Stream.of(providers));
        return new ProviderToolRegistry(objectProvider, gate);
    }

    private static ToolIdentity adminIdentity(String tenantId) {
        LoginUser user = new LoginUser();
        user.setUserId(1L);
        user.setTenantId(tenantId);
        user.setMenuPermission(Set.of("*:*:*"));
        user.setRolePermission(Set.of("admin"));
        return new ToolIdentity(1L, tenantId, ToolIdentity.LEVEL_ADMIN, user);
    }

    private static Set<String> names(List<BizToolSpec> specs) {
        Set<String> out = new LinkedHashSet<>();
        for (BizToolSpec spec : specs) {
            out.add(spec.getName());
        }
        return out;
    }

    private static String textOf(ToolResultBlock block) {
        StringBuilder sb = new StringBuilder();
        if (block != null && block.getOutput() != null) {
            block.getOutput().forEach(b -> {
                if (b instanceof TextBlock text && text.getText() != null) {
                    sb.append(text.getText()).append(' ');
                }
            });
        }
        return sb.toString();
    }

    // ===== 注册闸 =====

    @Test
    void 画像模块关闭时画像与分析十个工具不注册且任务四个工具仍在() {
        ModuleGate gate = mock(ModuleGate.class);
        when(gate.isEnabled(TENANT, "profile")).thenReturn(false);
        when(gate.isEnabled(TENANT, "mission")).thenReturn(true);
        ProviderToolRegistry registry = registryOf(gate,
            provider("profile", "profile", PROFILE_TOOLS),
            provider("analytics", "profile", ANALYTICS_TOOLS),
            provider("dcs", "mission", MISSION_TOOLS));
        ToolIdentity identity = adminIdentity(TENANT);

        PermissionContextState.Builder pb = PermissionContextState.builder();
        Set<String> registered = registry.registerProviders(new Toolkit(), identity, "thread-1", pb);

        assertEquals(names(MISSION_TOOLS), registered, "画像关：只剩任务四个工具");
        assertEquals(Set.of("query_tasks", "query_my_todos", "query_submissions"),
            registry.readOnlyToolNames(identity), "只读面同步收窄（任务侧三个只读仍在）");
        assertEquals(Set.of("create_task"),
            registry.auditScope(identity, "thread-1", null).writeTools(), "写类审计面同步收窄");
        // 关闭模块的 10 个工具名登记 DENY（最高优先级），旧会话残留上下文也调不动
        Set<String> denied = new HashSet<>();
        for (List<PermissionRule> rules : pb.build().getDenyRules().values()) {
            for (PermissionRule rule : rules) {
                if (rule.behavior() == PermissionBehavior.DENY) {
                    denied.add(rule.toolName());
                }
            }
        }
        Set<String> expectedDenied = new HashSet<>(names(PROFILE_TOOLS));
        expectedDenied.addAll(names(ANALYTICS_TOOLS));
        assertEquals(expectedDenied, denied, "关闭模块的十个工具名必须全部有 DENY 规则");
    }

    @Test
    void 五个模块全开时工具集合与改动前完全一致() {
        ModuleGate gate = mock(ModuleGate.class);
        when(gate.isEnabled(anyString(), anyString())).thenReturn(true);
        ProviderToolRegistry registry = registryOf(gate,
            provider("profile", "profile", PROFILE_TOOLS),
            provider("analytics", "profile", ANALYTICS_TOOLS),
            provider("dcs", "mission", MISSION_TOOLS));
        ToolIdentity identity = adminIdentity(TENANT);

        PermissionContextState.Builder pb = PermissionContextState.builder();
        Set<String> registered = registry.registerProviders(new Toolkit(), identity, "thread-1", pb);

        Set<String> expected = new LinkedHashSet<>();
        expected.addAll(names(PROFILE_TOOLS));
        expected.addAll(names(ANALYTICS_TOOLS));
        expected.addAll(names(MISSION_TOOLS));
        assertEquals(expected, registered, "全开=改动前的 14 个工具");
        assertTrue(pb.build().getDenyRules().isEmpty(), "全开不得登记任何 DENY 规则");
    }

    @Test
    void 模块状态读不出来时按关闭处理整组不注册() {
        ModuleGate gate = mock(ModuleGate.class);
        when(gate.isEnabled(TENANT, "profile"))
            .thenThrow(new ModuleGateException("读状态失败", new RuntimeException("db down")));
        when(gate.isEnabled(TENANT, "mission")).thenReturn(true);
        ProviderToolRegistry registry = registryOf(gate,
            provider("profile", "profile", PROFILE_TOOLS),
            provider("analytics", "profile", ANALYTICS_TOOLS),
            provider("dcs", "mission", MISSION_TOOLS));

        Set<String> registered = registry.registerProviders(new Toolkit(), adminIdentity(TENANT),
            "thread-1", PermissionContextState.builder());

        assertEquals(names(MISSION_TOOLS), registered, "读不出来=fail-closed，画像两 provider 全部跳过");
    }

    @Test
    void 租户为空时模块工具按关闭处理() {
        ModuleGate gate = mock(ModuleGate.class);
        ProviderToolRegistry registry = registryOf(gate,
            provider("profile", "profile", PROFILE_TOOLS),
            provider("analytics", "profile", ANALYTICS_TOOLS),
            provider("dcs", "mission", MISSION_TOOLS));

        Set<String> registered = registry.registerProviders(new Toolkit(), adminIdentity(null),
            "thread-1", PermissionContextState.builder());

        assertTrue(registered.isEmpty(), "无租户上下文=全部模块工具关闭");
        verifyNoInteractions(gate);
    }

    // ===== 执行闸（第二层，含 HITL 恢复落点） =====

    @Test
    void 装配时模块开执行前关则provider零调用且返回模块已关闭() {
        BizToolSpec spec = BizToolSpec.readOnly("query_tasks", "查询任务", "测试");
        BizToolProvider provider = provider("dcs", "mission", List.of(spec));
        ModuleGate gate = mock(ModuleGate.class);
        when(gate.isEnabled(TENANT, "mission")).thenReturn(true);
        BizToolAgentAdapter adapter = new BizToolAgentAdapter(provider, spec, adminIdentity(TENANT),
            "thread-1", null, gate);
        // 装配完成（工具在牌面上）之后模块被关
        when(gate.isEnabled(TENANT, "mission")).thenReturn(false);

        ToolResultBlock result = adapter.doExecute(Map.of());

        verify(provider, never()).execute(any());
        String text = textOf(result);
        assertTrue(text.contains("模块") && text.contains("mission"),
            "返回人话失败且带模块 key，实际=" + text);
    }

    @Test
    void 确认卡挂起后模块关闭则HITL恢复路径同样被拒() {
        BizToolSpec spec = BizToolSpec.write("create_task", "建任务", "测试", "确认建任务吗");
        BizToolProvider provider = provider("dcs", "mission", List.of(spec));
        ModuleGate gate = mock(ModuleGate.class);
        when(gate.isEnabled(TENANT, "mission")).thenReturn(true);
        BizToolAgentAdapter adapter = new BizToolAgentAdapter(provider, spec, adminIdentity(TENANT),
            "thread-1", null, gate);
        // 挂起期间模块被关；用户点确认后框架走 callAsync → doExecute 同一入口
        when(gate.isEnabled(TENANT, "mission")).thenReturn(false);

        ToolResultBlock result = adapter.callAsync(ToolCallParam.builder().input(Map.of()).build()).block();

        verify(provider, never()).execute(any());
        assertTrue(textOf(result).contains("模块"), "确认后的执行必须被模块闸拒掉，实际=" + textOf(result));
    }

    @Test
    void 无闸旧构造仍放行且执行闸只对非空模块key生效() {
        BizToolSpec coreSpec = BizToolSpec.readOnly("core_tool", "核心工具", "测试");
        BizToolProvider core = provider("core", "", List.of(coreSpec));
        when(core.execute(any())).thenReturn(BizToolResult.ok(Map.of("ok", true)));
        BizToolAgentAdapter adapter = new BizToolAgentAdapter(core, coreSpec, adminIdentity(null),
            "thread-1", null, null);

        adapter.doExecute(Map.of());

        verify(core).execute(any());
    }

    // ===== 源码守卫：注册链不许走回无闸构造 =====

    @Test
    void ProviderToolRegistry每一处适配器构造都必须带模块闸() throws Exception {
        Path source = backendRoot().resolve(
            "ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/ProviderToolRegistry.java");
        assertTrue(Files.isRegularFile(source), "找不到注册器源码：" + source);
        String content = Files.readString(source, StandardCharsets.UTF_8);
        int hits = 0;
        int from = 0;
        while (true) {
            int idx = content.indexOf("new BizToolAgentAdapter(", from);
            if (idx < 0) {
                break;
            }
            hits++;
            String window = content.substring(idx, Math.min(content.length(), idx + 400));
            assertTrue(window.contains("moduleGate"),
                "注册链出现无闸适配器构造（生产会 fail-open）：" + window);
            from = idx + 1;
        }
        assertTrue(hits > 0, "源码里没找到任何适配器构造，守卫扫描面失效");
    }

    private static Path backendRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ruoyi-modules")) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根目录");
    }
}

package com.smartdock.assistant.engine.core;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 专家「仅只读」工具清单与工厂装配接线（专家模式一期，2026-12-22 收紧）。
 *
 * <p>背景：表单选「仅只读」的专家，快照里 toolsMode=readonly，但装配策略只认 custom，
 * readonly 落进「其它模式原样保留」= 全部工具。这里钉两件事：① 只读清单的口径
 * （与租户「只读模式」保留的是同一份：读文件三件 + 读技能正文 + 业务侧只读工具）；
 * ② 工厂装配处必须把这份清单传给装配策略（装配在整条建会话链路里，单测进不去，用源码守卫）。</p>
 *
 * <p>2026-12-22 再收紧（数据面审查席）：原先按「元数据风险档 = low」取，里面混着会落库的工具
 * （todo_write 写待办、report_blocked_capability 写能力缺口、memory_read 更新最后使用时间）。
 * 全站只留一个「只读」的意思。</p>
 */
@Tag("local")
class AssistantAgentFactoryExpertToolsTest {

    @Test
    void 只读清单_与租户只读模式同一份_读文件三件加读技能正文() {
        Set<String> names = AssistantAgentFactory.expertReadOnlyToolNames(Set.of());

        assertThat(names).containsExactlyInAnyOrder("read_file", "grep_files", "glob_files",
            "view_skill", "load_skill_through_path", "knowledge_search");
    }

    @Test
    void 只读清单_会落库或改变会话状态的低风险工具一个都不在() {
        Set<String> names = AssistantAgentFactory.expertReadOnlyToolNames(Set.of());

        assertThat(names).doesNotContain("todo_write", "report_blocked_capability", "memory_read",
            "ask_user", "submit_plan", "read_attachment", "list_files", "wait_subagents", "job_output",
            "search_skill_library");
    }

    @Test
    void 只读清单_写类执行类出网类派活类落数据类一个都不在() {
        Set<String> names = AssistantAgentFactory.expertReadOnlyToolNames(Set.of());

        assertThat(names).doesNotContain("write_file", "edit_file", "execute", "web_search",
            "dispatch_subagent", "doc_toolbox", "convert_document", "save_memory");
    }

    @Test
    void 只读清单_并入业务侧只读工具_null安全_返回值不可修改() {
        Set<String> withProvider = AssistantAgentFactory.expertReadOnlyToolNames(List.of("biz_query", "read_file"));

        assertThat(withProvider).contains("biz_query", "read_file");
        assertThat(AssistantAgentFactory.expertReadOnlyToolNames(null)).doesNotContain("biz_query");
        assertThatThrownBy(() -> withProvider.add("execute"))
            .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void 端到端口径_清单里的平台工具都在注册名册内() {
        // 清单是写死的静态白名单（PLATFORM_READ_ONLY_TOOLS），不取自元数据表——元数据表的 low 档
        // 是给「一键推荐」用的，里面混着会落库的工具（todo_write / report_blocked_capability / memory_read 等），
        // 不能当「只读」用；名册是运行期真正会注册的名字，这里守白名单里的名字都在名册里
        Set<String> platform = new HashSet<>(AssistantAgentFactory.expertReadOnlyToolNames(Set.of()));
        platform.remove("load_skill_through_path"); // 由技能中间件注册，不在 SPECS 名册

        assertThat(ToolRegistry.allToolNames()).containsAll(platform);
    }

    @Test
    void 工厂装配处_把只读清单传给装配策略() throws Exception {
        String src = sourceOf("src/main/java/com/smartdock/assistant/engine/core/AssistantAgentFactory.java");

        assertThat(src)
            .as("装配策略的只读清单参数必须来自 expertReadOnlyToolNames（不许写死空集 / 全集绕过）")
            .contains("allowedToolNames(registered, expertSnapshot.toolsMode(), expertSnapshot.allowedTools(),")
            .contains("expertReadOnlyToolNames(providerToolRegistry.readOnlyToolNames(identity))");
    }

    @Test
    void 租户只读模式与专家只读共用同一份清单_不许各写一套() throws Exception {
        String src = sourceOf("src/main/java/com/smartdock/assistant/engine/core/AssistantAgentFactory.java");

        String listLiteral = "\"view_skill\", \"load_skill_through_path\", \"read_file\", \"grep_files\", \"glob_files\"";
        assertThat(src)
            .as("租户只读模式保留下来的工具必须取自同一个常量（改一处等于改两处）")
            .contains("new java.util.HashSet<>(PLATFORM_READ_ONLY_TOOLS)")
            .as("专家「仅只读」的清单也从这个常量取")
            .contains("new LinkedHashSet<>(PLATFORM_READ_ONLY_TOOLS)");
        assertThat(src.split(listLiteral, -1).length - 1)
            .as("只读清单字面量整个文件只许出现一次（常量定义处），别处再手写一份两份清单迟早长歪")
            .isEqualTo(1);
        assertThat(src).contains("static final Set<String> PLATFORM_READ_ONLY_TOOLS = Set.of(");
    }

    // ---------------------------------------------------------------- 2026-12-22 深层逻辑终审 R4 回修

    @Test
    void 工厂装配处_把技能自助读取开关传给技能中间件_关着时不补读技能工具的放行规则() throws Exception {
        String src = sourceOf("src/main/java/com/smartdock/assistant/engine/core/AssistantAgentFactory.java")
            .replaceAll("\\s+", "");

        assertThat(src)
            .as("自定义工具范围的专家：读技能工具由框架在首次 prompt pass 前才注册，建时按白名单裁不到，必须把开关传给中间件")
            .contains("identity.getTenantId(),activeScope,ExpertAssemblyPolicy.skillSelfService(expertSnapshot));")
            .contains("if(ExpertAssemblyPolicy.skillSelfService(expertSnapshot)){pb.addAllowRule(\"load_skill_through_path\"");
    }

    @Test
    void 工厂建侧与resolver比对侧_指纹都带专家快照段() throws Exception {
        String factory = sourceOf("src/main/java/com/smartdock/assistant/engine/core/AssistantAgentFactory.java")
            .replaceAll("\\s+", "");
        String resolver = sourceOf("src/main/java/com/smartdock/assistant/engine/core/AssistantRuntimeContextResolver.java")
            .replaceAll("\\s+", "");

        // 两边都是「四参装配指纹 + withExpertSegment(指纹, 专家快照段)」这一个写法；
        // 只比到参数为止，不比收尾括号（两边嵌套层数不同）。少任何一侧，改版通过后旧任务都不会换到新版
        String tail = "moduleVersion),ExpertAssemblyPolicy.assemblyKey(expertSnapshot))";
        assertThat(factory).contains("withExpertSegment(").contains("assemblyFingerprint(").contains(tail);
        assertThat(resolver).contains("withExpertSegment(").contains("assemblyFingerprint(").contains(tail);
    }

    private static String sourceOf(String rel) throws Exception {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            for (Path base : List.of(p.resolve(rel),
                p.resolve("ruoyi-modules/ruoyi-assistant").resolve(rel),
                p.resolve("backend/ruoyi-modules/ruoyi-assistant").resolve(rel))) {
                if (Files.isRegularFile(base)) {
                    return Files.readString(base, StandardCharsets.UTF_8);
                }
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到源码：" + rel);
    }
}

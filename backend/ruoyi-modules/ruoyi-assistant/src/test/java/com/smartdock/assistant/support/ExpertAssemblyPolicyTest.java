package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 专家根会话装配策略纯函数（专家模式一期）。
 *
 * <p>工具模式三值：{@code all} 全部保留；{@code custom} 与白名单求交（保序）；
 * {@code readonly} 只留「只读清单」里的工具——2026-12-22 真机联调前发现 readonly 被当成 all
 * （表单选「仅只读」、详情写「只读工具」，实际拿到写文件 / 跑脚本），这里把它钉死。</p>
 */
@Tag("local")
class ExpertAssemblyPolicyTest {

    private static final Set<String> REGISTERED = new LinkedHashSet<>(
        List.of("read_file", "grep_files", "write_file", "execute", "web_search", "dispatch_subagent", "list_files"));
    private static final Set<String> READ_ONLY = new LinkedHashSet<>(List.of("read_file", "grep_files", "list_files"));

    @Test
    void all模式_注册终集原样保留且保序() {
        Set<String> out = ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "all", null, READ_ONLY);

        assertThat(out).containsExactly("read_file", "grep_files", "write_file", "execute", "web_search", "dispatch_subagent", "list_files");
    }

    @Test
    void custom模式_与白名单求交_保注册顺序_白名单里没注册的不凭空加() {
        Set<String> out = ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "custom",
            List.of("list_files", "write_file", "不存在的工具"), READ_ONLY);

        assertThat(out).containsExactly("write_file", "list_files");
    }

    @Test
    void custom模式_白名单为空_一个工具都不留() {
        assertThat(ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "custom", List.of(), READ_ONLY)).isEmpty();
        assertThat(ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "custom", null, READ_ONLY)).isEmpty();
    }

    @Test
    void readonly模式_只留只读清单内的_写类执行类出网类派活类全部摘掉() {
        Set<String> out = ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "readonly", null, READ_ONLY);

        assertThat(out).containsExactly("read_file", "grep_files", "list_files");
        assertThat(out).doesNotContain("write_file", "execute", "web_search", "dispatch_subagent");
    }

    @Test
    void readonly模式_大小写不敏感() {
        assertThat(ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "READONLY", null, READ_ONLY))
            .containsExactly("read_file", "grep_files", "list_files");
    }

    @Test
    void readonly模式_只读清单缺失或为空_按一个都不留处理_不放大成全部() {
        assertThat(ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "readonly", null, null)).isEmpty();
        assertThat(ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "readonly", null, Set.of())).isEmpty();
    }

    @Test
    void 未知或空模式_沿用子智能体口径按全部保留() {
        assertThat(ExpertAssemblyPolicy.allowedToolNames(REGISTERED, null, null, READ_ONLY)).hasSameElementsAs(REGISTERED);
        assertThat(ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "whatever", null, READ_ONLY)).hasSameElementsAs(REGISTERED);
    }

    @Test
    void 注册终集为空_任何模式都返回空() {
        assertThat(ExpertAssemblyPolicy.allowedToolNames(Set.of(), "all", null, READ_ONLY)).isEmpty();
        assertThat(ExpertAssemblyPolicy.allowedToolNames(null, "readonly", null, READ_ONLY)).isEmpty();
    }

    @Test
    void 返回值不可修改_防止调用方顺手往里加工具() {
        Set<String> out = ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "readonly", null, READ_ONLY);

        assertThat(out).isUnmodifiable();
    }

    @Test
    void 系统提示词_专家段追加在基础提示词之后() {
        assertThat(ExpertAssemblyPolicy.composeSystemPrompt("你是助手", "你是合同专家"))
            .isEqualTo("你是助手\n\n# 专家角色与职责\n你是合同专家");
        assertThat(ExpertAssemblyPolicy.composeSystemPrompt("你是助手", "  ")).isEqualTo("你是助手");
        assertThat(ExpertAssemblyPolicy.composeSystemPrompt("你是助手", null)).isEqualTo("你是助手");
        assertThat(ExpertAssemblyPolicy.composeSystemPrompt(null, "你是合同专家")).isEqualTo("你是合同专家");
        assertThat(ExpertAssemblyPolicy.composeSystemPrompt("", "")).isEmpty();
    }

    @Test
    void 系统提示词_空白专家段不追加_基础提示词为空只回去掉首尾空白的专家段() {
        assertThat(ExpertAssemblyPolicy.composeSystemPrompt(null, "  你是专家  ")).isEqualTo("你是专家");
        assertThat(ExpertAssemblyPolicy.composeSystemPrompt("  ", "  你是专家  ")).isEqualTo("你是专家");
        assertThat(ExpertAssemblyPolicy.composeSystemPrompt(null, "  ")).isNull();
        assertThat(ExpertAssemblyPolicy.composeSystemPrompt(null, null)).isNull();
        assertThat(ExpertAssemblyPolicy.composeSystemPrompt("   ", " \n ")).isEqualTo("   ");
    }

    @Test
    void readonly模式_只读清单里未注册的名字不凭空加_只与注册终集求交() {
        Set<String> readOnly = new LinkedHashSet<>(
            List.of("list_files", "ghost_tool", "read_file", "not_registered"));

        Set<String> out = ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "readonly", null, readOnly);

        assertThat(out).containsExactly("read_file", "list_files");
        assertThat(out).doesNotContain("ghost_tool", "not_registered");
    }

    @Test
    void readonly模式_与custom一致_白名单顺序不影响结果并保注册顺序() {
        Set<String> registered = new LinkedHashSet<>(
            List.of("read_file", "write_file", "grep_files", "execute", "list_files"));
        Set<String> readOnly = new LinkedHashSet<>(List.of("list_files", "grep_files", "read_file"));

        assertThat(ExpertAssemblyPolicy.allowedToolNames(registered, "readonly", null, readOnly))
            .containsExactly("read_file", "grep_files", "list_files");
        assertThat(ExpertAssemblyPolicy.allowedToolNames(registered, "READONLY", null, readOnly))
            .containsExactly("read_file", "grep_files", "list_files");
    }

    @Test
    void all模式_返回副本_调用后再改注册终集不影响已返回集合() {
        LinkedHashSet<String> registered = new LinkedHashSet<>(List.of("read_file", "write_file"));

        Set<String> out = ExpertAssemblyPolicy.allowedToolNames(registered, "all", null, READ_ONLY);
        registered.add("execute");

        assertThat(out).containsExactly("read_file", "write_file");
    }

    @Test
    void readonly模式_只读清单为不可变集合也能求交_不修改入参() {
        Set<String> immutableRegistered = Set.of("read_file", "write_file", "list_files");
        Set<String> immutableReadOnly = Set.of("read_file", "list_files");

        Set<String> out = ExpertAssemblyPolicy.allowedToolNames(immutableRegistered, "readonly", null,
            immutableReadOnly);

        assertThat(out).containsExactlyInAnyOrder("read_file", "list_files");
        assertThat(immutableRegistered).containsExactlyInAnyOrder("read_file", "write_file", "list_files");
    }

    @Test
    void 工具模式带首尾空白_按去掉空白后的模式判断_带空格的只读不会放大成全部工具() {
        // 2026-12-22 测试加固席指出：" READONLY " 原先不等于 readonly，落到「其它模式原样保留」= 全部工具，
        // 与「仅只读」正好相反（界面写入口会归一化，但直接改库 / 历史数据 / 冻结进快照的值不走写入口）
        assertThat(ExpertAssemblyPolicy.allowedToolNames(REGISTERED, " READONLY ", null, READ_ONLY))
            .containsExactly("read_file", "grep_files", "list_files");
        assertThat(ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "\tcustom\n", List.of("write_file"), READ_ONLY))
            .containsExactly("write_file");
        assertThat(ExpertAssemblyPolicy.allowedToolNames(REGISTERED, " all ", null, READ_ONLY))
            .containsExactly("read_file", "grep_files", "write_file", "execute", "web_search", "dispatch_subagent",
                "list_files");
        assertThat(ExpertAssemblyPolicy.allowedToolNames(REGISTERED, "   ", null, READ_ONLY))
            .as("只有空白 = 没填模式，沿用写入口口径按 all")
            .hasSameElementsAs(REGISTERED);
    }

    // ---------------------------------------------------------------- 装配指纹的专家段（2026-12-22 R4-P2-1）

    private static ExpertSnapshot snap(String slug, Long modelConfigId, String thinkTier, String toolsMode,
                                       List<String> allowedTools, String systemPrompt, String inject) {
        return new ExpertSnapshot(slug, "合同审阅", "#2f5fd0", "描述", "法务合规",
            List.of("合同"), List.of("问法"), modelConfigId, thinkTier, toolsMode, allowedTools, systemPrompt, inject, null);
    }

    @Test
    void 装配段_没绑专家是空串() {
        assertThat(ExpertAssemblyPolicy.assemblyKey(null)).isEmpty();
    }

    @Test
    void 装配段_参与装配的字段改任何一个都要变() {
        ExpertSnapshot base = snap("contract", null, "deep", "readonly", List.of("read_file"), "人设", "0");
        String key = ExpertAssemblyPolicy.assemblyKey(base);

        assertThat(ExpertAssemblyPolicy.assemblyKey(
            snap("contract", null, "deep", "readonly", List.of("read_file"), "人设", "0")))
            .as("内容完全一样 → 段一样")
            .isEqualTo(key);
        assertThat(ExpertAssemblyPolicy.assemblyKey(snap("other", null, "deep", "readonly", List.of("read_file"), "人设", "0")))
            .as("标识").isNotEqualTo(key);
        assertThat(ExpertAssemblyPolicy.assemblyKey(snap("contract", 5L, "deep", "readonly", List.of("read_file"), "人设", "0")))
            .as("模型").isNotEqualTo(key);
        assertThat(ExpertAssemblyPolicy.assemblyKey(snap("contract", null, "fast", "readonly", List.of("read_file"), "人设", "0")))
            .as("档位").isNotEqualTo(key);
        assertThat(ExpertAssemblyPolicy.assemblyKey(snap("contract", null, "deep", "custom", List.of("read_file"), "人设", "0")))
            .as("工具范围").isNotEqualTo(key);
        assertThat(ExpertAssemblyPolicy.assemblyKey(snap("contract", null, "deep", "readonly", List.of("grep_files"), "人设", "0")))
            .as("白名单").isNotEqualTo(key);
        assertThat(ExpertAssemblyPolicy.assemblyKey(snap("contract", null, "deep", "readonly", List.of("read_file"), "新人设", "0")))
            .as("人设").isNotEqualTo(key);
        assertThat(ExpertAssemblyPolicy.assemblyKey(snap("contract", null, "deep", "readonly", List.of("read_file"), "人设", "1")))
            .as("工作约定标记").isNotEqualTo(key);
    }

    @Test
    void 装配段_不参与装配的字段改了不算() {
        ExpertSnapshot base = snap("contract", null, "deep", "readonly", List.of("read_file"), "人设", "0");
        String key = ExpertAssemblyPolicy.assemblyKey(base);

        ExpertSnapshot recolored = new ExpertSnapshot("contract", "新名字", "#ff0000", "新简介", "办公效率",
            List.of("新标签"), List.of("新问法"), null, "deep", "readonly", List.of("read_file"), "人设", "0", null);
        assertThat(ExpertAssemblyPolicy.assemblyKey(recolored))
            .as("名称 / 颜色 / 简介 / 分类 / 标签 / 示例问法不进系统提示词、不进工具面、不进模型")
            .isEqualTo(key);

        ExpertSnapshot withIcon = new ExpertSnapshot("contract", "合同审阅", "#2f5fd0", "描述", "法务合规",
            List.of("合同"), List.of("问法"), null, "deep", "readonly", List.of("read_file"), "人设", "0",
            "lucide:file-text");
        assertThat(ExpertAssemblyPolicy.assemblyKey(withIcon))
            .as("图标只用于展示，不进系统提示词、工具面、模型")
            .isEqualTo(key);
    }

    @Test
    void 装配段_白名单顺序不同算不同_拼接不会因分隔符撞车() {
        assertThat(ExpertAssemblyPolicy.assemblyKey(snap("a", null, null, "custom", List.of("read_file", "grep_files"), "x", "0")))
            .isNotEqualTo(ExpertAssemblyPolicy.assemblyKey(
                snap("a", null, null, "custom", List.of("grep_files", "read_file"), "x", "0")));
        assertThat(ExpertAssemblyPolicy.assemblyKey(snap("a", null, null, "custom", List.of("read_file,grep"), "x", "0")))
            .isNotEqualTo(ExpertAssemblyPolicy.assemblyKey(
                snap("a", null, null, "custom", List.of("read_file", "grep"), "x", "0")));
    }

    // ---------------------------------------------------------------- 技能自助读取开关（2026-12-22 R4-P2-2）

    @Test
    void 技能自助读取_普通会话与全部和仅只读的专家照常带() {
        assertThat(ExpertAssemblyPolicy.skillSelfService(null)).as("普通会话").isTrue();
        assertThat(ExpertAssemblyPolicy.skillSelfService(snap("a", null, null, "all", List.of(), "x", "0"))).isTrue();
        assertThat(ExpertAssemblyPolicy.skillSelfService(snap("a", null, null, "readonly", List.of(), "x", "0"))).isTrue();
        assertThat(ExpertAssemblyPolicy.skillSelfService(snap("a", null, null, "  ", List.of(), "x", "0")))
            .as("空模式按写入口口径 = 全部").isTrue();
    }

    @Test
    void 技能自助读取_自定义工具范围的专家不带() {
        assertThat(ExpertAssemblyPolicy.skillSelfService(snap("a", null, null, "custom", List.of("read_file"), "x", "0")))
            .as("只勾了读文件").isFalse();
        assertThat(ExpertAssemblyPolicy.skillSelfService(snap("a", null, null, "custom", List.of(), "x", "0")))
            .as("一个都没勾").isFalse();
        assertThat(ExpertAssemblyPolicy.skillSelfService(snap("a", null, null, " custom ", List.of("read_file"), "x", "0")))
            .as("带首尾空白").isFalse();
        assertThat(ExpertAssemblyPolicy.skillSelfService(snap("a", null, null, "CUSTOM", List.of("read_file"), "x", "0")))
            .as("大小写").isFalse();
    }

    // ---------------------------------------------------------------- WP3 知识来源绑定进装配键

    private static ExpertSnapshot withKb(ExpertSnapshot base, com.smartdock.assistant.domain.model.KbBinding kb) {
        return new ExpertSnapshot(base.slug(), base.name(), base.color(), base.description(), base.category(),
            base.tags(), base.quickPrompts(), base.modelConfigId(), base.thinkTier(), base.toolsMode(),
            base.allowedTools(), base.systemPrompt(), base.injectConventions(), base.icon(), kb);
    }

    private static com.smartdock.assistant.domain.model.KbBinding kb(
        long connectionId, List<String> kbIds, int topK, double threshold, String policy) {
        return new com.smartdock.assistant.domain.model.KbBinding(connectionId, kbIds, topK, threshold, policy, true);
    }

    @Test
    void 装配键_无知识来源绑定与旧版逐位一致_有绑定则改变() {
        ExpertSnapshot base = snap("contract", null, "deep", "readonly", List.of("read_file"), "人设", "0");
        String oldKey = ExpertAssemblyPolicy.assemblyKey(base);
        assertThat(ExpertAssemblyPolicy.assemblyKey(withKb(base, null))).isEqualTo(oldKey);

        String kbKey = ExpertAssemblyPolicy.assemblyKey(
            withKb(base, kb(123L, List.of("kb-1"), 5, 0.3, "DEGRADE")));
        assertThat(kbKey).isNotEqualTo(oldKey).hasSize(64);
    }

    @Test
    void 装配键_kbIds与topK阈值故障策略任一变化都换键() {
        ExpertSnapshot base = snap("contract", null, "deep", "readonly", List.of("read_file"), "人设", "0");
        String key = ExpertAssemblyPolicy.assemblyKey(
            withKb(base, kb(123L, List.of("kb-1", "kb-2"), 5, 0.3, "DEGRADE")));

        assertThat(ExpertAssemblyPolicy.assemblyKey(
            withKb(base, kb(123L, List.of("kb-1", "kb-2"), 5, 0.3, "DEGRADE")))).isEqualTo(key);
        assertThat(ExpertAssemblyPolicy.assemblyKey(
            withKb(base, kb(123L, List.of("kb-1"), 5, 0.3, "DEGRADE"))))
            .as("kbIds 变化").isNotEqualTo(key);
        assertThat(ExpertAssemblyPolicy.assemblyKey(
            withKb(base, kb(123L, List.of("kb-1", "kb-2"), 6, 0.3, "DEGRADE"))))
            .as("topK 变化").isNotEqualTo(key);
        assertThat(ExpertAssemblyPolicy.assemblyKey(
            withKb(base, kb(123L, List.of("kb-1", "kb-2"), 5, 0.5, "DEGRADE"))))
            .as("阈值变化").isNotEqualTo(key);
        assertThat(ExpertAssemblyPolicy.assemblyKey(
            withKb(base, kb(123L, List.of("kb-1", "kb-2"), 5, 0.3, "BLOCK"))))
            .as("故障策略变化").isNotEqualTo(key);
        assertThat(ExpertAssemblyPolicy.assemblyKey(
            withKb(base, kb(456L, List.of("kb-1", "kb-2"), 5, 0.3, "DEGRADE"))))
            .as("连接变化").isNotEqualTo(key);
    }

    @Test
    void 装配键_kbEnforced为true才换键_false与旧键逐位一致() {
        ExpertSnapshot base = snap("contract", null, "deep", "readonly", List.of("read_file"), "人设", "0");
        String oldKey = ExpertAssemblyPolicy.assemblyKey(base);
        ExpertSnapshot falseEnforced = withKbEnforced(base, null, false);
        assertThat(ExpertAssemblyPolicy.assemblyKey(falseEnforced)).isEqualTo(oldKey);
        ExpertSnapshot trueEnforced = withKbEnforced(base, null, true);
        String newKey = ExpertAssemblyPolicy.assemblyKey(trueEnforced);
        assertThat(newKey).isNotEqualTo(oldKey).hasSize(64);
        ExpertSnapshot trueWithKb = withKbEnforced(base, kb(123L, List.of("kb-1"), 5, 0.3, "BLOCK"), true);
        String falseWithKbKey = ExpertAssemblyPolicy.assemblyKey(
            withKbEnforced(base, kb(123L, List.of("kb-1"), 5, 0.3, "BLOCK"), false));
        assertThat(ExpertAssemblyPolicy.assemblyKey(trueWithKb)).isNotEqualTo(falseWithKbKey);
        assertThat(ExpertAssemblyPolicy.assemblyKey(withKbEnforced(base, null, true))).isEqualTo(newKey);
    }

    private static ExpertSnapshot withKbEnforced(ExpertSnapshot base,
                                                 com.smartdock.assistant.domain.model.KbBinding kb,
                                                 boolean kbEnforced) {
        return new ExpertSnapshot(base.slug(), base.name(), base.color(), base.description(), base.category(),
            base.tags(), base.quickPrompts(), base.modelConfigId(), base.thinkTier(), base.toolsMode(),
            base.allowedTools(), base.systemPrompt(), base.injectConventions(), base.icon(), kb, kbEnforced);
    }

    @Test
    void retainImplicit_只保留已注册的隐式工具_custom与readonly都不丢knowledge_search() {
        Set<String> registered = new java.util.LinkedHashSet<>(List.of("view_skill", "read_file", "knowledge_search", "write_file"));
        Set<String> customAllowed = ExpertAssemblyPolicy.allowedToolNames(registered, "custom",
            List.of("read_file"), Set.of("read_file"));
        assertThat(customAllowed).containsExactly("read_file");
        assertThat(ExpertAssemblyPolicy.retainImplicit(customAllowed, registered, Set.of("knowledge_search")))
            .containsExactly("read_file", "knowledge_search");

        Set<String> readonly = ExpertAssemblyPolicy.allowedToolNames(registered, "readonly",
            List.of(), Set.of("view_skill", "read_file", "knowledge_search"));
        assertThat(ExpertAssemblyPolicy.retainImplicit(readonly, registered, Set.of("knowledge_search")))
            .containsExactly("view_skill", "read_file", "knowledge_search");

        // 未注册的隐式名不许冒出来（只减不增）；空隐式集原样返回
        assertThat(ExpertAssemblyPolicy.retainImplicit(Set.of("read_file"), registered,
            Set.of("knowledge_search", "not_registered"))).containsExactly("read_file", "knowledge_search");
    }
}

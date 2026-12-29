package com.smartdock.assistant.support;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 专家根会话装配策略纯函数（专家模式一期）。
 *
 * <p>工具白名单只在「已经过角色权限与 tool_gate 过滤后的注册终集」上再求交集（只减不增）；
 * 提示词在系统基础提示词末尾追加专家职责段，不覆盖既有纪律与安全条款。</p>
 */
public final class ExpertAssemblyPolicy {

    private ExpertAssemblyPolicy() {
    }

    /**
     * 专家快照工具模式裁剪（只减不增，保注册顺序）：
     * {@code all} 全部保留；{@code custom} 与 allowedTools 求交；
     * {@code readonly} 只留「只读工具清单」里的工具——清单缺失或为空按一个都不留处理（不放大成全部）。
     *
     * <p>2026-12-22 收紧：readonly 原先落在「其它模式原样保留」里，等于 all（表单选「仅只读」的专家
     * 实际拿着写文件 / 跑脚本 / 出网 / 派活全部工具）。空模式沿用写入口的口径（空 = all）；
     * 其它未登记的值写入口已 400 拦住，只有直接改库才会出现，这里不替它做决定。
     * 首尾空白先去掉（2026-12-22 测试加固席指出）：快照里的值不走写入口归一化，
     * {@code " READONLY "} 原先比不上 readonly、也比不上 custom，落进「其它模式」被放大成全部工具。</p>
     *
     * @param registered    角色权限 + tool_gate 过滤后的实际已注册工具名终集
     * @param toolsMode     快照工具模式（all/readonly/custom）
     * @param allowedTools  快照允许工具名清单（custom 用）
     * @param readOnlyNames 只读工具名清单（readonly 用）：平台只读清单（{@code PLATFORM_READ_ONLY_TOOLS}）+ 业务侧只读工具
     */
    public static Set<String> allowedToolNames(Set<String> registered, String toolsMode,
                                               Collection<String> allowedTools, Set<String> readOnlyNames) {
        if (registered == null || registered.isEmpty()) {
            return Set.of();
        }
        String mode = toolsMode == null ? "" : toolsMode.trim();
        if ("readonly".equalsIgnoreCase(mode)) {
            return intersect(registered, readOnlyNames);
        }
        if (!"custom".equalsIgnoreCase(mode)) {
            return Collections.unmodifiableSet(new LinkedHashSet<>(registered));
        }
        return intersect(registered, allowedTools);
    }

    /** 保注册顺序求交；清单为 null 视同空。 */
    private static Set<String> intersect(Set<String> registered, Collection<String> keepNames) {
        Set<String> keep = keepNames == null ? Set.of() : new LinkedHashSet<>(keepNames);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String name : registered) {
            if (keep.contains(name)) {
                out.add(name);
            }
        }
        return Collections.unmodifiableSet(out);
    }

    /** 在系统基础提示词末尾追加专家职责段；专家段为空保持原样。 */
    public static String composeSystemPrompt(String basePrompt, String expertPrompt) {
        if (expertPrompt == null || expertPrompt.isBlank()) {
            return basePrompt;
        }
        String expert = expertPrompt.trim();
        if (basePrompt == null || basePrompt.isBlank()) {
            return expert;
        }
        return basePrompt + "\n\n# 专家角色与职责\n" + expert;
    }

    /**
     * 装配指纹用的专家快照段：只取真正参与装配的字段（标识 / 人设 / 模型 / 档位 / 工具范围 / 工作约定标记）；
     * 名称、颜色、简介、分类、标签、示例问法不参与装配，改了不算。没绑专家 = 空串。
     * 审核通过出了新快照这段就变——绑定它的会话下一条消息整组换到新版。
     */
    public static String assemblyKey(ExpertSnapshot snapshot) {
        if (snapshot == null) {
            return "";
        }
        // 字段间 \u0001、白名单项间 \u0002：人设里的逗号 / 换行不会把两份不同的快照拼成一段
        String joined = String.join("\u0001",
            nvl(snapshot.slug()),
            nvl(snapshot.systemPrompt()),
            snapshot.modelConfigId() == null ? "" : String.valueOf(snapshot.modelConfigId()),
            nvl(snapshot.thinkTier()),
            nvl(snapshot.toolsMode()),
            String.join("\u0002", snapshot.allowedTools() == null ? List.of() : snapshot.allowedTools()),
            nvl(snapshot.injectConventions()));
        // 知识来源绑定（可选）：无绑定不追加，保证旧快照装配键与旧版逐位一致；
        // 有绑定则把规范 JSON 整段并入摘要——topK / 阈值 / kbIds / 故障策略任一变化都会换键重建会话
        if (snapshot.kbBinding() != null) {
            joined = joined + "\u0001" + KbBindingCodec.toCanonicalJson(snapshot.kbBinding());
        }
        // 审慎边界强制（可选）：仅 true 时追加，false/缺省与旧装配键逐位一致
        if (snapshot.kbEnforced()) {
            joined = joined + "\u0001kbEnforced";
        }
        // 只留摘要：指纹按会话常驻内存，不带人设原文
        return ExpertSnapshotCodec.sha256(joined);
    }

    /**
     * 保留「随专家绑定隐式启用」的工具（知识来源绑定生效时的 {@code knowledge_search}）：
     * 在 {@code allowedToolNames} 的裁剪结果上再并回隐式工具，仍按注册顺序且只留已注册项（只减不增）。
     * custom / readonly 模式同样生效——知识来源绑定生效时模型必须能查已绑定的知识库。
     */
    public static Set<String> retainImplicit(Set<String> allowed, Set<String> registered,
                                             Collection<String> implicit) {
        if (registered == null || registered.isEmpty()) {
            return allowed == null ? Set.of() : allowed;
        }
        if (implicit == null || implicit.isEmpty()) {
            return allowed == null ? Set.of() : allowed;
        }
        Set<String> allowedSet = allowed == null ? Set.of() : allowed;
        Set<String> implicitSet = new LinkedHashSet<>(implicit);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String name : registered) {
            if (allowedSet.contains(name) || implicitSet.contains(name)) {
                out.add(name);
            }
        }
        return Collections.unmodifiableSet(out);
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }

    /**
     * 技能自助读取（系统提示词里的技能目录 + 模型自己调工具读技能正文）开不开。
     * 自定义工具范围的专家不带：那个读技能工具不在可勾选的工具名册里，建 agent 时也还没注册，
     * 带着就等于绕过白名单。全部 / 仅只读 / 普通会话照常带。
     */
    public static boolean skillSelfService(ExpertSnapshot snapshot) {
        // 与 allowedToolNames 同口径：首尾空白先去掉；空模式 = 全部工具，照常带
        return snapshot == null || !"custom".equalsIgnoreCase(
            snapshot.toolsMode() == null ? "" : snapshot.toolsMode().trim());
    }
}

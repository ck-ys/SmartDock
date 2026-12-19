package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.support.SubagentToolCatalog;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 子体工具交集与安全带（执行计划 §5.1，2026-12-19）。
 *
 * <p>口径：候选 = 父会话实际注册工具名 ∩ 安全集合（{@link SubagentToolCatalog#SAFE_TOOLS}）；
 * {@code tools_mode=custom} 再 ∩ {@code allowed_tools}；{@code write_file/edit_file} 仅在父会话
 * 权限档允许自动写文件（{@code autoAllows(parentThread,"write_file")} 为真）时加入；其余一律只减不增。
 * 结论：{@code ask_user/submit_plan/save_memory/execute/doc_toolbox/convert_document/job_output} 与
 * 派活工具永远不可能进入子体；子体 {
 * <b>没有</b>派活工具，也就不可能递归再派。</p>
 *
 * <p>{@code todo_write} 是子体专用件（写自己的 run.todo_items 与事件，不写父会话），由
 * {@link SubagentChildFactory} 单独挂载，不在父工具交集里，故此处不含它。</p>
 */
public final class SubagentToolSelection {

    private static final Set<String> WRITE_TOOLS = Set.of("write_file", "edit_file");
    private static final Set<String> CHILD_ONLY = Set.of("todo_write");

    private SubagentToolSelection() {
    }

    /**
     * @param parentRegistered 父会话实际注册工具名集合（Provider/MCP 注册完成后的终集）
     * @param toolsMode        定义工具模式：custom=再 ∩ allowedTools；其它（含未知/null 与 all）取全部候选
     * @param allowedTools     custom 模式允许工具清单（可 null/空）
     * @param writeAllowed     父会话当前权限档是否允许写/改文件
     * @return 子体应注册的工具名（保序、不可变）
     */
    public static Set<String> select(Set<String> parentRegistered, String toolsMode,
                                     Collection<String> allowedTools, boolean writeAllowed) {
        if (parentRegistered == null || parentRegistered.isEmpty()) {
            return Collections.emptySet();
        }
        boolean custom = "custom".equalsIgnoreCase(toolsMode);
        Set<String> allowed = custom && allowedTools != null ? new LinkedHashSet<>(allowedTools) : null;
        Set<String> out = new LinkedHashSet<>();
        for (SubagentToolCatalog.ToolDef def : SubagentToolCatalog.SAFE_TOOLS) {
            String name = def.name();
            if (!parentRegistered.contains(name)) {
                continue;
            }
            if (allowed != null && !allowed.contains(name)) {
                continue;
            }
            if (WRITE_TOOLS.contains(name) && !writeAllowed) {
                continue;
            }
            out.add(name);
        }
        return Collections.unmodifiableSet(out);
    }

    /** 子体工厂额外挂载的专用工具（不写父会话） */
    public static Set<String> childOnlyTools() {
        return CHILD_ONLY;
    }
}

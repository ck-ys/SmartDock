package com.smartdock.assistant.support;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 子体「安全带」内工具清单与展示文案（执行计划 §0 表 #4 / §4.1，2026-12-19）。
 *
 * <p>子体工具 = 父会话实际注册工具 ∩ 本清单（再按定义 tools_mode=all/custom 裁剪）；
 * {@code ask_user/submit_plan/save_memory/execute/doc_toolbox/convert_document} 与派活类工具
 * 一律不进。options 端点的子体工具勾选清单只来自 {@link #SAFE_TOOLS}，不暴露清单外工具。</p>
 *
 * <p>专家根会话不是子体：{@link #EXPERT_TOOLS} 在安全带清单上多一个 {@code doc_toolbox}（板上文件类工具口径
 * 「read_file / grep_files / glob_files / list_files + doc_toolbox」，2026-12-22 复核补齐）——
 * 专家白名单校验与专家表单选项都用它；子体仍只认 {@link #SAFE_TOOLS}。</p>
 */
public final class SubagentToolCatalog {

    /** 工具项（name 与模型侧工具名精确一致；label/group 供设置页展示） */
    public record ToolDef(String name, String label, String group) {
    }

    public static final List<ToolDef> SAFE_TOOLS = Collections.unmodifiableList(List.of(
        new ToolDef("read_file", "读文件", "查询"),
        new ToolDef("grep_files", "搜内容", "查询"),
        new ToolDef("glob_files", "找文件", "查询"),
        new ToolDef("list_files", "列目录", "查询"),
        new ToolDef("read_attachment", "读会话附件", "查询"),
        new ToolDef("write_file", "写文件", "写操作"),
        new ToolDef("edit_file", "改文件", "写操作"),
        new ToolDef("web_search", "联网搜索", "查询")
    ));

    /** 专家根会话可选工具：文件类工具 + doc_toolbox + 其余安全带内工具（仅专家白名单校验 / 专家表单选项使用） */
    public static final List<ToolDef> EXPERT_TOOLS = Collections.unmodifiableList(List.of(
        new ToolDef("read_file", "读文件", "查询"),
        new ToolDef("grep_files", "搜内容", "查询"),
        new ToolDef("glob_files", "找文件", "查询"),
        new ToolDef("list_files", "列目录", "查询"),
        new ToolDef("doc_toolbox", "文档工具箱", "写操作"),
        new ToolDef("read_attachment", "读会话附件", "查询"),
        new ToolDef("write_file", "写文件", "写操作"),
        new ToolDef("edit_file", "改文件", "写操作"),
        new ToolDef("web_search", "联网搜索", "查询")
    ));

    private static final Map<String, ToolDef> BY_NAME = buildIndex(SAFE_TOOLS);
    private static final Map<String, ToolDef> EXPERT_BY_NAME = buildIndex(EXPERT_TOOLS);

    private SubagentToolCatalog() {
    }

    private static Map<String, ToolDef> buildIndex(List<ToolDef> source) {
        Map<String, ToolDef> m = new LinkedHashMap<>();
        for (ToolDef d : source) {
            m.put(d.name(), d);
        }
        return Collections.unmodifiableMap(m);
    }

    public static boolean isSafe(String name) {
        return name != null && BY_NAME.containsKey(name);
    }

    /** 专家根会话工具白名单是否合法（比子体多 doc_toolbox） */
    public static boolean isExpertTool(String name) {
        return name != null && EXPERT_BY_NAME.containsKey(name);
    }

    public static ToolDef find(String name) {
        return name == null ? null : BY_NAME.get(name);
    }
}

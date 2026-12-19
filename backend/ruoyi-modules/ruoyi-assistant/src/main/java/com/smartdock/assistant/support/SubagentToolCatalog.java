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
 * 一律不进。options 端点的工具勾选清单也只来自这里，不暴露清单外工具。</p>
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

    private static final Map<String, ToolDef> BY_NAME = buildIndex();

    private SubagentToolCatalog() {
    }

    private static Map<String, ToolDef> buildIndex() {
        Map<String, ToolDef> m = new LinkedHashMap<>();
        for (ToolDef d : SAFE_TOOLS) {
            m.put(d.name(), d);
        }
        return Collections.unmodifiableMap(m);
    }

    public static boolean isSafe(String name) {
        return name != null && BY_NAME.containsKey(name);
    }

    public static ToolDef find(String name) {
        return name == null ? null : BY_NAME.get(name);
    }
}

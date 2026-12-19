package com.smartdock.assistant.engine.subagent;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.support.SubagentLimits;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * 派活工具 {@code dispatch_subagent}（执行计划 §4.5）：主助手专用，行为 ALLOW；
 * 子体 toolkit 不注册本工具（不存在递归派活）。
 *
 * <p>参数：{@code name}（slug 或显示名）、{@code task}（≤4000 字）、{@code wait}（可选；
 * 仅租户 alwaysBackground=false 时才可能同步等待，否则强制后台立即返回）。结果严格按
 * §4.5 JSON：{@code status/runId/name/message/resultSummary}。</p>
 */
@Slf4j
public class DispatchSubagentTools {

    private static final int TASK_MAX = 4000;
    private static final String DESC =
        "把一件独立任务交给子智能体在后台并行执行（只传任务说明，不传当前聊天记录）。"
            + "子智能体是一段独立执行会话：只能完成你交给它的这一件事，不能再派活、不能向用户提问或请求确认；"
            + "它的工具范围默认只减不增（只能读/写你自己的会话文件等少量安全工具，绝不会拿到派活/执行类工具）。"
            + "派活后立即返回 runId；需要在本轮等它做完拿结果时，调用 wait_subagents 按 runId 收结果。"
            + "可用子智能体列表由系统按名字/slug 校验，名字不存在会返回可用名单。";

    private final SubagentDispatcher dispatcher;
    private final SubagentDefCatalog catalog;
    private final SubagentDispatchContext context;

    public DispatchSubagentTools(SubagentDispatcher dispatcher, SubagentDefCatalog catalog,
                                 SubagentDispatchContext context) {
        this.dispatcher = dispatcher;
        this.catalog = catalog;
        this.context = context;
    }

    @Tool(name = "dispatch_subagent", description = DESC, readOnly = false)
    public String dispatchSubagent(
        @ToolParam(name = "name", required = true,
            description = "子智能体 slug 或显示名（例如 general-purpose 或 explore）") String name,
        @ToolParam(name = "task", required = true,
            description = "交给子智能体的完整任务说明（≤4000 字，只写任务与验收标准，不依赖父会话聊天记录）")
        String task,
        @ToolParam(name = "wait", required = false,
            description = "是否在本轮同步等它完成（默认 false；只有租户关闭「总在后台」且 wait=true 才同步等待，"
                + "否则自动按后台执行并立即返回）")
        Boolean wait) {
        ObjectNode out = SubagentJson.MAPPER.createObjectNode();
        if (dispatcher == null || catalog == null || context == null) {
            return error(out, "子智能体派活服务暂不可用，请稍后再试");
        }
        String requested = name == null ? "" : name.trim();
        if (requested.isEmpty()) {
            return rejected(out, "缺少子智能体名称（name），请从可用名单里选一个", null, null);
        }
        String taskText = task == null ? "" : task.trim();
        if (taskText.isEmpty()) {
            return rejected(out, "缺少任务说明（task），请写清要子智能体做什么", null, null);
        }
        if (taskText.codePointCount(0, taskText.length()) > TASK_MAX) {
            return rejected(out, "任务说明最多 " + TASK_MAX + " 字，请精简后再派活", null, null);
        }
        String tenantId = context.tenantId();
        List<SubagentDefSnapshot> defs;
        try {
            defs = catalog.listEnabled(tenantId);
        } catch (RuntimeException e) {
            log.warn("[Subagent] 读取子智能体定义失败 tenant={}: {}", tenantId, e.toString());
            return error(out, "读取子智能体列表失败，请稍后再试");
        }
        SubagentDefSnapshot def = findDef(defs, requested);
        if (def == null) {
            String available = availableText(defs);
            String msg = "没有找到可用的子智能体「" + trim(requested, 64) + "」；" + available;
            return rejected(out, msg, null, requested);
        }
        boolean waitHonored = false;
        try {
            waitHonored = Boolean.TRUE.equals(wait) && !dispatcher.alwaysBackground(tenantId);
        } catch (RuntimeException e) {
            log.warn("[Subagent] 读取租户后台开关失败，按总在后台处理 tenant={}: {}", tenantId, e.toString());
            waitHonored = false;
        }
        try {
            SubagentDispatcher.DispatchOutcome outcome =
                dispatcher.dispatch(context.snapshot(), def, taskText, waitHonored);
            if (outcome == null) {
                return error(out, "派活失败，请稍后再试");
            }
            String status = outcome.status() == null ? "ERROR" : outcome.status();
            out.put("status", status);
            if (!isBlank(outcome.runId())) {
                out.put("runId", outcome.runId());
            }
            String outName = isBlank(outcome.name()) ? def.name() : outcome.name();
            if (!isBlank(outName)) {
                out.put("name", outName);
            }
            out.put("message", outcome.message() == null ? "" : outcome.message());
            if (!isBlank(outcome.resultSummary())) {
                out.put("resultSummary", outcome.resultSummary());
            }
            return SubagentJson.write(out);
        } catch (RuntimeException e) {
            // 完整堆栈只进服务端日志；模型/前端只看到脱敏短句
            log.error("[Subagent] 派活异常 tenant={} thread={} def={}", tenantId,
                context.parentThreadId(), def.slug(), e);
            return error(out, "派活失败（系统异常），请稍后再试");
        }
    }

    static SubagentDefSnapshot findDef(List<SubagentDefSnapshot> defs, String requested) {
        if (defs == null || requested == null || requested.isBlank()) {
            return null;
        }
        String key = requested.trim();
        for (SubagentDefSnapshot d : defs) {
            if (d != null && d.slug() != null && d.slug().equalsIgnoreCase(key)) {
                return d;
            }
        }
        for (SubagentDefSnapshot d : defs) {
            if (d != null && d.name() != null && d.name().trim().equalsIgnoreCase(key)) {
                return d;
            }
        }
        return null;
    }

    static String availableText(List<SubagentDefSnapshot> defs) {
        if (defs == null || defs.isEmpty()) {
            return "当前没有已启用的子智能体定义，请先到设置页启用或新建";
        }
        StringBuilder sb = new StringBuilder("可用：");
        int n = 0;
        for (SubagentDefSnapshot d : defs) {
            if (d == null || isBlank(d.slug())) {
                continue;
            }
            if (n++ > 0) {
                sb.append("、");
            }
            sb.append(d.slug());
            if (!isBlank(d.name()) && !d.name().equals(d.slug())) {
                sb.append("（").append(trim(d.name(), 20)).append("）");
            }
            if (n >= 12) {
                sb.append("…");
                break;
            }
        }
        return sb.toString();
    }

    private static String rejected(ObjectNode out, String message, String runId, String name) {
        out.put("status", "REJECTED");
        if (!isBlank(runId)) {
            out.put("runId", runId);
        }
        if (!isBlank(name)) {
            out.put("name", trim(name, 64));
        }
        out.put("message", message);
        return SubagentJson.write(out);
    }

    private static String error(ObjectNode out, String message) {
        out.put("status", "ERROR");
        out.put("message", message);
        return SubagentJson.write(out);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String trim(String s, int maxCodePoints) {
        if (s == null) {
            return "";
        }
        if (s.codePointCount(0, s.length()) <= maxCodePoints) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, maxCodePoints));
    }
}

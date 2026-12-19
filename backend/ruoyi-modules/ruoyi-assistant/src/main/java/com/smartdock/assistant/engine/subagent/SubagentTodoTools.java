package com.smartdock.assistant.engine.subagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.domain.model.AssistantTodoItem;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 子智能体专用 TODO 清单工具（执行计划 §5.1）：{@code todo_write} 只整表替换自己 run 的
 * {@code todo_items} 并追加 {@code todo} 事件（经 {@link SubagentEventProjector}），
 * 不写父会话的 {@code assistant_message.todo_items}、不发父会话 CUSTOM 帧、不碰父会话任何表。
 *
 * <p>参数与返回形状与父会话 {@code TodoTools} 同款：todos 是 JSON 数组字符串，整表替换；
 * 单条 content ≤40 字、最多 20 条；status/priority 值域一致。每个子体 new 一个实例，绑定
 * 自己的投影器，不存在跨 run 状态。</p>
 */
public class SubagentTodoTools {

    private static final int MAX_ITEMS = 20;
    private static final int MAX_CONTENT_CHARS = 40;
    private static final Set<String> STATUSES = Set.of("pending", "in_progress", "completed");
    private static final Set<String> PRIORITIES = Set.of("high", "medium", "low");

    private final SubagentEventProjector projector;

    public SubagentTodoTools(SubagentEventProjector projector) {
        this.projector = projector;
    }

    @Tool(name = "todo_write",
        description = "创建或更新你这次子任务的任务清单，父会话界面会在子智能体面板里展示这份进度。\n"
            + "- 每条任务包含 content（简短描述）、status（pending=未开始/in_progress=进行中/completed=已完成）、"
            + "priority（high/medium/low）。\n"
            + "- 每次调用必须传完整清单，它会整体替换上一版。\n"
            + "- 多步任务第一步就建清单；完成一步就把该条标成 completed、把下一步标成 in_progress。\n"
            + "- 一次就能做完的简单任务不要建清单。",
        readOnly = false)
    public String todoWrite(
        @ToolParam(name = "todos", required = true,
            description = "完整任务清单，JSON 数组字符串，如："
                + "[{\"content\":\"核对文件\",\"status\":\"in_progress\",\"priority\":\"high\"},"
                + "{\"content\":\"给出结论\",\"status\":\"pending\",\"priority\":\"medium\"}]") String todos) {
        ObjectNode out = SubagentJson.MAPPER.createObjectNode();
        if (projector == null) {
            out.put("status", "ERROR");
            out.put("message", "当前子智能体运行上下文缺失，无法保存任务清单");
            return SubagentJson.write(out);
        }
        JsonNode arr;
        try {
            JsonNode parsed = SubagentJson.MAPPER.readTree(todos == null ? "" : todos);
            arr = parsed != null && parsed.isArray() ? parsed : null;
        } catch (Exception e) {
            arr = null;
        }
        if (arr == null || arr.isEmpty()) {
            out.put("status", "ERROR");
            out.put("message", "清单格式不对：需要一个 JSON 数组，每条形如 "
                + "{\"content\":\"步骤描述\",\"status\":\"pending\",\"priority\":\"medium\"}");
            return SubagentJson.write(out);
        }
        List<AssistantTodoItem> items = new ArrayList<>();
        for (int i = 0; i < arr.size() && items.size() < MAX_ITEMS; i++) {
            JsonNode n = arr.get(i);
            String content = n.path("content").asText("").trim();
            if (content.isEmpty()) {
                out.put("status", "ERROR");
                out.put("message", "第 " + (i + 1) + " 条缺 content（步骤描述），每条都必须有");
                return SubagentJson.write(out);
            }
            String status = n.path("status").asText("pending").trim();
            if (!STATUSES.contains(status)) {
                out.put("status", "ERROR");
                out.put("message", "第 " + (i + 1) + " 条 status 只能是 pending/in_progress/completed");
                return SubagentJson.write(out);
            }
            String priority = n.path("priority").asText("medium").trim();
            if (!PRIORITIES.contains(priority)) {
                out.put("status", "ERROR");
                out.put("message", "第 " + (i + 1) + " 条 priority 只能是 high/medium/low");
                return SubagentJson.write(out);
            }
            items.add(new AssistantTodoItem(truncateCodePoints(content, MAX_CONTENT_CHARS), status, priority));
        }
        String message = "任务清单已记录（" + items.size() + " 条）。继续执行任务，"
            + "每完成一步就调用本工具更新状态，直到全部 completed。";
        if (arr.size() > MAX_ITEMS) {
            out.put("truncated", true);
            message = "清单超过 " + MAX_ITEMS + " 条，只保留前 " + MAX_ITEMS + " 条。" + message;
        }
        boolean saved;
        try {
            saved = projector.projectTodo(items);
        } catch (RuntimeException e) {
            out.put("status", "ERROR");
            out.put("message", "保存任务清单失败，请稍后重试");
            return SubagentJson.write(out);
        }
        if (!saved) {
            out.put("status", "ERROR");
            out.put("message", "保存任务清单失败：任务已结束或无法写入");
            return SubagentJson.write(out);
        }
        out.put("status", "OK");
        out.put("count", items.size());
        out.put("message", message);
        return SubagentJson.write(out);
    }

    /** 按码点截断，防止 UTF-16 劈坏 emoji/扩展区汉字 */
    static String truncateCodePoints(String s, int maxChars) {
        if (s == null || s.codePointCount(0, s.length()) <= maxChars) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, maxChars));
    }
}

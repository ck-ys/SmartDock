package com.smartdock.assistant.engine.subagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 收结果工具 {@code wait_subagents}（执行计划 §4.5）：主助手专用，只读 ALLOW；
 * 子体 toolkit 不注册本工具。阻塞等待所选子体全部终态或超时（默认 120s、1–300s），
 * 每次从存储读取最新状态/结果摘要；超时返回当前状态并提示稍后再等。
 */
@Slf4j
public class WaitSubagentsTools {

    private static final String DESC =
        "等待子智能体完成并收结果（阻塞最多 timeoutSeconds 秒，默认 120 秒、最多 300 秒）。"
            + "runIds 缺省=等待本会话当前所有运行中/排队中的子智能体；也可传指定 runId 数组。"
            + "返回每个子智能体的 runId、status（终态 completed/failed/cancelled/lost 或仍在运行）、"
            + "resultSummary、errorMessage、usage。超时会返回当前状态并提示稍后再调用本工具继续等。"
            + "子智能体不能调用本工具。";

    private final SubagentDispatcher dispatcher;
    private final SubagentDispatchContext context;

    public WaitSubagentsTools(SubagentDispatcher dispatcher, SubagentDispatchContext context) {
        this.dispatcher = dispatcher;
        this.context = context;
    }

    @Tool(name = "wait_subagents", description = DESC, readOnly = true)
    public String waitSubagents(
        @ToolParam(name = "runIds", required = false,
            description = "要等待的子智能体 runId 列表；省略=本会话当前所有运行中/排队的子智能体") List<String> runIds,
        @ToolParam(name = "timeoutSeconds", required = false,
            description = "最多等待多少秒，1–300，缺省 " + 120) Integer timeoutSeconds) {
        ObjectNode out = SubagentJson.MAPPER.createObjectNode();
        if (dispatcher == null || context == null) {
            out.put("status", "ERROR");
            out.put("message", "子智能体等待服务暂不可用，请稍后再试");
            out.put("subagents", SubagentJson.MAPPER.createArrayNode());
            out.put("timedOut", false);
            return SubagentJson.write(out);
        }
        long timeoutMs = normalizeTimeoutMs(timeoutSeconds);
        List<String> requested = normalizeRunIds(runIds);
        try {
            SubagentDispatcher.WaitOutcome outcome = dispatcher.await(
                new SubagentDispatcher.WaitRequest(context.tenantId(), context.userId(),
                    context.parentThreadId(), requested.isEmpty() ? null : requested, timeoutMs));
            ArrayNode subagents = SubagentJson.MAPPER.createArrayNode();
            if (outcome != null && outcome.rows() != null) {
                for (SubagentRunRow row : outcome.rows()) {
                    if (row == null) {
                        continue;
                    }
                    subagents.add(toItem(row.subagentRunId(), row.status(), row.resultSummary(),
                        row.errorMessage(), parseUsage(row.usageJson())));
                }
            }
            boolean timedOut = outcome != null && outcome.timedOut();
            List<String> missing = outcome == null || outcome.missingRunIds() == null
                ? List.of() : outcome.missingRunIds();
            for (String rid : missing) {
                ObjectNode item = toItem(rid, "not_found", null, "未找到该子智能体运行（可能不属于本会话或已清理）",
                    null);
                subagents.add(item);
            }
            out.put("timedOut", timedOut);
            out.set("subagents", subagents);
            if (subagents.isEmpty()) {
                out.put("message", requested.isEmpty()
                    ? "当前没有正在运行或排队的子智能体"
                    : "没有找到指定的子智能体运行");
            } else if (timedOut) {
                out.put("message", "等待超时，已返回当前状态；稍后可再次调用 wait_subagents 继续等待");
            } else {
                out.put("message", "所选子智能体已全部到达终态");
            }
            return SubagentJson.write(out);
        } catch (RuntimeException e) {
            log.error("[Subagent] wait_subagents 异常 tenant={} thread={}", context.tenantId(),
                context.parentThreadId(), e);
            out.put("status", "ERROR");
            out.put("message", "等待子智能体失败（系统异常），请稍后再试");
            out.put("subagents", SubagentJson.MAPPER.createArrayNode());
            out.put("timedOut", false);
            return SubagentJson.write(out);
        }
    }

    static long normalizeTimeoutMs(Integer timeoutSeconds) {
        int seconds = timeoutSeconds == null ? 120 : timeoutSeconds;
        if (seconds < 1) {
            seconds = 1;
        }
        if (seconds > 300) {
            // 300 秒硬上限（防止父 run 被单个 wait 无限挂住）
            seconds = 300;
        }
        return seconds * 1000L;
    }

    static List<String> normalizeRunIds(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String rid : raw) {
            if (rid != null && !rid.isBlank()) {
                out.add(rid.trim());
            }
        }
        return new ArrayList<>(out);
    }

    private static ObjectNode toItem(String runId, String status, String resultSummary,
                                     String errorMessage, JsonNode usage) {
        ObjectNode item = SubagentJson.MAPPER.createObjectNode();
        item.put("runId", runId == null ? "" : runId);
        item.put("status", status == null ? "" : status);
        if (resultSummary == null) {
            item.putNull("resultSummary");
        } else {
            item.put("resultSummary", resultSummary);
        }
        if (errorMessage == null) {
            item.putNull("errorMessage");
        } else {
            item.put("errorMessage", errorMessage);
        }
        if (usage == null) {
            item.putNull("usage");
        } else {
            item.set("usage", usage);
        }
        return item;
    }

    static JsonNode parseUsage(String usageJson) {
        if (usageJson == null || usageJson.isBlank()) {
            return null;
        }
        try {
            JsonNode node = SubagentJson.MAPPER.readTree(usageJson);
            return node != null && !node.isNull() ? node : null;
        } catch (Exception e) {
            return null;
        }
    }
}

package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.service.AssistantExpertTeamRunService;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 专家团主理人派工计划工具：submit_team_plan（第三期，计划 §7.4）。
 *
 * <p>只在「根会话 + 会话绑定团队 + 团队可用」时注册（工厂回填 {@link Deps}），不受主理人专家白名单裁剪；
 * 子体安全带（{@code SubagentToolCatalog.SAFE_TOOLS}）不含本工具。调用只落一条 pending_confirm 计划并
 * 发 team_plan 信号——确认前不启动任何成员。</p>
 */
public class SubmitTeamPlanTools {

    public static final String TOOL_NAME = "submit_team_plan";
    public static final int MAX_STEPS = 8;
    public static final int MAX_TASK_CODE_POINTS = 4000;

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 工具依赖（工厂按会话构造：runService + 本轮 parentRunId） */
    public record Deps(AssistantExpertTeamRunService runService, String parentRunId) {
    }

    private final AssistantExpertTeamRunService runService;
    private final ToolIdentity identity;
    private final String aguiThreadId;
    private final String parentRunId;

    public SubmitTeamPlanTools(AssistantExpertTeamRunService runService, ToolIdentity identity,
                               String aguiThreadId, String parentRunId) {
        this.runService = runService;
        this.identity = identity;
        this.aguiThreadId = aguiThreadId;
        this.parentRunId = parentRunId;
    }

    @Tool(name = TOOL_NAME,
        description = "向用户提交专家团派工计划（每位成员一项任务）；调用后等待用户确认，确认前不会启动任何成员。"
            + "只有在用户给出需要多位成员协作的完整问题时调用；每人只派一项任务，任务写清楚要做什么。",
        readOnly = true)
    public String submitTeamPlan(
        @ToolParam(name = "steps", required = true,
            description = "成员任务清单 JSON 数组，如 [{\"expertId\":\"2\",\"task\":\"审合同条款\"}]；"
                + "expertId 必须是当前专家团成员编号（不能是主理人自己），每人一项、最多 8 项") String stepsJson,
        @ToolParam(name = "question", required = false, description = "用户本轮原始问题（可省略）") String question) {
        List<AssistantExpertTeamRunService.SubmitStep> steps;
        try {
            steps = parseSteps(stepsJson);
        } catch (IllegalArgumentException e) {
            return "没有生成派工计划：" + e.getMessage() + "。请修正后再调用 " + TOOL_NAME + "。";
        }
        try {
            AssistantExpertTeamRunService.SubmitPlanResult result = runService.submitPlan(
                identity.getTenantId(), identity.getUserId(), aguiThreadId, parentRunId, question, steps);
            return "派工计划已生成，等待用户确认；确认前不会启动任何成员。计划编号：" + result.teamRunId()
                + "，专家团：" + result.teamName()
                + "，成员：" + String.join("、", result.memberNames())
                + "。请用一句话告诉用户「已列好派工计划，请确认后开始」，然后停止，不要继续执行。";
        } catch (RuntimeException e) {
            String msg = e.getMessage() == null ? "服务暂不可用" : e.getMessage();
            return "没有生成派工计划：" + msg;
        }
    }

    /**
     * 解析 steps 参数：JSON 数组、1–8 项、每项为对象；expertId 正整数（字符串或数字）；task trim 后非空且
     * 码点 ≤4000；同一成员不能出现两次。失败抛 IllegalArgumentException（中文原因）。
     */
    public static List<AssistantExpertTeamRunService.SubmitStep> parseSteps(String stepsJson) {
        if (stepsJson == null || stepsJson.isBlank()) {
            throw new IllegalArgumentException("steps 要一个非空数组");
        }
        JsonNode root;
        try {
            root = JSON.readTree(stepsJson);
        } catch (Exception e) {
            throw new IllegalArgumentException("steps 不是合法 JSON");
        }
        if (root == null || !root.isArray()) {
            throw new IllegalArgumentException("steps 要一个非空数组（每项是 {\"expertId\":..,\"task\":..}）");
        }
        if (root.isEmpty()) {
            throw new IllegalArgumentException("至少安排 1 位成员");
        }
        if (root.size() > MAX_STEPS) {
            throw new IllegalArgumentException("一次最多安排 8 位成员");
        }
        List<AssistantExpertTeamRunService.SubmitStep> out = new ArrayList<>();
        Set<Long> seen = new LinkedHashSet<>();
        for (JsonNode node : root) {
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("steps 的每一项必须是对象");
            }
            Long expertId = parseExpertId(node.get("expertId"));
            if (expertId == null) {
                throw new IllegalArgumentException("expertId 必须是正整数（成员编号）");
            }
            String task = node.hasNonNull("task") && node.get("task").isTextual()
                ? node.get("task").asText().trim() : "";
            if (task.isEmpty()) {
                throw new IllegalArgumentException("任务说明不能为空");
            }
            if (task.codePointCount(0, task.length()) > MAX_TASK_CODE_POINTS) {
                throw new IllegalArgumentException("任务说明最多 4000 字");
            }
            if (!seen.add(expertId)) {
                throw new IllegalArgumentException("同一成员只能派一项任务");
            }
            out.add(new AssistantExpertTeamRunService.SubmitStep(expertId, task));
        }
        return out;
    }

    private static Long parseExpertId(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            String s = node.asText().trim();
            if (!s.matches("^[1-9]\\d{0,18}$")) {
                return null;
            }
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (node.isIntegralNumber()) {
            long v = node.asLong();
            return v > 0 ? v : null;
        }
        return null;
    }
}

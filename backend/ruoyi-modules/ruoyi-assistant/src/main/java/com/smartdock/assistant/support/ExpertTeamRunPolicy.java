package com.smartdock.assistant.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamRunUsageVo;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 专家团纯函数规则（第三期，计划 §7.3 / §7.8 / §9.1）：
 * 团队终态判定、成员 usage_json 解析、汇总 prompt 拼装与确定性兜底文案。
 * 全部不依赖 Spring / 数据库 / 网络。
 */
public final class ExpertTeamRunPolicy {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> TERMINAL = Set.of("completed", "failed", "cancelled", "lost");

    private ExpertTeamRunPolicy() {
    }

    public record SummaryMember(String name, String status, String task, String resultSummary, String errorMessage) {
    }

    /**
     * 团队终态：全部完成→completed；有完成也有失败/超时/取消→partial；一个都没完成或空表→failed。
     */
    public static String terminalStatus(Collection<String> memberStatuses) {
        if (memberStatuses == null || memberStatuses.isEmpty()) {
            return "failed";
        }
        int completed = 0;
        for (String status : memberStatuses) {
            if ("completed".equals(status)) {
                completed++;
            }
        }
        if (completed == memberStatuses.size()) {
            return "completed";
        }
        return completed > 0 ? "partial" : "failed";
    }

    public static boolean allTerminal(Collection<String> memberStatuses) {
        if (memberStatuses == null || memberStatuses.isEmpty()) {
            return false;
        }
        for (String status : memberStatuses) {
            if (!TERMINAL.contains(status)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 解析 plan_json 里的计划成员 expertId（字符串与数字都认，去重、保持顺序，缺字段 / 非数字忽略）。
     * 空串 / null / 非法 JSON / 结构不对一律返回空表——调用方拿到空表必须沿用旧行为，不能当成「没有计划成员」去收尾。
     * 这是 plan_json 的第三处解析（另两处：AssistantExpertTeamRunService.parsePlan、
     * ExpertTeamSummaryGatewayImpl.planSteps），改 plan_json 结构时三处一起改。
     */
    public static List<Long> plannedExpertIds(String planJson) {
        if (planJson == null || planJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode root = JSON.readTree(planJson);
            JsonNode members = root == null ? null : root.get("members");
            if (members == null || !members.isArray()) {
                return List.of();
            }
            LinkedHashSet<Long> ids = new LinkedHashSet<>();
            for (JsonNode member : members) {
                Long id = expertId(member == null ? null : member.get("expertId"));
                if (id != null) {
                    ids.add(id);
                }
            }
            return List.copyOf(ids);
        } catch (Exception e) {
            return List.of();
        }
    }

    private static Long expertId(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.isIntegralNumber() && node.canConvertToLong() ? node.asLong() : null;
        }
        try {
            return Long.parseLong(node.asText().trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * 解析成员 usage_json：只认真实回传的 inputTokens / outputTokens / totalTokens / modelCalls，
     * 缺失/为 null 一律保留 null（不编造 0）；空串/非法 JSON 返回 null。
     */
    public static AssistantExpertTeamRunUsageVo parseUsage(String usageJson) {
        if (usageJson == null || usageJson.isBlank()) {
            return null;
        }
        try {
            JsonNode root = JSON.readTree(usageJson);
            if (root == null || !root.isObject()) {
                return null;
            }
            return new AssistantExpertTeamRunUsageVo(
                longField(root, "inputTokens"),
                longField(root, "outputTokens"),
                longField(root, "totalTokens"),
                longField(root, "modelCalls"));
        } catch (Exception e) {
            return null;
        }
    }

    private static Long longField(JsonNode root, String field) {
        JsonNode n = root.get(field);
        return n == null || n.isNull() || !n.isNumber() ? null : n.asLong();
    }

    /**
     * 汇总 prompt（计划 §7.8）：系统角色 + 成员结果清单 + 硬规矩（只基于已给结果、未完成写明缺口、不编造、
     * 不重试、不自动加成员、全部失败只说明原因与可重试提示、≤800 字）。
     */
    public static String summaryPrompt(String teamName, String leadName, String question,
                                       List<SummaryMember> members) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是专家团「").append(nvl(teamName)).append("」的主理人 ")
            .append(nvl(leadName)).append("，现在做本轮汇总。\n");
        if (question != null && !question.isBlank()) {
            sb.append("用户问题：").append(question.trim()).append('\n');
        }
        sb.append("成员执行结果：\n");
        boolean anyCompleted = false;
        int i = 1;
        for (SummaryMember m : members == null ? List.<SummaryMember>of() : members) {
            if ("completed".equals(m.status())) {
                anyCompleted = true;
            }
            sb.append(i++).append(". ").append(nvl(m.name())).append("｜").append(nvl(m.status()))
                .append("｜任务：").append(nvl(m.task())).append('\n');
            if (m.resultSummary() != null && !m.resultSummary().isBlank()) {
                sb.append("   结果：").append(m.resultSummary().trim()).append('\n');
            }
            if (m.errorMessage() != null && !m.errorMessage().isBlank()) {
                sb.append("   失败原因：").append(m.errorMessage().trim()).append('\n');
            }
        }
        if (!anyCompleted) {
            sb.append("注意：全部成员均未完成，只说明失败原因与可重试提示，不要给出结论。\n");
        }
        sb.append("硬规矩：\n");
        sb.append("- 只基于以上已给结果汇总，不编造未出现的内容。\n");
        sb.append("- 未完成的成员必须写明「未完成 + 原因 + 不包含哪项」，不得替它补全结论。\n");
        sb.append("- 不自动重试、不自动增加成员。\n");
        sb.append("- 全部成员均未完成时：只说明失败原因与可重试提示，不要给出结论。\n");
        sb.append("- 全文不超过 800 字。\n");
        return sb.toString();
    }

    /** 确定性兜底消息（不调模型、不编造）：汇总生成失败时逐成员列状态与摘要。 */
    public static String fallbackSummary(String reason, List<SummaryMember> members) {
        StringBuilder sb = new StringBuilder();
        sb.append("汇总生成失败（").append(nvl(reason)).append("）。以下是各成员结果：\n");
        for (SummaryMember m : members == null ? List.<SummaryMember>of() : members) {
            sb.append("- ").append(nvl(m.name())).append("：").append(nvl(m.status()));
            if (m.errorMessage() != null && !m.errorMessage().isBlank()) {
                sb.append("（").append(m.errorMessage().trim()).append("）");
            }
            sb.append("｜任务：").append(nvl(m.task()));
            if (m.resultSummary() != null && !m.resultSummary().isBlank()) {
                sb.append("｜结果：").append(m.resultSummary().trim());
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }
}

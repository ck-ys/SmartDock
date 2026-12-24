package com.smartdock.assistant.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.gateway.ExpertTeamSummaryGateway;
import com.smartdock.assistant.domain.gateway.ReadOnlyAgentGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantExpertTeamRun;
import com.smartdock.assistant.domain.model.AssistantSubagentRun;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamRunMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.service.MessageWriteService;
import com.smartdock.assistant.support.ExpertTeamRunPolicy;
import com.smartdock.assistant.support.ExpertTeamRunPolicy.SummaryMember;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatUsage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.service.ISysPermissionService;
import org.dromara.system.service.ISysUserService;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 专家团汇总网关实现（第三期，计划 §7.8）：照 AutomationRunner 的只读装配用法——
 * createReadOnly + RuntimeContext(t:tenant:user, sessionId=thread) + call().block(180s)，
 * 不调 tryTurn、不注册 submit_team_plan/dispatch_subagent；汇总 runId 固定 "team-sum-<teamRunId>"。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExpertTeamSummaryGatewayImpl implements ExpertTeamSummaryGateway {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration RUN_TIMEOUT = Duration.ofSeconds(180);

    private final AssistantExpertTeamRunMapper teamRunMapper;
    private final AssistantSubagentRunMapper subagentRunMapper;
    private final AssistantConversationMapper conversationMapper;
    private final ReadOnlyAgentGateway agentGateway;
    private final MessageWriteService messageWriteService;
    private final ISysUserService userService;
    private final ISysPermissionService permissionService;

    @Override
    public void summarize(String tenantId, Long teamRunId) {
        AssistantExpertTeamRun run;
        AssistantConversation conv;
        List<SummaryMember> members;
        try {
            run = teamRunMapper.selectByIdTenant(tenantId, teamRunId);
            if (run == null || !"completed".equals(run.getStatus()) && !"partial".equals(run.getStatus())
                && !"failed".equals(run.getStatus())) {
                return;
            }
            conv = conversationMapper.selectByThread(tenantId, run.getParentThreadId());
            if (conv == null || !run.getUserId().equals(conv.getUserId())) {
                teamRunMapper.updateSummaryError(tenantId, teamRunId, conv == null ? "会话不存在" : "会话已不属于开团人");
                return;
            }
            members = summaryMembers(tenantId, run);
        } catch (Throwable t) {
            log.warn("[ExpertTeam] 汇总前置查询失败 teamRun={}: {}", teamRunId, t.toString());
            try {
                teamRunMapper.updateSummaryError(tenantId, teamRunId, friendly(t));
            } catch (Exception ignore) {
                // 前置查询与错误回写同时失败：交给前端轮询上限兜底
            }
            return;
        }
        ReActAgent agent = null;
        Long messageId = null;
        try {
            LoginUser user = buildUser(run.getUserId(), tenantId);
            String prompt = ExpertTeamRunPolicy.summaryPrompt(run.getTeamName(), leadName(run),
                run.getQuestion(), members);
            agent = agentGateway.createReadOnly(user, run.getParentThreadId(), Set.of(), new HashSet<>());
            if (agent == null) {
                throw new ServiceException("只读模型装配失败");
            }
            // 汇总与主会话使用不同 sessionId：避免把内部汇总提示词和成员原始输出写进主会话状态槽
            RuntimeContext ctx = RuntimeContext.builder()
                .userId("t:" + tenantId + ":" + run.getUserId())
                .sessionId("team-sum-" + teamRunId)
                .build();
            Msg msg = agent.call(prompt, ctx).block(RUN_TIMEOUT);
            String answer = msg == null ? null : msg.getTextContent();
            if (answer == null || answer.isBlank()) {
                throw new ServiceException("模型没有返回内容");
            }
            Long summaryTokens = summaryTokens(msg);
            messageId = messageWriteService.appendAssistantMessage(tenantId, conv.getId(),
                run.getUserId(), answer, null, "normal", (String) null, summaryTokens);
            if (messageId != null) {
                try {
                    teamRunMapper.updateSummaryMessage(tenantId, teamRunId, messageId);
                } catch (Exception e) {
                    log.warn("[ExpertTeam] 汇总消息已落库但回写状态失败 teamRun={}: {}", teamRunId, e.toString());
                    try {
                        teamRunMapper.updateSummaryError(tenantId, teamRunId, "汇总已生成，请刷新查看");
                    } catch (Exception ignore) {
                        // 前端轮询上限兜底
                    }
                }
            }
        } catch (Throwable t) {
            log.warn("[ExpertTeam] 汇总失败 teamRun={}: {}", teamRunId, t.toString());
            if (agent != null) {
                try {
                    agent.interrupt();
                } catch (Throwable ignore) {
                    // 中断失败不影响兜底
                }
            }
            if (messageId == null) {
                writeFallback(tenantId, teamRunId, run.getUserId(), conv, members, friendly(t));
            }
        } finally {
            if (agent != null) {
                try {
                    agent.close();
                } catch (Throwable ignore) {
                    // 关闭失败不影响已落库的汇总/兜底
                }
            }
        }
    }

    @Override
    public void fallback(String tenantId, Long teamRunId, String reason) {
        try {
            AssistantExpertTeamRun run = teamRunMapper.selectByIdTenant(tenantId, teamRunId);
            if (run == null) {
                return;
            }
            AssistantConversation conv = conversationMapper.selectByThread(tenantId, run.getParentThreadId());
            if (conv == null || !run.getUserId().equals(conv.getUserId())) {
                teamRunMapper.updateSummaryError(tenantId, teamRunId, reason);
                return;
            }
            writeFallback(tenantId, teamRunId, run.getUserId(), conv, summaryMembers(tenantId, run), reason);
        } catch (Throwable t) {
            log.warn("[ExpertTeam] 兜底前置查询失败 teamRun={}: {}", teamRunId, t.toString());
            try {
                teamRunMapper.updateSummaryError(tenantId, teamRunId, reason);
            } catch (Exception ignore) {
                // 前端轮询上限兜底
            }
        }
    }

    private void writeFallback(String tenantId, Long teamRunId, Long runUserId, AssistantConversation conv,
                               List<SummaryMember> members, String reason) {
        try {
            String text = ExpertTeamRunPolicy.fallbackSummary(reason, members);
            Long messageId = messageWriteService.appendAssistantMessage(tenantId, conv.getId(),
                runUserId, text, null, "error", (String) null);
            if (messageId != null) {
                try {
                    teamRunMapper.updateSummaryMessage(tenantId, teamRunId, messageId);
                } catch (Exception e) {
                    log.warn("[ExpertTeam] 兜底消息已落库但回写状态失败 teamRun={}: {}", teamRunId, e.toString());
                }
            }
        } catch (Exception e) {
            log.warn("[ExpertTeam] 兜底消息落库失败 teamRun={}: {}", teamRunId, e.toString());
        }
        try {
            teamRunMapper.updateSummaryError(tenantId, teamRunId, reason);
        } catch (Exception e) {
            log.warn("[ExpertTeam] 兜底 summary_error 落库失败 teamRun={}: {}", teamRunId, e.toString());
        }
    }

    private List<SummaryMember> summaryMembers(String tenantId, AssistantExpertTeamRun run) {
        List<AssistantSubagentRun> rows = subagentRunMapper.selectByTeamRunId(tenantId, run.getId());
        List<AssistantSubagentRun> safeRows = rows == null ? List.of() : rows;
        Map<Long, AssistantSubagentRun> byExpert = new HashMap<>();
        for (AssistantSubagentRun r : safeRows) {
            if (r.getDefId() != null && !byExpert.containsKey(r.getDefId())) {
                byExpert.put(r.getDefId(), r);
            }
        }
        List<SummaryMember> out = new ArrayList<>();
        for (JsonNode step : planSteps(run.getPlanJson())) {
            Long expertId = longOf(step.get("expertId"));
            AssistantSubagentRun row = expertId == null ? null : byExpert.remove(expertId);
            String name = textOf(step.get("name"));
            if (row == null) {
                out.add(new SummaryMember(name, "failed", textOf(step.get("task")), null, "未启动"));
            } else {
                out.add(new SummaryMember(
                    row.getDefName() == null ? name : row.getDefName(),
                    row.getStatus(),
                    row.getTaskText() == null ? textOf(step.get("task")) : row.getTaskText(),
                    row.getResultSummary(),
                    row.getErrorMessage()));
            }
        }
        for (AssistantSubagentRun left : byExpert.values()) {
            out.add(new SummaryMember(left.getDefName(), left.getStatus(), left.getTaskText(),
                left.getResultSummary(), left.getErrorMessage()));
        }
        return out;
    }

    private static List<JsonNode> planSteps(String planJson) {
        List<JsonNode> out = new ArrayList<>();
        if (planJson == null || planJson.isBlank()) {
            return out;
        }
        try {
            JsonNode root = JSON.readTree(planJson);
            JsonNode members = root == null ? null : root.get("members");
            if (members != null && members.isArray()) {
                for (JsonNode n : members) {
                    out.add(n);
                }
            }
        } catch (Exception ignore) {
            // 计划 JSON 损坏时退化为仅按运行行汇总
        }
        return out;
    }

    private String leadName(AssistantExpertTeamRun run) {
        String raw = run.getMemberSnapshotJson();
        if (raw == null || raw.isBlank()) {
            return "主理人";
        }
        try {
            JsonNode root = JSON.readTree(raw);
            JsonNode lead = root == null ? null : root.get("lead");
            String name = lead == null ? null : textOf(lead.get("name"));
            return name == null || name.isBlank() ? "主理人" : name;
        } catch (Exception e) {
            return "主理人";
        }
    }

    private static String textOf(JsonNode n) {
        return n == null || n.isNull() ? null : n.asText();
    }

    private static Long longOf(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        if (n.isNumber()) {
            return n.asLong();
        }
        try {
            return Long.parseLong(n.asText().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 汇总消息记录末次模型调用上下文占用（input+output 兜底），供主理人用量卡把汇总部分加进来 */
    private static Long summaryTokens(Msg msg) {
        ChatUsage usage = msg == null ? null : msg.getUsage();
        if (usage == null) {
            return null;
        }
        int total = usage.getTotalTokens() > 0 ? usage.getTotalTokens()
            : Math.max(0, usage.getInputTokens()) + Math.max(0, usage.getOutputTokens());
        return total > 0 ? (long) total : null;
    }

    private static String friendly(Throwable t) {
        String name = t.getClass().getSimpleName().toLowerCase();
        String msg = t.getMessage();
        if (name.contains("timeout") || (msg != null && msg.toLowerCase().contains("timeout"))) {
            return "模型超时";
        }
        if (t instanceof ServiceException && msg != null && !msg.isBlank()) {
            return msg.length() > 120 ? msg.substring(0, 120) : msg;
        }
        return "系统异常";
    }

    private LoginUser buildUser(Long userId, String tenantId) {
        SysUserVo u = userService.selectUserById(userId);
        if (u == null) {
            throw new ServiceException("发起人账号不存在，汇总无法执行");
        }
        if (!tenantId.equals(u.getTenantId())) {
            throw new ServiceException("发起人已不在这个单位，汇总无法执行");
        }
        if (!"0".equals(u.getStatus())) {
            throw new ServiceException("发起人账号已停用，汇总无法执行");
        }
        Set<String> perms = permissionService.getMenuPermission(userId);
        if (perms == null || (!perms.contains("*:*:*") && !perms.contains("smartdock:assistant:use"))) {
            throw new ServiceException("发起人已没有使用 AI 助手的权限，汇总无法执行");
        }
        LoginUser user = new LoginUser();
        user.setTenantId(u.getTenantId());
        user.setUserId(userId);
        user.setDeptId(u.getDeptId());
        user.setUsername(u.getUserName());
        user.setNickname(u.getNickName());
        user.setUserType(u.getUserType());
        user.setMenuPermission(perms);
        user.setRolePermission(permissionService.getRolePermission(userId));
        return user;
    }
}

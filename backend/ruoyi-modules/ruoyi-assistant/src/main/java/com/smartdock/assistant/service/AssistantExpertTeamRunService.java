package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.domain.gateway.ReadOnlyAgentGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantExpertTeam;
import com.smartdock.assistant.domain.model.AssistantExpertTeamMember;
import com.smartdock.assistant.domain.model.AssistantExpertTeamRun;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.model.AssistantSubagentRun;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamRunListVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamRunMemberVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamRunPlanStepVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamRunUsageVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamRunVo;
import com.smartdock.assistant.engine.core.AssistantTeamPlanSignal;
import com.smartdock.assistant.engine.core.SubagentParentSnapshotRegistry;
import com.smartdock.assistant.engine.subagent.SubagentDefSnapshot;
import com.smartdock.assistant.engine.subagent.SubagentDispatcher;
import com.smartdock.assistant.engine.subagent.SubagentParentSnapshot;
import com.smartdock.assistant.engine.subagent.SubagentRunnerService;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamMemberMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamRunMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.support.ExpertSnapshot;
import com.smartdock.assistant.support.ExpertTeamRunPolicy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.service.ISysPermissionService;
import org.dromara.system.service.ISysUserService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 专家团开团服务（第三期，计划 §6.2 / §7.3）：计划 → 确认（CAS + 冻结快照 + 逐成员派工）→ 取消 / 停止 / 查询。
 *
 * <p>确认前不启动任何成员；确认后按计划顺序逐成员经运行器派工（运行器自身 3 并发上限排队），
 * 每个成员运行行带 {@code team_run_id}；ERROR/REJECTED 不中断其余成员（VO 里以「未启动」呈现）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantExpertTeamRunService {

    public static final int MAX_PLAN_STEPS = 8;
    public static final int MAX_TASK_CODE_POINTS = 4000;
    public static final int MAX_QUESTION_LENGTH = 2000;
    public static final int BY_THREAD_LIMIT = 10;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AssistantExpertTeamRunMapper teamRunMapper;
    private final AssistantExpertTeamMapper teamMapper;
    private final AssistantExpertTeamMemberMapper memberMapper;
    private final AssistantSubagentDefMapper defMapper;
    private final AssistantConversationMapper conversationMapper;
    private final AssistantSubagentRunMapper subagentRunMapper;
    private final AssistantMessageMapper messageMapper;
    private final AssistantExpertService expertService;
    private final AssistantExpertTeamService teamService;
    private final SubagentRunnerService runnerService;
    private final SubagentParentSnapshotRegistry parentRegistry;
    private final ReadOnlyAgentGateway agentGateway;
    private final AssistantTeamPlanSignal teamPlanSignal;
    private final ISysUserService userService;
    private final ISysPermissionService permissionService;

    public record SubmitStep(Long expertId, String task) {
    }

    public record SubmitPlanResult(Long teamRunId, String teamName, List<String> memberNames) {
    }

    private record PlanStep(Long expertId, String name, String color, String icon, String task, Integer version) {
    }

    private record FrozenMember(Long expertId, String name, String color, String icon, String task,
                                ExpertSnapshot snapshot, AssistantSubagentDef def) {
    }

    private record FrozenPlan(Long leadId, String leadName, Integer leadVersion, String leadHash,
                              List<FrozenMember> members) {
    }

    // ------------------------------------------------------------------ 计划提交（工具调用）

    @Transactional(rollbackFor = Exception.class)
    public SubmitPlanResult submitPlan(String tenantId, Long userId, String threadId, String parentRunId,
                                       String question, List<SubmitStep> steps) {
        if (threadId == null || threadId.isBlank()) {
            throw new ServiceException("缺少会话标识", 400);
        }
        AssistantConversation conv = conversationMapper.selectByThread(tenantId, threadId);
        if (conv == null || userId == null || !userId.equals(conv.getUserId())) {
            throw new ServiceException("会话不存在或无权访问", 403);
        }
        if (conv.getTeamId() == null) {
            throw new ServiceException("当前会话未绑定专家团", 409);
        }
        AssistantExpertTeam team = teamMapper.selectByIdTenant(tenantId, conv.getTeamId());
        if (team == null) {
            throw new ServiceException("专家团暂不可用：专家团不存在或已删除，请联系管理员修团", 409);
        }
        String problem = teamService.availabilityProblem(tenantId, team.getId());
        if (problem != null) {
            throw new ServiceException("专家团暂不可用：" + problem + "，请联系管理员修团", 409);
        }
        List<AssistantExpertTeamMember> members = memberMapper.listByTeam(tenantId, team.getId());
        Set<Long> memberIds = new LinkedHashSet<>();
        for (AssistantExpertTeamMember m : members == null ? List.<AssistantExpertTeamMember>of() : members) {
            memberIds.add(m.getExpertId());
        }
        Set<Long> allIds = new LinkedHashSet<>();
        allIds.add(team.getLeadExpertId());
        allIds.addAll(memberIds);
        Map<Long, AssistantSubagentDef> defMap = loadDefs(tenantId, allIds);
        AssistantSubagentDef lead = defMap.get(team.getLeadExpertId());
        String leadName = lead == null ? "主理人" : lead.getName();

        List<SubmitStep> safeSteps = steps == null ? List.of() : steps;
        if (safeSteps.isEmpty()) {
            throw new ServiceException("至少安排 1 位成员", 400);
        }
        if (safeSteps.size() > MAX_PLAN_STEPS) {
            throw new ServiceException("一次最多安排 8 位成员", 400);
        }
        Set<Long> seen = new LinkedHashSet<>();
        List<PlanStep> planSteps = new ArrayList<>();
        List<AssistantTeamPlanSignal.PlanMember> signalMembers = new ArrayList<>();
        List<String> memberNames = new ArrayList<>();
        for (SubmitStep step : safeSteps) {
            if (step == null || step.expertId() == null) {
                throw new ServiceException("成员编号不能为空", 400);
            }
            Long expertId = step.expertId();
            if (expertId.equals(team.getLeadExpertId())) {
                throw new ServiceException("主理人不能把任务派给自己", 400);
            }
            if (!memberIds.contains(expertId)) {
                throw new ServiceException("成员不在当前专家团成员里", 400);
            }
            if (!seen.add(expertId)) {
                throw new ServiceException("同一成员只能派一项任务", 400);
            }
            String task = step.task() == null ? "" : step.task().trim();
            if (task.isEmpty()) {
                throw new ServiceException("任务说明不能为空", 400);
            }
            if (task.codePointCount(0, task.length()) > MAX_TASK_CODE_POINTS) {
                throw new ServiceException("任务说明最多 4000 字", 400);
            }
            AssistantSubagentDef d = defMap.get(expertId);
            String name = d == null ? "未知专家" : d.getName();
            String color = d == null ? null : d.getColor();
            String icon = d == null ? null : d.getIcon();
            Integer version = d == null ? null : d.getVersion();
            planSteps.add(new PlanStep(expertId, name, color, icon, task, version));
            signalMembers.add(new AssistantTeamPlanSignal.PlanMember(
                String.valueOf(expertId), name, color, icon, task, version));
            memberNames.add(name);
        }
        String safeQuestion = trimQuestion(question);
        String planJson = buildPlanJson(planSteps);

        teamRunMapper.cancelPendingByThread(tenantId, threadId, "已改计划");
        AssistantExpertTeamRun run = new AssistantExpertTeamRun();
        run.setId(IdWorker.getId());
        run.setTenantId(tenantId);
        run.setUserId(userId);
        run.setTeamId(team.getId());
        run.setTeamName(team.getName());
        run.setParentThreadId(threadId);
        run.setParentRunId(parentRunId);
        run.setQuestion(safeQuestion);
        run.setPlanJson(planJson);
        run.setStatus("pending_confirm");
        run.setLockVersion(0);
        run.setCreateBy(userId);
        run.setUpdateBy(userId);
        teamRunMapper.insertOne(run);

        AssistantTeamPlanSignal.TeamPlanPayload payload = new AssistantTeamPlanSignal.TeamPlanPayload(
            String.valueOf(run.getId()), String.valueOf(team.getId()), team.getName(), leadName,
            signalMembers, safeQuestion);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    teamPlanSignal.submit(tenantId, userId, threadId, payload);
                }
            });
        } else {
            teamPlanSignal.submit(tenantId, userId, threadId, payload);
        }
        return new SubmitPlanResult(run.getId(), team.getName(), memberNames);
    }

    // ------------------------------------------------------------------ 确认

    public AssistantExpertTeamRunVo confirm(String tenantId, Long userId, Long id) {
        AssistantExpertTeamRun run = teamRunMapper.selectByIdTenant(tenantId, id);
        if (run == null) {
            throw new ServiceException("开团记录不存在", 404);
        }
        if (userId == null || !userId.equals(run.getUserId())) {
            throw new ServiceException("开团记录不存在", 404);
        }
        AssistantConversation ownerConv = conversationMapper.selectByThread(tenantId, run.getParentThreadId());
        if (ownerConv == null || !userId.equals(ownerConv.getUserId())) {
            throw new ServiceException("会话不存在或无权访问", 404);
        }
        if (!"pending_confirm".equals(run.getStatus())) {
            if ("cancelled".equals(run.getStatus())) {
                throw new ServiceException("计划已取消或已失效", 409);
            }
            return toVo(tenantId, userId, run, memberRows(tenantId, id));
        }
        String problem = teamService.availabilityProblem(tenantId, run.getTeamId());
        if (problem != null) {
            throw new ServiceException("专家团暂不可用：" + problem + "，请联系管理员修团", 409);
        }
        List<PlanStep> steps = parsePlan(run.getPlanJson());
        if (steps.isEmpty()) {
            throw new ServiceException("派工计划为空，请重新生成计划", 409);
        }
        if (teamRunMapper.countRunningByThread(tenantId, run.getParentThreadId(), id) > 0) {
            throw new ServiceException("当前会话还有专家团在执行，请先停止或等它完成", 409);
        }
        FrozenPlan frozen = freeze(tenantId, run.getTeamId(), steps);
        String memberSnapshotJson = buildMemberSnapshotJson(frozen);
        int lockVersion = run.getLockVersion() == null ? 0 : run.getLockVersion();
        LocalDateTime now = LocalDateTime.now();
        int updated;
        try {
            updated = teamRunMapper.markRunning(tenantId, id, lockVersion, now, memberSnapshotJson);
        } catch (DuplicateKeyException e) {
            // 并发确认撞 DB 部分唯一索引（uk_asst_expert_team_run_running）：应用层预检之后仍可能两请求同时通过
            throw new ServiceException("当前会话还有专家团在执行，请先停止或等它完成", 409);
        }
        if (updated == 0) {
            AssistantExpertTeamRun latest = teamRunMapper.selectByIdTenant(tenantId, id);
            if (latest == null) {
                throw new ServiceException("开团记录不存在", 404);
            }
            if ("cancelled".equals(latest.getStatus())) {
                throw new ServiceException("计划已取消或已失效", 409);
            }
            return toVo(tenantId, userId, latest, memberRows(tenantId, id));
        }
        SubagentParentSnapshot parent = parentRegistry.get(tenantId, userId, run.getParentThreadId());
        if (parent == null) {
            parent = rebuildParentSnapshot(tenantId, userId, run.getParentThreadId());
        }
        if (parent == null) {
            teamRunMapper.revertConfirm(tenantId, id, lockVersion + 1);
            throw new ServiceException("会话上下文已失效，请重新发送问题后再确认计划", 409);
        }
        SubagentParentSnapshot dispatchParent = withParentRunId(parent, run.getParentRunId());
        for (FrozenMember m : frozen.members()) {
            String currentStatus = teamRunMapper.selectStatus(tenantId, id);
            if (currentStatus != null && !"running".equals(currentStatus)) {
                log.info("[ExpertTeam] 确认派工中途已停止 teamRun={} status={}", id, currentStatus);
                break;
            }
            SubagentDefSnapshot def = toDefSnapshot(tenantId, m);
            try {
                SubagentDispatcher.DispatchOutcome outcome =
                    runnerService.dispatch(dispatchParent, def, m.task(), false, id);
                if (outcome != null && ("ERROR".equals(outcome.status()) || "REJECTED".equals(outcome.status()))) {
                    log.warn("[ExpertTeam] 成员未启动 teamRun={} expert={} status={} msg={}",
                        id, m.expertId(), outcome.status(), outcome.message());
                }
            } catch (RuntimeException e) {
                log.warn("[ExpertTeam] 成员派工异常 teamRun={} expert={}: {}", id, m.expertId(), e.toString());
            }
        }
        // 派工期间若被停止：补扫一次，清掉停止快照之后才落库的迟到成员行
        if ("cancelled".equals(teamRunMapper.selectStatus(tenantId, id))) {
            try {
                runnerService.stopChildrenByTeamRun(tenantId, userId, id);
            } catch (RuntimeException e) {
                log.warn("[ExpertTeam] 停止后补扫成员失败 teamRun={}: {}", id, e.toString());
            }
        }
        run.setStatus("running");
        run.setLockVersion(lockVersion + 1);
        run.setConfirmedAt(now);
        run.setStartedAt(now);
        run.setMemberSnapshotJson(memberSnapshotJson);
        AssistantExpertTeamRunVo vo = toVo(tenantId, userId, run, memberRows(tenantId, id));
        String afterStatus = teamRunMapper.selectStatus(tenantId, id);
        if (afterStatus != null && !"running".equals(afterStatus)) {
            return withStatus(vo, afterStatus);
        }
        return vo;
    }

    private static AssistantExpertTeamRunVo withStatus(AssistantExpertTeamRunVo vo, String status) {
        boolean pending = "pending_confirm".equals(status);
        boolean running = "running".equals(status);
        return new AssistantExpertTeamRunVo(
            vo.id(), vo.teamId(), vo.teamName(), vo.userId(), vo.threadId(), vo.parentRunId(), vo.question(),
            status, vo.cancelReason(), vo.plan(), vo.members(), vo.leadTokens(), vo.summaryMessageId(),
            vo.summaryError(), vo.createdAt(), vo.confirmedAt(), vo.startedAt(), vo.endedAt(),
            vo.canConfirm() && pending, vo.canCancel() && pending, vo.canStop() && (pending || running));
    }

    // ------------------------------------------------------------------ 取消 / 停止

    public AssistantExpertTeamRunVo cancel(String tenantId, Long userId, Long id) {
        AssistantExpertTeamRun run = teamRunMapper.selectByIdTenant(tenantId, id);
        if (run == null) {
            throw new ServiceException("开团记录不存在", 404);
        }
        if (userId == null || !userId.equals(run.getUserId())) {
            throw new ServiceException("开团记录不存在", 404);
        }
        if ("running".equals(run.getStatus())) {
            throw new ServiceException("已开始执行，请使用停止", 409);
        }
        if (!"pending_confirm".equals(run.getStatus())) {
            return toVo(tenantId, userId, run, memberRows(tenantId, id));
        }
        int lockVersion = run.getLockVersion() == null ? 0 : run.getLockVersion();
        int updated = teamRunMapper.cancelPending(tenantId, id, "用户取消", lockVersion);
        if (updated == 0) {
            AssistantExpertTeamRun latest = teamRunMapper.selectByIdTenant(tenantId, id);
            if (latest == null) {
                throw new ServiceException("开团记录不存在", 404);
            }
            if ("running".equals(latest.getStatus())) {
                throw new ServiceException("已开始执行，请使用停止", 409);
            }
            return toVo(tenantId, userId, latest, memberRows(tenantId, id));
        }
        run.setStatus("cancelled");
        run.setCancelReason("用户取消");
        run.setEndedAt(LocalDateTime.now());
        return toVo(tenantId, userId, run, memberRows(tenantId, id));
    }

    public AssistantExpertTeamRunVo stop(String tenantId, Long userId, Long id) {
        AssistantExpertTeamRun run = teamRunMapper.selectByIdTenant(tenantId, id);
        if (run == null) {
            throw new ServiceException("开团记录不存在", 404);
        }
        if (userId == null || !userId.equals(run.getUserId())) {
            throw new ServiceException("开团记录不存在", 404);
        }
        if ("pending_confirm".equals(run.getStatus())) {
            int lockVersion = run.getLockVersion() == null ? 0 : run.getLockVersion();
            int updated = teamRunMapper.cancelPending(tenantId, id, "用户停止", lockVersion);
            if (updated == 1) {
                run.setStatus("cancelled");
                run.setCancelReason("用户停止");
                run.setEndedAt(LocalDateTime.now());
                return toVo(tenantId, userId, run, memberRows(tenantId, id));
            }
            AssistantExpertTeamRun latest = teamRunMapper.selectByIdTenant(tenantId, id);
            if (latest == null) {
                throw new ServiceException("开团记录不存在", 404);
            }
            run = latest;
        }
        if ("running".equals(run.getStatus())) {
            int lockVersion = run.getLockVersion() == null ? 0 : run.getLockVersion();
            int updated = teamRunMapper.cancelRunning(tenantId, id, "用户停止", lockVersion);
            if (updated == 1) {
                run.setStatus("cancelled");
                run.setCancelReason("用户停止");
                run.setEndedAt(LocalDateTime.now());
                stopChildrenSafely(tenantId, userId, id);
                return toVo(tenantId, userId, run, memberRows(tenantId, id));
            }
            AssistantExpertTeamRun latest = teamRunMapper.selectByIdTenant(tenantId, id);
            if (latest != null) {
                run = latest;
            }
        }
        if ("cancelled".equals(run.getStatus()) && !"pending_confirm".equals(run.getStatus())) {
            // 上次停止级联中途失败留下的活跃成员：重复点停止可做补偿清理
            stopChildrenSafely(tenantId, userId, id);
        }
        return toVo(tenantId, userId, run, memberRows(tenantId, id));
    }

    private void stopChildrenSafely(String tenantId, Long userId, Long id) {
        try {
            runnerService.stopChildrenByTeamRun(tenantId, userId, id);
        } catch (RuntimeException e) {
            log.warn("[ExpertTeam] 停止成员失败，尝试兜底置失败 teamRun={}: {}", id, e.toString());
            try {
                subagentRunMapper.failActiveByTeamRun(tenantId, id, "团队已停止");
            } catch (RuntimeException e2) {
                log.warn("[ExpertTeam] 兜底置失败成员也失败 teamRun={}: {}", id, e2.toString());
            }
        }
    }

    // ------------------------------------------------------------------ 查询

    public AssistantExpertTeamRunListVo byThread(String tenantId, Long userId, String threadId) {
        AssistantConversation conv = conversationMapper.selectByThread(tenantId, threadId);
        if (conv == null || userId == null || !userId.equals(conv.getUserId())) {
            throw new ServiceException("会话不存在或无权访问", 404);
        }
        List<AssistantExpertTeamRun> runs = teamRunMapper.listByThread(tenantId, threadId, userId, BY_THREAD_LIMIT);
        if (runs == null || runs.isEmpty()) {
            return new AssistantExpertTeamRunListVo(List.of());
        }
        List<Long> ids = new ArrayList<>();
        for (AssistantExpertTeamRun r : runs) {
            ids.add(r.getId());
        }
        List<AssistantSubagentRun> rows = subagentRunMapper.selectByTeamRuns(tenantId, ids);
        Map<Long, List<AssistantSubagentRun>> byRun = new HashMap<>();
        for (AssistantSubagentRun row : rows == null ? List.<AssistantSubagentRun>of() : rows) {
            byRun.computeIfAbsent(row.getTeamRunId(), k -> new ArrayList<>()).add(row);
        }
        List<AssistantExpertTeamRunVo> items = new ArrayList<>();
        for (AssistantExpertTeamRun r : runs) {
            items.add(toVo(tenantId, userId, r, byRun.getOrDefault(r.getId(), List.of())));
        }
        return new AssistantExpertTeamRunListVo(items);
    }

    public AssistantExpertTeamRunVo detail(String tenantId, Long userId, Long id) {
        AssistantExpertTeamRun run = teamRunMapper.selectByIdTenant(tenantId, id);
        if (run == null || userId == null || !userId.equals(run.getUserId())) {
            throw new ServiceException("开团记录不存在", 404);
        }
        return toVo(tenantId, userId, run, memberRows(tenantId, id));
    }

    // ------------------------------------------------------------------ 冻结与派工辅助

    private FrozenPlan freeze(String tenantId, Long teamId, List<PlanStep> steps) {
        AssistantExpertTeam team = teamMapper.selectByIdTenant(tenantId, teamId);
        if (team == null) {
            throw new ServiceException("专家团暂不可用：专家团不存在或已删除，请联系管理员修团", 409);
        }
        List<FrozenMember> out = new ArrayList<>();
        Long leadId = team.getLeadExpertId();
        ExpertSnapshot leadSnap;
        AssistantSubagentDef leadDef;
        try {
            leadSnap = expertService.verifySnapshot(tenantId, leadId);
            leadDef = defMapper.selectByIdTenant(tenantId, leadId);
        } catch (ServiceException e) {
            throw new ServiceException("专家团暂不可用：主理人配置已失效，请联系管理员修团", 409);
        }
        if (leadDef == null || leadSnap == null) {
            throw new ServiceException("专家团暂不可用：主理人不存在或已删除，请联系管理员修团", 409);
        }
        for (PlanStep step : steps) {
            ExpertSnapshot snap;
            AssistantSubagentDef def;
            try {
                snap = expertService.verifySnapshot(tenantId, step.expertId());
                def = defMapper.selectByIdTenant(tenantId, step.expertId());
            } catch (ServiceException e) {
                throw new ServiceException("专家团暂不可用：成员「" + step.name()
                    + "」配置已失效，请联系管理员修团", 409);
            }
            if (def == null || snap == null) {
                throw new ServiceException("专家团暂不可用：成员「" + step.name()
                    + "」不存在或已删除，请联系管理员修团", 409);
            }
            out.add(new FrozenMember(step.expertId(), def.getName(), def.getColor(), def.getIcon(),
                step.task(), snap, def));
        }
        return new FrozenPlan(leadId, leadDef.getName(), leadDef.getVersion(), leadDef.getSnapshotSha256(), out);
    }

    private SubagentDefSnapshot toDefSnapshot(String tenantId, FrozenMember m) {
        ExpertSnapshot snap = m.snapshot();
        String inject = snap.injectConventions();
        boolean injectConventions = inject != null && !inject.isBlank() && !"none".equalsIgnoreCase(inject.trim());
        return new SubagentDefSnapshot(m.expertId(), tenantId, snap.slug(), m.name(),
            m.color() != null ? m.color() : snap.color(), snap.modelConfigId(), snap.thinkTier(),
            snap.description(), snap.toolsMode(), new LinkedHashSet<>(snap.allowedTools()),
            snap.systemPrompt(), injectConventions, true, false);
    }

    private SubagentParentSnapshot withParentRunId(SubagentParentSnapshot p, String parentRunId) {
        if (parentRunId == null || parentRunId.isBlank()) {
            return p;
        }
        return new SubagentParentSnapshot(p.tenantId(), p.userId(), p.fileTenantId(), p.parentThreadId(),
            p.parentWorkspaceKey(), p.parentProjectScope(), parentRunId, p.roleLevel(), p.activeScope(),
            p.toolGate(), p.parentRegisteredTools(), p.autonomyLevel(), p.writeAllowed(), p.parentConfig(),
            p.parentThinkTier(), p.memoryOn(), p.parentSessionDir(), p.workspaceBase(), p.identity());
    }

    /**
     * 父快照兜底重建：只读网关触发工厂装配（工厂会把子体快照注册进 registry），再取一次。
     * 账号/权限任一不满足返回 null（调用方回滚确认并提示重发问题）。
     */
    private SubagentParentSnapshot rebuildParentSnapshot(String tenantId, Long userId, String threadId) {
        try {
            LoginUser user = buildUser(userId, tenantId);
            if (user == null) {
                return null;
            }
            agentGateway.rebuildParentSnapshot(user, threadId);
            return parentRegistry.get(tenantId, userId, threadId);
        } catch (RuntimeException e) {
            log.warn("[ExpertTeam] 兜底重建父快照失败 thread={}: {}", threadId, e.toString());
            return null;
        }
    }

    private LoginUser buildUser(Long userId, String tenantId) {
        SysUserVo u = userService.selectUserById(userId);
        if (u == null || !tenantId.equals(u.getTenantId()) || !"0".equals(u.getStatus())) {
            return null;
        }
        Set<String> perms = permissionService.getMenuPermission(userId);
        if (perms == null || (!perms.contains("*:*:*") && !perms.contains("smartdock:assistant:use"))) {
            return null;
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

    // ------------------------------------------------------------------ JSON 读写

    private String buildPlanJson(List<PlanStep> steps) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode arr = root.putArray("members");
        for (PlanStep s : steps) {
            ObjectNode n = arr.addObject();
            n.put("expertId", String.valueOf(s.expertId()));
            n.put("name", s.name());
            if (s.color() != null) {
                n.put("color", s.color());
            }
            if (s.icon() != null) {
                n.put("icon", s.icon());
            }
            n.put("task", s.task());
            if (s.version() != null) {
                n.put("version", s.version());
            }
        }
        return root.toString();
    }

    private String buildMemberSnapshotJson(FrozenPlan frozen) {
        ObjectNode root = JSON.createObjectNode();
        ObjectNode lead = root.putObject("lead");
        lead.put("expertId", frozen.leadId());
        lead.put("name", frozen.leadName());
        lead.put("version", frozen.leadVersion() == null ? 0 : frozen.leadVersion());
        lead.put("snapshotHash", frozen.leadHash() == null ? "" : frozen.leadHash());
        ArrayNode arr = root.putArray("members");
        for (FrozenMember m : frozen.members()) {
            ObjectNode n = arr.addObject();
            n.put("expertId", m.expertId());
            n.put("name", m.name());
            n.put("version", m.def().getVersion() == null ? 0 : m.def().getVersion());
            n.put("snapshotHash", m.def().getSnapshotSha256() == null ? "" : m.def().getSnapshotSha256());
            n.put("task", m.task());
        }
        return root.toString();
    }

    private List<PlanStep> parsePlan(String planJson) {
        List<PlanStep> out = new ArrayList<>();
        if (planJson == null || planJson.isBlank()) {
            return out;
        }
        try {
            JsonNode root = JSON.readTree(planJson);
            JsonNode arr = root == null ? null : root.get("members");
            if (arr == null || !arr.isArray()) {
                return out;
            }
            for (JsonNode n : arr) {
                Long expertId = longOf(n.get("expertId"));
                if (expertId == null) {
                    continue;
                }
                out.add(new PlanStep(expertId, textOf(n, "name"), textOf(n, "color"), textOf(n, "icon"),
                    textOf(n, "task"), intOf(n.get("version"))));
            }
        } catch (Exception e) {
            log.warn("[ExpertTeam] plan_json 解析失败: {}", e.toString());
        }
        return out;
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

    private static Integer intOf(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        if (n.isNumber()) {
            return n.asInt();
        }
        try {
            return Integer.parseInt(n.asText().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String textOf(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    // ------------------------------------------------------------------ VO 组装

    private List<AssistantSubagentRun> memberRows(String tenantId, Long teamRunId) {
        List<AssistantSubagentRun> rows = subagentRunMapper.selectByTeamRunId(tenantId, teamRunId);
        return rows == null ? List.of() : rows;
    }

    private AssistantExpertTeamRunVo toVo(String tenantId, Long userId, AssistantExpertTeamRun run,
                                          List<AssistantSubagentRun> rows) {
        List<PlanStep> planSteps = parsePlan(run.getPlanJson());
        Map<Long, Integer> snapshotVersions = parseSnapshotVersions(run.getMemberSnapshotJson());
        List<AssistantExpertTeamRunPlanStepVo> planVos = new ArrayList<>();
        for (PlanStep s : planSteps) {
            Integer version = snapshotVersions.getOrDefault(s.expertId(), s.version());
            planVos.add(new AssistantExpertTeamRunPlanStepVo(String.valueOf(s.expertId()), s.name(), s.color(),
                s.icon(), s.task(), version));
        }
        Map<Long, AssistantSubagentRun> rowByExpert = new HashMap<>();
        for (AssistantSubagentRun r : rows) {
            if (r.getDefId() != null && !rowByExpert.containsKey(r.getDefId())) {
                rowByExpert.put(r.getDefId(), r);
            }
        }
        List<AssistantExpertTeamRunMemberVo> memberVos = new ArrayList<>();
        String syntheticStatus = "cancelled".equals(run.getStatus()) ? "cancelled"
            : ("pending_confirm".equals(run.getStatus()) ? "waiting" : "failed");
        String syntheticError = "cancelled".equals(run.getStatus()) ? "已取消"
            : ("pending_confirm".equals(run.getStatus()) ? null : "未启动");
        for (PlanStep s : planSteps) {
            AssistantSubagentRun r = rowByExpert.remove(s.expertId());
            if (r == null) {
                memberVos.add(new AssistantExpertTeamRunMemberVo("", String.valueOf(s.expertId()), s.name(), s.color(),
                    s.icon(), s.task(), syntheticStatus, null, syntheticError, null, null));
            } else {
                memberVos.add(new AssistantExpertTeamRunMemberVo(
                    r.getSubagentRunId(), r.getDefId() == null ? null : String.valueOf(r.getDefId()),
                    r.getDefName(), s.color(), s.icon(),
                    r.getTaskText() == null ? s.task() : r.getTaskText(), r.getStatus(),
                    r.getResultSummary(), r.getErrorMessage(), r.getElapsedMs(),
                    ExpertTeamRunPolicy.parseUsage(r.getUsageJson())));
            }
        }
        for (AssistantSubagentRun r : rowByExpert.values()) {
            memberVos.add(new AssistantExpertTeamRunMemberVo(
                r.getSubagentRunId(), r.getDefId() == null ? null : String.valueOf(r.getDefId()),
                r.getDefName(), null, null,
                r.getTaskText(), r.getStatus(), r.getResultSummary(), r.getErrorMessage(),
                r.getElapsedMs(), ExpertTeamRunPolicy.parseUsage(r.getUsageJson())));
        }

        Long leadTokens = leadTokens(tenantId, userId, run);
        String status = run.getStatus();
        boolean pending = "pending_confirm".equals(status);
        boolean running = "running".equals(status);
        boolean owner = userId != null && userId.equals(run.getUserId());
        boolean canConfirm = pending && owner;
        boolean canCancel = pending && owner;
        boolean canStop = (pending || running) && owner;
        return new AssistantExpertTeamRunVo(
            String.valueOf(run.getId()),
            run.getTeamId() == null ? null : String.valueOf(run.getTeamId()),
            run.getTeamName(),
            run.getUserId() == null ? null : String.valueOf(run.getUserId()),
            run.getParentThreadId(),
            run.getParentRunId(),
            run.getQuestion(),
            status,
            run.getCancelReason(),
            new AssistantExpertTeamRunVo.Plan(planVos),
            memberVos,
            leadTokens,
            run.getSummaryMessageId() == null ? null : String.valueOf(run.getSummaryMessageId()),
            run.getSummaryError(),
            run.getCreateTime(),
            run.getConfirmedAt(),
            run.getStartedAt(),
            run.getEndedAt(),
            canConfirm,
            canCancel,
            canStop);
    }

    private Map<Long, Integer> parseSnapshotVersions(String snapshotJson) {
        Map<Long, Integer> out = new HashMap<>();
        if (snapshotJson == null || snapshotJson.isBlank()) {
            return out;
        }
        try {
            JsonNode root = JSON.readTree(snapshotJson);
            JsonNode arr = root == null ? null : root.get("members");
            if (arr != null && arr.isArray()) {
                for (JsonNode n : arr) {
                    Long id = longOf(n.get("expertId"));
                    Integer v = intOf(n.get("version"));
                    if (id != null && v != null) {
                        out.put(id, v);
                    }
                }
            }
        } catch (Exception ignore) {
            // 快照损坏时退回 plan_json 版本
        }
        return out;
    }

    private Long leadTokens(String tenantId, Long userId, AssistantExpertTeamRun run) {
        if (userId == null || run.getCreateTime() == null) {
            return null;
        }
        AssistantConversation conv = conversationMapper.selectByThread(tenantId, run.getParentThreadId());
        if (conv == null || conv.getId() == null) {
            return null;
        }
        LocalDateTime from = messageMapper.selectLatestUserTimeBefore(tenantId, conv.getId(), userId, run.getCreateTime());
        if (from == null) {
            from = run.getCreateTime();
        }
        LocalDateTime to = messageMapper.selectFirstAssistantTimeAfter(tenantId, conv.getId(), userId, run.getCreateTime());
        if (to == null) {
            to = run.getConfirmedAt() != null ? run.getConfirmedAt() : LocalDateTime.now();
        } else if (run.getConfirmedAt() != null && to.isAfter(run.getConfirmedAt())) {
            // 首条 assistant 消息是开团后的汇总消息（晚于确认时刻）：窗口截到确认时刻，避免把汇总算进主理人回合
            to = run.getConfirmedAt();
        }
        if (to.isBefore(from)) {
            to = from;
        }
        String threadId = run.getParentThreadId();
        Long sum = null;
        if (threadId != null && threadId.length() >= 8) {
            String sceneSuffix = ":th" + threadId.substring(threadId.length() - 8);
            sum = teamRunMapper.sumLeadTurnTokens(tenantId, userId, sceneSuffix, from, to);
        }
        long total = sum == null ? 0L : sum;
        if (run.getSummaryMessageId() != null) {
            AssistantMessage summary = messageMapper.selectByIdOwned(tenantId, userId, run.getSummaryMessageId());
            if (summary != null && summary.getTotalTokens() != null) {
                total += summary.getTotalTokens();
            }
        }
        return total > 0 ? total : null;
    }

    private Map<Long, AssistantSubagentDef> loadDefs(String tenantId, Set<Long> ids) {
        Map<Long, AssistantSubagentDef> map = new HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return map;
        }
        List<AssistantSubagentDef> defs = defMapper.selectByTenantAndIds(tenantId, ids);
        for (AssistantSubagentDef d : defs == null ? List.<AssistantSubagentDef>of() : defs) {
            map.put(d.getId(), d);
        }
        return map;
    }

    private String trimQuestion(String question) {
        if (question == null) {
            return null;
        }
        String t = question.trim();
        if (t.isEmpty()) {
            return null;
        }
        if (t.codePointCount(0, t.length()) > MAX_QUESTION_LENGTH) {
            int end = t.offsetByCodePoints(0, MAX_QUESTION_LENGTH);
            return t.substring(0, end);
        }
        return t;
    }
}

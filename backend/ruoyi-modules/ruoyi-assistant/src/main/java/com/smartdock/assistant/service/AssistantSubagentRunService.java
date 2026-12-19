package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantSubagentRun;
import com.smartdock.assistant.domain.vo.AssistantSubagentStopVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentTodoItemVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.support.SubagentRunStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

/**
 * 子智能体运行写服务（WP-A，执行计划 §4.4，2026-12-19）：停止接口 + 子体待办落库。
 *
 * <p>停止规则（§4.4）：仅父会话归属人可停（会话归属 + run.parent_thread_id/user_id 双校验，
 * 越权一律 404 防探测）。终态幂等返回 200 当前状态；waiting 且本实例未持有时直接置
 * {@code cancelled}（写 done 事件）；running/blocked 仅当本实例运行器
 * （{@link SubagentRunControl#owns}）持有才置 {@code cancel_requested='1'} 并请求取消，
 * 跨实例/无运行器返回 409「子智能体在另一个实例上运行，请稍后重试」。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantSubagentRunService {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CANCELLED_DONE_PAYLOAD =
        "{\"status\":\"cancelled\",\"elapsedMs\":0,\"usage\":null}";

    private final AssistantSubagentRunMapper runMapper;
    private final AssistantConversationMapper conversationMapper;
    private final ObjectProvider<SubagentRunControl> controlProvider;

    /** 注册只读守卫的裸 runId 兜底查询（租户 + runId 存在即视为子会话，403） */
    @jakarta.annotation.PostConstruct
    void registerReadOnlyGuardLookup() {
        SubagentReadOnlyGuard.configureRunIdLookup((tenantId, runId) ->
            tenantId != null && !tenantId.isBlank() && runId != null && !runId.isBlank()
                && runMapper.countRun(tenantId, runId) > 0);
    }

    /**
     * POST /runs/{runId}/stop：请求停止子智能体（幂等）。
     *
     * @return runId + 当前状态 + 人话说明
     */
    public AssistantSubagentStopVo stop(String tenantId, Long userId, String threadId, String runId) {
        requireTenant(tenantId);
        if (userId == null) {
            throw new ServiceException("未登录", 401);
        }
        if (threadId == null || threadId.isBlank()) {
            throw new ServiceException("缺少 threadId", 400);
        }
        if (runId == null || runId.isBlank()) {
            throw new ServiceException("runId 不能为空", 400);
        }
        AssistantConversation conv = conversationMapper.selectByThread(tenantId, threadId);
        if (conv == null || !Objects.equals(conv.getUserId(), userId)) {
            throw new ServiceException("会话不存在或无权访问", 404);
        }
        String rid = runId.trim();
        AssistantSubagentRun run = runMapper.selectByRunId(tenantId, rid);
        if (run == null || !Objects.equals(threadId, run.getParentThreadId())
            || !Objects.equals(userId, run.getUserId())) {
            throw new ServiceException("子智能体运行不存在或无权访问", 404);
        }
        String status = run.getStatus();
        if (SubagentRunStatus.isTerminal(status)) {
            log.info("[Subagent] 停止幂等：已终态 tenant={} user={} run={} status={}",
                tenantId, userId, rid, status);
            return new AssistantSubagentStopVo(rid, status, "子智能体已结束，无需停止");
        }
        if (!SubagentRunStatus.isActive(status)) {
            throw new ServiceException("子智能体当前状态不支持停止，请稍后重试", 409);
        }
        SubagentRunControl control = controlProvider == null ? null : controlProvider.getIfAvailable();
        boolean local = control != null && control.owns(rid);

        if (SubagentRunStatus.WAITING.equals(status)) {
            return stopWaiting(tenantId, userId, run, control, local);
        }
        return stopActive(tenantId, userId, run, control, local);
    }

    private AssistantSubagentStopVo stopWaiting(String tenantId, Long userId, AssistantSubagentRun run,
                                                 SubagentRunControl control, boolean local) {
        String rid = run.getSubagentRunId();
        if (!local) {
            // 单条 CTE 原子完成「waiting→cancelled + seq 高水位 + done 事件」：
            // 条件更新未命中（已被启动/其它完成方终结）时不写事件，保证 done 唯一且不漏。
            int rows;
            try {
                rows = runMapper.cancelWaitingWithDoneEvent(tenantId, rid, IdWorker.getId(),
                    CANCELLED_DONE_PAYLOAD);
            } catch (RuntimeException e) {
                log.warn("[Subagent] waiting 直接取消写终态/done 事件失败 run={}: {}", rid, e.toString());
                throw new ServiceException("取消排队中的子智能体失败，请稍后重试", 500);
            }
            if (rows == 0) {
                return raceResolved(tenantId, rid);
            }
            log.info("[Subagent] 取消排队中的子智能体 tenant={} user={} run={}", tenantId, userId, rid);
            return new AssistantSubagentStopVo(rid, SubagentRunStatus.CANCELLED, "已取消排队中的子智能体");
        }
        int rows = runMapper.requestCancel(tenantId, rid);
        if (rows == 0) {
            return raceResolved(tenantId, rid);
        }
        safeRequestStop(control, rid);
        log.info("[Subagent] 请求停止（等待中） tenant={} user={} run={}", tenantId, userId, rid);
        return new AssistantSubagentStopVo(rid, run.getStatus(), "已请求停止，子智能体稍后结束");
    }

    private AssistantSubagentStopVo stopActive(String tenantId, Long userId, AssistantSubagentRun run,
                                               SubagentRunControl control, boolean local) {
        String rid = run.getSubagentRunId();
        if (!local) {
            log.info("[Subagent] 停止拒绝（跨实例/非本实例） tenant={} user={} run={} ownerInstance={}",
                tenantId, userId, rid, run.getOwnerInstance());
            throw new ServiceException("子智能体在另一个实例上运行，请稍后重试", 409);
        }
        int rows = runMapper.requestCancel(tenantId, rid);
        if (rows == 0) {
            return raceResolved(tenantId, rid);
        }
        safeRequestStop(control, rid);
        log.info("[Subagent] 请求停止 tenant={} user={} run={} status={}", tenantId, userId, rid, run.getStatus());
        return new AssistantSubagentStopVo(rid, run.getStatus(), "已请求停止，子智能体稍后结束");
    }

    private AssistantSubagentStopVo raceResolved(String tenantId, String rid) {
        AssistantSubagentRun latest = runMapper.selectByRunId(tenantId, rid);
        if (latest != null && SubagentRunStatus.isTerminal(latest.getStatus())) {
            return new AssistantSubagentStopVo(rid, latest.getStatus(), "子智能体已结束，无需停止");
        }
        throw new ServiceException("子智能体状态已变化，请稍后重试", 409);
    }

    private static void safeRequestStop(SubagentRunControl control, String runId) {
        try {
            control.requestStop(runId);
        } catch (Exception e) {
            log.warn("[Subagent] 通知本实例运行器停止失败 run={}（cancel_requested 已落库，由心跳兜底）: {}",
                runId, e.toString());
        }
    }

    /**
     * 子体待办整表落库（WP-B {@code SubagentTodoTools} 调用）：写
     * {@code assistant_subagent_run.todo_items}（jsonb），事件由运行器另行追加。
     * 终态行被 Mapper 的终态谓词拒绝（更新 0 行），回读区分「不存在(404)」与「已终态(409)」。
     */
    public void saveTodo(String tenantId, String runId, List<AssistantSubagentTodoItemVo> items) {
        requireTenant(tenantId);
        if (runId == null || runId.isBlank()) {
            throw new ServiceException("runId 不能为空", 400);
        }
        String json;
        try {
            json = JSON.writeValueAsString(items == null ? List.of() : items);
        } catch (JsonProcessingException e) {
            throw new ServiceException("待办清单序列化失败，请重试", 500);
        }
        String rid = runId.trim();
        int rows = runMapper.updateTodo(tenantId, rid, json);
        if (rows == 0) {
            AssistantSubagentRun latest = runMapper.selectByRunId(tenantId, rid);
            if (latest == null) {
                throw new ServiceException("子智能体运行不存在", 404);
            }
            if (SubagentRunStatus.isTerminal(latest.getStatus())) {
                throw new ServiceException("子智能体已结束，无法更新待办", 409);
            }
            throw new ServiceException("子智能体状态已变化，请稍后重试", 409);
        }
    }

    private static void requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效", 403);
        }
    }
}

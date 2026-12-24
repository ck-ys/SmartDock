package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.domain.model.AssistantTodoItem;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 子智能体运行持久化端口（生产实现 {@link JdbcSubagentRunStore}，单测用内存实现）。
 *
 * <p>所有带租户的方法（除系统级启动恢复 {@link #listRunningStale}）都必须显式传 tenantId，
 * 实现必须把 tenant_id 写进 SQL 条件——异步线程不依赖 MyBatis 租户插件注入。</p>
 */
public interface SubagentRunStore {

    /** 插入新运行行（调用方给好 waiting 状态与基础字段；id 由实现生成，返回带 id 的行） */
    SubagentRunRow insertRun(SubagentRunRow row);

    /** 按租户 + 对外 runId 查一行；不存在返回 empty */
    Optional<SubagentRunRow> findRun(String tenantId, String runId);

    /** 某父会话（归属租户+用户）下所有活跃行（waiting/running/blocked），按创建顺序 */
    List<SubagentRunRow> listActiveByParent(String tenantId, Long userId, String parentThreadId);

    /**
     * 专家团停止级联：某次开团记录（归属租户+用户）下所有未终态运行行（running/waiting/blocked），
     * 按创建顺序。默认空表（旧测试假件零改动），生产实现按 team_run_id 查询。
     */
    default List<SubagentRunRow> listActiveByTeamRun(String tenantId, Long userId, Long teamRunId) {
        return List.of();
    }

    /**
     * 按父会话（归属租户+用户）+ 指定 runId 集合批量查（含终态；用于 wait_subagents 读取结果）。
     * runIds 为空返回空表。
     */
    List<SubagentRunRow> listByParentAndIds(String tenantId, Long userId, String parentThreadId,
                                            Collection<String> runIds);

    /**
     * 启动/定时恢复：跨租户扫描 running 且心跳超阈值（或心跳为空）的行。
     * 不按 owner 排除（同实例名下旧进程的悬空行也要回收），是否本实例真实持有由运行器按内存句柄判断。
     * 仅系统恢复使用，不接收外部请求入参；实现仍要求 tenant_id 非空谓词。
     */
    List<SubagentRunRow> listRunningStale(String excludeOwner, Instant heartbeatBefore);

    /**
     * 启动/定时恢复：跨租户扫描心跳超阈值（或心跳为空且 update/create 超阈值）的 waiting 行。
     * 是否本实例正在排队由运行器按内存队列判断后跳过，避免抢收本实例排队项。
     */
    List<SubagentRunRow> listWaitingStale(Instant heartbeatBefore);

    /**
     * 原子取消仍在 waiting 的行并补 done 事件（单条原子语句：只有 status='waiting' 才生效，返回是否取消）。
     * 用于失联 waiting 回收与已明确取消标记的排队项收尾。
     */
    boolean cancelWaitingWithDone(String tenantId, String runId, Instant now);

    /** waiting → running（带 cancel_requested='0' 条件，返回是否抢到） */
    boolean markRunning(String tenantId, String runId, String ownerInstance, Instant startedAt, Instant heartbeatAt);

    /** 心跳续期（仅活跃行）；返回是否命中 */
    boolean updateHeartbeat(String tenantId, String runId, Instant now);

    /** 更新 latest_action（仅活跃行） */
    boolean updateLatestAction(String tenantId, String runId, String latestAction, Instant now);

    /** 整表替换 run.todo_items（jsonb），并更新 update_time */
    boolean saveTodoItems(String tenantId, String runId, List<AssistantTodoItem> items, Instant now);

    /** 写 usage_json（jsonb） */
    boolean saveUsage(String tenantId, String runId, String usageJson, Instant now);

    /** 置 cancel_requested='1'（仅非终态；幂等） */
    boolean requestCancel(String tenantId, String runId, Instant now);

    /**
     * 终态收口（条件更新：只允许从未终态改成终态；重复调用返回 false 不改行）。
     * resultSummary / errorMessage / usageJson 传 null 表示不覆盖。
     */
    boolean finishRun(String tenantId, String runId, String terminalStatus, String resultSummary,
                      String errorMessage, String usageJson, Instant endedAt, long elapsedMs);

    /**
     * 终态收口 + 终态事件原子落库：要么终态行与全部终态事件一起提交，要么全部回滚（抛异常）。
     * CAS 未命中（运行已终态/不存在）返回 false 且不写任何事件；不得重复写终态事件。
     *
     * <p>默认实现仅供简单假实现/兼容：先 {@link #finishRun} 成功再按序 {@link #appendEvent}，
     * 非原子（中途失败会留下已终态行 + 部分事件）；生产实现 {@link JdbcSubagentRunStore}
     * 必须覆盖为单事务原子实现。</p>
     */
    default boolean finishRunWithEvents(String tenantId, String runId, String terminalStatus,
                                        String resultSummary, String errorMessage, String usageJson,
                                        Instant endedAt, long elapsedMs, List<TerminalEvent> events) {
        List<TerminalEvent> safeEvents = events == null ? List.of() : events;
        boolean updated = finishRun(tenantId, runId, terminalStatus, resultSummary, errorMessage,
            usageJson, endedAt, elapsedMs);
        if (!updated) {
            return false;
        }
        if (safeEvents.isEmpty()) {
            return true;
        }
        SubagentRunRow row = findRun(tenantId, runId).orElse(null);
        if (row == null) {
            throw new IllegalStateException("子智能体终态事件缺少运行行 run=" + runId);
        }
        for (TerminalEvent event : safeEvents) {
            if (event == null) {
                throw new IllegalArgumentException("终态事件不能为 null");
            }
            appendEvent(tenantId, row.userId(), row.parentThreadId(), runId, event.type(),
                event.payloadJson());
        }
        return true;
    }

    /** 终态事件（type + 已序列化 JSON payload；空串由实现归一为 {@code {}}） */
    record TerminalEvent(String type, String payloadJson) {
    }

    /**
     * 追加事件：同一 run 内 seq 从 1 原子递增（更新 run.seq 并返回），payload 为合法 JSON 字符串。
     */
    SubagentEventRow appendEvent(String tenantId, Long userId, String parentThreadId, String runId,
                                 String type, String payloadJson);

    /** 租户行为开关：{@code assistant_config.subagent_always_background}，无行/读不到默认 true */
    boolean alwaysBackground(String tenantId);
}

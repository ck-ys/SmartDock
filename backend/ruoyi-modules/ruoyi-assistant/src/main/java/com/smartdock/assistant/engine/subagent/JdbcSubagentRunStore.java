package com.smartdock.assistant.engine.subagent;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.type.TypeReference;
import com.smartdock.assistant.domain.model.AssistantSubagentEvent;
import com.smartdock.assistant.domain.model.AssistantSubagentRun;
import com.smartdock.assistant.domain.model.AssistantTodoItem;
import com.smartdock.assistant.mapper.AssistantSubagentEventMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.support.SubagentRunStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 子智能体运行持久化适配器（执行计划 §5 / 协作补充）：复用 WP-A 的带租户谓词 Mapper，
 * 少量原子/系统查询走 JdbcTemplate（同样显式写 {@code tenant_id} 条件），异步线程不依赖
 * MyBatis 租户插件。{@code @InterceptorIgnore(tenantLine="true")} 在 WP-A Mapper 类级已加。
 *
 * <p>时间列（LocalDateTime，GMT+8 墙上时间）与引擎 Instant 按固定 +08:00 互转。</p>
 */
@Slf4j
@Component
public class JdbcSubagentRunStore implements SubagentRunStore {

    private static final ZoneOffset ZONE = ZoneOffset.ofHours(8);
    private static final int EVENT_SEQ_RETRIES = 8;
    private static final String CANCELLED_DONE_PAYLOAD =
        "{\"status\":\"cancelled\",\"elapsedMs\":0,\"usage\":null}";

    private final AssistantSubagentRunMapper runMapper;
    private final AssistantSubagentEventMapper eventMapper;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate finishTx;

    public JdbcSubagentRunStore(AssistantSubagentRunMapper runMapper,
                                AssistantSubagentEventMapper eventMapper,
                                JdbcTemplate jdbc,
                                PlatformTransactionManager transactionManager) {
        this.runMapper = runMapper;
        this.eventMapper = eventMapper;
        this.jdbc = jdbc;
        this.finishTx = new TransactionTemplate(transactionManager);
    }

    // ---------------------------------------------------------------- 写入 / 状态

    @Override
    public SubagentRunRow insertRun(SubagentRunRow row) {
        Objects.requireNonNull(row, "row");
        if (row.tenantId() == null || row.tenantId().isBlank() || row.userId() == null
            || row.parentThreadId() == null || row.parentThreadId().isBlank()
            || row.subagentRunId() == null || row.subagentRunId().isBlank()) {
            throw new IllegalArgumentException("运行行缺少租户/用户/父会话/runId");
        }
        long id = row.id() != null ? row.id() : IdWorker.getId();
        AssistantSubagentRun entity = new AssistantSubagentRun();
        entity.setId(id);
        entity.setTenantId(row.tenantId());
        entity.setUserId(row.userId());
        entity.setParentThreadId(row.parentThreadId());
        entity.setParentRunId(emptyToNull(row.parentRunId()));
        entity.setSubagentRunId(row.subagentRunId());
        entity.setDefId(row.defId());
        entity.setDefSlug(row.defSlug() == null ? "" : row.defSlug());
        entity.setDefName(row.defName() == null ? "" : row.defName());
        entity.setStatus(row.status());
        entity.setTaskText(row.taskText() == null ? "" : row.taskText());
        entity.setLatestAction(row.latestAction() == null ? "" : row.latestAction());
        entity.setResultSummary(row.resultSummary());
        entity.setUsageJson(row.usageJson());
        entity.setTodoItems(row.todoItems() == null || row.todoItems().isEmpty()
            ? null : writeTodoItems(row.todoItems()));
        entity.setCancelRequested(row.cancelRequested() ? "1" : "0");
        entity.setOwnerInstance(emptyToNull(row.ownerInstance()));
        entity.setLastHeartbeatAt(toLocal(row.lastHeartbeatAt()));
        entity.setSeq(row.seq());
        entity.setStartedAt(toLocal(row.startedAt()));
        entity.setEndedAt(toLocal(row.endedAt()));
        entity.setElapsedMs(row.elapsedMs());
        entity.setErrorMessage(row.errorMessage());
        entity.setTeamRunId(row.teamRunId());
        int n = runMapper.insertRun(entity);
        if (n <= 0) {
            throw new IllegalStateException("插入子智能体运行行失败 run=" + row.subagentRunId());
        }
        return findRun(row.tenantId(), row.subagentRunId()).orElseGet(() -> row.toBuilder().id(id).build());
    }

    @Override
    public Optional<SubagentRunRow> findRun(String tenantId, String runId) {
        if (blank(tenantId) || blank(runId)) {
            return Optional.empty();
        }
        return Optional.ofNullable(runMapper.selectByRunId(tenantId, runId)).map(this::toRow);
    }

    @Override
    public List<SubagentRunRow> listActiveByParent(String tenantId, Long userId, String parentThreadId) {
        if (blank(tenantId) || userId == null || blank(parentThreadId)) {
            return List.of();
        }
        List<AssistantSubagentRun> rows = runMapper.selectActiveByThreadAndUser(tenantId, userId, parentThreadId, 1000);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<SubagentRunRow> out = new ArrayList<>();
        for (AssistantSubagentRun e : rows) {
            if (e != null && Objects.equals(e.getUserId(), userId)) {
                out.add(toRow(e));
            }
        }
        out.sort(Comparator.comparing((SubagentRunRow r) -> r.createTime(),
                Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(r -> r.id() == null ? 0L : r.id()));
        return out;
    }

    @Override
    public List<SubagentRunRow> listActiveByTeamRun(String tenantId, Long userId, Long teamRunId) {
        if (blank(tenantId) || userId == null || teamRunId == null) {
            return List.of();
        }
        List<AssistantSubagentRun> rows = runMapper.selectActiveByTeamRun(tenantId, userId, teamRunId);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<SubagentRunRow> out = new ArrayList<>();
        for (AssistantSubagentRun e : rows) {
            if (e != null && Objects.equals(e.getUserId(), userId)) {
                out.add(toRow(e));
            }
        }
        out.sort(Comparator.comparing((SubagentRunRow r) -> r.createTime(),
                Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(r -> r.id() == null ? 0L : r.id()));
        return out;
    }

    @Override
    public List<SubagentRunRow> listByParentAndIds(String tenantId, Long userId, String parentThreadId,
                                                   Collection<String> runIds) {
        if (blank(tenantId) || userId == null || blank(parentThreadId) || runIds == null || runIds.isEmpty()) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (String id : runIds) {
            if (!blank(id) && !ids.contains(id.trim())) {
                ids.add(id.trim());
            }
        }
        if (ids.isEmpty()) {
            return List.of();
        }
        List<AssistantSubagentRun> rows = runMapper.selectByRunIdsAndUser(tenantId, userId, parentThreadId, ids);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<SubagentRunRow> out = new ArrayList<>();
        for (AssistantSubagentRun e : rows) {
            if (e != null && Objects.equals(e.getUserId(), userId)) {
                out.add(toRow(e));
            }
        }
        out.sort(Comparator.comparing((SubagentRunRow r) -> r.createTime(),
                Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(r -> r.id() == null ? 0L : r.id()));
        return out;
    }

    @Override
    public List<SubagentRunRow> listRunningStale(String excludeOwner, Instant heartbeatBefore) {
        if (heartbeatBefore == null) {
            return List.of();
        }
        // 系统级启动恢复：仍强制 tenant_id IS NOT NULL（不接受外部请求入参，不跨租户失控）
        // 不按 owner_instance 排除：同实例名下的旧进程悬空行也需回收；本实例真实持有的行由运行器 isLocallyHeld 跳过
        String sql = "SELECT * FROM assistant_subagent_run WHERE tenant_id IS NOT NULL"
            + " AND status = 'running'"
            + " AND (last_heartbeat_at IS NULL OR last_heartbeat_at < ?)"
            + " ORDER BY id ASC LIMIT 500";
        List<AssistantSubagentRun> rows = jdbc.query(sql,
            new BeanPropertyRowMapper<>(AssistantSubagentRun.class), toLocal(heartbeatBefore));
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<SubagentRunRow> out = new ArrayList<>();
        for (AssistantSubagentRun e : rows) {
            if (e != null && !blank(e.getTenantId())) {
                out.add(toRow(e));
            }
        }
        return out;
    }

    @Override
    public List<SubagentRunRow> listWaitingStale(Instant heartbeatBefore) {
        if (heartbeatBefore == null) {
            return List.of();
        }
        // 定期恢复：waiting 无主（旧数据）按 update/create 超阈值，有主按心跳超阈值；是否本实例排队由运行器过滤
        String sql = "SELECT * FROM assistant_subagent_run WHERE tenant_id IS NOT NULL"
            + " AND status = 'waiting'"
            + " AND ((last_heartbeat_at IS NULL AND COALESCE(update_time, create_time) < ?)"
            + " OR last_heartbeat_at < ?)"
            + " ORDER BY id ASC LIMIT 500";
        LocalDateTime cutoff = toLocal(heartbeatBefore);
        List<AssistantSubagentRun> rows = jdbc.query(sql,
            new BeanPropertyRowMapper<>(AssistantSubagentRun.class), cutoff, cutoff);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<SubagentRunRow> out = new ArrayList<>();
        for (AssistantSubagentRun e : rows) {
            if (e != null && !blank(e.getTenantId())) {
                out.add(toRow(e));
            }
        }
        return out;
    }

    @Override
    public boolean cancelWaitingWithDone(String tenantId, String runId, Instant now) {
        if (blank(tenantId) || blank(runId)) {
            return false;
        }
        int rows = runMapper.cancelWaitingWithDoneEvent(tenantId, runId, IdWorker.getId(),
            CANCELLED_DONE_PAYLOAD);
        return rows > 0;
    }

    @Override
    public boolean markRunning(String tenantId, String runId, String ownerInstance,
                               Instant startedAt, Instant heartbeatAt) {
        if (blank(tenantId) || blank(runId)) {
            return false;
        }
        LocalDateTime start = toLocal(startedAt == null ? Instant.now() : startedAt);
        LocalDateTime beat = toLocal(heartbeatAt == null ? Instant.now() : heartbeatAt);
        // waiting 且未被取消才允许起跑（cancel_requested='1' 的排队行不得被 worker 抢跑）
        int rows = jdbc.update("UPDATE assistant_subagent_run SET status = 'running',"
                + " owner_instance = ?, started_at = COALESCE(started_at, ?), last_heartbeat_at = ?,"
                + " update_time = CURRENT_TIMESTAMP"
                + " WHERE tenant_id = ? AND subagent_run_id = ? AND status = 'waiting'"
                + " AND COALESCE(cancel_requested, '0') = '0'",
            ownerInstance, start, beat, tenantId, runId);
        return rows > 0;
    }

    @Override
    public boolean updateHeartbeat(String tenantId, String runId, Instant now) {
        if (blank(tenantId) || blank(runId)) {
            return false;
        }
        return runMapper.updateHeartbeat(tenantId, runId) > 0;
    }

    @Override
    public boolean updateLatestAction(String tenantId, String runId, String latestAction, Instant now) {
        if (blank(tenantId) || blank(runId)) {
            return false;
        }
        return runMapper.updateAction(tenantId, runId, latestAction == null ? "" : latestAction) > 0;
    }

    @Override
    public boolean saveTodoItems(String tenantId, String runId, List<AssistantTodoItem> items, Instant now) {
        if (blank(tenantId) || blank(runId)) {
            return false;
        }
        return runMapper.updateTodo(tenantId, runId, writeTodoItems(items == null ? List.of() : items)) > 0;
    }

    @Override
    public boolean saveUsage(String tenantId, String runId, String usageJson, Instant now) {
        if (blank(tenantId) || blank(runId) || usageJson == null) {
            return false;
        }
        int rows = jdbc.update("UPDATE assistant_subagent_run SET usage_json = ?::jsonb,"
            + " update_time = CURRENT_TIMESTAMP"
            + " WHERE tenant_id = ? AND subagent_run_id = ?"
            + " AND status NOT IN ('completed','failed','cancelled','lost')", usageJson, tenantId, runId);
        return rows > 0;
    }

    @Override
    public boolean requestCancel(String tenantId, String runId, Instant now) {
        if (blank(tenantId) || blank(runId)) {
            return false;
        }
        return runMapper.requestCancel(tenantId, runId) > 0;
    }

    @Override
    public boolean finishRun(String tenantId, String runId, String terminalStatus, String resultSummary,
                             String errorMessage, String usageJson, Instant endedAt, long elapsedMs) {
        if (blank(tenantId) || blank(runId) || !SubagentRunStatus.isTerminal(terminalStatus)) {
            return false;
        }
        return runMapper.finishRun(tenantId, runId, terminalStatus, resultSummary, emptyToNull(usageJson),
            null, Math.max(0L, elapsedMs), errorMessage) > 0;
    }

    @Override
    public boolean finishRunWithEvents(String tenantId, String runId, String terminalStatus,
                                       String resultSummary, String errorMessage, String usageJson,
                                       Instant endedAt, long elapsedMs,
                                       List<SubagentRunStore.TerminalEvent> events) {
        if (blank(tenantId) || blank(runId) || !SubagentRunStatus.isTerminal(terminalStatus)) {
            return false;
        }
        List<SubagentRunStore.TerminalEvent> safeEvents = events == null ? List.of() : new ArrayList<>(events);
        Boolean updated = finishTx.execute(status -> {
            int rows = runMapper.finishRun(tenantId, runId, terminalStatus, resultSummary,
                emptyToNull(usageJson), null, Math.max(0L, elapsedMs), errorMessage);
            if (rows <= 0) {
                return Boolean.FALSE;
            }
            if (safeEvents.isEmpty()) {
                return Boolean.TRUE;
            }
            AssistantSubagentRun run = runMapper.selectByRunId(tenantId, runId);
            if (run == null || run.getUserId() == null || blank(run.getParentThreadId())) {
                throw new IllegalStateException("子智能体终态事件缺少运行归属 run=" + runId);
            }
            int seq = eventMapper.maxSeq(tenantId, runId);
            for (SubagentRunStore.TerminalEvent event : safeEvents) {
                if (event == null) {
                    throw new IllegalArgumentException("终态事件不能为 null");
                }
                seq++;
                AssistantSubagentEvent entity = new AssistantSubagentEvent();
                entity.setId(IdWorker.getId());
                entity.setTenantId(tenantId);
                entity.setUserId(run.getUserId());
                entity.setParentThreadId(run.getParentThreadId());
                entity.setSubagentRunId(runId);
                entity.setSeq(seq);
                entity.setType(event.type());
                entity.setPayloadJson(event.payloadJson() == null || event.payloadJson().isBlank()
                    ? "{}" : event.payloadJson());
                eventMapper.insertEvent(entity);
                runMapper.updateSeq(tenantId, runId, seq);
            }
            return Boolean.TRUE;
        });
        return Boolean.TRUE.equals(updated);
    }

    @Override
    public SubagentEventRow appendEvent(String tenantId, Long userId, String parentThreadId, String runId,
                                        String type, String payloadJson) {
        if (blank(tenantId) || blank(parentThreadId) || blank(runId)) {
            throw new IllegalArgumentException("追加事件缺少租户/父会话/runId");
        }
        String safePayload = payloadJson == null || payloadJson.isBlank() ? "{}" : payloadJson;
        for (int attempt = 0; attempt < EVENT_SEQ_RETRIES; attempt++) {
            int seq = eventMapper.maxSeq(tenantId, runId) + 1;
            long id = IdWorker.getId();
            AssistantSubagentEvent event = new AssistantSubagentEvent();
            event.setId(id);
            event.setTenantId(tenantId);
            event.setUserId(userId);
            event.setParentThreadId(parentThreadId);
            event.setSubagentRunId(runId);
            event.setSeq(seq);
            event.setType(type);
            event.setPayloadJson(safePayload);
            try {
                eventMapper.insertEvent(event);
            } catch (DuplicateKeyException e) {
                log.debug("[Subagent] 事件 seq 冲突重试 tenant={} run={} seq={} attempt={}", tenantId, runId, seq, attempt);
                continue;
            }
            runMapper.updateSeq(tenantId, runId, seq);
            return new SubagentEventRow(id, tenantId, userId, parentThreadId, runId, seq, type,
                safePayload, Instant.now());
        }
        throw new IllegalStateException("子智能体事件序号分配持续冲突 run=" + runId);
    }

    @Override
    public boolean alwaysBackground(String tenantId) {
        if (blank(tenantId)) {
            return true;
        }
        try {
            List<String> rows = jdbc.query("SELECT subagent_always_background FROM assistant_config"
                    + " WHERE tenant_id = ?",
                (rs, rowNum) -> rs.getString(1), tenantId);
            if (rows == null || rows.isEmpty()) {
                return true;
            }
            String value = rows.get(0);
            return !"0".equals(value);
        } catch (Exception e) {
            log.warn("[Subagent] subagent_always_background 读取失败按默认 true 处理 tenant={}: {}",
                tenantId, e.getMessage());
            return true;
        }
    }

    // ---------------------------------------------------------------- 映射

    private SubagentRunRow toRow(AssistantSubagentRun e) {
        String cancel = e.getCancelRequested();
        return new SubagentRunRow(
            e.getId(),
            e.getTenantId(),
            e.getUserId(),
            e.getParentThreadId(),
            e.getParentRunId(),
            e.getSubagentRunId(),
            e.getDefId(),
            e.getDefSlug(),
            e.getDefName(),
            e.getStatus(),
            e.getTaskText(),
            e.getLatestAction(),
            e.getResultSummary(),
            e.getUsageJson(),
            parseTodoItems(e.getTodoItems()),
            "1".equals(cancel),
            e.getOwnerInstance(),
            toInstant(e.getLastHeartbeatAt()),
            e.getSeq() == null ? 0L : e.getSeq(),
            toInstant(e.getStartedAt()),
            toInstant(e.getEndedAt()),
            e.getElapsedMs(),
            e.getErrorMessage(),
            toInstant(e.getCreateTime()),
            toInstant(e.getUpdateTime()),
            e.getTeamRunId());
    }

    private static String writeTodoItems(List<AssistantTodoItem> items) {
        try {
            return SubagentJson.MAPPER.writeValueAsString(items == null ? List.of() : items);
        } catch (Exception e) {
            throw new IllegalStateException("todo_items 序列化失败", e);
        }
    }

    private static List<AssistantTodoItem> parseTodoItems(String json) {
        if (blank(json)) {
            return Collections.emptyList();
        }
        try {
            List<AssistantTodoItem> out = SubagentJson.MAPPER.readValue(json,
                new TypeReference<List<AssistantTodoItem>>() {
                });
            return out == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(out));
        } catch (Exception e) {
            log.warn("[Subagent] todo_items JSON 解析失败，按空清单处理: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    private static LocalDateTime toLocal(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZONE);
    }

    private static Instant toInstant(LocalDateTime ldt) {
        return ldt == null ? null : ldt.toInstant(ZONE);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String emptyToNull(String s) {
        return blank(s) ? null : s.trim();
    }
}

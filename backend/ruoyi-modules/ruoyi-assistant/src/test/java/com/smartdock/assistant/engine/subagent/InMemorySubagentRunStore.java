package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.domain.model.AssistantTodoItem;
import com.smartdock.assistant.support.SubagentRunStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/** 子智能体运行存储的内存实现（测试专用），语义对齐 {@link SubagentRunStore} 端口。 */
class InMemorySubagentRunStore implements SubagentRunStore {

    private final Map<String, SubagentRunRow> rows = new LinkedHashMap<>();
    private final List<SubagentEventRow> events = new CopyOnWriteArrayList<>();
    private final AtomicLong idSeq = new AtomicLong(1000);
    private final AtomicLong eventIdSeq = new AtomicLong(50_000);
    private final Map<String, Long> seqByRun = new LinkedHashMap<>();
    volatile boolean alwaysBackground = true;
    volatile int insertedCount;

    @Override
    public synchronized SubagentRunRow insertRun(SubagentRunRow row) {
        Instant now = Instant.now();
        SubagentRunRow stored = row.toBuilder()
            .id(row.id() == null ? idSeq.incrementAndGet() : row.id())
            .createTime(row.createTime() == null ? now : row.createTime())
            .updateTime(row.updateTime() == null ? now : row.updateTime())
            .build();
        rows.put(stored.subagentRunId(), stored);
        seqByRun.putIfAbsent(stored.subagentRunId(), 0L);
        insertedCount++;
        return stored;
    }

    @Override
    public synchronized Optional<SubagentRunRow> findRun(String tenantId, String runId) {
        SubagentRunRow row = rows.get(runId);
        if (row == null || !equal(tenantId, row.tenantId())) {
            return Optional.empty();
        }
        return Optional.of(row);
    }

    @Override
    public synchronized List<SubagentRunRow> listActiveByTeamRun(String tenantId, Long userId, Long teamRunId) {
        if (userId == null || teamRunId == null) {
            return List.of();
        }
        return rows.values().stream()
            .filter(r -> equal(tenantId, r.tenantId())
                && equal(userId, r.userId())
                && equal(teamRunId, r.teamRunId())
                && SubagentRunStatus.isActive(r.status()))
            .sorted(Comparator.comparing(SubagentRunRow::id))
            .collect(Collectors.toList());
    }

    @Override
    public synchronized List<SubagentRunRow> listActiveByParent(String tenantId, Long userId, String parentThreadId) {
        return rows.values().stream()
            .filter(r -> equal(tenantId, r.tenantId())
                && equal(userId, r.userId())
                && equal(parentThreadId, r.parentThreadId())
                && SubagentRunStatus.isActive(r.status()))
            .sorted(Comparator.comparing(SubagentRunRow::id))
            .collect(Collectors.toList());
    }

    @Override
    public synchronized List<SubagentRunRow> listByParentAndIds(String tenantId, Long userId, String parentThreadId,
                                                                Collection<String> runIds) {
        if (runIds == null || runIds.isEmpty()) {
            return List.of();
        }
        Set<String> wanted = new LinkedHashSet<>(runIds);
        return rows.values().stream()
            .filter(r -> wanted.contains(r.subagentRunId())
                && equal(tenantId, r.tenantId())
                && equal(userId, r.userId())
                && equal(parentThreadId, r.parentThreadId()))
            .sorted(Comparator.comparing(SubagentRunRow::id))
            .collect(Collectors.toList());
    }

    @Override
    public synchronized List<SubagentRunRow> listRunningStale(String excludeOwner, Instant heartbeatBefore) {
        List<SubagentRunRow> out = new ArrayList<>();
        for (SubagentRunRow r : rows.values()) {
            if (!SubagentRunStatus.RUNNING.equals(r.status())) {
                continue;
            }
            if (r.lastHeartbeatAt() == null || r.lastHeartbeatAt().isBefore(heartbeatBefore)) {
                out.add(r);
            }
        }
        out.sort(Comparator.comparing(SubagentRunRow::id));
        return out;
    }

    public synchronized List<SubagentRunRow> listWaitingStale(Instant heartbeatBefore) {
        if (heartbeatBefore == null) {
            return List.of();
        }
        List<SubagentRunRow> out = new ArrayList<>();
        for (SubagentRunRow r : rows.values()) {
            if (!SubagentRunStatus.WAITING.equals(r.status())) {
                continue;
            }
            if (r.lastHeartbeatAt() != null) {
                if (r.lastHeartbeatAt().isBefore(heartbeatBefore)) {
                    out.add(r);
                }
            } else {
                Instant ts = r.updateTime() != null ? r.updateTime() : r.createTime();
                if (ts != null && ts.isBefore(heartbeatBefore)) {
                    out.add(r);
                }
            }
        }
        out.sort(Comparator.comparing(SubagentRunRow::id));
        return out;
    }

    public synchronized boolean cancelWaitingWithDone(String tenantId, String runId, Instant now) {
        SubagentRunRow row = rows.get(runId);
        if (row == null || !equal(tenantId, row.tenantId())
            || !SubagentRunStatus.WAITING.equals(row.status())) {
            return false;
        }
        Instant ended = now == null ? Instant.now() : now;
        rows.put(runId, row.toBuilder()
            .status(SubagentRunStatus.CANCELLED)
            .cancelRequested(true)
            .endedAt(ended)
            .elapsedMs(0L)
            .updateTime(Instant.now())
            .build());
        appendEvent(tenantId, row.userId(), row.parentThreadId(), runId, "done",
            "{\"status\":\"cancelled\",\"elapsedMs\":0,\"usage\":null}");
        return true;
    }

    @Override
    public synchronized boolean markRunning(String tenantId, String runId, String ownerInstance,
                                            Instant startedAt, Instant heartbeatAt) {        SubagentRunRow row = rows.get(runId);
        if (row == null || !equal(tenantId, row.tenantId())
            || !SubagentRunStatus.WAITING.equals(row.status()) || row.cancelRequested()) {
            return false;
        }
        rows.put(runId, row.toBuilder()
            .status(SubagentRunStatus.RUNNING)
            .ownerInstance(ownerInstance)
            .startedAt(row.startedAt() == null ? startedAt : row.startedAt())
            .lastHeartbeatAt(heartbeatAt)
            .updateTime(Instant.now())
            .build());
        return true;
    }

    @Override
    public synchronized boolean updateHeartbeat(String tenantId, String runId, Instant now) {
        SubagentRunRow row = rows.get(runId);
        if (row == null || !equal(tenantId, row.tenantId()) || !SubagentRunStatus.isActive(row.status())) {
            return false;
        }
        rows.put(runId, row.toBuilder().lastHeartbeatAt(now).updateTime(Instant.now()).build());
        return true;
    }

    @Override
    public synchronized boolean updateLatestAction(String tenantId, String runId, String latestAction, Instant now) {
        SubagentRunRow row = rows.get(runId);
        if (row == null || !equal(tenantId, row.tenantId()) || !SubagentRunStatus.isActive(row.status())) {
            return false;
        }
        rows.put(runId, row.toBuilder().latestAction(latestAction).updateTime(Instant.now()).build());
        return true;
    }

    @Override
    public synchronized boolean saveTodoItems(String tenantId, String runId, List<AssistantTodoItem> items,
                                              Instant now) {
        SubagentRunRow row = rows.get(runId);
        if (row == null || !equal(tenantId, row.tenantId()) || SubagentRunStatus.isTerminal(row.status())) {
            return false;
        }
        rows.put(runId, row.toBuilder()
            .todoItems(items == null ? List.of() : List.copyOf(items))
            .updateTime(Instant.now())
            .build());
        return true;
    }

    @Override
    public synchronized boolean saveUsage(String tenantId, String runId, String usageJson, Instant now) {
        SubagentRunRow row = rows.get(runId);
        if (row == null || !equal(tenantId, row.tenantId()) || SubagentRunStatus.isTerminal(row.status())) {
            return false;
        }
        rows.put(runId, row.toBuilder().usageJson(usageJson).updateTime(Instant.now()).build());
        return true;
    }

    @Override
    public synchronized boolean requestCancel(String tenantId, String runId, Instant now) {
        SubagentRunRow row = rows.get(runId);
        if (row == null || !equal(tenantId, row.tenantId()) || !SubagentRunStatus.isActive(row.status())) {
            return false;
        }
        if (!row.cancelRequested()) {
            rows.put(runId, row.toBuilder().cancelRequested(true).updateTime(Instant.now()).build());
        }
        return true;
    }

    @Override
    public synchronized boolean finishRun(String tenantId, String runId, String terminalStatus,
                                           String resultSummary, String errorMessage, String usageJson,
                                           Instant endedAt, long elapsedMs) {
        SubagentRunRow row = rows.get(runId);
        if (row == null || !equal(tenantId, row.tenantId()) || SubagentRunStatus.isTerminal(row.status())) {
            return false;
        }
        String action = row.latestAction();
        if (SubagentRunStatus.CANCELLED.equals(terminalStatus)) {
            action = "已停止";
        } else if (SubagentRunStatus.LOST.equals(terminalStatus)) {
            action = "子智能体失联";
        }
        rows.put(runId, row.toBuilder()
            .status(terminalStatus)
            .latestAction(action)
            .resultSummary(resultSummary != null ? resultSummary : row.resultSummary())
            .errorMessage(errorMessage != null ? errorMessage : row.errorMessage())
            .usageJson(usageJson != null ? usageJson : row.usageJson())
            .endedAt(endedAt)
            .elapsedMs(elapsedMs)
            .updateTime(Instant.now())
            .build());
        return true;
    }

    @Override
    public synchronized boolean finishRunWithEvents(String tenantId, String runId, String terminalStatus,
                                                    String resultSummary, String errorMessage, String usageJson,
                                                    Instant endedAt, long elapsedMs,
                                                    List<SubagentRunStore.TerminalEvent> terminalEvents) {
        if (tenantId == null || tenantId.isBlank() || runId == null || runId.isBlank()
            || !SubagentRunStatus.isTerminal(terminalStatus)) {
            return false;
        }
        SubagentRunRow snapshotRow = rows.get(runId);
        if (snapshotRow == null || !equal(tenantId, snapshotRow.tenantId())
            || SubagentRunStatus.isTerminal(snapshotRow.status())) {
            return false;
        }
        List<SubagentRunStore.TerminalEvent> safeEvents = terminalEvents == null ? List.of() : terminalEvents;
        Long snapshotSeq = seqByRun.get(runId);
        int snapshotEventCount = events.size();
        long snapshotEventId = eventIdSeq.get();
        try {
            boolean updated = finishRun(tenantId, runId, terminalStatus, resultSummary, errorMessage,
                usageJson, endedAt, elapsedMs);
            if (!updated) {
                rows.put(runId, snapshotRow);
                return false;
            }
            for (SubagentRunStore.TerminalEvent event : safeEvents) {
                if (event == null) {
                    throw new IllegalArgumentException("终态事件不能为 null");
                }
                appendEvent(tenantId, snapshotRow.userId(), snapshotRow.parentThreadId(), runId,
                    event.type(), event.payloadJson());
            }
            return true;
        } catch (RuntimeException | Error e) {
            rows.put(runId, snapshotRow);
            if (snapshotSeq == null) {
                seqByRun.remove(runId);
            } else {
                seqByRun.put(runId, snapshotSeq);
            }
            while (events.size() > snapshotEventCount) {
                events.remove(events.size() - 1);
            }
            eventIdSeq.set(snapshotEventId);
            throw e;
        }
    }

    @Override
    public synchronized SubagentEventRow appendEvent(String tenantId, Long userId, String parentThreadId,
                                                     String runId, String type, String payloadJson) {
        String safePayload = payloadJson == null || payloadJson.isBlank() ? "{}" : payloadJson;
        long seq = seqByRun.merge(runId, 1L, Long::sum);
        SubagentEventRow event = new SubagentEventRow(eventIdSeq.incrementAndGet(), tenantId, userId,
            parentThreadId, runId, (int) seq, type, safePayload, Instant.now());
        events.add(event);
        SubagentRunRow row = rows.get(runId);
        if (row != null) {
            rows.put(runId, row.toBuilder().seq(seq).updateTime(Instant.now()).build());
        }
        return event;
    }

    @Override
    public boolean alwaysBackground(String tenantId) {
        return alwaysBackground;
    }

    synchronized List<SubagentEventRow> eventsOf(String runId) {
        return events.stream().filter(e -> runId.equals(e.runId())).collect(Collectors.toList());
    }

    synchronized List<SubagentEventRow> eventsOfType(String runId, String type) {
        return eventsOf(runId).stream().filter(e -> type.equals(e.type())).collect(Collectors.toList());
    }

    synchronized SubagentRunRow row(String runId) {
        return rows.get(runId);
    }

    synchronized List<SubagentRunRow> allRows() {
        return new ArrayList<>(rows.values());
    }

    synchronized void setAllAlwaysBackground(boolean value) {
        alwaysBackground = value;
    }

    private static boolean equal(Object a, Object b) {
        return a == null ? b == null : a.equals(b);
    }
}

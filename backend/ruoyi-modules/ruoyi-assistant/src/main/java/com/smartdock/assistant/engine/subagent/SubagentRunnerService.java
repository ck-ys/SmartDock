package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.engine.core.AssistantInstanceContext;
import com.smartdock.assistant.engine.core.AssistantTenantScope;
import com.smartdock.assistant.engine.subagent.SubagentChildBuilder.BuiltChild;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.service.SubagentRunControl;
import com.smartdock.assistant.support.AssistantPiiFilter;
import com.smartdock.assistant.support.SubagentLimits;
import com.smartdock.assistant.support.SubagentRunStatus;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.Event;
import io.agentscope.core.agent.RuntimeContext;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * 子智能体运行器（执行计划 §4.5 / §5.1）：Spring 单例，同时实现 WP-A 的
 * {@link SubagentRunControl} 与派活端口 {@link SubagentDispatcher}。
 *
 * <p><b>并发</b>：同一父会话（tenant+user+parentThread）最多同时跑 3 个子体，超出进入内存 FIFO
 * 排队（DB 状态 waiting）；前一个终态后自动启动下一个。固定 4 线程工作池（显式 ThreadPoolExecutor
 * 参数 + 命名 ThreadFactory + 非守护线程，{@link #shutdown()} @PreDestroy 收尾）+ 单线程调度器
 * （每 10s 心跳 + 超时检查，启动时把非本实例且心跳超 30s 的 running 标 lost）。</p>
 *
 * <p><b>停止</b>：{@link #requestStop(String)} 幂等：先落 cancel_requested，取消 Future、调
 * {@code agent.interrupt()}（若可用），由运行器写 cancelled 终态 + done 事件并释放槽位；
 * 排队中的 waiting 行直接取消并出队。{@link #stopChildrenByParentThread(String, String)} 供父会话
 * 停止时级联停掉本实例持有的同父会话子体。</p>
 *
 * <p><b>失败</b>：完整堆栈只进服务端日志；事件/前端只写脱敏短句；超时固定写 failed「超时」。</p>
 */
@Slf4j
@Component
public class SubagentRunnerService implements SubagentDispatcher, SubagentRunControl {

    private static final long DEFAULT_HEARTBEAT_MS = 10_000L;
    private static final long DEFAULT_WAIT_POLL_MS = 100L;
    private static final long DEFAULT_RECONCILE_STALE_MS = 30_000L;
    private static final long SYNC_WAIT_GRACE_MS = 5_000L;
    private static final int WORKER_THREADS = 4;
    private static final int WORKER_QUEUE_CAPACITY = 256;
    private static final String FAILED_MESSAGE = "子智能体执行失败，请稍后再试";

    /** 父会话队列：active 持有并发槽（含已预留的）的 runId，waiting 为 FIFO 排队 runId */
    private static final class ParentState {
        final Deque<String> waiting = new ArrayDeque<>();
        final Set<String> active = new LinkedHashSet<>();
    }

    private record WaitEntry(String runId, String parentKey, SubagentParentSnapshot snapshot,
                             SubagentDefSnapshot def, String task) {
    }

    private record TerminalAttempt(String status, String errorMessage, SubagentUsageCollector usage,
                                   long elapsedMs) {
    }

    private enum StartOutcome {
        STARTED, DROPPED, RETRY
    }

    private static final class RunningHandle {
        final String runId;
        final String parentKey;
        final SubagentParentSnapshot snapshot;
        final SubagentDefSnapshot def;
        final String task;
        final String childKey;
        final SubagentEventProjector projector;
        final long startedAtMillis;
        volatile long deadlineAtMillis;
        volatile String pendingTimeoutError;
        volatile BuiltChild built;
        volatile ReActAgent agent;
        volatile SubagentUsageCollector usage;
        volatile Future<?> future;
        volatile boolean stopRequested;
        volatile boolean finished;
        volatile boolean terminalDone;
        volatile TerminalAttempt pendingTerminal;
        volatile boolean workerStarted;
        volatile boolean workerExited;
        volatile boolean slotReleased;

        RunningHandle(String runId, String parentKey, SubagentParentSnapshot snapshot,
                      SubagentDefSnapshot def, String task, String childKey,
                      SubagentEventProjector projector, long startedAtMillis, long timeoutMs) {
            this.runId = runId;
            this.parentKey = parentKey;
            this.snapshot = snapshot;
            this.def = def;
            this.task = task;
            this.childKey = childKey;
            this.projector = projector;
            this.startedAtMillis = startedAtMillis;
            this.deadlineAtMillis = startedAtMillis + timeoutMs;
        }
    }

    private final SubagentRunStore store;
    private final SubagentChildBuilder childBuilder;
    private final AssistantPiiFilter piiFilter;
    private final String instanceId;
    private final long heartbeatIntervalMs;
    private final long childTimeoutMs;
    private final long waitPollMs;
    private final long reconcileStaleMs;

    private final ThreadPoolExecutor workerPool;
    private final ScheduledThreadPoolExecutor scheduler;
    private final ConcurrentHashMap<String, ParentState> parents = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, WaitEntry> waitingEntries = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, WaitEntry> starting = new ConcurrentHashMap<>();
    private final Set<String> pendingStops = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, RunningHandle> running = new ConcurrentHashMap<>();
    private final Object lifecycleLock = new Object();
    private volatile boolean started;
    private volatile long lastReconcileAtMillis;

    @Autowired
    public SubagentRunnerService(SubagentRunStore store, SubagentChildBuilder childBuilder,
                                 AssistantInstanceContext instanceContext, AssistantPiiFilter piiFilter) {
        this(store, childBuilder, instanceContext, DEFAULT_HEARTBEAT_MS,
            SubagentLimits.TIMEOUT_SECONDS * 1000L, DEFAULT_WAIT_POLL_MS, DEFAULT_RECONCILE_STALE_MS, piiFilter);
    }

    /** 兼容旧调用方/旧单测：无 PII 过滤器的等价构造 */
    public SubagentRunnerService(SubagentRunStore store, SubagentChildBuilder childBuilder,
                                 AssistantInstanceContext instanceContext) {
        this(store, childBuilder, instanceContext, DEFAULT_HEARTBEAT_MS,
            SubagentLimits.TIMEOUT_SECONDS * 1000L, DEFAULT_WAIT_POLL_MS, DEFAULT_RECONCILE_STALE_MS, null);
    }

    /** 单测/内部可调时序的构造（同包/测试用；默认构造走上面四参） */
    public SubagentRunnerService(SubagentRunStore store, SubagentChildBuilder childBuilder,
                                 AssistantInstanceContext instanceContext,
                                 long heartbeatIntervalMs, long childTimeoutMs, long waitPollMs) {
        this(store, childBuilder, instanceContext, heartbeatIntervalMs, childTimeoutMs, waitPollMs,
            DEFAULT_RECONCILE_STALE_MS, null);
    }

    public SubagentRunnerService(SubagentRunStore store, SubagentChildBuilder childBuilder,
                                 AssistantInstanceContext instanceContext,
                                 long heartbeatIntervalMs, long childTimeoutMs, long waitPollMs,
                                 long reconcileStaleMs) {
        this(store, childBuilder, instanceContext, heartbeatIntervalMs, childTimeoutMs, waitPollMs,
            reconcileStaleMs, null);
    }

    public SubagentRunnerService(SubagentRunStore store, SubagentChildBuilder childBuilder,
                                 AssistantInstanceContext instanceContext,
                                 long heartbeatIntervalMs, long childTimeoutMs, long waitPollMs,
                                 long reconcileStaleMs, AssistantPiiFilter piiFilter) {
        this.store = Objects.requireNonNull(store, "store");
        this.childBuilder = Objects.requireNonNull(childBuilder, "childBuilder");
        this.piiFilter = piiFilter;
        String id = instanceContext == null ? null : instanceContext.current();
        String base = id == null || id.isBlank() ? "local-subagent-runner" : id.trim();
        // 每个 runner 独立 owner token（保留可辨识前缀 + 8 位随机）：同实例上下文多进程/多测试 runner 不互相排除
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String prefix = base.length() > 100 ? base.substring(0, 100) : base;
        this.instanceId = prefix + "-" + suffix;
        this.heartbeatIntervalMs = Math.max(10L, heartbeatIntervalMs);
        this.childTimeoutMs = Math.max(50L, childTimeoutMs);
        this.waitPollMs = Math.max(5L, waitPollMs);
        this.reconcileStaleMs = Math.max(0L, reconcileStaleMs);
        this.workerPool = new ThreadPoolExecutor(
            WORKER_THREADS, WORKER_THREADS, 0L, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(WORKER_QUEUE_CAPACITY), new NamedThreadFactory("subagent-worker-", false),
            new ThreadPoolExecutor.AbortPolicy());
        this.scheduler = new ScheduledThreadPoolExecutor(1,
            new NamedThreadFactory("subagent-scheduler-", true));
        this.scheduler.setRemoveOnCancelPolicy(true);
    }

    // ---------------------------------------------------------------- 生命周期

    @PostConstruct
    void start() {
        synchronized (this) {
            if (started) {
                return;
            }
            started = true;
        }
        lastReconcileAtMillis = System.currentTimeMillis();
        try {
            reconcileStaleRunsOnStartup();
        } catch (Exception e) {
            log.warn("[Subagent] 启动恢复扫描失败（不阻断启动）: {}", e.toString());
        }
        scheduler.scheduleWithFixedDelay(this::safeTick, heartbeatIntervalMs, heartbeatIntervalMs,
            TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    public void shutdown() {
        try {
            scheduler.shutdownNow();
        } catch (Exception ignored) {
            // 关停期清理失败不应阻断应用退出
        }
        for (RunningHandle h : new ArrayList<>(running.values())) {
            try {
                ReActAgent agent = h.agent;
                if (agent != null) {
                    agent.interrupt();
                }
            } catch (Exception ignored) {
                // 同上
            }
            Future<?> future = h.future;
            if (future != null) {
                future.cancel(true);
            }
        }
        workerPool.shutdownNow();
        log.info("[Subagent] 运行器已关停 instance={}", instanceId);
    }

    /** 启动恢复：跨租户扫描非本实例 running 且心跳超时限（或无心跳）的行，另回收无主/失联 waiting 行 */
    void reconcileStaleRunsOnStartup() {
        reconcileStaleRuns();
    }

    private void reconcileStaleRuns() {
        Instant cutoff = Instant.now().minusMillis(reconcileStaleMs);
        List<SubagentRunRow> stale = null;
        try {
            stale = store.listRunningStale(instanceId, cutoff);
        } catch (Exception e) {
            log.warn("[Subagent] 恢复扫描 running 失败: {}", e.toString());
        }
        if (stale != null) {
            for (SubagentRunRow row : stale) {
                if (row == null || row.tenantId() == null || row.subagentRunId() == null) {
                    continue;
                }
                if (isLocallyHeld(row.subagentRunId())) {
                    continue;
                }
                try {
                    if (SubagentRunStatus.isTerminal(row.status()) || !SubagentRunStatus.RUNNING.equals(row.status())) {
                        continue;
                    }
                    Instant ended = Instant.now();
                    long elapsed = row.startedAt() == null
                        ? 0L : Math.max(0L, ended.toEpochMilli() - row.startedAt().toEpochMilli());
                    SubagentEventProjector projector = new SubagentEventProjector(row, store, p -> null,
                        maskerFor(row.tenantId()));
                    boolean changed = projector.finishLost(elapsed, row.usageJson());
                    if (changed) {
                        log.warn("[Subagent] 恢复判丢 tenant={} run={} owner={} lastHeartbeat={}",
                            row.tenantId(), row.subagentRunId(), row.ownerInstance(), row.lastHeartbeatAt());
                    }
                } catch (Exception e) {
                    log.warn("[Subagent] 恢复处理 running 失败 run={}: {}", row.subagentRunId(), e.toString());
                }
            }
        }

        List<SubagentRunRow> staleWaiting = null;
        try {
            staleWaiting = store.listWaitingStale(cutoff);
        } catch (Exception e) {
            log.warn("[Subagent] 恢复扫描 waiting 失败: {}", e.toString());
        }
        if (staleWaiting == null) {
            return;
        }
        for (SubagentRunRow row : staleWaiting) {
            if (row == null || row.tenantId() == null || row.subagentRunId() == null) {
                continue;
            }
            if (!SubagentRunStatus.WAITING.equals(row.status()) || isLocallyHeld(row.subagentRunId())) {
                continue;
            }
            try {
                if (store.cancelWaitingWithDone(row.tenantId(), row.subagentRunId(), Instant.now())) {
                    log.warn("[Subagent] 恢复回收失联排队 run tenant={} run={} owner={} lastHeartbeat={}",
                        row.tenantId(), row.subagentRunId(), row.ownerInstance(), row.lastHeartbeatAt());
                }
            } catch (Exception e) {
                log.warn("[Subagent] 恢复处理 waiting 失败 run={}: {}", row.subagentRunId(), e.toString());
            }
        }
    }

    private boolean isLocallyHeld(String runId) {
        return runId != null
            && (waitingEntries.containsKey(runId) || starting.containsKey(runId) || running.containsKey(runId));
    }

    private UnaryOperator<String> maskerFor(String tenantId) {
        AssistantPiiFilter filter = piiFilter;
        if (filter == null || tenantId == null || tenantId.isBlank()) {
            return UnaryOperator.identity();
        }
        return text -> text == null ? null : filter.mask(text, tenantId);
    }

    private void safeTick() {
        try {
            tick();
        } catch (Throwable t) {
            log.warn("[Subagent] 心跳/超时巡检异常: {}", t.toString());
        }
    }

    private void tick() {
        long nowMs = System.currentTimeMillis();
        Instant now = Instant.now();
        for (RunningHandle h : new ArrayList<>(running.values())) {
            if (h.finished) {
                if (!h.terminalDone) {
                    tryPersistTerminal(h);
                }
                if (h.terminalDone) {
                    maybeReleaseSlot(h);
                }
                continue;
            }
            try {
                store.updateHeartbeat(h.snapshot.tenantId(), h.runId, now);
            } catch (Exception e) {
                log.warn("[Subagent] 心跳刷新失败 run={}: {}", h.runId, e.toString());
            }
            try {
                SubagentRunRow latest = store.findRun(h.snapshot.tenantId(), h.runId).orElse(null);
                if (latest != null && latest.cancelRequested()) {
                    // 停止通知可能失败（调用方只落了 cancel_requested），心跳巡检兜底执行停止
                    stopRunningHandle(h);
                    continue;
                }
            } catch (Exception e) {
                log.warn("[Subagent] 心跳巡检取消标记失败 run={}: {}", h.runId, e.toString());
            }
            if (!h.finished && nowMs >= h.deadlineAtMillis) {
                timeoutHandle(h);
            }
        }
        for (WaitEntry entry : waitingEntries.values()) {
            try {
                store.updateHeartbeat(entry.snapshot.tenantId(), entry.runId(), now);
            } catch (Exception e) {
                log.warn("[Subagent] 排队项心跳刷新失败 run={}: {}", entry.runId(), e.toString());
            }
        }
        for (WaitEntry entry : starting.values()) {
            try {
                store.updateHeartbeat(entry.snapshot.tenantId(), entry.runId(), now);
            } catch (Exception e) {
                log.warn("[Subagent] 启动中项心跳刷新失败 run={}: {}", entry.runId(), e.toString());
            }
        }
        drainPendingParents();
        maybeReconcile(nowMs);
    }

    private void maybeReconcile(long nowMs) {
        if (nowMs - lastReconcileAtMillis < reconcileStaleMs) {
            return;
        }
        lastReconcileAtMillis = nowMs;
        try {
            reconcileStaleRuns();
        } catch (Exception e) {
            log.warn("[Subagent] 周期恢复扫描失败: {}", e.toString());
        }
    }

    private void drainPendingParents() {
        for (String parentKey : new ArrayList<>(parents.keySet())) {
            ParentState ps = parents.get(parentKey);
            if (ps == null) {
                continue;
            }
            boolean needDrain;
            synchronized (ps) {
                needDrain = ps.active.size() < SubagentLimits.MAX_CONCURRENT_PER_PARENT && !ps.waiting.isEmpty();
            }
            if (needDrain) {
                drainParent(parentKey, null);
            }
        }
    }

    private void timeoutHandle(RunningHandle h) {
        synchronized (h) {
            if (h.finished) {
                return;
            }
            h.pendingTimeoutError = "超时";
            h.stopRequested = true;
        }
        signalStop(h);
        finishHandle(h, SubagentRunStatus.FAILED, "超时", h.usage, elapsedSince(h));
    }

    private void signalStop(RunningHandle h) {
        Future<?> future = h.future;
        if (future != null) {
            try {
                future.cancel(true);
            } catch (Exception e) {
                log.debug("[Subagent] future.cancel 失败 run={}: {}", h.runId, e.getMessage());
            }
        }
        ReActAgent agent = h.agent;
        if (agent != null) {
            try {
                agent.interrupt();
            } catch (Exception e) {
                log.debug("[Subagent] agent.interrupt 失败 run={}: {}", h.runId, e.getMessage());
            }
        }
    }

    // ---------------------------------------------------------------- SubagentDispatcher

    @Override
    public DispatchOutcome dispatch(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String task,
                                    boolean wait) {
        return dispatch(snapshot, def, task, wait, null);
    }

    @Override
    public DispatchOutcome dispatch(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String task,
                                    boolean wait, Long teamRunId) {
        if (snapshot == null || def == null) {
            return new DispatchOutcome("ERROR", null, null, "派活缺少父会话快照或子智能体定义", null);
        }
        String tenantId = snapshot.tenantId();
        if (isBlank(tenantId) || snapshot.userId() == null || isBlank(snapshot.parentThreadId())) {
            return new DispatchOutcome("ERROR", null, def.name(), "父会话身份不完整，无法派活", null);
        }
        String taskText = task == null ? "" : task.trim();
        if (taskText.isEmpty()) {
            return new DispatchOutcome("REJECTED", null, def.name(), "任务说明不能为空", null);
        }
        if (taskText.codePointCount(0, taskText.length()) > 4000) {
            return new DispatchOutcome("REJECTED", null, def.name(), "任务说明最多 4000 字", null);
        }
        String runId = UUID.randomUUID().toString().replace("-", "");
        String parentKey = parentKey(snapshot);
        String childKey = SubagentKey.childKey(snapshot.parentThreadId(), runId);
        UnaryOperator<String> masker = maskerFor(tenantId);
        String maskedTask;
        try {
            maskedTask = masker.apply(taskText);
        } catch (RuntimeException e) {
            log.error("[Subagent] 任务脱敏失败 tenant={} thread={} def={}", tenantId,
                snapshot.parentThreadId(), def.slug(), e);
            return new DispatchOutcome("ERROR", null, def.name(), "派活失败（系统异常），请稍后再试", null);
        }
        Instant nowInstant = Instant.now();
        boolean[] startNowRef = new boolean[1];
        // 与 cleanupParentIfIdle 同用 compute 串行化同一 parentKey 的 map 变更，避免拿到已移除的旧 ParentState
        parents.compute(parentKey, (k, existing) -> {
            ParentState ps = existing != null ? existing : new ParentState();
            synchronized (ps) {
                boolean start = ps.active.size() < SubagentLimits.MAX_CONCURRENT_PER_PARENT;
                startNowRef[0] = start;
                if (start) {
                    ps.active.add(runId);
                }
            }
            return ps;
        });
        boolean startNow = startNowRef[0];
        SubagentRunRow row = SubagentRunRow.builder()
            .tenantId(tenantId)
            .userId(snapshot.userId())
            .parentThreadId(snapshot.parentThreadId())
            .parentRunId(snapshot.parentRunId())
            .subagentRunId(runId)
            .defId(def.id())
            .defSlug(def.slug())
            .defName(def.name())
            .status(startNow ? SubagentRunStatus.RUNNING : SubagentRunStatus.WAITING)
            .taskText(maskedTask)
            .latestAction(startNow ? "准备执行任务" : "排队等待中")
            .cancelRequested(false)
            .ownerInstance(instanceId)
            .lastHeartbeatAt(nowInstant)
            .seq(0L)
            .startedAt(startNow ? nowInstant : null)
            .teamRunId(teamRunId)
            .build();
        SubagentRunRow inserted;
        try {
            inserted = store.insertRun(row);
        } catch (RuntimeException e) {
            if (startNow) {
                removeActiveSlot(parentKey, runId);
            } else {
                cleanupParentIfIdle(parentKey);
            }
            log.error("[Subagent] 写入运行行失败 tenant={} thread={} def={}", tenantId,
                snapshot.parentThreadId(), def.slug(), e);
            return new DispatchOutcome("ERROR", null, def.name(), "派活失败（系统异常），请稍后再试", null);
        }
        if (!startNow) {
            WaitEntry entry = new WaitEntry(runId, parentKey, snapshot, def, taskText);
            parents.compute(parentKey, (k, existing) -> {
                ParentState ps = existing != null ? existing : new ParentState();
                synchronized (ps) {
                    if (waitingEntries.putIfAbsent(runId, entry) == null) {
                        ps.waiting.addLast(runId);
                    }
                }
                return ps;
            });
            return new DispatchOutcome("WAITING", runId, def.name(),
                "当前会话已有 " + SubagentLimits.MAX_CONCURRENT_PER_PARENT + " 个子智能体在运行，已排队等待", null);
        }
        RunningHandle handle = null;
        try {
            WorkspaceStore childStore = childStoreOf(snapshot, def, childKey);
            SubagentEventProjector projector = new SubagentEventProjector(inserted, store,
                fileReader(childStore), masker);
            handle = new RunningHandle(runId, parentKey, snapshot, def, taskText, childKey,
                projector, System.currentTimeMillis(), childTimeoutMs);
            running.put(runId, handle);
            boolean submitted = submitHandle(handle);
            if (!submitted) {
                // submitHandle 内部已收尾 failed 并释放槽位
                return new DispatchOutcome("ERROR", runId, def.name(), "子智能体执行池繁忙，请稍后再试", null);
            }
        } catch (RuntimeException e) {
            if (handle != null) {
                running.remove(runId, handle);
            }
            removeActiveSlot(parentKey, runId);
            finishOrphanRow(inserted, masker);
            log.error("[Subagent] 子体启动装配/提交失败 run={} tenant={} def={}", runId, tenantId,
                def.slug(), e);
            return new DispatchOutcome("ERROR", runId, def.name(), "派活失败（系统异常），请稍后再试", null);
        }
        if (wait) {
            return waitSynchronously(snapshot, def, runId);
        }
        return new DispatchOutcome("STARTED", runId, def.name(),
            "子智能体已在后台开始执行，可用 wait_subagents 收取结果", null);
    }

    /** 行已插入但启动装配失败时兜底置 failed 终态；落库失败留给恢复扫描按失联回收 */
    private void finishOrphanRow(SubagentRunRow row, UnaryOperator<String> masker) {
        try {
            SubagentEventProjector projector = new SubagentEventProjector(row, store, p -> null, masker);
            projector.finishFailed(0L, FAILED_MESSAGE, null);
        } catch (RuntimeException e) {
            log.error("[Subagent] 启动失败孤儿行终局化失败，留待恢复扫描 run={}: {}",
                row.subagentRunId(), e.toString());
        }
    }

    private DispatchOutcome waitSynchronously(SubagentParentSnapshot snapshot, SubagentDefSnapshot def,
                                              String runId) {
        WaitOutcome outcome;
        try {
            outcome = await(new WaitRequest(snapshot.tenantId(), snapshot.userId(),
                snapshot.parentThreadId(), List.of(runId), childTimeoutMs + SYNC_WAIT_GRACE_MS));
        } catch (RuntimeException e) {
            log.warn("[Subagent] 同步等待异常 run={}: {}", runId, e.toString());
            return new DispatchOutcome("STARTED", runId, def.name(),
                "子智能体已开始执行，请稍后用 wait_subagents 收取结果", null);
        }
        SubagentRunRow row = null;
        if (outcome != null && outcome.rows() != null) {
            for (SubagentRunRow r : outcome.rows()) {
                if (r != null && runId.equals(r.subagentRunId())) {
                    row = r;
                    break;
                }
            }
        }
        if (row == null || !SubagentRunStatus.isTerminal(row.status())) {
            return new DispatchOutcome("STARTED", runId, def.name(),
                "子智能体仍在执行，请稍后用 wait_subagents 收取结果", null);
        }
        if (SubagentRunStatus.COMPLETED.equals(row.status())) {
            return new DispatchOutcome("DONE", runId, def.name(), "子智能体已完成", row.resultSummary());
        }
        String err = row.errorMessage() == null || row.errorMessage().isBlank()
            ? "子智能体执行未成功：" + row.status() : row.errorMessage();
        return new DispatchOutcome("ERROR", runId, def.name(), err, row.resultSummary());
    }

    @Override
    public boolean alwaysBackground(String tenantId) {
        return store.alwaysBackground(tenantId);
    }

    @Override
    public WaitOutcome await(WaitRequest request) {
        if (request == null) {
            return new WaitOutcome(List.of(), List.of(), false);
        }
        String tenantId = request.tenantId();
        Long userId = request.userId();
        String parentThreadId = request.parentThreadId();
        if (isBlank(tenantId) || userId == null || isBlank(parentThreadId)) {
            return new WaitOutcome(List.of(), List.of(), false);
        }
        long timeoutMs = Math.max(0L, request.timeoutMs());
        long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
        List<String> requested = request.runIds();
        while (true) {
            List<SubagentRunRow> rows;
            List<String> missing = List.of();
            if (requested == null || requested.isEmpty()) {
                rows = store.listActiveByParent(tenantId, userId, parentThreadId);
                if (rows == null) {
                    rows = List.of();
                }
                if (rows.isEmpty()) {
                    return new WaitOutcome(List.of(), List.of(), false);
                }
            } else {
                rows = store.listByParentAndIds(tenantId, userId, parentThreadId, requested);
                if (rows == null) {
                    rows = List.of();
                }
                Set<String> found = new LinkedHashSet<>();
                for (SubagentRunRow r : rows) {
                    if (r != null && r.subagentRunId() != null) {
                        found.add(r.subagentRunId());
                    }
                }
                List<String> miss = new ArrayList<>();
                for (String rid : requested) {
                    if (rid != null && !rid.isBlank() && !found.contains(rid.trim())) {
                        miss.add(rid.trim());
                    }
                }
                missing = miss;
            }
            boolean active = false;
            for (SubagentRunRow r : rows) {
                if (r != null && !SubagentRunStatus.isTerminal(r.status())) {
                    active = true;
                    break;
                }
            }
            boolean allDone = !active;
            if (allDone) {
                if (requested != null && !requested.isEmpty() && rows.isEmpty()) {
                    return new WaitOutcome(List.of(), missing, false);
                }
                return new WaitOutcome(rows, missing, false);
            }
            boolean expired = System.nanoTime() - deadline >= 0L;
            if (expired) {
                return new WaitOutcome(rows, missing, true);
            }
            try {
                Thread.sleep(waitPollMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new WaitOutcome(rows, missing, active);
            }
        }
    }

    // ---------------------------------------------------------------- 执行/收尾

    private boolean submitHandle(RunningHandle h) {
        try {
            Future<?> future = workerPool.submit(() -> executeRun(h));
            h.future = future;
            if (h.stopRequested) {
                signalStop(h);
            }
            return true;
        } catch (RejectedExecutionException e) {
            log.warn("[Subagent] 执行池拒绝任务 run={}: {}", h.runId, e.toString());
            finishHandle(h, SubagentRunStatus.FAILED, "子智能体执行池繁忙，请稍后再试", null, 0L);
            return false;
        }
    }

    private void executeRun(RunningHandle h) {
        boolean shouldRun;
        synchronized (h) {
            h.workerStarted = true;
            shouldRun = !h.finished;
        }
        try {
            if (!shouldRun) {
                return;
            }
            if (h.pendingTimeoutError != null) {
                finishHandle(h, SubagentRunStatus.FAILED, h.pendingTimeoutError, h.usage, elapsedSince(h));
                return;
            }
            if (h.stopRequested) {
                finishHandle(h, SubagentRunStatus.CANCELLED, null, h.usage, elapsedSince(h));
                return;
            }
            SubagentToolContext.Scope scope = new SubagentToolContext.Scope(
                h.snapshot.tenantId(), h.snapshot.userId(), h.snapshot.parentThreadId(),
                h.snapshot.parentRunId(), h.runId, h.childKey, h.def.slug());
            AssistantTenantScope.run(h.snapshot.tenantId(), () -> SubagentToolContext.run(scope, () -> runInside(h)));
        } catch (Throwable t) {
            if (!h.finished) {
                if (h.pendingTimeoutError != null) {
                    finishHandle(h, SubagentRunStatus.FAILED, h.pendingTimeoutError, h.usage, elapsedSince(h));
                } else if (h.stopRequested) {
                    finishHandle(h, SubagentRunStatus.CANCELLED, null, h.usage, elapsedSince(h));
                } else {
                    log.error("[Subagent] 子体执行异常 tenant={} run={} def={}",
                        h.snapshot.tenantId(), h.runId, h.def.slug(), t);
                    finishHandle(h, SubagentRunStatus.FAILED, FAILED_MESSAGE, h.usage, elapsedSince(h));
                }
            } else {
                log.debug("[Subagent] 收尾后的迟到异常 run={}: {}", h.runId, t.toString());
            }
        } finally {
            ReActAgent agent = h.agent;
            if (agent != null) {
                try {
                    agent.close();
                } catch (Exception e) {
                    log.debug("[Subagent] 关闭子体 agent 失败 run={}: {}", h.runId, e.getMessage());
                }
            }
            onWorkerExited(h);
        }
    }

    private void onWorkerExited(RunningHandle h) {
        synchronized (h) {
            h.workerExited = true;
        }
        maybeReleaseSlot(h);
    }

    private void runInside(RunningHandle h) {
        h.projector.projectStart(h.def, h.task);
        if (finishIfStopped(h)) {
            return;
        }
        BuiltChild built = childBuilder.create(h.snapshot, h.def, h.runId, h.projector);
        h.built = built;
        h.agent = built.agent();
        h.usage = built.usage();
        if (finishIfStopped(h)) {
            return;
        }
        RuntimeContext ctx = buildRuntimeContext(h, built);
        Flux<Event> flux = childBuilder.stream(built, h.task, ctx);
        if (flux == null) {
            throw new IllegalStateException("子体事件流为空");
        }
        flux.doOnNext(ev -> {
            if (!h.finished && !h.stopRequested) {
                h.projector.onEvent(ev);
            }
        }).blockLast();
        if (finishIfStopped(h)) {
            return;
        }
        finishHandle(h, SubagentRunStatus.COMPLETED, null, h.usage, elapsedSince(h));
    }

    /** 停止/超时竞态单点：先判超时再判取消；已收尾返回 true 不再往下执行 */
    private boolean finishIfStopped(RunningHandle h) {
        if (h.finished) {
            return true;
        }
        if (h.pendingTimeoutError != null) {
            finishHandle(h, SubagentRunStatus.FAILED, h.pendingTimeoutError, h.usage, elapsedSince(h));
            return true;
        }
        if (h.stopRequested) {
            finishHandle(h, SubagentRunStatus.CANCELLED, null, h.usage, elapsedSince(h));
            return true;
        }
        return false;
    }

    /**
     * 终态收尾（所有路径单点）：只第一个调用生效。记录待终局并尝试落库（失败保留由 tick 重试）；
     * 槽位与 handle 仅在终态落库完成且 worker 已退出（或从未启动/被拒绝）后释放。
     */
    private boolean finishHandle(RunningHandle h, String terminalStatus, String errorMessage,
                                 SubagentUsageCollector usage, long elapsedMs) {
        synchronized (h) {
            if (h.finished) {
                return false;
            }
            h.finished = true;
            h.pendingTerminal = new TerminalAttempt(terminalStatus, errorMessage, usage, elapsedMs);
        }
        tryPersistTerminal(h);
        maybeReleaseSlot(h);
        return true;
    }

    /** 落终态：成功或明确已被其它完成方终结（返回 false）才算完成；抛异常保留待重试 */
    private boolean tryPersistTerminal(RunningHandle h) {
        synchronized (h) {
            if (h.terminalDone) {
                return true;
            }
            TerminalAttempt attempt = h.pendingTerminal;
            if (!h.finished || attempt == null) {
                return false;
            }
            try {
                if (SubagentRunStatus.COMPLETED.equals(attempt.status())) {
                    h.projector.finishCompleted(attempt.elapsedMs(), attempt.usage());
                } else if (SubagentRunStatus.CANCELLED.equals(attempt.status())) {
                    h.projector.finishCancelled(attempt.elapsedMs(), attempt.usage());
                } else if (SubagentRunStatus.FAILED.equals(attempt.status())) {
                    h.projector.finishFailed(attempt.elapsedMs(),
                        attempt.errorMessage() == null ? FAILED_MESSAGE : attempt.errorMessage(), attempt.usage());
                } else {
                    h.projector.finishFailed(attempt.elapsedMs(), FAILED_MESSAGE, attempt.usage());
                }
                h.terminalDone = true;
                return true;
            } catch (Exception e) {
                log.error("[Subagent] 终态落库失败，保留待重试 run={}: {}", h.runId, e.toString());
                return false;
            }
        }
    }

    /** 终态已落库 + worker 已退出（或从未启动）才释放槽位并拉起下一个排队项 */
    private void maybeReleaseSlot(RunningHandle h) {
        synchronized (h) {
            if (h.slotReleased) {
                return;
            }
            if (!h.finished || !h.terminalDone) {
                return;
            }
            if (h.workerStarted && !h.workerExited) {
                return;
            }
            h.slotReleased = true;
        }
        running.remove(h.runId, h);
        drainParent(h.parentKey, h.runId);
        cleanupParentIfIdle(h.parentKey);
    }

    private void removeActiveSlot(String parentKey, String runId) {
        ParentState ps = parents.get(parentKey);
        if (ps != null) {
            synchronized (ps) {
                ps.active.remove(runId);
            }
        }
    }

    private void cleanupParentIfIdle(String parentKey) {
        parents.computeIfPresent(parentKey, (k, ps) -> {
            synchronized (ps) {
                return ps.active.isEmpty() && ps.waiting.isEmpty() ? null : ps;
            }
        });
    }

    private void drainParent(String parentKey, String releasedRunId) {
        ParentState ps = parents.get(parentKey);
        if (ps == null) {
            return;
        }
        if (releasedRunId != null) {
            synchronized (ps) {
                ps.active.remove(releasedRunId);
            }
        }
        while (true) {
            ps = parents.get(parentKey);
            if (ps == null) {
                return;
            }
            String candidate = takeNextCandidate(ps);
            if (candidate == null) {
                break;
            }
            StartOutcome outcome = startQueued(candidate);
            if (outcome == StartOutcome.STARTED) {
                return;
            }
            synchronized (ps) {
                ps.active.remove(candidate);
            }
            if (outcome == StartOutcome.RETRY) {
                synchronized (ps) {
                    if (waitingEntries.containsKey(candidate) && !ps.waiting.contains(candidate)) {
                        ps.waiting.addFirst(candidate);
                    }
                }
                return;
            }
        }
        cleanupParentIfIdle(parentKey);
    }

    /** 原子预留候选槽位并出队：active 满或队列空返回 null；已被取消移除的项跳过 */
    private String takeNextCandidate(ParentState ps) {
        synchronized (ps) {
            while (ps.active.size() < SubagentLimits.MAX_CONCURRENT_PER_PARENT && !ps.waiting.isEmpty()) {
                String candidate = ps.waiting.pollFirst();
                if (candidate == null) {
                    break;
                }
                if (!waitingEntries.containsKey(candidate)) {
                    continue;
                }
                ps.active.add(candidate);
                return candidate;
            }
            return null;
        }
    }

    private StartOutcome startQueued(String runId) {
        WaitEntry entry;
        synchronized (lifecycleLock) {
            entry = waitingEntries.get(runId);
            if (entry == null || starting.containsKey(runId)) {
                return StartOutcome.DROPPED;
            }
            starting.put(runId, entry);
            waitingEntries.remove(runId, entry);
        }
        try {
            if (pendingStops.contains(runId)) {
                return cancelPendingQueued(entry);
            }
            Instant now = Instant.now();
            SubagentRunRow row;
            try {
                row = store.findRun(entry.snapshot.tenantId(), runId).orElse(null);
            } catch (Exception e) {
                log.warn("[Subagent] 读取排队运行行失败，放回队列待重试 run={}: {}", runId, e.toString());
                requeueWaiting(entry);
                return StartOutcome.RETRY;
            }
            if (row == null) {
                pendingStops.remove(runId);
                return StartOutcome.DROPPED;
            }
            if (SubagentRunStatus.isTerminal(row.status())) {
                pendingStops.remove(runId);
                return StartOutcome.DROPPED;
            }
            if (row.cancelRequested() || !SubagentRunStatus.WAITING.equals(row.status())) {
                return finishUnclaimableStarting(entry, row);
            }
            if (pendingStops.contains(runId)) {
                return cancelPendingQueued(entry);
            }
            boolean claimed;
            try {
                claimed = store.markRunning(entry.snapshot.tenantId(), runId, instanceId, now, now);
            } catch (Exception e) {
                log.error("[Subagent] 启动排队任务瞬时失败，放回队列待重试 run={}: {}", runId, e.toString());
                requeueWaiting(entry);
                return StartOutcome.RETRY;
            }
            if (!claimed) {
                SubagentRunRow latest;
                try {
                    latest = store.findRun(entry.snapshot.tenantId(), runId).orElse(null);
                } catch (Exception e) {
                    log.warn("[Subagent] 回读排队运行行失败，放回队列待重试 run={}: {}", runId, e.toString());
                    requeueWaiting(entry);
                    return StartOutcome.RETRY;
                }
                if (latest == null) {
                    pendingStops.remove(runId);
                    return StartOutcome.DROPPED;
                }
                if (SubagentRunStatus.isTerminal(latest.status())) {
                    pendingStops.remove(runId);
                    return StartOutcome.DROPPED;
                }
                if (latest.cancelRequested() || !SubagentRunStatus.WAITING.equals(latest.status())) {
                    return finishUnclaimableStarting(entry, latest);
                }
                requeueWaiting(entry);
                return StartOutcome.RETRY;
            }
            boolean stopNeeded = pendingStops.contains(runId);
            if (!stopNeeded) {
                try {
                    SubagentRunRow latest = store.findRun(entry.snapshot.tenantId(), runId).orElse(null);
                    stopNeeded = latest != null && latest.cancelRequested();
                } catch (Exception e) {
                    log.warn("[Subagent] 认领后回读取消标记失败，按本地标记继续 run={}: {}", runId, e.toString());
                }
            }
            String childKey = SubagentKey.childKey(entry.snapshot.parentThreadId(), runId);
            UnaryOperator<String> masker = maskerFor(entry.snapshot.tenantId());
            RunningHandle handle = null;
            try {
                WorkspaceStore childStore = childStoreOf(entry.snapshot, entry.def, childKey);
                SubagentEventProjector projector = new SubagentEventProjector(row, store, fileReader(childStore),
                    masker);
                handle = new RunningHandle(runId, entry.parentKey(), entry.snapshot, entry.def,
                    entry.task(), childKey, projector, System.currentTimeMillis(), childTimeoutMs);
                if (stopNeeded) {
                    handle.stopRequested = true;
                }
                synchronized (lifecycleLock) {
                    running.put(runId, handle);
                    if (pendingStops.remove(runId)) {
                        handle.stopRequested = true;
                    }
                    starting.remove(runId, entry);
                }
                if (handle.stopRequested) {
                    finishHandle(handle, SubagentRunStatus.CANCELLED, null, handle.usage, elapsedSince(handle));
                    return StartOutcome.DROPPED;
                }
                if (!submitHandle(handle)) {
                    // submitHandle 已收尾 failed 并触发槽位释放（可能已递归拉起下一个）
                    return StartOutcome.DROPPED;
                }
                return StartOutcome.STARTED;
            } catch (RuntimeException e) {
                if (handle != null) {
                    running.remove(runId, handle);
                }
                pendingStops.remove(runId);
                finishOrphanRow(row, masker);
                log.error("[Subagent] 启动排队子体失败，终局化为 failed run={} tenant={} def={}", runId,
                    entry.snapshot.tenantId(), entry.def.slug(), e);
                return StartOutcome.DROPPED;
            }
        } finally {
            synchronized (lifecycleLock) {
                starting.remove(runId, entry);
            }
        }
    }

    /** 启动窗口收到 stop：直接尝试取消排队行；瞬时失败保留 pendingStops 以便下次重试 */
    private StartOutcome cancelPendingQueued(WaitEntry entry) {
        String tenantId = entry.snapshot.tenantId();
        String runId = entry.runId();
        try {
            store.requestCancel(tenantId, runId, Instant.now());
        } catch (Exception e) {
            log.warn("[Subagent] 写取消标记失败 run={}: {}", runId, e.toString());
        }
        try {
            if (store.cancelWaitingWithDone(tenantId, runId, Instant.now())) {
                pendingStops.remove(runId);
                cleanupParentIfIdle(entry.parentKey());
                return StartOutcome.DROPPED;
            }
            SubagentRunRow latest = store.findRun(tenantId, runId).orElse(null);
            if (latest == null || SubagentRunStatus.isTerminal(latest.status())) {
                pendingStops.remove(runId);
                return StartOutcome.DROPPED;
            }
            if (!SubagentRunStatus.WAITING.equals(latest.status())) {
                // DB 已被其它路径推到 running：绝不把旧 WaitEntry 放回等待队列
                pendingStops.remove(runId);
                return StartOutcome.DROPPED;
            }
            requeueWaiting(entry);
            return StartOutcome.RETRY;
        } catch (Exception e) {
            log.warn("[Subagent] 取消待启动子体失败，放回队列待重试 run={}: {}", runId, e.toString());
            requeueWaiting(entry);
            return StartOutcome.RETRY;
        }
    }

    private StartOutcome finishUnclaimableStarting(WaitEntry entry, SubagentRunRow row) {
        StartOutcome outcome = handleUnclaimableWaiting(entry, row);
        if (outcome != StartOutcome.RETRY) {
            pendingStops.remove(entry.runId());
        }
        return outcome;
    }

    private StartOutcome handleUnclaimableWaiting(WaitEntry entry, SubagentRunRow row) {
        if (row == null || SubagentRunStatus.isTerminal(row.status())) {
            return StartOutcome.DROPPED;
        }
        if (SubagentRunStatus.WAITING.equals(row.status()) && row.cancelRequested()) {
            try {
                boolean cancelled = store.cancelWaitingWithDone(entry.snapshot.tenantId(), entry.runId(), Instant.now());
                if (cancelled) {
                    return StartOutcome.DROPPED;
                }
                SubagentRunRow latest = store.findRun(entry.snapshot.tenantId(), entry.runId()).orElse(null);
                if (latest == null || SubagentRunStatus.isTerminal(latest.status())) {
                    return StartOutcome.DROPPED;
                }
                if (SubagentRunStatus.WAITING.equals(latest.status()) && latest.cancelRequested()) {
                    requeueWaiting(entry);
                    return StartOutcome.RETRY;
                }
                return StartOutcome.DROPPED;
            } catch (Exception e) {
                log.warn("[Subagent] 取消排队行失败，放回队列待重试 run={}: {}", entry.runId(), e.toString());
                requeueWaiting(entry);
                return StartOutcome.RETRY;
            }
        }
        return StartOutcome.DROPPED;
    }

    private void requeueWaiting(WaitEntry entry) {
        synchronized (lifecycleLock) {
            waitingEntries.putIfAbsent(entry.runId(), entry);
        }
    }

    private RuntimeContext buildRuntimeContext(RunningHandle h, BuiltChild built) {
        RuntimeContext.Builder b = RuntimeContext.builder()
            .sessionId(built.childKey())
            .threadId(built.childKey())
            .userId(String.valueOf(h.snapshot.userId()))
            .turnId(h.runId)
            .runId(h.runId)
            .put("smartdock.parentThreadId", h.snapshot.parentThreadId());
        if (!isBlank(h.snapshot.parentRunId())) {
            b.put("smartdock.parentRunId", h.snapshot.parentRunId());
        }
        return b.build();
    }

    private WorkspaceStore childStoreOf(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String childKey) {
        return WorkspaceStore.forSubagent(snapshot.workspaceBase(), snapshot.fileTenantId(),
            snapshot.userId(), snapshot.parentWorkspaceKey(), snapshot.parentThreadId(), def.slug(), childKey,
            snapshot.parentProjectScope());
    }

    private static Function<String, String> fileReader(WorkspaceStore childStore) {
        return path -> {
            if (path == null || path.isBlank()) {
                return null;
            }
            try {
                return childStore.read(path, null).content();
            } catch (RuntimeException e) {
                return null;
            }
        };
    }

    // ---------------------------------------------------------------- SubagentRunControl

    @Override
    public boolean owns(String runId) {
        if (runId == null) {
            return false;
        }
        RunningHandle h = running.get(runId);
        if (h != null && !(h.finished && h.terminalDone)) {
            return true;
        }
        return waitingEntries.containsKey(runId) || starting.containsKey(runId);
    }

    @Override
    public void requestStop(String runId) {
        if (runId == null || runId.isBlank()) {
            return;
        }
        String rid = runId.trim();
        WaitEntry startingEntry;
        WaitEntry waitingEntry = null;
        RunningHandle handle = null;
        synchronized (lifecycleLock) {
            startingEntry = starting.get(rid);
            if (startingEntry != null) {
                pendingStops.add(rid);
            } else {
                waitingEntry = waitingEntries.remove(rid);
                if (waitingEntry == null) {
                    handle = running.get(rid);
                }
            }
        }
        if (startingEntry != null) {
            // 启动窗口：标记待停并落 cancel_requested；startQueued 认领后据此立即取消/交 handle 收尾
            try {
                store.requestCancel(startingEntry.snapshot.tenantId(), rid, Instant.now());
            } catch (Exception e) {
                log.warn("[Subagent] 写取消标记失败 run={}: {}", rid, e.toString());
            }
            return;
        }
        if (waitingEntry != null) {
            ParentState ps = parents.get(waitingEntry.parentKey());
            if (ps != null) {
                synchronized (ps) {
                    ps.waiting.remove(rid);
                }
            }
            try {
                store.requestCancel(waitingEntry.snapshot.tenantId(), rid, Instant.now());
            } catch (Exception e) {
                log.warn("[Subagent] 写取消标记失败 run={}: {}", rid, e.toString());
            }
            boolean resolved = false;
            try {
                resolved = store.cancelWaitingWithDone(waitingEntry.snapshot.tenantId(), rid, Instant.now());
                if (!resolved) {
                    SubagentRunRow row = store.findRun(waitingEntry.snapshot.tenantId(), rid).orElse(null);
                    if (row == null || SubagentRunStatus.isTerminal(row.status())) {
                        resolved = true;
                    } else if (!SubagentRunStatus.WAITING.equals(row.status())) {
                        // 行已被推到 running：绝不把过期 WaitEntry 放回队列，改交运行中停止路径
                        resolved = true;
                        RunningHandle runningHandle = running.get(rid);
                        if (runningHandle != null) {
                            stopRunningHandle(runningHandle);
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("[Subagent] 取消排队子体失败 run={}: {}", rid, e.toString());
            }
            if (!resolved) {
                // 瞬时失败且 DB 仍为 waiting：放回队列，由下一次 tick drain 或周期恢复继续收尾
                requeueWaiting(waitingEntry);
                if (ps != null) {
                    synchronized (ps) {
                        if (!ps.waiting.contains(rid)) {
                            ps.waiting.addFirst(rid);
                        }
                    }
                }
            } else {
                cleanupParentIfIdle(waitingEntry.parentKey());
            }
            return;
        }
        if (handle == null) {
            return;
        }
        stopRunningHandle(handle);
    }

    private void stopRunningHandle(RunningHandle h) {
        String rid = h.runId;
        try {
            store.requestCancel(h.snapshot.tenantId(), rid, Instant.now());
        } catch (Exception e) {
            log.warn("[Subagent] 写取消标记失败 run={}: {}", rid, e.toString());
        }
        boolean shouldFinish = false;
        synchronized (h) {
            if (!h.finished) {
                h.stopRequested = true;
                shouldFinish = true;
            }
        }
        if (!shouldFinish) {
            return;
        }
        signalStop(h);
        finishHandle(h, SubagentRunStatus.CANCELLED, null, h.usage, elapsedSince(h));
    }

    /**
     * 父会话停止时级联停止：本实例持有的该父会话（tenant+parentThread）全部子体（运行中 + 排队中）。
     * 跨租户隔离：只匹配 tenant+parentThread，不反查请求上下文；非本实例持有的行不碰（由接口按 409/DB 处理）。
     */
    @Override
    public void stopChildrenByParentThread(String tenantId, Long userId, String parentThreadId) {
        if (userId == null) {
            return;
        }
        stopChildrenMatching(tenantId, userId, parentThreadId);
    }

    /**
     * 专家团停止级联（第三期，计划 §7.7）：某次开团记录（tenant+user+teamRunId）下所有未终态成员停止。
     * 本实例持有句柄的走 {@link #requestStop}（running → cancel_requested + interrupt；waiting → 原子取消 +
     * done 事件，不会被空位拉起）；不在本实例的走 store 取消标记 + waiting 原子取消。
     */
    public void stopChildrenByTeamRun(String tenantId, Long userId, Long teamRunId) {
        if (isBlank(tenantId) || userId == null || teamRunId == null) {
            return;
        }
        List<SubagentRunRow> rows = store.listActiveByTeamRun(tenantId, userId, teamRunId);
        if (rows == null || rows.isEmpty()) {
            return;
        }
        for (SubagentRunRow row : rows) {
            if (row == null || isBlank(row.subagentRunId())) {
                continue;
            }
            String rid = row.subagentRunId();
            boolean local = waitingEntries.containsKey(rid) || starting.containsKey(rid) || running.containsKey(rid);
            if (local) {
                try {
                    requestStop(rid);
                } catch (RuntimeException e) {
                    log.warn("[Subagent] 团队级联停止失败 tenant={} teamRun={} run={}: {}",
                        tenantId, teamRunId, rid, e.toString());
                }
            } else {
                try {
                    store.requestCancel(tenantId, rid, Instant.now());
                    if (SubagentRunStatus.WAITING.equals(row.status())) {
                        store.cancelWaitingWithDone(tenantId, rid, Instant.now());
                    }
                } catch (RuntimeException e) {
                    log.warn("[Subagent] 团队级联取消非本实例行失败 tenant={} teamRun={} run={}: {}",
                        tenantId, teamRunId, rid, e.toString());
                }
            }
        }
    }

    @Override
    public void stopByOwner(String tenantId, Long userId) {
        stopByOwnerMatching(tenantId, userId);
    }

    @Override
    public void stopByTenant(String tenantId) {
        stopByOwnerMatching(tenantId, null);
    }

    private void stopByOwnerMatching(String tenantId, Long userId) {
        if (isBlank(tenantId)) {
            return;
        }
        List<String> ids = new ArrayList<>();
        for (WaitEntry e : waitingEntries.values()) {
            if (tenantId.equals(e.snapshot.tenantId())
                && (userId == null || userId.equals(e.snapshot.userId()))) {
                ids.add(e.runId());
            }
        }
        for (WaitEntry e : starting.values()) {
            if (tenantId.equals(e.snapshot.tenantId())
                && (userId == null || userId.equals(e.snapshot.userId()))) {
                ids.add(e.runId());
            }
        }
        for (RunningHandle h : running.values()) {
            if (tenantId.equals(h.snapshot.tenantId())
                && (userId == null || userId.equals(h.snapshot.userId()))) {
                ids.add(h.runId);
            }
        }
        for (String id : new LinkedHashSet<>(ids)) {
            try {
                requestStop(id);
            } catch (Exception e) {
                log.warn("[Subagent] 清理前停止子体失败 tenant={} user={} run={}: {}",
                    tenantId, userId, id, e.toString());
            }
        }
    }

    public void stopChildrenByParentThread(String tenantId, String parentThreadId) {
        stopChildrenMatching(tenantId, null, parentThreadId);
    }

    private void stopChildrenMatching(String tenantId, Long userId, String parentThreadId) {
        if (isBlank(tenantId) || isBlank(parentThreadId)) {
            return;
        }
        List<String> ids = new ArrayList<>();
        for (WaitEntry e : waitingEntries.values()) {
            if (tenantId.equals(e.snapshot.tenantId())
                && (userId == null || userId.equals(e.snapshot.userId()))
                && parentThreadId.equals(e.snapshot.parentThreadId())) {
                ids.add(e.runId());
            }
        }
        for (WaitEntry e : starting.values()) {
            if (tenantId.equals(e.snapshot.tenantId())
                && (userId == null || userId.equals(e.snapshot.userId()))
                && parentThreadId.equals(e.snapshot.parentThreadId())) {
                ids.add(e.runId());
            }
        }
        for (RunningHandle h : running.values()) {
            if (tenantId.equals(h.snapshot.tenantId())
                && (userId == null || userId.equals(h.snapshot.userId()))
                && parentThreadId.equals(h.snapshot.parentThreadId())) {
                ids.add(h.runId);
            }
        }
        for (String id : new LinkedHashSet<>(ids)) {
            try {
                requestStop(id);
            } catch (Exception e) {
                log.warn("[Subagent] 级联停止失败 tenant={} thread={} run={}: {}",
                    tenantId, parentThreadId, id, e.toString());
            }
        }
    }

    // ---------------------------------------------------------------- 工具

    private long elapsedSince(RunningHandle h) {
        return Math.max(0L, System.currentTimeMillis() - h.startedAtMillis);
    }

    static String parentKey(SubagentParentSnapshot snapshot) {
        return snapshot.tenantId() + "\u0000" + snapshot.userId() + "\u0000" + snapshot.parentThreadId();
    }

    static String parentKey(String tenantId, Long userId, String parentThreadId) {
        return tenantId + "\u0000" + userId + "\u0000" + parentThreadId;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static final class NamedThreadFactory implements ThreadFactory {
        private final String prefix;
        private final boolean daemon;
        private final AtomicInteger seq = new AtomicInteger();

        NamedThreadFactory(String prefix, boolean daemon) {
            this.prefix = prefix;
            this.daemon = daemon;
        }

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, prefix + seq.incrementAndGet());
            t.setDaemon(daemon);
            return t;
        }
    }
}

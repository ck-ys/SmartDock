package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.ExpertTeamSummaryGateway;
import com.smartdock.assistant.domain.model.AssistantExpertTeamRun;
import com.smartdock.assistant.domain.model.AssistantSubagentRun;
import com.smartdock.assistant.engine.subagent.SubagentRunnerService;
import com.smartdock.assistant.mapper.AssistantExpertTeamRunMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.support.ExpertTeamRunPolicy;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.tenant.helper.TenantHelper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * 专家团终态收割与汇总触发（第三期，计划 §7.8）：单线程 daemon 每 3 秒扫 running 团队行，
 * 全部成员终态 → CAS 计算终态（completed / partial / failed）→ 异步触发只读模型汇总。
 *
 * <p>边界：0 成员超过 60 秒 → failed + summary_error「成员未能启动」（不汇总）；
 * 计划成员缺行（派工失败没写出运行行）宽限 60 秒后按 failed 计入终态，不再误判成「全部完成」；
 * running 超过 15 分钟 → 非终态成员置 failed（error_message「团队运行超时」）后再算终态；
 * 汇总线程拒绝 → summary_error「系统繁忙」+ 确定性兜底消息；CAS 失败不重复触发。</p>
 */
@Slf4j
@Component
public class ExpertTeamRunWatcher {

    public static final long NO_START_GRACE_MS = 60_000L;
    public static final long TEAM_TIMEOUT_MS = 15 * 60_000L;
    public static final long TICK_MS = 3000L;
    public static final int BATCH_SIZE = 20;

    private final AssistantExpertTeamRunMapper teamRunMapper;
    private final AssistantSubagentRunMapper subagentRunMapper;
    private final ExpertTeamSummaryGateway summaryGateway;
    private final Supplier<LocalDateTime> clock;
    private final Executor summaryExecutor;
    private final ThreadPoolExecutor ownedSummaryExecutor;
    private ScheduledThreadPoolExecutor scheduler;
    private volatile long runningCursor = 0L;
    private SubagentRunnerService runnerService;
    private BiConsumer<String, Runnable> tenantScope = (tenantId, action) -> action.run();

    @Autowired
    public ExpertTeamRunWatcher(AssistantExpertTeamRunMapper teamRunMapper,
                               AssistantSubagentRunMapper subagentRunMapper,
                               ExpertTeamSummaryGateway summaryGateway) {
        this(teamRunMapper, subagentRunMapper, summaryGateway, LocalDateTime::now, null);
        this.tenantScope = (tenantId, action) -> TenantHelper.dynamic(tenantId, action);
    }

    @Autowired(required = false)
    public void setRunnerService(SubagentRunnerService runnerService) {
        this.runnerService = runnerService;
    }

    /** 单测可注入租户上下文包装，验证汇总线程内租户作用域 */
    void setTenantScope(BiConsumer<String, Runnable> tenantScope) {
        this.tenantScope = tenantScope;
    }

    /** 单测可调时钟与汇总执行器的构造（summaryExecutor 传 null 时自建单线程有界队列）。 */
    ExpertTeamRunWatcher(AssistantExpertTeamRunMapper teamRunMapper,
                         AssistantSubagentRunMapper subagentRunMapper,
                         ExpertTeamSummaryGateway summaryGateway,
                         Supplier<LocalDateTime> clock, Executor summaryExecutor) {
        this.teamRunMapper = teamRunMapper;
        this.subagentRunMapper = subagentRunMapper;
        this.summaryGateway = summaryGateway;
        this.clock = clock;
        if (summaryExecutor == null) {
            this.ownedSummaryExecutor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(64), r -> {
                    Thread t = new Thread(r, "expert-team-summary-" + System.nanoTime());
                    t.setDaemon(true);
                    return t;
                }, new ThreadPoolExecutor.AbortPolicy());
            this.summaryExecutor = ownedSummaryExecutor;
        } else {
            this.ownedSummaryExecutor = null;
            this.summaryExecutor = summaryExecutor;
        }
    }

    @PostConstruct
    public void start() {
        scheduler = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "expert-team-watcher-" + System.nanoTime());
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::safeTick, TICK_MS, TICK_MS, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    public void shutdown() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        if (ownedSummaryExecutor != null) {
            ownedSummaryExecutor.shutdownNow();
        }
    }

    private void safeTick() {
        try {
            tickOnce();
        } catch (Throwable t) {
            log.warn("[ExpertTeam] 收割线程本轮失败（下轮自愈）: {}", t.toString());
        }
    }

    void tickOnce() {
        List<AssistantExpertTeamRun> runs = teamRunMapper.listRunningAfter(runningCursor, BATCH_SIZE);
        if (runs == null || runs.isEmpty()) {
            if (runningCursor != 0L) {
                runningCursor = 0L;
                runs = teamRunMapper.listRunningAfter(0L, BATCH_SIZE);
            }
            if (runs == null || runs.isEmpty()) {
                return;
            }
        }
        Long lastId = runs.get(runs.size() - 1) == null ? null : runs.get(runs.size() - 1).getId();
        runningCursor = lastId == null ? 0L : lastId;
        LocalDateTime now = clock.get();
        for (AssistantExpertTeamRun run : runs) {
            try {
                process(run, now);
            } catch (RuntimeException e) {
                log.warn("[ExpertTeam] 处理 teamRun={} 失败: {}", run == null ? null : run.getId(), e.toString());
            }
        }
    }

    private void process(AssistantExpertTeamRun run, LocalDateTime now) {
        if (run == null || run.getTenantId() == null || run.getId() == null || !"running".equals(run.getStatus())) {
            return;
        }
        String tenantId = run.getTenantId();
        Long teamRunId = run.getId();
        List<AssistantSubagentRun> members = subagentRunMapper.selectByTeamRunId(tenantId, teamRunId);
        if (members == null) {
            members = List.of();
        }
        LocalDateTime startedAt = run.getStartedAt();
        if (startedAt != null && Duration.between(startedAt, now).toMillis() > TEAM_TIMEOUT_MS
            && anyActive(members)) {
            if (runnerService != null) {
                try {
                    runnerService.stopChildrenByTeamRun(tenantId, run.getUserId(), teamRunId);
                } catch (RuntimeException e) {
                    log.warn("[ExpertTeam] 团队超时停止成员失败 teamRun={}: {}", teamRunId, e.toString());
                }
            }
            subagentRunMapper.failActiveByTeamRun(tenantId, teamRunId, "团队运行超时");
            members = subagentRunMapper.selectByTeamRunId(tenantId, teamRunId);
            if (members == null) {
                members = List.of();
            }
        }
        int lockVersion = run.getLockVersion() == null ? 0 : run.getLockVersion();
        if (members.isEmpty()) {
            if (startedAt != null && Duration.between(startedAt, now).toMillis() > NO_START_GRACE_MS) {
                teamRunMapper.finishRunning(tenantId, teamRunId, "failed", lockVersion, now, "成员未能启动");
            }
            return;
        }
        List<String> statuses = new ArrayList<>();
        for (AssistantSubagentRun m : members) {
            statuses.add(m.getStatus());
        }
        // 按 plan_json 对账计划成员：有人派工失败没写出运行行时，只看运行行会把团队误判成「全部完成」。
        // 宽限期内缺行先等（派工可能还没写完）；过了宽限仍缺行按 failed 计入。
        // plan_json 为空 / 损坏、或 started_at 为空（判不了宽限）时不做对账，沿用只看运行行的旧行为。
        Set<Long> missingPlanned = new LinkedHashSet<>(ExpertTeamRunPolicy.plannedExpertIds(run.getPlanJson()));
        if (!missingPlanned.isEmpty() && startedAt != null) {
            for (AssistantSubagentRun m : members) {
                if (m != null && m.getDefId() != null) {
                    missingPlanned.remove(m.getDefId());
                }
            }
            if (!missingPlanned.isEmpty()) {
                if (Duration.between(startedAt, now).toMillis() <= NO_START_GRACE_MS) {
                    return;
                }
                for (int i = missingPlanned.size(); i > 0; i--) {
                    statuses.add("failed");
                }
            }
        }
        if (!ExpertTeamRunPolicy.allTerminal(statuses)) {
            return;
        }
        String terminal = ExpertTeamRunPolicy.terminalStatus(statuses);
        int updated = teamRunMapper.finishRunning(tenantId, teamRunId, terminal, lockVersion, now, null);
        if (updated != 1 || "cancelled".equals(terminal)) {
            return;
        }
        try {
            summaryExecutor.execute(() -> runSummary(tenantId, teamRunId));
        } catch (RejectedExecutionException e) {
            log.warn("[ExpertTeam] 汇总线程拒绝 teamRun={}", teamRunId);
            runFallback(tenantId, teamRunId, "系统繁忙");
        }
    }

    private void runSummary(String tenantId, Long teamRunId) {
        try {
            tenantScope.accept(tenantId, () -> {
                try {
                    summaryGateway.summarize(tenantId, teamRunId);
                } catch (Throwable t) {
                    log.warn("[ExpertTeam] 汇总异常 teamRun={}: {}", teamRunId, t.toString());
                    try {
                        summaryGateway.fallback(tenantId, teamRunId, "系统异常");
                    } catch (Throwable t2) {
                        log.warn("[ExpertTeam] 汇总兜底异常 teamRun={}: {}", teamRunId, t2.toString());
                    }
                }
            });
        } catch (Throwable t) {
            log.warn("[ExpertTeam] 汇总租户上下文异常 teamRun={}: {}", teamRunId, t.toString());
            runFallback(tenantId, teamRunId, "系统异常");
        }
    }

    private void runFallback(String tenantId, Long teamRunId, String reason) {
        try {
            tenantScope.accept(tenantId, () -> summaryGateway.fallback(tenantId, teamRunId, reason));
        } catch (Throwable t) {
            log.warn("[ExpertTeam] 汇总兜底失败 teamRun={}: {}", teamRunId, t.toString());
        }
    }

    private static boolean anyActive(List<AssistantSubagentRun> members) {
        for (AssistantSubagentRun m : members) {
            if (!"completed".equals(m.getStatus()) && !"failed".equals(m.getStatus())
                && !"cancelled".equals(m.getStatus()) && !"lost".equals(m.getStatus())) {
                return true;
            }
        }
        return false;
    }
}

package com.smartdock.assistant.service;

import com.baomidou.lock.annotation.Lock4j;
import com.baomidou.lock.exception.LockFailureException;
import com.smartdock.assistant.mapper.AssistantMemoryConsolidationBatchMapper;
import com.smartdock.assistant.mapper.AssistantMemoryConsolidationBatchMapper.ConsolidationCandidate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 记忆自动整理扫描 job（P3-2，2026-12-20；P1-4 补调度线程隔离）。
 *
 * <p>每 10 分钟扫一次候选（跨租户一条 SQL，最多 20 人）：租户记忆开着、本人没关着、
 * 近 24 小时没有整理批次，且 生效记忆 ≥40 条（COUNT_40）或 生效记忆 ≥2 条且近 24 小时本人发言 ≥5 条
 * （DAILY_5，两条都满足取 COUNT_40）；每个候选调 {@link AssistantMemoryConsolidationService#consolidate}。
 * 单人失败（含拿不到用户级锁）只跳过该人，不阻塞其它人；扫描本身异常也吞掉留待下轮。</p>
 *
 * <p>调度触发与启动首扫都只把本轮投递到本 job 专用单线程 daemon 执行器，不占共享调度线程池
 * （{@code spring.task.scheduling.pool.size=2}）；启动监听器立即返回不阻塞启动。真正扫描在 worker
 * 线程里经 self 代理调 {@link #scanLocked()}，{@code @Lock4j} 包住整个扫描（不是只包投递）。
 * {@code assistant.memory.consolidate.startup-scan=false} 可关启动首扫；
 * 多实例安全：扫描本身挂 {@code @Lock4j(name = "assistant-memory-consolidate")}。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantMemoryConsolidationJob {

    /** 单轮最多处理多少个候选用户 */
    static final int SCAN_BATCH = 20;
    /** 扫描间隔（毫秒） */
    static final long SCAN_INTERVAL_MS = 10 * 60_000L;
    /** PLANNED 超时回收线（分钟级；模型调用上限约 2 分钟，留足余量） */
    static final long STALE_PLANNED_MS = 15 * 60_000L;

    private final AssistantMemoryConsolidationService consolidationService;
    private final AssistantMemoryConsolidationBatchMapper batchMapper;

    /** 自身代理（worker 线程经它调 scanLocked，才能穿过 @Lock4j 代理；纯单测为 null 时退回 this） */
    @Autowired
    @Lazy
    private AssistantMemoryConsolidationJob self;

    /** 本 job 专用单线程 daemon 执行器：只负责把扫描投给 worker，不占共享调度池 */
    private Executor worker = newWorker();

    private static ExecutorService newWorker() {
        return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(),
            r -> {
                Thread t = new Thread(r, "assistant-memory-consolidate");
                t.setDaemon(true);
                return t;
            }, new ThreadPoolExecutor.AbortPolicy());
    }

    @Value("${assistant.memory.consolidate.startup-scan:true}")
    private boolean startupScan = true;

    @Scheduled(fixedDelay = 10 * 60_000L, initialDelay = 10 * 60_000L)
    public void scan() {
        submitScan();
    }

    /** 启动即先扫一次：只投递到专用 worker，立即返回不阻塞启动；失败只 warn 不阻断启动；开关可关 */
    @EventListener(ApplicationReadyEvent.class)
    public void scanOnStartup() {
        if (!startupScan) {
            return;
        }
        submitScan();
    }

    private void submitScan() {
        try {
            worker.execute(() -> {
                try {
                    AssistantMemoryConsolidationJob target = self != null ? self : this;
                    target.scanLocked();
                } catch (Exception e) {
                    log.warn("[MemoryConsolidateScan] 扫描失败(留待下轮): {}", e.getMessage());
                }
            });
        } catch (Exception e) {
            log.warn("[MemoryConsolidateScan] 扫描投递失败(留待下轮): {}", e.getMessage());
        }
    }

    @Lock4j(name = "assistant-memory-consolidate", keys = {"'assistant-memory-consolidate'"})
    public void scanLocked() {
        try {
            Date now = new Date();
            batchMapper.recoverStalePlanned(new Date(now.getTime() - STALE_PLANNED_MS), now);
            List<ConsolidationCandidate> candidates = batchMapper.listCandidates(SCAN_BATCH, null);
            if (candidates == null) {
                return;
            }
            for (ConsolidationCandidate c : candidates) {
                if (c == null || c.getTenantId() == null || c.getUserId() == null) {
                    continue;
                }
                try {
                    consolidationService.consolidate(c.getTenantId(), c.getUserId(), c.getTriggerReason());
                } catch (LockFailureException le) {
                    log.info("[MemoryConsolidateScan] 该用户已有整理在跑，跳过 tenant={} user={}",
                        c.getTenantId(), c.getUserId());
                } catch (Exception e) {
                    log.warn("[MemoryConsolidateScan] 单人整理失败(不影响其它人) tenant={} user={}: {}",
                        c.getTenantId(), c.getUserId(), e.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("[MemoryConsolidateScan] 候选扫描失败(留待下轮): {}", e.getMessage());
        }
    }

    /** 测试用：替换 worker（直接执行器可让单测同步跑），同时关掉旧 worker 线程 */
    void setWorkerForTest(Executor executor) {
        shutdownWorkerForTest();
        this.worker = executor;
    }

    /** 测试用：关闭本 job 的 daemon 线程，避免测试残留 */
    void shutdownWorkerForTest() {
        if (worker instanceof ExecutorService es) {
            es.shutdownNow();
        }
    }
}

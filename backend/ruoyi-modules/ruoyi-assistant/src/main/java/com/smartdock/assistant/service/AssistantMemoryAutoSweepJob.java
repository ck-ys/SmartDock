package com.smartdock.assistant.service;

import com.baomidou.lock.annotation.Lock4j;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 回合结束后自动记的补扫/执行定时任务（P1-3，2026-12-20；P1-4 补调度线程隔离）。
 *
 * <p>每 30 秒一轮：{@code @Scheduled} 只把本轮投递到本 job 专用单线程 daemon 执行器，
 * 不在共享调度线程池上同步跑长模型调用。执行器经 self 代理调 {@link #scanLocked()}，
 * {@code @Lock4j} 包住整轮扫描，让多实例同一时刻只扫一次（认领本身还有库层原子
 * {@code UPDATE ... RETURNING} 兜底）；一轮内回收过期租约、清理终态旧行、把开关已关
 * 的等待行标跳过、认领到点行并跑提取工人。单轮异常只 warn，不拖垮调度线程。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantMemoryAutoSweepJob {

    private final AssistantMemoryAutoService memoryAutoService;

    /** 自身代理（worker 线程经它调 scanLocked，才能穿过 @Lock4j 代理；纯单测为 null 时退回 this） */
    @Autowired
    @Lazy
    private AssistantMemoryAutoSweepJob self;

    /** 本 job 专用单线程 daemon 执行器：只负责把扫描投给 worker，不占共享调度池 */
    private Executor worker = newWorker();

    private static ExecutorService newWorker() {
        return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(),
            r -> {
                Thread t = new Thread(r, "assistant-memory-auto-sweep");
                t.setDaemon(true);
                return t;
            }, new ThreadPoolExecutor.AbortPolicy());
    }

    @Scheduled(fixedDelay = 30_000, initialDelay = 15_000)
    public void scan() {
        try {
            worker.execute(() -> {
                try {
                    AssistantMemoryAutoSweepJob target = self != null ? self : this;
                    target.scanLocked();
                } catch (Exception e) {
                    log.warn("[MemoryAutoSweep] 本轮扫描失败（下一轮再试）: {}", e.getMessage());
                }
            });
        } catch (Exception e) {
            log.warn("[MemoryAutoSweep] 本轮扫描投递失败（下一轮再试）: {}", e.getMessage());
        }
    }

    @Lock4j(name = "assistant-memory-auto-sweep", keys = {"'assistant-memory-auto-sweep'"})
    public void scanLocked() {
        try {
            memoryAutoService.sweepOnce();
        } catch (Exception e) {
            log.warn("[MemoryAutoSweep] 本轮扫描失败（下一轮再试）: {}", e.getMessage());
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

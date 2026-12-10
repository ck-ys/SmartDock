package com.smartdock.assistant.engine.runtime;

import lombok.extern.slf4j.Slf4j;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 后台脚本任务的登记簿（运行环境与工具链板 v2.3「三层时钟」决定①，2026-12-09）。
 *
 * <p>板上原文：<b>前台 120 秒</b>——不是杀，是<b>转后台</b>，先返任务号，人可以继续聊；
 * 之后按任务号查结果（{@code job_output}）。<b>空闲 300 秒</b>——连续五分钟零输出只标
 * 「疑似卡住」，有输出就清零，<b>只提示、不自动杀</b>。<b>硬上限 4 小时</b>到点才真收房。</p>
 *
 * <p>本类只做三件事：登记（任务号 → 状态）、记录输出活动（最后一次输出时间、末尾几行）、
 * 后台线程池。怎么跑（本地 docker 路线 / 沙箱服务路线）、交回文件、杀容器，全在
 * {@code RuntimeExecTool} 里——登记簿不碰文件、不碰容器。</p>
 *
 * <p><b>为什么放内存、不落库</b>：板上「断线重连」指的是页面 / SSE 连接断了再挂回来，
 * 不是后端进程重启。任务号只在这一次运行里有效；进程重启后旧任务号查不到（返回「没有这个任务」），
 * 这一条写在工具的返回值里，不撒谎。要跨重启查结果，得等任务表落库（不在本批）。</p>
 *
 * <p><b>清理</b>：完成的任务保留 6 小时（够用户回头查一眼）；每次登记新任务时顺手清一次，
 * 最多同时留 {@value #MAX_JOBS} 条——不另起守护线程，也不让登记簿无限长。</p>
 */
@Slf4j
public final class ScriptJobRegistry {

    /** 状态：还在跑 / 已经结束 */
    public static final String STATUS_RUNNING = "running";
    public static final String STATUS_FINISHED = "finished";

    /** 运行中给模型看的末尾输出最多留多少字（全文在会话文件夹的那个 .txt 里） */
    static final int TAIL_CHARS = 4000;
    /** 完成的任务保留多久（用户回头还能查） */
    static final long DONE_RETAIN_MILLIS = 6L * 60 * 60 * 1000;
    /** 最多同时记多少条（超过就丢最老的已完成任务） */
    static final int MAX_JOBS = 128;
    /** 后台线程数：同时最多 2 个脚本在跑（RuntimeExecTool 的 SLOTS），4 条线程留足余量 */
    private static final int POOL_SIZE = 4;

    private static final Map<String, Job> JOBS = new ConcurrentHashMap<>();
    private static final AtomicInteger THREAD_NO = new AtomicInteger();
    /** 落库钩子（Q6-1）：Spring 启动时装上；单测不装＝纯内存行为不变 */
    private static volatile Persister persister;

    /**
     * 登记簿的落库口（Q6-1，2026-12-10）：登记时插一行、结束时更新结果、内存里没有时按任务号读回。
     * 实现失败一律不炸脚本（登记簿只记日志）——落库是「重启后还能查」的加分项，不是跑脚本的前置条件。
     */
    public interface Persister {
        void created(Job job);

        void finished(Job job);

        /** 内存里没有时按任务号 + 会话读回；没有返回 null */
        Job load(String jobId, String threadId);
    }

    /** Spring 启动装钩子（重复装覆盖为上，单测可传 null 卸下） */
    public static void installPersister(Persister p) {
        persister = p;
    }

    public static Persister persister() {
        return persister;
    }

    private static final ThreadPoolExecutor EXECUTOR = new ThreadPoolExecutor(
        POOL_SIZE, POOL_SIZE, 60L, TimeUnit.SECONDS,
        new LinkedBlockingQueue<>(MAX_JOBS),
        r -> {
            Thread t = new Thread(r, "script-job-" + THREAD_NO.incrementAndGet());
            t.setDaemon(true);
            return t;
        },
        new ThreadPoolExecutor.AbortPolicy());

    private ScriptJobRegistry() {
    }

    /** 一个后台任务的全部可见状态。字段都是 volatile：读状态的是工具线程，写状态的是后台线程 */
    public static final class Job {

        private final String tenantId;
        private final Long userId;
        private final String jobId;
        private final String threadId;
        private final String command;
        private final int timeoutSeconds;
        private final long startedAt;
        private final CountDownLatch done = new CountDownLatch(1);
        private final StringBuilder stdoutTail = new StringBuilder();
        private final StringBuilder stderrTail = new StringBuilder();

        private volatile boolean running = true;
        private volatile long lastOutputAt;
        private volatile long finishedAt;
        private volatile String resultJson;
        private volatile boolean outputObserved;
        private volatile boolean outputFileWritten;

        private Job(String tenantId, Long userId, String jobId, String threadId, String command, int timeoutSeconds) {
            this.tenantId = tenantId;
            this.userId = userId;
            this.jobId = jobId;
            this.threadId = threadId;
            this.command = command;
            this.timeoutSeconds = timeoutSeconds;
            this.startedAt = System.currentTimeMillis();
            this.lastOutputAt = startedAt;
        }

        /** 从库里读回一个已结束的任务（重启后 job_output 还能按任务号给出结果） */
        public static Job restored(String tenantId, Long userId, String jobId, String threadId, String command,
                            int timeoutSeconds, long startedAt, long lastOutputAt, long finishedAt,
                            String stdoutTail, String stderrTail, String resultJson,
                            boolean outputObserved, boolean outputFileWritten) {
            Job job = new Job(tenantId, userId, jobId, threadId, command, timeoutSeconds);
            job.lastOutputAt = lastOutputAt > 0 ? lastOutputAt : job.startedAt;
            job.finishedAt = finishedAt > 0 ? finishedAt : job.lastOutputAt;
            job.resultJson = resultJson;
            job.outputObserved = outputObserved;
            job.outputFileWritten = outputFileWritten;
            if (stdoutTail != null) {
                job.stdoutTail.append(stdoutTail);
            }
            if (stderrTail != null) {
                job.stderrTail.append(stderrTail);
            }
            job.running = false;
            job.done.countDown();
            return job;
        }

        public String tenantId() {
            return tenantId;
        }

        public Long userId() {
            return userId;
        }

        public String jobId() {
            return jobId;
        }

        public String threadId() {
            return threadId;
        }

        public String command() {
            return command;
        }

        public int timeoutSeconds() {
            return timeoutSeconds;
        }

        public long startedAt() {
            return startedAt;
        }

        public long lastOutputAt() {
            return lastOutputAt;
        }

        public long finishedAt() {
            return finishedAt;
        }

        public boolean isRunning() {
            return running;
        }

        /** 后台任务有没有真的观测到输出流（拿不到流的那条路线恒 false） */
        public boolean outputObserved() {
            return outputObserved;
        }

        /** 全文有没有写进会话文件夹（没有＝输出不长或多半是二进制） */
        public boolean outputFileWritten() {
            return outputFileWritten;
        }

        public String resultJson() {
            return resultJson;
        }

        /** 已经跑了多少秒（结束的按结束时刻算） */
        public long elapsedSeconds(long now) {
            long end = running ? now : (finishedAt > 0 ? finishedAt : now);
            return Math.max(0, (end - startedAt) / 1000L);
        }

        /** 连续多少秒零输出（结束的任务返回 0） */
        public long idleSeconds(long now) {
            if (!running) {
                return 0;
            }
            return Math.max(0, (now - lastOutputAt) / 1000L);
        }

        /** 末尾输出（运行中给模型看进度用；最多 {@value #TAIL_CHARS} 字） */
        public String stdoutTail() {
            synchronized (stdoutTail) {
                return stdoutTail.toString();
            }
        }

        public String stderrTail() {
            synchronized (stderrTail) {
                return stderrTail.toString();
            }
        }

        /** 后台线程每读到一片输出就调一次：刷新「最后一次输出时间」，末尾几行按上限保留 */
        public void onStdout(String chunk) {
            if (chunk == null || chunk.isEmpty()) {
                return;
            }
            outputObserved = true;
            lastOutputAt = System.currentTimeMillis();
            synchronized (stdoutTail) {
                appendTail(stdoutTail, chunk);
            }
        }

        public void onStderr(String chunk) {
            if (chunk == null || chunk.isEmpty()) {
                return;
            }
            outputObserved = true;
            lastOutputAt = System.currentTimeMillis();
            synchronized (stderrTail) {
                appendTail(stderrTail, chunk);
            }
        }

        public void markOutputFileWritten() {
            outputFileWritten = true;
        }

        /** 后台任务收尾：记结果、放行所有等待者（只生效一次，重复调不覆盖第一份结果） */
        public void finish(String resultJson) {
            if (!running) {
                return;
            }
            this.resultJson = resultJson;
            this.finishedAt = System.currentTimeMillis();
            this.lastOutputAt = this.finishedAt;
            this.running = false;
            done.countDown();
            Persister p = persister;
            if (p != null) {
                try {
                    p.finished(this);
                } catch (Exception e) {
                    // 落库失败不影响跑脚本：内存里这份结果照样能查，只是重启后差这一条
                    log.warn("[ScriptJob] 任务结果落库失败 job={}: {}", jobId, e.toString());
                }
            }
        }

        /** 等任务结束；返回 true＝等到了，false＝等超时还在跑 */
        public boolean awaitDone(long millis) {
            if (!running) {
                return true;
            }
            try {
                return done.await(Math.max(0, millis), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return !running;
            }
        }

        private static void appendTail(StringBuilder sink, String chunk) {
            sink.append(chunk);
            int overflow = sink.length() - TAIL_CHARS;
            if (overflow > 0) {
                sink.delete(0, overflow);
            }
        }
    }

    /** 登记一个新任务（顺手清一次过期任务）；任务号必须由调用方保证是 12 位小写十六进制 */
    public static Job create(String jobId, String threadId, String command, int timeoutSeconds) {
        return create(jobId, null, null, threadId, command, timeoutSeconds);
    }

    /** 带租户 / 用户的登记（Q6-1）：落库行要能按租户清、按用户审计 */
    public static Job create(String jobId, String tenantId, Long userId, String threadId, String command,
                             int timeoutSeconds) {
        prune(System.currentTimeMillis());
        Job job = new Job(tenantId, userId, jobId, threadId, command, timeoutSeconds);
        JOBS.put(jobId, job);
        Persister p = persister;
        if (p != null) {
            try {
                p.created(job);
            } catch (Exception e) {
                log.warn("[ScriptJob] 任务登记落库失败 job={}: {}", jobId, e.toString());
            }
        }
        return job;
    }

    /** 按任务号找：只认本会话的任务（别人的任务号查不到，也不泄露「存在」） */
    public static Job find(String jobId, String threadId) {
        if (jobId == null || threadId == null) {
            return null;
        }
        Job job = JOBS.get(jobId);
        if (job != null && threadId.equals(job.threadId())) {
            return job;
        }
        Persister p = persister;
        if (p == null) {
            return null;
        }
        try {
            Job restored = p.load(jobId, threadId);
            if (restored != null) {
                // 读回的先放进内存：同一个任务号再查不用再走库
                JOBS.put(jobId, restored);
            }
            return restored;
        } catch (Exception e) {
            log.warn("[ScriptJob] 任务读回落库失败 job={}: {}", jobId, e.toString());
            return null;
        }
    }

    /** 后台线程池（登记簿自己管；工具层只管提交） */
    public static ThreadPoolExecutor executor() {
        return EXECUTOR;
    }

    /** 单测：清空登记簿（生产不走这里；跨包测试要用，所以是 public） */
    public static void clearForTest() {
        JOBS.clear();
    }

    /** 单测：看当前记了几条 */
    public static int sizeForTest() {
        return JOBS.size();
    }

    /** 丢掉完成超过 6 小时的任务；还是太多就丢最老的，跑着的一律不动 */
    private static void prune(long now) {
        JOBS.entrySet().removeIf(e -> {
            Job j = e.getValue();
            return !j.isRunning() && now - j.finishedAt() > DONE_RETAIN_MILLIS;
        });
        if (JOBS.size() < MAX_JOBS) {
            return;
        }
        JOBS.entrySet().stream()
            .filter(e -> !e.getValue().isRunning())
            .sorted(Comparator.comparingLong(e -> e.getValue().finishedAt()))
            .limit(Math.max(1, JOBS.size() - MAX_JOBS + 1))
            .map(Map.Entry::getKey)
            .toList()
            .forEach(JOBS::remove);
    }
}

package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.bo.AssistantSandboxConfigBo;
import com.smartdock.assistant.domain.model.AssistantSandboxConfig;
import com.smartdock.assistant.domain.vo.AssistantSandboxVo;
import com.smartdock.assistant.engine.runtime.RuntimeProbeFactory;
import com.smartdock.assistant.engine.runtime.SandboxResourceConfig;
import com.smartdock.assistant.engine.runtime.SandboxRunner;
import com.smartdock.assistant.mapper.AssistantSandboxConfigMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/**
 * Q17 平台级沙箱资源参数（全局一行 tenant_id=000000）。
 *
 * <p>读取：无行/字段缺失回默认 1 核 / 512MiB / 1024MiB 看门狗软上限；读取/保存都发布到
 * {@link SandboxResourceConfig}，新建沙箱按新值下发，运行中的沙箱不变。</p>
 *
 * <p>保存：范围校验（CPU 1–64 整数、内存 128–65536 MiB、磁盘看门狗 128–1048576 MiB），
 * 落库并记录 update_by/update_time；接口侧 {@code @Log} 另写操作审计。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantSandboxConfigService {

    public static final String GLOBAL_TENANT = "000000";
    public static final String DISK_NOTE = "软上限·非硬配额（Docker 后端可能忽略 resource 限制，issue #2632）";

    public static final String STATE_NOT_CONFIGURED = "NOT_CONFIGURED";
    public static final String STATE_DISABLED = "DISABLED";
    public static final String STATE_IDLE = "IDLE";
    public static final String STATE_RUNNING = "RUNNING";
    public static final String STATE_ABNORMAL = "ABNORMAL";
    public static final String REASON_SWITCH_OFF = "SWITCH_OFF";
    public static final String REASON_CHECK_FAILED = "CHECK_FAILED";
    public static final String REASON_PROBE_FAILED = "PROBE_FAILED";
    public static final String REASON_NONE = "NONE";
    public static final String ROUTE_SANDBOX = "sandbox";

    static final long TRIAL_MIN_INTERVAL_MILLIS = 30_000L;
    static final String TRIAL_SCRIPT = "sleep 4; echo smartdock-trial-ok";
    static final int TRIAL_TIMEOUT_SECONDS = 30;
    static final int TRIAL_RECENT_LIMIT = 5;

    private final AssistantSandboxConfigMapper mapper;
    private final AssistantRuntimeService runtimeService;
    private final RuntimeProbeFactory probes;

    /** 进程内试跑状态：同一时间只允许 1 次、两次最小间隔 30 秒、最近 5 条（重启清空，可接受） */
    private final AtomicBoolean trialRunning = new AtomicBoolean(false);
    private volatile long lastTrialStartedNanos;
    private final Deque<AssistantSandboxVo.TrialRunVo> recentTrials = new ArrayDeque<>();

    /** 启动加载：等 Spring 全部 初始化（含 RuntimeConfig.publish）后再发布数据库值，避免被 yml 默认覆盖 */
    @EventListener(ApplicationReadyEvent.class)
    public void loadOnStartup() {
        try {
            AssistantSandboxVo.ConfigVo v = current();
            log.info("[sandbox] 已加载沙箱资源参数: cpu={} core, memory={} MiB, diskWatchdog={} MiB(软上限)",
                v.cpu(), v.memoryMiB(), v.diskWatchdogMiB());
        } catch (Exception e) {
            SandboxResourceConfig.applyDefaults();
            log.warn("[sandbox] 读取沙箱资源参数失败，按默认值 1core/512MiB/1024MiB 运行: {}", e.toString());
        }
    }

    /** 当前生效配置（每次读取库并同步进程内快照，保证多实例/外部改动收敛） */
    public AssistantSandboxVo.ConfigVo current() {
        AssistantSandboxConfig row = mapper.selectGlobal();
        int cpu = validCpu(row == null ? null : row.getCpu()) ? row.getCpu() : SandboxResourceConfig.DEFAULT_CPU;
        int mem = validMemory(row == null ? null : row.getMemoryMiB())
            ? row.getMemoryMiB() : SandboxResourceConfig.DEFAULT_MEMORY_MIB;
        int disk = validDisk(row == null ? null : row.getDiskWatchdogMiB())
            ? row.getDiskWatchdogMiB() : SandboxResourceConfig.DEFAULT_DISK_WATCHDOG_MIB;
        SandboxResourceConfig.apply(cpu, mem, disk);
        return new AssistantSandboxVo.ConfigVo(cpu, mem, disk, true, DISK_NOTE, true,
            row == null ? null : row.getUpdateBy(), row == null ? null : row.getUpdateTime());
    }

    @Transactional(rollbackFor = Exception.class)
    public AssistantSandboxVo.ConfigVo save(AssistantSandboxConfigBo bo, Long operator) {
        if (bo == null) {
            throw new ServiceException("请求体不能为空", 400);
        }
        int cpu = requireRange(bo.cpu(), SandboxResourceConfig.MIN_CPU, SandboxResourceConfig.MAX_CPU,
            "CPU 核数需为 " + SandboxResourceConfig.MIN_CPU + "–" + SandboxResourceConfig.MAX_CPU + " 的整数");
        int mem = requireRange(bo.memoryMiB(), SandboxResourceConfig.MIN_MEMORY_MIB, SandboxResourceConfig.MAX_MEMORY_MIB,
            "内存需在 " + SandboxResourceConfig.MIN_MEMORY_MIB + "–" + SandboxResourceConfig.MAX_MEMORY_MIB + " MiB 之间");
        int disk = requireRange(bo.diskWatchdogMiB(), SandboxResourceConfig.MIN_DISK_WATCHDOG_MIB,
            SandboxResourceConfig.MAX_DISK_WATCHDOG_MIB,
            "磁盘看门狗软上限需在 " + SandboxResourceConfig.MIN_DISK_WATCHDOG_MIB + "–"
                + SandboxResourceConfig.MAX_DISK_WATCHDOG_MIB + " MiB 之间");
        Date now = new Date();
        AssistantSandboxConfig row = new AssistantSandboxConfig();
        row.setId(IdWorker.getId());
        row.setTenantId(GLOBAL_TENANT);
        row.setCpu(cpu);
        row.setMemoryMiB(mem);
        row.setDiskWatchdogMiB(disk);
        row.setUpdateBy(operator);
        row.setUpdateTime(now);
        mapper.upsertGlobal(row);
        Runnable afterCommit = () -> {
            SandboxResourceConfig.apply(cpu, mem, disk);
            log.info("[sandbox] 沙箱资源参数已保存(op={}): cpu={} core, memory={} MiB, diskWatchdog={} MiB(软上限，只影响新建沙箱)",
                operator, cpu, mem, disk);
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    afterCommit.run();
                }
            });
        } else {
            afterCommit.run();
        }
        return new AssistantSandboxVo.ConfigVo(cpu, mem, disk, true, DISK_NOTE, true, operator, now);
    }

    /** 状态推导（纯函数）：优先级固定——未配置沙箱服务 → 开关关 → 有运行中的沙箱（含试跑）→ ready → 异常 */
    static AssistantSandboxVo.StatusVo deriveStatus(AssistantRuntimeService.SandboxSnapshot snapshot,
                                                     boolean running) {
        boolean configured = snapshot != null && snapshot.configured();
        boolean enabled = snapshot != null && snapshot.enabled();
        boolean ready = snapshot != null && snapshot.ready();
        Long lastCheckAt = snapshot == null ? null : snapshot.lastCheckAt();
        String state;
        String stateText;
        String reasonCategory;
        String reasonText;
        if (!configured) {
            state = STATE_NOT_CONFIGURED;
            stateText = "未配置沙箱服务";
            reasonCategory = STATE_NOT_CONFIGURED;
            reasonText = "未配置沙箱服务：还没有配置沙箱服务，请管理员先完成配置";
        } else if (!enabled) {
            state = STATE_DISABLED;
            stateText = "未开启";
            reasonCategory = REASON_SWITCH_OFF;
            reasonText = "运行环境未开启：管理员还没有打开运行环境开关";
        } else if (running) {
            state = STATE_RUNNING;
            stateText = "运行中";
            reasonCategory = REASON_NONE;
            reasonText = "运行环境正常，当前有沙箱正在运行中";
        } else if (ready) {
            state = STATE_IDLE;
            stateText = "可用·空闲";
            reasonCategory = REASON_NONE;
            reasonText = "运行环境可用，当前没有任务在运行";
        } else {
            boolean probeFailed = snapshot != null && snapshot.probeFailed();
            state = STATE_ABNORMAL;
            stateText = "异常";
            reasonCategory = probeFailed ? REASON_PROBE_FAILED : REASON_CHECK_FAILED;
            reasonText = probeFailed
                ? "用前探活失败：沙箱服务暂时不可用，请稍后再试或请管理员重新检测"
                : "上次检测未通过：沙箱服务或测试沙箱检查没通过，请管理员重新检测";
        }
        return new AssistantSandboxVo.StatusVo(state, stateText, configured, enabled, ready,
            lastCheckAt, reasonCategory, reasonText);
    }

    /** 普通成员三态文案推导（纯函数）：只给三态 + 原因类别 + 人话，不带任何配置 / 路径 / 堆栈细节 */
    static AssistantSandboxVo.MemberStatusVo deriveMemberStatus(AssistantRuntimeService.SandboxSnapshot snapshot) {
        boolean configured = snapshot != null && snapshot.configured();
        boolean enabled = snapshot != null && snapshot.enabled();
        boolean ready = snapshot != null && snapshot.ready();
        if (!configured) {
            return new AssistantSandboxVo.MemberStatusVo("NOT_READY", false, STATE_NOT_CONFIGURED,
                "运行环境未配置", "这项需要运行环境；管理员完成配置并开启后可以运行脚本");
        }
        if (!enabled) {
            // 成员接口契约的类别枚举与 status 不同：这里用 DISABLED（status 用 SWITCH_OFF）
            return new AssistantSandboxVo.MemberStatusVo("NOT_READY", false, STATE_DISABLED,
                "运行环境未开启", "这项需要运行环境；管理员开启后可以运行脚本");
        }
        if (ready) {
            return new AssistantSandboxVo.MemberStatusVo("READY", true, REASON_NONE,
                "运行环境可用", "现在可以运行脚本。");
        }
        boolean probeFailed = snapshot != null && snapshot.probeFailed();
        return new AssistantSandboxVo.MemberStatusVo("ABNORMAL", false,
            probeFailed ? REASON_PROBE_FAILED : REASON_CHECK_FAILED,
            "运行环境暂不可用", "这项需要运行环境；管理员已开启，但当前检测没通过，请管理员检查后再试");
    }

    /** 设置页状态接口：配置 / 开关 / 就绪 / 活跃沙箱数合成五态 */
    public AssistantSandboxVo.StatusVo status() {
        AssistantRuntimeService.SandboxSnapshot snapshot = runtimeService.sandboxSnapshot();
        return deriveStatus(snapshot, activeSandboxCount() > 0);
    }

    /** 普通成员状态接口：异常时也只回人话，防止堆栈 / 配置细节外泄 */
    public AssistantSandboxVo.MemberStatusVo memberStatus() {
        try {
            return deriveMemberStatus(runtimeService.sandboxSnapshot());
        } catch (RuntimeException e) {
            log.warn("[sandbox] 成员状态读取失败: {}", e.toString());
            return new AssistantSandboxVo.MemberStatusVo("ABNORMAL", false, REASON_CHECK_FAILED,
                "运行环境暂不可用", "这项需要运行环境；当前暂时查不到运行环境状态，请稍后再试或联系管理员");
        }
    }

    /**
     * 非破坏性试跑：不改开关、不写库、不降级、不触发 checkNow；前置状态 / 并发检查都在 30 秒限频之前，
     * 让「未开启」「已有试跑」这类提示永远先于「太频繁」。失败走 ok=false 普通返回，不抛异常。
     */
    public AssistantSandboxVo.TrialRunVo trial() {
        AssistantRuntimeService.SandboxSnapshot snapshot = runtimeService.sandboxSnapshot();
        AssistantSandboxVo.StatusVo status = deriveStatus(snapshot, activeSandboxCount() > 0);
        if (!status.configured()) {
            throw new ServiceException("沙箱服务未配置，请管理员先完成沙箱服务配置", 409);
        }
        if (!status.enabled()) {
            throw new ServiceException("运行环境未开启，请先开启运行环境", 409);
        }
        if (trialRunning.get()) {
            throw new ServiceException("已有一次试跑在进行中，请稍候", 409);
        }
        if (STATE_RUNNING.equals(status.state())) {
            throw new ServiceException("当前有沙箱正在运行中，请稍候再试", 409);
        }
        if (STATE_ABNORMAL.equals(status.state())) {
            throw new ServiceException("运行环境当前异常：" + status.reasonText(), 409);
        }
        if (!STATE_IDLE.equals(status.state())) {
            throw new ServiceException(status.reasonText(), 409);
        }
        long now = System.nanoTime();
        long last = lastTrialStartedNanos;
        if (last != 0L && now - last < TimeUnit.MILLISECONDS.toNanos(TRIAL_MIN_INTERVAL_MILLIS)) {
            throw new ServiceException("试跑太频繁：请 30 秒后再试", 429);
        }
        if (!trialRunning.compareAndSet(false, true)) {
            throw new ServiceException("已有一次试跑在进行中，请稍候", 409);
        }
        lastTrialStartedNanos = now;
        try {
            AssistantSandboxVo.TrialRunVo result = runTrial();
            pushRecent(result);
            return result;
        } finally {
            trialRunning.set(false);
        }
    }

    /** 本进程最近 5 次试跑结果（新→旧，不落库，重启为空） */
    public List<AssistantSandboxVo.TrialRunVo> recentTrials() {
        synchronized (recentTrials) {
            return List.copyOf(recentTrials);
        }
    }

    private void pushRecent(AssistantSandboxVo.TrialRunVo vo) {
        synchronized (recentTrials) {
            recentTrials.addFirst(vo);
            while (recentTrials.size() > TRIAL_RECENT_LIMIT) {
                recentTrials.removeLast();
            }
        }
    }

    private int activeSandboxCount() {
        try {
            SandboxRunner runner = probes == null ? null : probes.sandboxClient();
            return runner == null ? 0 : Math.max(0, runner.activeCount());
        } catch (RuntimeException e) {
            log.warn("[sandbox] 活跃沙箱计数失败: {}", e.toString());
            return 0;
        }
    }

    private AssistantSandboxVo.TrialRunVo runTrial() {
        String trialId = "trial-" + UUID.randomUUID();
        long startedAt = System.currentTimeMillis();
        long startedNanos = System.nanoTime();
        int diskLimitMiB = SandboxResourceConfig.diskWatchdogMiB();
        Path localDir = null;
        SandboxRunner.TrialOutcome outcome = null;
        String error = null;
        try {
            Path root = probes == null ? null : probes.workspaceDir();
            if (root == null) {
                error = "后端没拿到会话文件夹根目录，试跑无法挂载工作目录";
            } else {
                localDir = root.toAbsolutePath().normalize().resolve("tmp").resolve(trialId);
                try {
                    Files.createDirectories(localDir);
                } catch (IOException e) {
                    log.warn("[sandbox] 试跑临时目录没建出来 trialId={}: {}", trialId, e.toString());
                    error = "试跑临时目录没建出来，请稍后重试";
                }
            }
            if (error == null) {
                SandboxRunner runner = probes == null ? null : probes.sandboxClient();
                if (runner == null) {
                    error = "沙箱客户端不可用，请管理员先配置沙箱服务";
                } else {
                    try {
                        outcome = runner.trial(localDir, trialId, TRIAL_SCRIPT, TRIAL_TIMEOUT_SECONDS);
                    } catch (SandboxRunner.SandboxRunException e) {
                        error = human(e);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        error = "试跑被中断了，请稍后再试";
                    } catch (RuntimeException e) {
                        log.warn("[sandbox] 试跑异常 trialId={}: {}", trialId, e.toString());
                        error = "试跑时出了系统问题，请稍后重试";
                    }
                }
            }
            return buildTrialVo(trialId, startedAt, startedNanos, diskLimitMiB, outcome, error);
        } finally {
            deleteTree(localDir);
        }
    }

    private static AssistantSandboxVo.TrialRunVo buildTrialVo(String trialId, long startedAt, long startedNanos,
                                                                int diskLimitMiB,
                                                                SandboxRunner.TrialOutcome outcome, String error) {
        long elapsed = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos));
        if (outcome == null) {
            String err = error == null || error.isBlank() ? "试跑没有返回结果" : error;
            return new AssistantSandboxVo.TrialRunVo(trialId, false, null, false, startedAt, elapsed,
                "试跑未通过：" + err, err, null, null, null, diskLimitMiB, ROUTE_SANDBOX, false);
        }
        long durationMs = outcome.durationMs() > 0 ? outcome.durationMs() : elapsed;
        boolean ok = outcome.ok();
        Integer exitCode = outcome.exitCode();
        boolean timedOut = outcome.timedOut();
        boolean destroyed = outcome.destroyed();
        Double diskUsedMiB = outcome.diskUsedBytes() == null
            ? null : round2(outcome.diskUsedBytes() / (1024.0 * 1024.0));
        Integer limit = outcome.diskLimitMiB() == null ? diskLimitMiB : outcome.diskLimitMiB();
        String err = error;
        if (err == null && !ok) {
            if (outcome.error() != null && !outcome.error().isBlank()) {
                err = outcome.error();
            } else if (timedOut) {
                err = "试跑脚本超时，已停止并销毁沙箱";
            } else if (exitCode != null) {
                err = "试跑脚本退出码非 0（" + exitCode + "）";
            } else {
                err = "试跑没有跑通";
            }
        }
        String message;
        if (ok) {
            if (destroyed) {
                message = String.format(Locale.ROOT, "试跑通过：沙箱在 %.1f 秒内跑完并已自动销毁（退出码 %d）",
                    durationMs / 1000.0, exitCode == null ? 0 : exitCode);
            } else {
                message = String.format(Locale.ROOT,
                    "试跑通过：沙箱在 %.1f 秒内跑完（退出码 %d）；清理没确认，沙箱服务会按寿命自动回收",
                    durationMs / 1000.0, exitCode == null ? 0 : exitCode);
            }
        } else {
            message = "试跑未通过：" + err;
        }
        return new AssistantSandboxVo.TrialRunVo(trialId, ok, exitCode, timedOut, startedAt, durationMs,
            message, ok ? null : err, outcome.peakCpuPercent(), outcome.peakMemoryUsedInMiB(),
            diskUsedMiB, limit, ROUTE_SANDBOX, destroyed);
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static String human(Exception e) {
        String msg = e.getMessage();
        return msg == null || msg.isBlank() ? e.getClass().getSimpleName() : msg;
    }

    /** 只删自己建的那一个临时目录；删不掉不炸试跑（留给工作区清理） */
    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 留给工作区清理
                }
            });
        } catch (IOException ignored) {
            // 同上
        }
    }

    private static int requireRange(Integer value, int min, int max, String message) {
        if (value == null || value < min || value > max) {
            throw new ServiceException(message, 400);
        }
        return value;
    }

    private static boolean validCpu(Integer v) {
        return v != null && v >= SandboxResourceConfig.MIN_CPU && v <= SandboxResourceConfig.MAX_CPU;
    }

    private static boolean validMemory(Integer v) {
        return v != null && v >= SandboxResourceConfig.MIN_MEMORY_MIB && v <= SandboxResourceConfig.MAX_MEMORY_MIB;
    }

    private static boolean validDisk(Integer v) {
        return v != null && v >= SandboxResourceConfig.MIN_DISK_WATCHDOG_MIB
            && v <= SandboxResourceConfig.MAX_DISK_WATCHDOG_MIB;
    }
}

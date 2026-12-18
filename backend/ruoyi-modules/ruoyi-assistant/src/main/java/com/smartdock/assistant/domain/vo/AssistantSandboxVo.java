package com.smartdock.assistant.domain.vo;

import java.util.Date;
import java.util.List;

/**
 * Q17 沙箱配置与实时指标强类型出参（禁止 R&lt;Map&lt;String,Object&gt;&gt;）。
 */
public final class AssistantSandboxVo {

    private AssistantSandboxVo() {
    }

    /**
     * 沙箱资源参数（GET/POST /assistant/runtime/sandbox/config）。
     * 固定字段 cpu / memoryMiB / diskWatchdogMiB 与 FE 契约逐字一致。
     */
    public record ConfigVo(int cpu, int memoryMiB, int diskWatchdogMiB,
                           boolean diskSoftLimit, String diskNote,
                           boolean appliesToNewSandboxesOnly,
                           Long updatedBy, Date updatedAt) {
    }

    /**
     * 单台运行中沙箱的实时指标（SDK Sandbox.getMetrics + 工作区磁盘采样）。
     * diskLimitMiB 为 watchdog 软上限，非硬配额。
     */
    public record MetricVo(String sandboxId, String jobId, String kind,
                           Float cpuCount, Float cpuUsedPercentage,
                           Float memoryTotalInMiB, Float memoryUsedInMiB,
                           Long timestamp,
                           Double diskUsedMiB, Integer diskLimitMiB,
                           String diskSource, String diskLimitNote, String error) {
    }

    /**
     * 指标响应：configured=是否配置沙箱服务；available=本次采样是否可用；
     * items/sandboxes 都携带同一列表（兼容前端字段读取）；失败时 error 带结构化人话原因。
     */
    public record MetricsVo(boolean configured, boolean available,
                            List<MetricVo> items, List<MetricVo> sandboxes,
                            Long sampledAt, String error) {
    }

    /**
     * 设置页沙箱状态（GET /assistant/runtime/sandbox/status）：五态互斥、优先级固定：
     * 未配置沙箱服务 → 开关关 → 有运行中的沙箱（含试跑）→ 可用·空闲 → 异常。
     */
    public record StatusVo(String state, String stateText, boolean configured, boolean enabled,
                           boolean ready, Long lastCheckAt, String reasonCategory, String reasonText) {
    }

    /**
     * 一次试跑结果（POST /assistant/runtime/sandbox/trial 与 GET .../trial/recent）。
     * 失败也走普通返回（ok=false、error 人话），不抛异常。
     */
    public record TrialRunVo(String trialId, boolean ok, Integer exitCode, boolean timedOut,
                             long startedAt, long durationMs, String message, String error,
                             Float peakCpuPercent, Float peakMemoryUsedInMiB,
                             Double diskUsedMiB, Integer diskLimitMiB,
                             String route, boolean destroyed) {
    }

    /**
     * 普通成员可见的运行环境三态摘要（GET /assistant/runtime/sandbox/member-status）：
     * 不含主机路径、命令、配置细节、堆栈或密钥。
     */
    public record MemberStatusVo(String state, boolean canRunScripts, String reasonCategory,
                                 String title, String message) {
    }
}

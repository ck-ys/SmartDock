package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.vo.AssistantSandboxVo;
import com.smartdock.assistant.engine.runtime.RuntimeProbeFactory;
import com.smartdock.assistant.engine.runtime.SandboxRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Q17 运行中沙箱实时指标（只读、不落库，失败返回结构化错误而不是静默 0）。
 *
 * <p>数据来源：SDK {@code Sandbox.getMetrics()} 的 CPU/内存/时间戳 + 工作区磁盘采样
 * （与 ScriptDiskWatchdog 同口径；上限取当前配置的 watchdog 软上限）。每台沙箱错误
 * 单独落在 {@link AssistantSandboxVo.MetricVo#error()}，一台失败不拖垮其余沙箱。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantSandboxMetricsService {

    public static final String DISK_SOURCE = "workspace-watchdog-sample";

    private final RuntimeProbeFactory probes;

    public AssistantSandboxVo.MetricsVo metrics() {
        long sampledAt = System.currentTimeMillis();
        SandboxRunner runner;
        try {
            runner = probes.sandboxClient();
        } catch (Exception e) {
            log.warn("[sandbox] 获取沙箱客户端失败: {}", e.toString());
            return new AssistantSandboxVo.MetricsVo(false, false, List.of(), List.of(), sampledAt,
                "沙箱客户端不可用：" + human(e));
        }
        if (runner == null) {
            return new AssistantSandboxVo.MetricsVo(false, false, List.of(), List.of(), sampledAt,
                "未配置沙箱服务（assistant.runtime.sandbox-url / sandbox-api-key），实时指标不可用");
        }
        try {
            List<SandboxRunner.LiveMetric> live = runner.liveMetrics(Duration.ofSeconds(3));
            List<AssistantSandboxVo.MetricVo> items = new ArrayList<>();
            if (live != null) {
                for (SandboxRunner.LiveMetric m : live) {
                    if (m != null) {
                        items.add(map(m));
                    }
                }
            }
            return new AssistantSandboxVo.MetricsVo(true, true, List.copyOf(items), List.copyOf(items),
                sampledAt, null);
        } catch (Exception e) {
            log.warn("[sandbox] 实时指标采样失败: {}", e.toString());
            return new AssistantSandboxVo.MetricsVo(true, false, List.of(), List.of(), sampledAt,
                "实时指标采样失败：" + human(e));
        }
    }

    /** 纯映射：SDK 采样记录 → 强类型 VO（磁盘字节转 MiB，字段名与 FE 契约一致） */
    static AssistantSandboxVo.MetricVo map(SandboxRunner.LiveMetric m) {
        Double diskUsedMiB = m.diskUsedBytes() == null
            ? null : round2(m.diskUsedBytes() / (1024.0 * 1024.0));
        return new AssistantSandboxVo.MetricVo(
            m.sandboxId(),
            m.jobId(),
            m.kind(),
            m.cpuCount(),
            m.cpuUsedPercentage(),
            m.memoryTotalInMiB(),
            m.memoryUsedInMiB(),
            m.timestamp(),
            diskUsedMiB,
            m.diskLimitMiB(),
            DISK_SOURCE,
            "软上限·非硬配额",
            m.error());
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static String human(Exception e) {
        String msg = e.getMessage();
        return msg == null || msg.isBlank() ? e.getClass().getSimpleName() : msg;
    }
}

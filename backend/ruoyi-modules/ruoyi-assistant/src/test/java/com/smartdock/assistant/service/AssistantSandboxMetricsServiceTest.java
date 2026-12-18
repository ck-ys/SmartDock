package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.vo.AssistantSandboxVo;
import com.smartdock.assistant.engine.runtime.RuntimeProbeFactory;
import com.smartdock.assistant.engine.runtime.SandboxRunner;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("local")
class AssistantSandboxMetricsServiceTest {

    @Test
    void 未配置沙箱服务时返回结构化降级而不报0() {
        RuntimeProbeFactory factory = mock(RuntimeProbeFactory.class);
        when(factory.sandboxClient()).thenReturn(null);
        AssistantSandboxVo.MetricsVo vo = new AssistantSandboxMetricsService(factory).metrics();
        assertThat(vo.configured()).isFalse();
        assertThat(vo.available()).isFalse();
        assertThat(vo.items()).isEmpty();
        assertThat(vo.sandboxes()).isEmpty();
        assertThat(vo.error()).contains("未配置沙箱服务");
    }

    @Test
    void 指标映射字段一致且磁盘字节转MiB() {
        RuntimeProbeFactory factory = mock(RuntimeProbeFactory.class);
        SandboxRunner runner = mock(SandboxRunner.class);
        when(factory.sandboxClient()).thenReturn(runner);
        when(runner.liveMetrics(any())).thenReturn(List.of(
            new SandboxRunner.LiveMetric("job-1", "sbx-1", "run", 2.0f, 12.5f, 512f, 186f,
                1700000000123L, 42L * 1024 * 1024, 1024, null)));
        AssistantSandboxVo.MetricsVo vo = new AssistantSandboxMetricsService(factory).metrics();
        assertThat(vo.configured()).isTrue();
        assertThat(vo.available()).isTrue();
        assertThat(vo.error()).isNull();
        assertThat(vo.items()).hasSize(1);
        assertThat(vo.sandboxes()).hasSize(1);
        AssistantSandboxVo.MetricVo m = vo.items().get(0);
        assertThat(m.sandboxId()).isEqualTo("sbx-1");
        assertThat(m.jobId()).isEqualTo("job-1");
        assertThat(m.kind()).isEqualTo("run");
        assertThat(m.cpuCount()).isEqualTo(2.0f);
        assertThat(m.cpuUsedPercentage()).isEqualTo(12.5f);
        assertThat(m.memoryTotalInMiB()).isEqualTo(512f);
        assertThat(m.memoryUsedInMiB()).isEqualTo(186f);
        assertThat(m.timestamp()).isEqualTo(1700000000123L);
        assertThat(m.diskUsedMiB()).isEqualTo(42.0);
        assertThat(m.diskLimitMiB()).isEqualTo(1024);
        assertThat(m.diskSource()).isEqualTo("workspace-watchdog-sample");
        assertThat(m.diskLimitNote()).contains("软上限");
        assertThat(m.error()).isNull();
    }

    @Test
    void 单台沙箱失败时保留结构化错误不静默为0() {
        RuntimeProbeFactory factory = mock(RuntimeProbeFactory.class);
        SandboxRunner runner = mock(SandboxRunner.class);
        when(factory.sandboxClient()).thenReturn(runner);
        when(runner.liveMetrics(any())).thenReturn(List.of(
            new SandboxRunner.LiveMetric("job-2", "sbx-2", "run", null, null, null, null,
                1700000000000L, null, 1024, "metrics api unavailable")));
        AssistantSandboxVo.MetricsVo vo = new AssistantSandboxMetricsService(factory).metrics();
        assertThat(vo.available()).isTrue();
        assertThat(vo.items()).hasSize(1);
        assertThat(vo.items().get(0).error()).contains("metrics api unavailable");
        assertThat(vo.items().get(0).cpuUsedPercentage()).isNull();
        assertThat(vo.items().get(0).diskUsedMiB()).isNull();
    }

    @Test
    void 指标接口抛异常时整体返回错误结构() {
        RuntimeProbeFactory factory = mock(RuntimeProbeFactory.class);
        SandboxRunner runner = mock(SandboxRunner.class);
        when(factory.sandboxClient()).thenReturn(runner);
        when(runner.liveMetrics(any())).thenThrow(new RuntimeException("boom"));
        AssistantSandboxVo.MetricsVo vo = new AssistantSandboxMetricsService(factory).metrics();
        assertThat(vo.configured()).isTrue();
        assertThat(vo.available()).isFalse();
        assertThat(vo.error()).contains("实时指标采样失败").contains("boom");
        assertThat(vo.items()).isEmpty();
    }
}

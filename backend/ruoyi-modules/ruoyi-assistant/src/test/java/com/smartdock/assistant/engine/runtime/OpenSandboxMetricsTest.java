package com.smartdock.assistant.engine.runtime;

import com.alibaba.opensandbox.sandbox.Sandbox;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.SandboxMetrics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Q17：OpenSandbox SDK 1.3.0 Sandbox.getMetrics() 映射 + 工作区磁盘采样 + 资源参数读配置。
 */
@Tag("local")
class OpenSandboxMetricsTest {

    @BeforeEach
    void setUp() {
        SandboxResourceConfig.applyDefaults();
        RuntimeConfig.publishDiskLimitForTest(1024L * 1024 * 1024);
    }

    @AfterEach
    void tearDown() {
        SandboxResourceConfig.applyDefaults();
        RuntimeConfig.publishDiskLimitForTest(1024L * 1024 * 1024);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, OpenSandboxClient.ActiveSandbox> activeMap(OpenSandboxClient client) throws Exception {
        Field f = OpenSandboxClient.class.getDeclaredField("active");
        f.setAccessible(true);
        return (Map<String, OpenSandboxClient.ActiveSandbox>) f.get(client);
    }

    @Test
    void 资源参数来自配置而非写死() {
        SandboxResourceConfig.apply(2, 1024, 2048);
        assertThat(SandboxResourceConfig.resources()).containsEntry("cpu", "2").containsEntry("memory", "1024Mi");
        assertThat(RuntimeConfig.scriptDiskLimitBytes()).isEqualTo(2048L * 1024 * 1024);
    }

    @Test
    void 指标映射读取SDK字段并补工作区磁盘采样(@TempDir Path dir) throws Exception {
        Files.write(dir.resolve("payload.txt"), new byte[512 * 1024]);
        OpenSandboxClient client = new OpenSandboxClient("http://127.0.0.1:1", "k", "sha256:" + "a".repeat(64),
            dir, "/host/work");
        Sandbox sandbox = mock(Sandbox.class);
        when(sandbox.getId()).thenReturn("sbx-01");
        when(sandbox.getMetrics()).thenReturn(new SandboxMetrics(2.0f, 12.5f, 512.0f, 186.0f, 1700000000123L));
        activeMap(client).put("job-1", new OpenSandboxClient.ActiveSandbox(sandbox, "run", dir));

        List<SandboxRunner.LiveMetric> list = client.liveMetrics(Duration.ofSeconds(1));
        assertThat(list).hasSize(1);
        SandboxRunner.LiveMetric m = list.get(0);
        assertThat(m.sandboxId()).isEqualTo("sbx-01");
        assertThat(m.jobId()).isEqualTo("job-1");
        assertThat(m.kind()).isEqualTo("run");
        assertThat(m.cpuCount()).isEqualTo(2.0f);
        assertThat(m.cpuUsedPercentage()).isEqualTo(12.5f);
        assertThat(m.memoryTotalInMiB()).isEqualTo(512.0f);
        assertThat(m.memoryUsedInMiB()).isEqualTo(186.0f);
        assertThat(m.timestamp()).isEqualTo(1700000000123L);
        assertThat(m.diskUsedBytes()).isEqualTo(512L * 1024);
        assertThat(m.diskLimitMiB()).isEqualTo(1024);
        assertThat(m.error()).isNull();
    }

    @Test
    void 运行中沙箱的磁盘上限保持登记时配置_保存新值不影响(@TempDir Path dir) throws Exception {
        OpenSandboxClient client = new OpenSandboxClient("http://127.0.0.1:1", "k", "", dir, "/host/work");
        Sandbox sandbox = mock(Sandbox.class);
        when(sandbox.getId()).thenReturn("sbx-03");
        when(sandbox.getMetrics()).thenReturn(new SandboxMetrics(1.0f, 5.0f, 512.0f, 100.0f, 1700000000999L));
        SandboxResourceConfig.apply(1, 512, 1024);
        activeMap(client).put("job-3", new OpenSandboxClient.ActiveSandbox(sandbox, "run", dir));
        // 模拟管理员在沙箱运行期间保存了新上限：只影响之后新建的沙箱，已登记沙箱的指标上限不变
        SandboxResourceConfig.apply(1, 512, 2048);
        List<SandboxRunner.LiveMetric> list = client.liveMetrics(Duration.ofSeconds(1));
        assertThat(SandboxResourceConfig.diskWatchdogMiB()).isEqualTo(2048);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).diskLimitMiB()).isEqualTo(1024);
    }

    @Test
    void SDK指标调用失败返回单台结构化错误(@TempDir Path dir) throws Exception {
        OpenSandboxClient client = new OpenSandboxClient("http://127.0.0.1:1", "k", "", dir, "/host/work");
        Sandbox sandbox = mock(Sandbox.class);
        when(sandbox.getId()).thenReturn("sbx-02");
        when(sandbox.getMetrics()).thenThrow(new IllegalStateException("metrics boom"));
        activeMap(client).put("job-2", new OpenSandboxClient.ActiveSandbox(sandbox, "run", dir));
        List<SandboxRunner.LiveMetric> list = client.liveMetrics(Duration.ofSeconds(1));
        assertThat(list).hasSize(1);
        assertThat(list.get(0).error()).contains("metrics boom");
        assertThat(list.get(0).cpuUsedPercentage()).isNull();
    }

    @Test
    void 无运行沙箱时返回空列表(@TempDir Path dir) {
        OpenSandboxClient client = new OpenSandboxClient("http://127.0.0.1:1", "k", "", dir, "/host/work");
        assertThat(client.liveMetrics(Duration.ofSeconds(1))).isEmpty();
        assertThat(OpenSandboxClient.directorySizeBytes(dir.resolve("missing"))).isNull();
    }
}

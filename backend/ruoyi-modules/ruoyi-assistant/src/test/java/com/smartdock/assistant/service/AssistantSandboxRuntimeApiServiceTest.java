package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.vo.AssistantSandboxVo;
import com.smartdock.assistant.engine.runtime.RuntimeProbeFactory;
import com.smartdock.assistant.engine.runtime.SandboxRunner;
import com.smartdock.assistant.mapper.AssistantSandboxConfigMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 契约 §1-A：沙箱状态五态、试跑（限频 / 并发 / 前置状态 / 失败不抛）、成员三态文案与脱敏。
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
class AssistantSandboxRuntimeApiServiceTest {

    @Mock
    private AssistantSandboxConfigMapper mapper;

    @Mock
    private AssistantRuntimeService runtimeService;

    @Mock
    private RuntimeProbeFactory probes;

    @InjectMocks
    private AssistantSandboxConfigService service;

    @TempDir
    Path workspace;

    private static AssistantRuntimeService.SandboxSnapshot snapshot(boolean configured, boolean enabled,
                                                                    boolean ready, boolean probeFailed) {
        return new AssistantRuntimeService.SandboxSnapshot(
            configured, enabled, ready, ready ? "READY" : "UNAVAILABLE", 1700000000000L,
            List.of(new AssistantRuntimeService.StepVo("find", "连得上沙箱服务（OpenSandbox）吗？",
                configured, configured ? "通过" : "未配置", null)),
            "sandbox", probeFailed);
    }

    private static SandboxRunner.TrialOutcome okOutcome() {
        return new SandboxRunner.TrialOutcome(true, 0, false, 5100L, 12.5f, 421.0f,
            300L * 1024L, 1024, true, null);
    }

    private void stubIdleTrialRunner(SandboxRunner runner) throws Exception {
        when(runtimeService.sandboxSnapshot()).thenReturn(snapshot(true, true, true, false));
        when(probes.sandboxClient()).thenReturn(runner);
        when(probes.workspaceDir()).thenReturn(workspace);
        when(runner.activeCount()).thenReturn(0);
    }

    private static void assertNoSensitiveText(String... values) {
        for (String value : values) {
            if (value == null) {
                continue;
            }
            assertThat(value).doesNotContain("/opt", "docker", "api_key", "sandbox-url", "sandbox-api-key",
                "Exception", "http://", "https://", "/work", "at com.");
        }
    }

    private static void clearRateLimitForTest(AssistantSandboxConfigService service) {
        try {
            Field field = AssistantSandboxConfigService.class.getDeclaredField("lastTrialStartedNanos");
            field.setAccessible(true);
            field.setLong(service, 0L);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------
    // 状态推导（纯函数）
    // ------------------------------------------------------------------

    @Test
    void statusDerivationHonoursPriorityAndExactStateTexts() {
        AssistantSandboxVo.StatusVo notConfigured = AssistantSandboxConfigService.deriveStatus(
            snapshot(false, true, true, false), true);
        assertThat(notConfigured.state()).isEqualTo("NOT_CONFIGURED");
        assertThat(notConfigured.stateText()).isEqualTo("未配置沙箱服务");
        assertThat(notConfigured.configured()).isFalse();
        assertThat(notConfigured.enabled()).isTrue();
        assertThat(notConfigured.ready()).isTrue();
        assertThat(notConfigured.lastCheckAt()).isEqualTo(1700000000000L);
        assertThat(notConfigured.reasonCategory()).isEqualTo("NOT_CONFIGURED");
        assertThat(notConfigured.reasonText()).isNotBlank();

        AssistantSandboxVo.StatusVo disabled = AssistantSandboxConfigService.deriveStatus(
            snapshot(true, false, true, false), true);
        assertThat(disabled.state()).isEqualTo("DISABLED");
        assertThat(disabled.stateText()).isEqualTo("未开启");
        assertThat(disabled.reasonCategory()).isEqualTo("SWITCH_OFF");
        assertThat(disabled.reasonText()).contains("未开启");

        AssistantSandboxVo.StatusVo running = AssistantSandboxConfigService.deriveStatus(
            snapshot(true, true, true, false), true);
        assertThat(running.state()).isEqualTo("RUNNING");
        assertThat(running.stateText()).isEqualTo("运行中");
        assertThat(running.reasonCategory()).isEqualTo("NONE");
        assertThat(running.reasonText()).isNotBlank();

        AssistantSandboxVo.StatusVo idle = AssistantSandboxConfigService.deriveStatus(
            snapshot(true, true, true, false), false);
        assertThat(idle.state()).isEqualTo("IDLE");
        assertThat(idle.stateText()).isEqualTo("可用·空闲");
        assertThat(idle.reasonCategory()).isEqualTo("NONE");
        assertThat(idle.reasonText()).isNotBlank();

        AssistantSandboxVo.StatusVo abnormal = AssistantSandboxConfigService.deriveStatus(
            snapshot(true, true, false, false), false);
        assertThat(abnormal.state()).isEqualTo("ABNORMAL");
        assertThat(abnormal.stateText()).isEqualTo("异常");
        assertThat(abnormal.reasonCategory()).isEqualTo("CHECK_FAILED");
        assertThat(abnormal.reasonText()).contains("检测");

        AssistantSandboxVo.StatusVo probeFailed = AssistantSandboxConfigService.deriveStatus(
            snapshot(true, true, false, true), false);
        assertThat(probeFailed.state()).isEqualTo("ABNORMAL");
        assertThat(probeFailed.reasonCategory()).isEqualTo("PROBE_FAILED");
        assertThat(probeFailed.reasonText()).contains("探活");
    }

    @Test
    void memberStatusDerivationCoversThreeStatesAndNeverLeaksSensitiveDetails() {
        AssistantSandboxVo.MemberStatusVo ready = AssistantSandboxConfigService.deriveMemberStatus(
            snapshot(true, true, true, false));
        assertThat(ready.state()).isEqualTo("READY");
        assertThat(ready.canRunScripts()).isTrue();
        assertThat(ready.reasonCategory()).isEqualTo("NONE");
        assertThat(ready.title()).isEqualTo("运行环境可用");

        AssistantSandboxVo.MemberStatusVo disabled = AssistantSandboxConfigService.deriveMemberStatus(
            snapshot(true, false, false, false));
        assertThat(disabled.state()).isEqualTo("NOT_READY");
        assertThat(disabled.canRunScripts()).isFalse();
        assertThat(disabled.reasonCategory()).isEqualTo("DISABLED");
        assertThat(disabled.title()).isEqualTo("运行环境未开启");
        assertThat(disabled.message()).isEqualTo("这项需要运行环境；管理员开启后可以运行脚本");

        AssistantSandboxVo.MemberStatusVo notConfigured = AssistantSandboxConfigService.deriveMemberStatus(
            snapshot(false, false, false, false));
        assertThat(notConfigured.state()).isEqualTo("NOT_READY");
        assertThat(notConfigured.reasonCategory()).isEqualTo("NOT_CONFIGURED");

        AssistantSandboxVo.MemberStatusVo abnormal = AssistantSandboxConfigService.deriveMemberStatus(
            snapshot(true, true, false, true));
        assertThat(abnormal.state()).isEqualTo("ABNORMAL");
        assertThat(abnormal.canRunScripts()).isFalse();
        assertThat(abnormal.reasonCategory()).isEqualTo("PROBE_FAILED");
        assertThat(abnormal.title()).isEqualTo("运行环境暂不可用");

        for (AssistantSandboxVo.MemberStatusVo vo : List.of(ready, disabled, notConfigured, abnormal)) {
            assertNoSensitiveText(vo.state(), vo.reasonCategory(), vo.title(), vo.message());
        }
    }

    @Test
    void statusEndpointUsesActiveSandboxCountForRunningState() {
        when(runtimeService.sandboxSnapshot()).thenReturn(snapshot(true, true, true, false));
        SandboxRunner runner = mock(SandboxRunner.class);
        when(probes.sandboxClient()).thenReturn(runner);
        when(runner.activeCount()).thenReturn(1);
        assertThat(service.status().state()).isEqualTo("RUNNING");
        when(runner.activeCount()).thenReturn(0);
        assertThat(service.status().state()).isEqualTo("IDLE");
    }

    // ------------------------------------------------------------------
    // 试跑
    // ------------------------------------------------------------------

    @Test
    void trialSuccessReturnsContractShapeTracksRunnerAndCleansTempDir() throws Exception {
        SandboxRunner runner = mock(SandboxRunner.class);
        stubIdleTrialRunner(runner);
        when(runner.trial(any(), anyString(), anyString(), anyInt())).thenReturn(okOutcome());

        AssistantSandboxVo.TrialRunVo vo = service.trial();

        assertThat(vo.trialId()).startsWith("trial-");
        assertThat(vo.ok()).isTrue();
        assertThat(vo.exitCode()).isEqualTo(0);
        assertThat(vo.timedOut()).isFalse();
        assertThat(vo.startedAt()).isPositive();
        assertThat(vo.durationMs()).isEqualTo(5100L);
        assertThat(vo.message()).contains("试跑通过").contains("5.1").contains("已自动销毁");
        assertThat(vo.error()).isNull();
        assertThat(vo.peakCpuPercent()).isEqualTo(12.5f);
        assertThat(vo.peakMemoryUsedInMiB()).isEqualTo(421.0f);
        assertThat(vo.diskUsedMiB()).isEqualTo(0.29);
        assertThat(vo.diskLimitMiB()).isEqualTo(1024);
        assertThat(vo.route()).isEqualTo("sandbox");
        assertThat(vo.destroyed()).isTrue();
        assertThat(service.recentTrials()).containsExactly(vo);

        ArgumentCaptor<Path> dir = ArgumentCaptor.forClass(Path.class);
        ArgumentCaptor<String> trialId = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> script = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Integer> timeout = ArgumentCaptor.forClass(Integer.class);
        verify(runner).trial(dir.capture(), trialId.capture(), script.capture(), timeout.capture());
        assertThat(dir.getValue().startsWith(workspace.resolve("tmp"))).isTrue();
        assertThat(trialId.getValue()).isEqualTo(vo.trialId());
        assertThat(script.getValue()).contains("sleep", "smartdock-trial-ok");
        assertThat(timeout.getValue()).isBetween(10, 120);
        assertThat(Files.exists(dir.getValue())).isFalse();
        verify(runtimeService, never()).setEnabled(anyBoolean(), any());
        verifyNoInteractions(mapper);
    }

    @Test
    void trialFailureReturnsOkFalseInsteadOfThrowing() throws Exception {
        SandboxRunner runner = mock(SandboxRunner.class);
        stubIdleTrialRunner(runner);
        when(runner.trial(any(), anyString(), anyString(), anyInt()))
            .thenThrow(new SandboxRunner.SandboxRunException("CREATE_FAILED", 500, "沙箱没起来"));

        AssistantSandboxVo.TrialRunVo vo = service.trial();

        assertThat(vo.ok()).isFalse();
        assertThat(vo.exitCode()).isNull();
        assertThat(vo.timedOut()).isFalse();
        assertThat(vo.error()).contains("沙箱没起来");
        assertThat(vo.message()).contains("试跑未通过");
        assertThat(vo.destroyed()).isFalse();
        assertThat(vo.route()).isEqualTo("sandbox");
        assertThat(service.recentTrials()).containsExactly(vo);
        verifyNoInteractions(mapper);
    }

    @Test
    void trialRateLimitReturns429AfterRecentTrial() throws Exception {
        SandboxRunner runner = mock(SandboxRunner.class);
        stubIdleTrialRunner(runner);
        when(runner.trial(any(), anyString(), anyString(), anyInt())).thenReturn(okOutcome());
        service.trial();

        assertThatThrownBy(() -> service.trial())
            .isInstanceOf(ServiceException.class)
            .hasMessage("试跑太频繁：请 30 秒后再试")
            .extracting("code").isEqualTo(429);
        verify(runner, times(1)).trial(any(), anyString(), anyString(), anyInt());
    }

    @Test
    void trialDisabledPreconditionIsCheckedBeforeRateLimit() throws Exception {
        SandboxRunner runner = mock(SandboxRunner.class);
        stubIdleTrialRunner(runner);
        when(runner.trial(any(), anyString(), anyString(), anyInt())).thenReturn(okOutcome());
        service.trial();

        when(runtimeService.sandboxSnapshot()).thenReturn(snapshot(true, false, false, false));
        assertThatThrownBy(() -> service.trial())
            .isInstanceOf(ServiceException.class)
            .hasMessage("运行环境未开启，请先开启运行环境")
            .extracting("code").isEqualTo(409);
        verify(runner, times(1)).trial(any(), anyString(), anyString(), anyInt());
    }

    @Test
    void trialPreconditionsReturn409WithHumanReasons() {
        when(runtimeService.sandboxSnapshot()).thenReturn(snapshot(false, false, false, false));
        assertThatThrownBy(() -> service.trial())
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("沙箱服务未配置")
            .extracting("code").isEqualTo(409);

        when(runtimeService.sandboxSnapshot()).thenReturn(snapshot(true, true, false, true));
        assertThatThrownBy(() -> service.trial())
            .isInstanceOf(ServiceException.class)
            .hasMessageStartingWith("运行环境当前异常：")
            .hasMessageContaining("探活")
            .extracting("code").isEqualTo(409);
    }

    @Test
    void trialConcurrentRequestReturns409BeforeRateLimit() throws Exception {
        SandboxRunner runner = mock(SandboxRunner.class);
        stubIdleTrialRunner(runner);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(runner.trial(any(), anyString(), anyString(), anyInt())).thenAnswer(invocation -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return okOutcome();
        });

        AtomicReference<Throwable> firstError = new AtomicReference<>();
        Thread first = new Thread(() -> {
            try {
                service.trial();
            } catch (Throwable t) {
                firstError.set(t);
            }
        }, "trial-concurrency-test");
        first.start();
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> service.trial())
                .isInstanceOf(ServiceException.class)
                .hasMessage("已有一次试跑在进行中，请稍候")
                .extracting("code").isEqualTo(409);
        } finally {
            release.countDown();
        }
        first.join(5000);
        assertThat(first.isAlive()).isFalse();
        assertThat(firstError.get()).isNull();
    }

    @Test
    void recentTrialsKeepsNewestFiveInNewestToOldestOrder() throws Exception {
        SandboxRunner runner = mock(SandboxRunner.class);
        stubIdleTrialRunner(runner);
        when(runner.trial(any(), anyString(), anyString(), anyInt())).thenReturn(okOutcome());
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            clearRateLimitForTest(service);
            ids.add(service.trial().trialId());
        }
        List<AssistantSandboxVo.TrialRunVo> recent = service.recentTrials();
        assertThat(recent).hasSize(5);
        assertThat(recent).extracting(AssistantSandboxVo.TrialRunVo::trialId)
            .containsExactly(ids.get(5), ids.get(4), ids.get(3), ids.get(2), ids.get(1));
        assertThat(recent).extracting(AssistantSandboxVo.TrialRunVo::trialId).doesNotContain(ids.get(0));
    }
}

package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.support.DailyQuotaDetector;
import io.agentscope.core.agui.event.AguiEvent;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2026-12-31 Q4：即时 RUN_ERROR 帧的 quota_daily 原因码归一化纯函数单测。
 *
 * <p>框架 errorEvents 把异常粗映射成 INTERNAL_ERROR；当天免费额度用完必须能在
 * 即时错误帧里被前端按结构化 code 认出，普通 429/其它错误保持原样。</p>
 */
@Tag("local")
@Tag("dev")
class AssistantRefreshGuardAdapterFactoryDailyQuotaTest {

    @Test
    void dailyQuotaRunError_getsQuotaDailyCodeAndKeepsMessage() {
        AguiEvent.RunError original = new AguiEvent.RunError(
            "th-1", "run-1", DailyQuotaDetector.MESSAGE, "INTERNAL_ERROR");
        AguiEvent out = AssistantRefreshGuardAdapterFactory.normalizeDailyQuotaError(original);
        assertThat(out).isInstanceOf(AguiEvent.RunError.class);
        AguiEvent.RunError normalized = (AguiEvent.RunError) out;
        assertThat(normalized.code()).isEqualTo("quota_daily");
        assertThat(normalized.message()).isEqualTo(DailyQuotaDetector.MESSAGE);
        assertThat(normalized.threadId()).isEqualTo("th-1");
        assertThat(normalized.runId()).isEqualTo("run-1");
        // 幂等：已归一化的帧再处理一次不变
        assertThat(AssistantRefreshGuardAdapterFactory.normalizeDailyQuotaError(normalized))
            .isEqualTo(normalized);
    }

    @Test
    void vendorDailyFreeMessage_getsQuotaDailyCode() {
        AguiEvent.RunError original = new AguiEvent.RunError(
            "th-2", "run-2", "429 Too Many Requests: free-models-per-day limit exceeded", "INTERNAL_ERROR");
        AguiEvent.RunError normalized =
            (AguiEvent.RunError) AssistantRefreshGuardAdapterFactory.normalizeDailyQuotaError(original);
        assertThat(normalized.code()).isEqualTo("quota_daily");
        assertThat(normalized.message()).contains("free-models-per-day");
    }

    @Test
    void ordinaryRunError_passesThroughUnchanged() {
        AguiEvent.RunError original = new AguiEvent.RunError(
            "th-3", "run-3",
            "模型额度或频率已到上限（服务商回了 429），约 12 秒后可再试。也可以在输入框敲「/模型」换一个模型",
            "INTERNAL_ERROR");
        AguiEvent out = AssistantRefreshGuardAdapterFactory.normalizeDailyQuotaError(original);
        assertThat(out).isEqualTo(original);
    }

    @Test
    void nonRunErrorEvent_passesThroughUnchanged() {
        AguiEvent.RunFinished finished = new AguiEvent.RunFinished("th-4", "run-4");
        assertThat(AssistantRefreshGuardAdapterFactory.normalizeDailyQuotaError(finished)).isSameAs(finished);
        assertThat(AssistantRefreshGuardAdapterFactory.normalizeDailyQuotaError(null)).isNull();
    }

    @Test
    void adapterRunWiresNormalizeDailyQuotaErrorBeforeBridge() throws IOException {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve("ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/"
                + "engine/core/AssistantRefreshGuardAdapterFactory.java");
            if (Files.isRegularFile(candidate)) {
                String src = Files.readString(candidate, StandardCharsets.UTF_8);
                assertThat(src).contains(
                    "original.map(AssistantRefreshGuardAdapterFactory::normalizeDailyQuotaError)");
                assertThat(src).contains("return runStreamHub.bridge(runId, normalized);");
                return;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 AssistantRefreshGuardAdapterFactory.java");
    }
}

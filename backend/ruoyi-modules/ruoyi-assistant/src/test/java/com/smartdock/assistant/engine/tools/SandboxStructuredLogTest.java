package com.smartdock.assistant.engine.tools;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * C4-1：RuntimeExecTool 从结果 JSON 提取结构化日志字段（成功 / 超时 / 失败 / 解析失败）。
 */
@Tag("local")
class SandboxStructuredLogTest {

    @Test
    void successLogHasFixedFieldsAndCountsBroughtBackFiles() {
        String json = "{\"ok\":true,\"exitCode\":0,\"timedOut\":false,\"durationMs\":350,"
            + "\"copiedBack\":[\"a.txt\",\"b.csv\"],\"stdout\":\"secret-ish output\"}";
        String line = RuntimeExecTool.structuredLogLine("job-1", "sandbox-1", "sandbox", json);
        assertThat(line).contains("event=sandbox_exec", "sandboxId=sandbox-1", "jobId=job-1",
            "route=sandbox", "ok=true", "exitCode=0", "timedOut=false", "durationMs=350",
            "outputFiles=2", "error=NONE");
        assertThat(line).doesNotContain("secret-ish", "stdout");
    }

    @Test
    void timeoutLogUsesTimeoutCategoryAndDashExitCode() {
        String line = RuntimeExecTool.structuredLogLine("job-2", "-", "sandbox",
            "{\"ok\":false,\"timedOut\":true,\"durationMs\":60000}");
        assertThat(line).contains("ok=false", "exitCode=-", "timedOut=true", "durationMs=60000",
            "outputFiles=0", "error=TIMEOUT");
    }

    @Test
    void failureLogUsesErrorTypeCategoryAndNeverLeaksMessage() {
        String line = RuntimeExecTool.structuredLogLine("job-3", "sandbox-3", "sandbox",
            "{\"ok\":false,\"errorType\":\"RUNTIME\",\"durationMs\":12,"
                + "\"message\":\"沙箱没起来 /opt/secret api_key=abc\"}");
        assertThat(line).contains("ok=false", "error=RUNTIME", "outputFiles=0");
        assertThat(line).doesNotContain("/opt", "api_key", "abc", "沙箱没起来");
    }

    @Test
    void nonJsonFallsBackToUnknownWithoutThrowing() {
        String line = RuntimeExecTool.structuredLogLine("job-4", "-", "local", "not-json");
        assertThat(line).contains("jobId=job-4", "route=local", "ok=false", "error=UNKNOWN");
    }
}

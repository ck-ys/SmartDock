package com.smartdock.assistant.engine.runtime;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * C4-1：沙箱执行结构化日志的固定 key=value 格式（不把凭据 / 路径 / 换行注入写进日志）。
 */
@Tag("local")
class SandboxLogFormatTest {

    @Test
    void execLineKeepsFixedFieldsOrderAndDefaultsErrorToNone() {
        String line = SandboxLogFormat.execLine("sandbox_exec", " sb\n1 ", "job\t2", "sandbox",
            true, 0, false, 123L, 3, null);
        assertThat(line).startsWith(
            "event=sandbox_exec sandboxId=sb_1 jobId=job_2 route=sandbox ok=true exitCode=0"
                + " timedOut=false durationMs=123 outputFiles=3 error=NONE");
        assertThat(line).doesNotContain("\n", "\t");
    }

    @Test
    void execLineUsesDashForMissingIdsAndExitCode() {
        String line = SandboxLogFormat.execLine(null, null, null, "local",
            false, null, true, -5L, -2, "  TIMEOUT ");
        assertThat(line).isEqualTo(
            "event=unknown sandboxId=- jobId=- route=local ok=false exitCode=- timedOut=true"
                + " durationMs=0 outputFiles=0 error=TIMEOUT");
    }

    @Test
    void execLineCapsLongValuesAndStripsControlCharacters() {
        String longId = "a".repeat(200);
        String line = SandboxLogFormat.execLine("ev", longId, "job\r\nX", "sandbox",
            false, 137, false, 10L, 0, "EXIT_NONZERO");
        assertThat(line).contains("jobId=job_X");
        assertThat(line).doesNotContain("\r", "\n");
        String sandboxField = line.split(" ")[1];
        assertThat(sandboxField).startsWith("sandboxId=");
        assertThat(sandboxField).hasSizeLessThanOrEqualTo("sandboxId=".length() + 96);
    }
}

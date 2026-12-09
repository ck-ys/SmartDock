package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.engine.runtime.RuntimeConfig;
import com.smartdock.assistant.engine.runtime.ScriptJobRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 按任务号查后台脚本结果（运行环境与工具链板 v2.3「三层时钟」，2026-12-09）。
 *
 * <p>钉住四件事：还在跑时给空闲秒数、到 300 秒才加「疑似卡住」但绝不杀；结束后把结果原样摊平；
 * 没有这个任务号时说清为什么；waitSeconds 会真的等到结束。</p>
 */
@Tag("local")
class JobOutputToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @AfterEach
    void clean() {
        ScriptJobRegistry.clearForTest();
        RuntimeConfig.publishIdleWarnForTest(300);
    }

    private static JobOutputTool tool() {
        return new JobOutputTool("thread-j");
    }

    @Test
    void aFinishedJobReturnsTheSameResultExecuteWouldHaveReturned() throws Exception {
        ScriptJobRegistry.Job job = ScriptJobRegistry.create("aaaaaaaaaaaa", "thread-j", "sleep 200", 300);
        job.onStdout("half way\n");
        job.finish("{\"ok\":true,\"exitCode\":0,\"timedOut\":false,\"stdout\":\"done\",\"stderr\":\"\"}");

        JsonNode out = MAPPER.readTree(tool().run(Map.of("jobId", "aaaaaaaaaaaa")));

        assertEquals("finished", out.path("status").asText());
        assertEquals("aaaaaaaaaaaa", out.path("jobId").asText());
        assertTrue(out.path("ok").asBoolean());
        assertEquals(0, out.path("exitCode").asInt());
        assertEquals("done", out.path("stdout").asText(), "结果原样摊平，别套一层 result");
        assertTrue(out.path("elapsedSeconds").isNumber());
    }

    @Test
    void aRunningJobShowsProgressAndOnlyWarnsAfterTheIdleLineWithoutKilling() throws Exception {
        RuntimeConfig.publishIdleWarnForTest(1);
        ScriptJobRegistry.Job job = ScriptJobRegistry.create("aaaaaaaaaaaa", "thread-j", "sleep 200", 300);
        job.onStdout("line one\n");
        Thread.sleep(1100);

        JsonNode out = MAPPER.readTree(tool().run(Map.of("jobId", "aaaaaaaaaaaa")));

        assertEquals("running", out.path("status").asText());
        assertTrue(out.path("idleSeconds").asLong() >= 1);
        assertTrue(out.path("idleNote").asText().contains("不会自动杀"), "只提示、不杀：" + out);
        assertEquals("line one\n", out.path("stdoutTail").asText(), "本地路线能看到末尾输出");
        assertTrue(out.path("message").asText().contains("不要重复提交"));
        assertTrue(job.isRunning(), "查一次不许把任务杀掉");
    }

    @Test
    void aRunningJobWithoutAnObservedStreamSaysItCannotSeeOutputInsteadOfPretending() throws Exception {
        ScriptJobRegistry.Job job = ScriptJobRegistry.create("aaaaaaaaaaaa", "thread-j", "sleep 200", 300);

        JsonNode out = MAPPER.readTree(tool().run(Map.of("jobId", "aaaaaaaaaaaa")));

        assertEquals("running", out.path("status").asText());
        assertTrue(out.path("outputNote").asText().contains("看不到实时输出"), out.toString());
        assertFalse(out.has("stdoutTail"), "没有观测到输出，就别给一个空尾巴冒充");
        assertTrue(job.isRunning());
    }

    @Test
    void anUnknownJobIdExplainsWhyInsteadOfFailingSilently() throws Exception {
        JsonNode out = MAPPER.readTree(tool().run(Map.of("jobId", "bbbbbbbbbbbb")));

        assertFalse(out.path("ok").asBoolean());
        assertEquals("NOT_FOUND", out.path("errorType").asText());
        assertTrue(out.path("message").asText().contains("后端重启"));
    }

    @Test
    void anotherThreadsJobIdIsNotFound() throws Exception {
        ScriptJobRegistry.create("aaaaaaaaaaaa", "thread-other", "ls", 120);

        JsonNode out = MAPPER.readTree(tool().run(Map.of("jobId", "aaaaaaaaaaaa")));

        assertEquals("NOT_FOUND", out.path("errorType").asText());
    }

    @Test
    void waitSecondsActuallyWaitsForTheResult() throws Exception {
        ScriptJobRegistry.Job job = ScriptJobRegistry.create("aaaaaaaaaaaa", "thread-j", "sleep 1", 300);
        Thread finisher = new Thread(() -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            job.finish("{\"ok\":true,\"exitCode\":7,\"stdout\":\"late\"}");
        });
        finisher.start();
        long started = System.currentTimeMillis();

        JsonNode out = MAPPER.readTree(tool().run(Map.of("jobId", "aaaaaaaaaaaa", "waitSeconds", 5)));

        finisher.join(2000);
        assertTrue(System.currentTimeMillis() - started >= 200, "确实等了一会儿，不是立刻回答");
        assertEquals("finished", out.path("status").asText());
        assertEquals(7, out.path("exitCode").asInt());
        assertEquals("late", out.path("stdout").asText());
    }

    @Test
    void theSchemaAndTheWaitClampAgree() {
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) JobOutputTool.schema().get("properties");
        @SuppressWarnings("unchecked")
        Map<String, Object> wait = (Map<String, Object>) properties.get("waitSeconds");

        assertEquals(0, wait.get("minimum"));
        assertEquals(JobOutputTool.MAX_WAIT_SECONDS, wait.get("maximum"));
        assertEquals(120, JobOutputTool.MAX_WAIT_SECONDS, "板上「等一会儿」的上限就是 2 分钟，别再大");

        // 入参越界：按上限 clamp，不是报错也不是无限等
        ScriptJobRegistry.Job job = ScriptJobRegistry.create("aaaaaaaaaaaa", "thread-j", "sleep", 300);
        long started = System.currentTimeMillis();
        job.finish("{}");
        tool().run(Map.of("jobId", "aaaaaaaaaaaa", "waitSeconds", 99999));
        assertTrue(System.currentTimeMillis() - started < 5000, "99999 秒要被夹到 120 秒以内、并且任务已结束就立刻回");
    }
}

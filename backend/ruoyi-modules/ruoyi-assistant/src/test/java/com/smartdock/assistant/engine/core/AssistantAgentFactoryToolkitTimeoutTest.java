package com.smartdock.assistant.engine.core;

import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.ToolkitConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具执行器的框架超时（2026-12-09 多审活体席发现，板 v2.3 的 4 小时上限在框架层走不到）。
 *
 * <p>AgentScope 2.0.4 的 {@code ExecutionConfig.TOOL_DEFAULTS} 是 5 分钟（PT5M）；
 * {@code Toolkit} 没配 executionConfig 时就用它——工具自己再声明 14400 秒也没用，
 * 到 5 分钟框架直接回 {@code Tool execution timeout after PT5M}。</p>
 */
@Tag("local")
class AssistantAgentFactoryToolkitTimeoutTest {

    @Test
    void toolCallsAreNotCutAtTheFrameworkDefaultFiveMinutes() throws Exception {
        Toolkit toolkit = AssistantAgentFactory.newToolkit();

        Field field = Toolkit.class.getDeclaredField("config");
        field.setAccessible(true);
        ToolkitConfig config = (ToolkitConfig) field.get(toolkit);
        ExecutionConfig exec = config.getExecutionConfig();

        assertNotNull(exec, "没设执行配置＝框架默认 5 分钟，4 小时上限根本走不到");
        assertEquals(Duration.ofSeconds(AssistantRuntimeLimits.UPPER + 600L), exec.getTimeout(),
            "框架超时要盖住「命令上限 ＋ 杀进程宽限」再留余量");
        assertEquals(1, exec.getMaxAttempts(), "脚本不能自动重试：跑两遍可能把文件改两遍");
        assertTrue(config.isParallel(), "并行执行保持默认开（同一轮多个工具照旧并行）");
        assertTrue(config.isAllowToolDeletion(), "工具删除保持默认允许");
    }
}

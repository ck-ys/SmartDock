package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 记忆自动整理提示词快照（P3-2）：运行时加载的提示词与测试资源冻结副本逐字一致。
 *
 * <p>提示词是整理质量的硬约束（只有「意思一样」才并、看着像但不同不并、不记就回空数组、
 * 并入 ≤10 组、归档 ≤5 条）；有人改主资源忘了同步冻结副本会当场红。</p>
 */
@Tag("local")
class AssistantMemoryConsolidationPromptSnapshotTest {

    private static String frozenPrompt() throws Exception {
        try (InputStream in = AssistantMemoryConsolidationPromptSnapshotTest.class
            .getResourceAsStream("/prompts/consolidate-prompt.txt")) {
            assertThat(in).as("测试资源 /prompts/consolidate-prompt.txt 必须存在").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n").trim();
        }
    }

    @Test
    void runtimePromptMatchesFrozenResource() throws Exception {
        String runtime = AssistantMemoryConsolidationPrompt.text();
        String frozen = frozenPrompt();

        assertThat(runtime).isNotBlank();
        assertThat(runtime).isEqualTo(frozen);
        assertThat(runtime).contains("只有「意思一样」才并");
        assertThat(runtime).contains("看着像但不同");
        assertThat(runtime).contains("{\"merges\":[],\"archived_ids\":[]}");
    }
}

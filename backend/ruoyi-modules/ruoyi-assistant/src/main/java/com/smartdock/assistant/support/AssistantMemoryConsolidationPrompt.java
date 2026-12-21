package com.smartdock.assistant.support;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 记忆自动整理提示词（P3-2，2026-12-20）。
 *
 * <p>原文冻结成主资源 {@code /prompts/memory-consolidate.md}，测试资源
 * {@code /prompts/consolidate-prompt.txt} 存逐字对照副本（照 P1-乙 {@code /prompts/extract-prompt.txt}
 * 的路径做法）：有人改主资源忘了同步冻结副本，{@code AssistantMemoryConsolidationPromptSnapshotTest}
 * 当场红。硬性约束：只有「意思一样」才并、看着像但不同不并、不记就回空数组、最多 10 组 / 5 条归档。</p>
 */
public final class AssistantMemoryConsolidationPrompt {

    /** 提示词冻结原文（主资源 prompts/memory-consolidate.md；测试资源里有逐字对照副本） */
    public static final String PROMPT_RESOURCE = "/prompts/memory-consolidate.md";

    private static final String PROMPT_TEXT = loadPromptText();

    private AssistantMemoryConsolidationPrompt() {
    }

    /** 运行时提示词原文（去首尾空白、换行归一为 \n） */
    public static String text() {
        return PROMPT_TEXT;
    }

    private static String loadPromptText() {
        try (InputStream in = AssistantMemoryConsolidationPrompt.class.getResourceAsStream(PROMPT_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("[MemoryConsolidate] 提示词资源缺失: " + PROMPT_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n").trim();
        } catch (IOException e) {
            throw new IllegalStateException("[MemoryConsolidate] 提示词资源读取失败: " + PROMPT_RESOURCE, e);
        }
    }
}

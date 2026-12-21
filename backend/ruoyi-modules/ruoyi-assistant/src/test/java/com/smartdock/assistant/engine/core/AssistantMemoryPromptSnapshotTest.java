package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.support.AssistantMemoryCards;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P2 提示词与清单冻结快照（2026-12-20）：四份原文存在
 * {@code backend/ruoyi-admin/src/test/resources/memory/}——注入前缀、5 条清单、50 条清单、
 * 系统提示词里的记忆段与速查卡记忆片段。改提示词或清单拼装必须同步改夹具。
 */
@Tag("local")
class AssistantMemoryPromptSnapshotTest {

    private static List<AssistantMemoryCards.CatalogEntry> fiveEntries() {
        return List.of(
            new AssistantMemoryCards.CatalogEntry(7202612200000000001L, "称呼偏好", "称呼我为小林"),
            new AssistantMemoryCards.CatalogEntry(7202612200000000002L, "周报格式", "周报先写结论再列数据"),
            new AssistantMemoryCards.CatalogEntry(7202612200000000003L, "回复语言", "一律用简体中文回复"),
            new AssistantMemoryCards.CatalogEntry(7202612200000000004L, "催办默认时间", "催办默认提前一天提醒"),
            new AssistantMemoryCards.CatalogEntry(7202612200000000005L, "所在团队", "负责数据平台组"));
    }

    private static List<AssistantMemoryCards.CatalogEntry> fiftyEntries() {
        List<AssistantMemoryCards.CatalogEntry> entries = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            entries.add(new AssistantMemoryCards.CatalogEntry(7202612200000000000L + i,
                "长期记忆条目" + i,
                "这是第" + i + "条摘要，用来验证五十条清单在三千字预算内如何截断与换行"));
        }
        return entries;
    }

    private static String fixture(String name) throws IOException {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path direct = p.resolve("ruoyi-admin/src/test/resources/memory/" + name);
            if (Files.isRegularFile(direct)) {
                return normalize(Files.readString(direct, StandardCharsets.UTF_8));
            }
            Path backend = p.resolve("backend/ruoyi-admin/src/test/resources/memory/" + name);
            if (Files.isRegularFile(backend)) {
                return normalize(Files.readString(backend, StandardCharsets.UTF_8));
            }
            p = p.getParent();
        }
        throw new IllegalStateException("测试夹具找不到: memory/" + name);
    }

    private static String normalize(String raw) {
        return raw.replace("\r\n", "\n").stripTrailing();
    }

    @Test
    void injectPrefixMatchesFrozen() throws IOException {
        assertThat(MemoryInjectModelDecorator.CATALOG_PROMPT_PREFIX)
            .isEqualTo(fixture("inject-prefix.txt"));
        assertThat(AssistantMemoryCards.CATALOG_PROMPT_PREFIX)
            .isEqualTo(MemoryInjectModelDecorator.CATALOG_PROMPT_PREFIX);
    }

    @Test
    void catalogFiveMatchesFrozen() throws IOException {
        assertThat(AssistantMemoryCards.buildCatalog(fiveEntries()).text())
            .isEqualTo(fixture("catalog-5.txt"));
    }

    @Test
    void catalogFiftyMatchesFrozen() throws IOException {
        AssistantMemoryCards.Catalog catalog = AssistantMemoryCards.buildCatalog(fiftyEntries());
        assertThat(catalog.text()).isEqualTo(fixture("catalog-50.txt"));
        assertThat(catalog.count()).isEqualTo(50);
        assertThat(catalog.chars()).isEqualTo(catalog.text().length());
    }

    @Test
    void sysPromptMemoryMatchesFrozen() throws IOException {
        String memorySegment = PromptAssets.segments(true).stream()
            .filter(s -> "memory".equals(s.key())).findFirst().orElseThrow().content();
        String cheatsheet = PromptAssets.segments(true).stream()
            .filter(s -> "cheatsheet".equals(s.key())).findFirst().orElseThrow().content();
        String interactiveLine = cheatsheet.lines()
            .filter(l -> l.contains("memory_read=") && l.contains("save_memory="))
            .findFirst().orElseThrow();
        String actual = memorySegment + "\n\n" + interactiveLine;
        assertThat(actual).isEqualTo(fixture("sysprompt-memory.txt"));
        // 内嵌兜底与 classpath 同源（不能只改 md 不改 Java 常量）
        String embedded = PromptAssets.assembleEmbedded(true);
        assertThat(embedded).contains(memorySegment).contains(interactiveLine);
    }

    /** P2 回修：digest 旧路/只读运行不注册 memory_read，提示词必须去掉清单与 memory_read 指引，
     *  否则模型照词调未注册工具（agentscope 默认 ASK → 弹死卡）。 */
    @Test
    void digestModePromptDropsMemoryReadGuidanceAndKeepsSaveMemory() {
        String full = PromptAssets.sysPrompt(true, false);
        // 过滤常量必须真的能在现行提示词里命中，否则过滤静默失效
        assertThat(full).contains(PromptAssets.MEMORY_CATALOG_HINT).contains(PromptAssets.MEMORY_READ_HINT);
        // 运行期链路：注册面（无 memory_read）先裁速查卡与纪律行，再按取用方式裁记忆段
        java.util.Set<String> registered = new java.util.HashSet<>(ToolRegistry.allToolNames());
        assertThat(registered.remove("memory_read")).isTrue();
        String runtime = PromptAssets.filterDiscipline(
            PromptAssets.filterCheatsheet(full, registered), registered);
        assertThat(runtime).doesNotContain("memory_read=");
        String digest = PromptAssets.filterMemoryRecall(runtime, false);
        assertThat(digest).doesNotContain("memory_read");
        assertThat(digest).doesNotContain("清单只有摘要");
        assertThat(digest).doesNotContain("可能是清单");
        assertThat(digest).contains("长期记忆已开启");
        assertThat(digest).contains("save_memory");
        // 清单模式原样保留（逐字节相等）
        assertThat(PromptAssets.filterMemoryRecall(runtime, true)).isEqualTo(runtime);
        assertThat(PromptAssets.filterMemoryRecall(null, false)).isNull();
    }

    /** P2 回修接线守卫：工厂装配必须按取用方式（且非只读）把过滤套在系统提示词上。 */
    @Test
    void factoryWiresMemoryRecallFilter() throws IOException {
        String src = readAssistantSource("engine/core/AssistantAgentFactory.java");
        assertThat(src).contains("PromptAssets.filterMemoryRecall(");
        assertThat(src).contains("!readOnly && AssistantConfigService.MEMORY_RECALL_CATALOG.equals(tenantCfg.memoryRecallMode())");
    }

    private static String readAssistantSource(String rel) throws IOException {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path f = p.resolve("backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/" + rel);
            if (Files.isRegularFile(f)) {
                return Files.readString(f, StandardCharsets.UTF_8);
            }
            Path direct = p.resolve("ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/" + rel);
            if (Files.isRegularFile(direct)) {
                return Files.readString(direct, StandardCharsets.UTF_8);
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到源码: " + rel);
    }
}

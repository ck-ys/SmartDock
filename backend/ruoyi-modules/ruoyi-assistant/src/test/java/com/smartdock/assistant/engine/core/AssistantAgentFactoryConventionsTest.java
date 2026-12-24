package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.engine.subagent.SubagentPrompts;
import com.smartdock.assistant.support.ExpertSnapshot;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 主会话自动读取会话文件夹根目录 AGENTS.md（专家模式一期，主板 Q1-1）：
 * 缺失 → 无该小节；符号链接 → 忽略；超 4KB → 按 UTF-8 字符边界截断不切坏多字节字符；
 * 子目录里的同名文件不读；无专家且无 AGENTS.md → 系统提示词与改动前逐字相同。
 * 有专家时注入位置在专家人设之后，小节标题固定「## 会话工作约定（AGENTS.md，只读，最多 4KB）」。
 */
@Tag("local")
class AssistantAgentFactoryConventionsTest {

    private static final String TITLE = "## 会话工作约定（AGENTS.md，只读，最多 4KB）";
    private static final String BASE = "你是助手基础提示词";

    private static ExpertSnapshot expert(String prompt) {
        return new ExpertSnapshot("contract-review", "合同审阅", "#2f5fd0", "描述", "法务合规",
            List.of("合同"), List.of("问法"), null, null, "custom",
            List.of("read_file"), prompt, "0", null);
    }

    @Test
    void 无专家且无AGENTS_系统提示词逐字不变() {
        assertThat(AssistantAgentFactory.rootSystemPrompt(BASE, null, null)).isEqualTo(BASE);
        assertThat(AssistantAgentFactory.rootSystemPrompt(BASE, null, "   \n")).isEqualTo(BASE);
        assertThat(AssistantAgentFactory.rootSystemPrompt(BASE, null, "")).isEqualTo(BASE);
    }

    @Test
    void 有AGENTS_追加会话工作约定小节() {
        String out = AssistantAgentFactory.rootSystemPrompt(BASE, null, " 先读 README 再改代码 ");

        assertThat(out).isEqualTo(BASE + "\n\n" + TITLE + "\n先读 README 再改代码");
        assertThat(out).contains("## 会话工作约定（AGENTS.md，只读，最多 4KB）");
    }

    @Test
    void 有专家时_约定小节在专家人设之后() {
        String out = AssistantAgentFactory.rootSystemPrompt(BASE, expert("你是合同审阅专家"), "项目约定");

        int expertIdx = out.indexOf("# 专家角色与职责");
        int convIdx = out.indexOf(TITLE);
        assertThat(expertIdx).isGreaterThanOrEqualTo(0);
        assertThat(convIdx).isGreaterThan(expertIdx);
        assertThat(out).contains("你是合同审阅专家");
        assertThat(out).endsWith(TITLE + "\n项目约定");
    }

    @Test
    void 超4KB_按UTF8字符边界截断_不切坏多字节字符() {
        String longConventions = "中".repeat(2000); // 6000 字节
        String out = AssistantAgentFactory.rootSystemPrompt(BASE, null, longConventions);

        assertThat(out).doesNotContain("\uFFFD");
        assertThat(out).contains("中".repeat(1365));
        assertThat(out).doesNotContain("中".repeat(1366));
        String body = out.substring(out.indexOf(TITLE) + TITLE.length() + 1);
        assertThat(body.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(4096);
        assertThat(body).isEqualTo("中".repeat(1365));
    }

    @Test
    void 文件缺失_无该小节(@TempDir Path dir) {
        assertThat(SubagentPrompts.readConventions(dir)).isNull();
        String out = AssistantAgentFactory.rootSystemPrompt(BASE, null, SubagentPrompts.readConventions(dir));
        assertThat(out).isEqualTo(BASE);
        assertThat(out).doesNotContain("会话工作约定");
    }

    @Test
    void 符号链接AGENTS_忽略不读(@TempDir Path dir, @TempDir Path outside) throws IOException {
        Path secret = outside.resolve("real.md");
        Files.writeString(secret, "符号链接指向的内容", StandardCharsets.UTF_8);
        try {
            Files.createSymbolicLink(dir.resolve("AGENTS.md"), secret);
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            assumeTrue(false, "当前系统/权限不允许创建符号链接: " + e.getMessage());
        }

        assertThat(SubagentPrompts.readConventions(dir)).isNull();
        assertThat(AssistantAgentFactory.rootSystemPrompt(BASE, null, SubagentPrompts.readConventions(dir)))
            .isEqualTo(BASE);
    }

    @Test
    void 子目录里的同名文件不读_只认会话文件夹根目录(@TempDir Path dir) throws IOException {
        Path sub = dir.resolve("sub");
        Files.createDirectories(sub);
        Files.writeString(sub.resolve("AGENTS.md"), "子目录约定", StandardCharsets.UTF_8);

        assertThat(SubagentPrompts.readConventions(dir)).isNull();
        assertThat(AssistantAgentFactory.rootSystemPrompt(BASE, null, SubagentPrompts.readConventions(dir)))
            .isEqualTo(BASE);
    }

    @Test
    void 真实文件走同一口径_读取并注入(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("AGENTS.md"), "  根目录约定正文  ", StandardCharsets.UTF_8);

        String text = SubagentPrompts.readConventions(dir);
        String out = AssistantAgentFactory.rootSystemPrompt(BASE, null, text);

        assertThat(text).isEqualTo("  根目录约定正文  ");
        assertThat(out).isEqualTo(BASE + "\n\n" + TITLE + "\n根目录约定正文");
    }

    // ---- 2026-12-22 补：目录 / 精确 4KB 边界 / 4 字节多字节字符 / 空白文件 ----

    @Test
    void 恰好4096字节完整保留_4097字节截到4096(@TempDir Path dir) throws IOException {
        String exact = "a".repeat(4096);
        Files.writeString(dir.resolve("AGENTS.md"), exact, StandardCharsets.UTF_8);

        assertThat(SubagentPrompts.readConventions(dir)).isEqualTo(exact);

        Files.writeString(dir.resolve("AGENTS.md"), "a".repeat(4097), StandardCharsets.UTF_8);

        String out = SubagentPrompts.readConventions(dir);
        assertThat(out).isEqualTo(exact);
        assertThat(out.getBytes(StandardCharsets.UTF_8)).hasSize(4096);
    }

    @Test
    void 四字节字符在4096字节边界_恰好放下保留_跨边界整字符舍弃(@TempDir Path dir) throws IOException {
        String fit = "a".repeat(4092) + "😀"; // 4092 + 4 = 4096 字节
        Files.writeString(dir.resolve("AGENTS.md"), fit, StandardCharsets.UTF_8);

        assertThat(SubagentPrompts.readConventions(dir)).isEqualTo(fit);

        String split = "a".repeat(4094) + "😀"; // 前 4096 字节里只有半个 emoji
        Files.writeString(dir.resolve("AGENTS.md"), split, StandardCharsets.UTF_8);

        String out = SubagentPrompts.readConventions(dir);
        assertThat(out).isEqualTo("a".repeat(4094));
        assertThat(out).doesNotContain("\uFFFD");
        assertThat(out.getBytes(StandardCharsets.UTF_8)).hasSize(4094);
    }

    @Test
    void AGENTS是目录_空文件_纯空白文件_一律忽略返回null(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("AGENTS.md");
        Files.createDirectories(file);
        assertThat(SubagentPrompts.readConventions(dir)).isNull();
        Files.delete(file);

        Files.writeString(file, "", StandardCharsets.UTF_8);
        assertThat(SubagentPrompts.readConventions(dir)).isNull();

        Files.writeString(file, "  \n\t  ", StandardCharsets.UTF_8);
        assertThat(SubagentPrompts.readConventions(dir)).isNull();
        assertThat(AssistantAgentFactory.rootSystemPrompt(BASE, null, SubagentPrompts.readConventions(dir)))
            .isEqualTo(BASE);
    }

    @Test
    void readConventions传null_返回null() {
        assertThat(SubagentPrompts.readConventions(null)).isNull();
    }

    @Test
    void 源码守卫_工厂在根系统提示词组装处读取threadWorkspace的AGENTS() throws Exception {
        String src = Files.readString(repoFile(
            "backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/"
                + "AssistantAgentFactory.java"), StandardCharsets.UTF_8);
        String compact = stripComments(src).replaceAll("\\s+", "");
        assertThat(compact).contains("SubagentPrompts.readConventions(threadWorkspace)");
        assertThat(compact).contains("rootSystemPrompt(");
    }

    private static Path repoFile(String rel) {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve(rel);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到文件：" + rel);
    }

    private static String stripComments(String src) {
        StringBuilder out = new StringBuilder(src.length());
        boolean line = false;
        boolean block = false;
        boolean str = false;
        boolean chr = false;
        boolean esc = false;
        for (int i = 0; i < src.length(); i++) {
            char c = src.charAt(i);
            char next = i + 1 < src.length() ? src.charAt(i + 1) : '\0';
            if (line) {
                if (c == '\n' || c == '\r') {
                    line = false;
                    out.append(c);
                }
                continue;
            }
            if (block) {
                if (c == '*' && next == '/') {
                    block = false;
                    out.append(' ');
                    i++;
                }
                continue;
            }
            if (str) {
                out.append(c);
                if (esc) {
                    esc = false;
                } else if (c == '\\') {
                    esc = true;
                } else if (c == '"') {
                    str = false;
                }
                continue;
            }
            if (chr) {
                out.append(c);
                if (esc) {
                    esc = false;
                } else if (c == '\\') {
                    esc = true;
                } else if (c == '\'') {
                    chr = false;
                }
                continue;
            }
            if (c == '/' && next == '/') {
                line = true;
                i++;
                continue;
            }
            if (c == '/' && next == '*') {
                block = true;
                i++;
                continue;
            }
            if (c == '"') {
                str = true;
                out.append(c);
                continue;
            }
            if (c == '\'') {
                chr = true;
                out.append(c);
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }
}

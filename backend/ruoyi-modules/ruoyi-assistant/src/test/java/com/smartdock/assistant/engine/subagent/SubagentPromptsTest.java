package com.smartdock.assistant.engine.subagent;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 子体系统提示词两处回归（2026-12-19 OCR batch4 F4/F5）：
 * ① readConventions 只读最多 CONVENTIONS_MAX_BYTES，不再 readAllBytes 整个大文件；
 * ② truncateToBytes 截断点落在字符/字节边界时不能多丢完整字符。
 */
@Tag("local")
class SubagentPromptsTest {

    private static Path backendRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ruoyi-modules")) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根目录");
    }

    @Test
    void truncateToBytesKeepsCompleteCharsAtEveryBoundary() {
        assertEquals("a你", SubagentPrompts.truncateToBytes("a你", 4), "恰好够放 → 原样返回");
        assertEquals("a", SubagentPrompts.truncateToBytes("a你", 3),
            "截断点正好落在下一个字符首字节：只保留可容纳的完整字符，不能把 a 也退掉");
        assertEquals("a", SubagentPrompts.truncateToBytes("a你", 2), "放得下的 a 不能一起丢，放不下的 你 不留");
        assertEquals("", SubagentPrompts.truncateToBytes("a你", 0));
        assertEquals("你", SubagentPrompts.truncateToBytes("你a", 3));
        assertEquals("你a", SubagentPrompts.truncateToBytes("你a", 4));
        assertEquals("", SubagentPrompts.truncateToBytes("你", 2));
        assertEquals("你", SubagentPrompts.truncateToBytes("你", 3));

        assertEquals("a😀", SubagentPrompts.truncateToBytes("a😀", 5), "4 字节 emoji 恰好放下");
        assertEquals("a", SubagentPrompts.truncateToBytes("a😀", 4), "剩余 3 字节放不下 4 字节 emoji 只留 a");
        assertEquals("a", SubagentPrompts.truncateToBytes("a😀", 1));
        assertEquals("😀", SubagentPrompts.truncateToBytes("😀😀", 4), "4 字节 emoji 在边界");
        assertEquals("😀😀", SubagentPrompts.truncateToBytes("😀😀", 8));
        assertEquals("", SubagentPrompts.truncateToBytes("😀😀", 3));

        assertEquals("abc", SubagentPrompts.truncateToBytes("abc", 3), "ASCII 恰好 max");
        assertEquals("ab", SubagentPrompts.truncateToBytes("abc", 2));
        assertEquals("", SubagentPrompts.truncateToBytes("abc", 0));
        assertEquals("", SubagentPrompts.truncateToBytes("", 0), "短字符串（空）不变");

        String zh = "汉".repeat(2000);
        String cut = SubagentPrompts.truncateToBytes(zh, 4096);
        assertEquals("汉".repeat(1365), cut, "4096 字节内最多放 1365 个 3 字节汉字（4095 字节），不能切半字");
        assertFalse(cut.contains("\uFFFD"), "不能产生替换字符（半截 UTF-8）");
        assertTrue(cut.getBytes(StandardCharsets.UTF_8).length <= 4096);
    }

    @Test
    void readConventionsReadsBoundedPrefixAndNeverCutsMultibyteChars(@TempDir Path dir) throws IOException {
        // 边界：第一段是 4095 个 ASCII，后面紧跟 3 字节汉字 —— 读满 4096 字节会停在汉字首字节之后
        String boundaryContent = "a".repeat(4095) + "你好";
        Files.writeString(dir.resolve("AGENTS.md"), boundaryContent, StandardCharsets.UTF_8);
        String boundaryRead = SubagentPrompts.readConventions(dir);
        assertEquals("a".repeat(4095), boundaryRead, "只保留完整字符，不把汉字半截解成 U+FFFD");
        assertFalse(boundaryRead.contains("\uFFFD"));
        assertTrue(boundaryRead.getBytes(StandardCharsets.UTF_8).length <= SubagentPrompts.CONVENTIONS_MAX_BYTES);

        // 6000 字节中文长文件：4KB 内最多 1365 个完整汉字（4095 字节）
        Files.writeString(dir.resolve("AGENTS.md"), "中".repeat(2000), StandardCharsets.UTF_8);
        String zhRead = SubagentPrompts.readConventions(dir);
        assertEquals("中".repeat(1365), zhRead);
        assertFalse(zhRead.contains("\uFFFD"));
        assertTrue(zhRead.getBytes(StandardCharsets.UTF_8).length <= SubagentPrompts.CONVENTIONS_MAX_BYTES);

        // 恰好 4 字节 emoji 跨 4096 边界：4094 个 ASCII + emoji（4 字节），4096 字节读到 emoji 的前 2 字节
        Files.writeString(dir.resolve("AGENTS.md"), "b".repeat(4094) + "😀", StandardCharsets.UTF_8);
        String emojiRead = SubagentPrompts.readConventions(dir);
        assertEquals("b".repeat(4094), emojiRead, "放不下的 4 字节 emoji 整个丢掉");
        assertFalse(emojiRead.contains("\uFFFD"));

        // 小文件原样返回；空/全空白返回 null
        Files.writeString(dir.resolve("AGENTS.md"), "短约定", StandardCharsets.UTF_8);
        assertEquals("短约定", SubagentPrompts.readConventions(dir));
        Files.writeString(dir.resolve("AGENTS.md"), "   \n", StandardCharsets.UTF_8);
        assertNull(SubagentPrompts.readConventions(dir));
        Files.writeString(dir.resolve("AGENTS.md"), "", StandardCharsets.UTF_8);
        assertNull(SubagentPrompts.readConventions(dir));
    }

    @Test
    void readConventionsSourceDoesNotReadWholeFileIntoMemory() throws IOException {
        // 内存行为无法在不造超大文件的前提下从外部断言；用源码守卫钉死：禁止 readAllBytes，必须走限长流式读
        String src = Files.readString(backendRoot().resolve(
            "ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/subagent/SubagentPrompts.java"),
            StandardCharsets.UTF_8);
        assertFalse(src.contains("readAllBytes"),
            "readConventions 不能先 Files.readAllBytes 读整个文件再截 4KB（大文件无谓占满内存）");
        boolean boundedRead = List.of("newInputStream", "newByteChannel", "readNBytes").stream().anyMatch(src::contains);
        assertTrue(boundedRead, "必须用限长读取（newInputStream/readNBytes 或 newByteChannel）最多只读 CONVENTIONS_MAX_BYTES");
        assertTrue(src.contains("CONVENTIONS_MAX_BYTES"), "读取上限必须引用 CONVENTIONS_MAX_BYTES 常量");
    }
}

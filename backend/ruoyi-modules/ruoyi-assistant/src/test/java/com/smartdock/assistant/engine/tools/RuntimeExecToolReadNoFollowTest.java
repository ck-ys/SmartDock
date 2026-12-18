package com.smartdock.assistant.engine.tools;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** C5 follow-up（2026-12-18）：读回产物不跟符号链接、超上限不读进内存。 */
@Tag("local")
class RuntimeExecToolReadNoFollowTest {

    @Test
    void readsRegularFileWithinLimit(@TempDir Path dir) throws Exception {
        Path p = dir.resolve("result.txt");
        Files.writeString(p, "hello", StandardCharsets.UTF_8);
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), RuntimeExecTool.readNoFollow(p, 1024));
    }

    @Test
    void rejectsFileOverLimit(@TempDir Path dir) throws Exception {
        Path p = dir.resolve("big.txt");
        Files.writeString(p, "0123456789", StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> RuntimeExecTool.readNoFollow(p, 5));
    }

    @Test
    void refusesSymbolicLink(@TempDir Path dir) throws Exception {
        Path secret = dir.resolve("secret.txt");
        Files.writeString(secret, "host secret", StandardCharsets.UTF_8);
        Path link = dir.resolve("link.txt");
        try {
            Files.createSymbolicLink(link, secret);
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            assumeTrue(false, "当前系统/权限不允许创建符号链接: " + e.getMessage());
        }
        assertThrows(IOException.class, () -> RuntimeExecTool.readNoFollow(link, 1024));
    }
}

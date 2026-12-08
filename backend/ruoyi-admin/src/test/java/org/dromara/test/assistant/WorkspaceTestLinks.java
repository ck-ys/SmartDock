package org.dromara.test.assistant;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.junit.jupiter.api.Assumptions;

/**
 * 测试用：造一个「指向别处」的目录链接（写文件批多审回修，2026-12-04）。
 *
 * <p>先试符号链接（Linux / macOS / 开了开发者模式的 Windows），不行就退回 Windows 的目录联接
 * （{@code mklink /J}，不需要管理员权限）；两种都建不了就跳过本条用例（Assumptions，不算通过）。
 * 用完必须 {@code Files.delete(link)}：只删链接本身，不动它指向的目录。</p>
 */
final class WorkspaceTestLinks {

    private WorkspaceTestLinks() {
    }

    static Path dir(Path link, Path target) throws IOException {
        Files.createDirectories(link.getParent());
        Files.createDirectories(target);
        try {
            Files.createSymbolicLink(link, target);
            return link;
        } catch (IOException | UnsupportedOperationException ignored) {
            // 本机没有建符号链接的权限：往下试目录联接
        }
        Assumptions.assumeTrue(isWindows(), "本机建不了符号链接，也不是 Windows：跳过");
        int exit;
        try {
            Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            exit = p.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("mklink 被中断", e);
        }
        Assumptions.assumeTrue(exit == 0 && Files.isDirectory(link), "mklink /J 建不了目录联接（exit=" + exit + "）");
        return link;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}

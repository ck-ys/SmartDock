package com.smartdock.assistant.engine.runtime;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 后端此刻用什么身份在跑（写文件总板 v1.2 Q11 案 1 / 验收 A26–A27，2026-12-06）。
 *
 * <p>「加固清单」第一行（账号这道墙）的判据只有两条：</p>
 * <ul>
 *   <li>跑在容器里 → 有（墙是容器）；</li>
 *   <li>不在容器里，但用的是普通账号 → 有；</li>
 *   <li>不在容器里、直接用 root 启动 → 没有，页面要写原因和「换专用账号启动」的命令。</li>
 * </ul>
 *
 * <p>Windows 上「是不是管理员」没有可靠的判断方法（板上也标了「没验证」）：
 * 这里只按用户名判断——{@code root} / {@code Administrator} 视为管理员，其余视为普通账号，
 * 并在页面 detail 里写明「Windows 上没验证」，不冒充已验证的结论。</p>
 */
public record RuntimeIdentity(boolean inContainer, boolean root, String user) {

    /** 容器标记：Docker 的 /.dockerenv，或 cgroup 里能看到容器运行时 */
    public static RuntimeIdentity detect() {
        String user = System.getProperty("user.name", "");
        boolean container = containerMarker();
        boolean root = "root".equals(user) || "administrator".equalsIgnoreCase(user);
        return new RuntimeIdentity(container, root, user);
    }

    static boolean containerMarker() {
        try {
            if (Files.exists(Path.of("/.dockerenv"))) {
                return true;
            }
        } catch (RuntimeException ignored) {
            // 读不到就继续看 cgroup
        }
        try {
            String cgroup = Files.readString(Path.of("/proc/self/cgroup"));
            return cgroup.contains("docker") || cgroup.contains("kubepods")
                || cgroup.contains("containerd") || cgroup.contains("libpod");
        } catch (Exception ignored) {
            return false;
        }
    }
}

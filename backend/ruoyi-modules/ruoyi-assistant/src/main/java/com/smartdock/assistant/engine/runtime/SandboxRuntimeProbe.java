package com.smartdock.assistant.engine.runtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 沙箱路线的三步体检（运行环境与工具链板 R16-2 / R13，2026-12-09；旧的运行代理删掉后的替代）：
 * ① 连得上沙箱服务（OpenSandbox）吗、钥匙认不认（ping，5 秒）→
 * ② 沙箱服务能按固定镜像起房吗（建房失败＝这一步没过）→
 * ③ 测试沙箱跑得通吗（六道墙、文件进得去出得来、工具自检）。
 *
 * <p>量到的现场留在 {@link #lastPing()} / {@link #lastProbe()}，service 体检完顺手取走放进内存里的
 * 「现场情况」（页面两栏与加固清单从这里拿）。没量过＝null，页面如实写「没测」，不冒充结论。</p>
 */
public final class SandboxRuntimeProbe implements RuntimeChecker {

    private static final Logger log = LoggerFactory.getLogger(SandboxRuntimeProbe.class);

    /** 第 1 步没过、原因是「钥匙不对」时详情里带这句（service 据此不给「启动服务」那套提示） */
    public static final String UNAUTHORIZED_MARK = "不认这把钥匙";

    /** 第 1 步没过、原因是「那个地址上应答的不是沙箱服务」时详情里带这句 */
    public static final String NOT_SANDBOX_MARK = "上应答的不是沙箱服务";

    /** 第 2 步没过、原因是「工具镜像不在服务器上」时详情里带这句（service 据此给 image 提示） */
    public static final String IMAGE_MISSING_MARK = "工具镜像不在服务器上";

    /** 第 2 步没过、原因是「镜像没按 digest 钉死」时详情里带这句（service 据此给 digest 提示） */
    public static final String IMAGE_NOT_PINNED_MARK = "镜像没按 digest 钉死";

    /** 第 2 步没过、原因是「会话文件夹没告诉沙箱服务在宿主机上的位置」时详情里带这句 */
    public static final String HOST_WORKSPACE_MARK = "会话文件夹在宿主机上的位置";

    /** 第 2 步没过、原因是「server 的 allowed_host_paths 不允许这个目录」时详情里带这句 */
    public static final String HOST_PATH_MARK = "不允许挂这个宿主目录";

    /**
     * 第 3 步没过的原话里带这些字样的＝错在「会话文件夹怎么挂进沙箱」（映射）。只有这一类才把两栏里
     * 「会话目录」那一行画成 ✗；别的原因（镜像不在、沙箱压根没起来、超时）没验到映射，画 –
     */
    private static final List<String> MAPPING_FAULT_MARKS = List.of(
        HOST_WORKSPACE_MARK, HOST_PATH_MARK, "没映射成功", "文件没原样回来");

    private static final Duration PING_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(60);

    private final SandboxRunner client;
    /** 后端自己看到的会话文件夹根目录；null＝后端还没配 */
    private final Path workspaceRoot;

    private volatile SandboxRunner.Ping lastPing;
    private volatile SandboxRunner.Probe lastProbe;
    /** 最近一次体检里 server 自己应答过（哪怕回的是错误码） */
    private volatile boolean serverAnswered;

    public SandboxRuntimeProbe(SandboxRunner client, Path workspaceRoot) {
        this.client = client;
        this.workspaceRoot = workspaceRoot == null ? null : workspaceRoot.toAbsolutePath().normalize();
    }

    /** 最近一次体检 server 自己应答过没有（没体检过＝false） */
    public boolean serverAnswered() {
        return serverAnswered;
    }

    /** 最近一次体检拿到的 ping；没量过＝null */
    public SandboxRunner.Ping lastPing() {
        return lastPing;
    }

    /** 最近一次体检跑的测试沙箱（量到的墙与映射后的路径在这里）；没跑过＝null */
    public SandboxRunner.Probe lastProbe() {
        return lastProbe;
    }

    @Override
    public RuntimeProbe.Outcome fullCheck() {
        // ① 连得上沙箱服务吗、钥匙认不认
        SandboxRunner.Ping ping;
        serverAnswered = false;
        try {
            ping = client.ping(PING_TIMEOUT);
        } catch (RuntimeException e) {
            log.debug("[sandbox] 探活抛了异常: {}", e.toString());
            return firstStepFailed("连不上沙箱服务（OpenSandbox）：" + human(e));
        }
        lastPing = ping;
        if (!ping.ready()) {
            serverAnswered = !isUnreachable(ping.detail());
            return firstStepFailed(ping.detail());
        }
        serverAnswered = true;
        RuntimeProbe.Step find = new RuntimeProbe.Step(true, ping.detail());

        // ②③ 建房 + 跑测试沙箱
        String jobId = hex12();
        Path probeDir = workspaceRoot == null
            ? null : workspaceRoot.resolve("tmp").resolve("probe-" + jobId);
        if (probeDir == null) {
            return new RuntimeProbe.Outcome(find,
                new RuntimeProbe.Step(false, "后端没拿到会话文件夹根目录，没法把目录挂进沙箱"),
                new RuntimeProbe.Step(false, "前一步没过，没测"), null);
        }
        try {
            Files.createDirectories(probeDir);
        } catch (IOException e) {
            return new RuntimeProbe.Outcome(find,
                new RuntimeProbe.Step(false, "测试用的临时目录没建出来（" + probeDir + "）：" + human(e)),
                new RuntimeProbe.Step(false, "前一步没过，没测"), null);
        }
        try {
            SandboxRunner.Probe r = client.probe(probeDir, jobId, PROBE_TIMEOUT);
            lastProbe = r;
            String image = client instanceof OpenSandboxClient c ? c.imageRef() : "固定镜像";
            if (!r.mountOk()) {
                return new RuntimeProbe.Outcome(find,
                    new RuntimeProbe.Step(true, "沙箱服务能按固定镜像起房（" + image + "）"),
                    new RuntimeProbe.Step(false, "小房间起来了，但会话目录没映射成功：文件没原样回来"), null);
            }
            if (r.exitCode() == null || r.exitCode() != 0) {
                String words = firstNonBlank(firstLine(r.stderr()), firstLine(r.stdout()));
                return new RuntimeProbe.Outcome(find,
                    new RuntimeProbe.Step(true, "沙箱服务能按固定镜像起房（" + image + "）"),
                    new RuntimeProbe.Step(false, "小房间起来了，但测试命令没跑通"
                        + (words.isEmpty() ? "" : "：" + words)), null);
            }
            long mb = r.facts() != null && r.facts().memoryMaxBytes() != null
                ? Math.round(r.facts().memoryMaxBytes() / 1048576.0) : 512;
            return new RuntimeProbe.Outcome(find,
                new RuntimeProbe.Step(true, "沙箱服务能按固定镜像起房（" + image + "）"),
                new RuntimeProbe.Step(true, "测试沙箱跑通了（非 root、" + mb
                    + " MB、用完即删），文件进得去出得来"), null);
        } catch (SandboxRunner.SandboxRunException e) {
            if (beforeRoom(e.code())) {
                return new RuntimeProbe.Outcome(find,
                    new RuntimeProbe.Step(false, e.getMessage()),
                    new RuntimeProbe.Step(false, "前一步没过，没测"), null);
            }
            return new RuntimeProbe.Outcome(find,
                new RuntimeProbe.Step(true, "沙箱服务能按固定镜像起房"),
                new RuntimeProbe.Step(false, e.getMessage()), null);
        } catch (RuntimeException e) {
            return new RuntimeProbe.Outcome(find,
                new RuntimeProbe.Step(true, "沙箱服务能按固定镜像起房"),
                new RuntimeProbe.Step(false, "测试沙箱没跑通：" + human(e)), null);
        } finally {
            deleteTree(probeDir);
        }
    }

    @Override
    public RuntimeProbe.Step probeBeforeUse() {
        try {
            SandboxRunner.Ping ping = client.pingQuick(Duration.ofSeconds(3));
            if (ping.ready()) {
                return new RuntimeProbe.Step(true, "已连上沙箱服务（OpenSandbox）");
            }
            return new RuntimeProbe.Step(false, ping.detail());
        } catch (RuntimeException e) {
            log.debug("[sandbox] 用前探活失败: {}", e.toString());
            return new RuntimeProbe.Step(false, "连不上沙箱服务（OpenSandbox）：" + human(e));
        }
    }

    /** 第 3 步没过的原话是不是「映射」的错（见 {@link #MAPPING_FAULT_MARKS}）；没过的话为空＝不算 */
    public static boolean isMappingFault(String stepThreeDetail) {
        if (stepThreeDetail == null || stepThreeDetail.isBlank()) {
            return false;
        }
        for (String mark : MAPPING_FAULT_MARKS) {
            if (stepThreeDetail.contains(mark)) {
                return true;
            }
        }
        return false;
    }

    /** 这些码＝房还没起来（或配置就不全）：算第 2 步没过；其余（跑挂了、文件没回来）算第 3 步 */
    private static boolean beforeRoom(String code) {
        return switch (code) {
            case "NOT_CONFIGURED", "IMAGE_NOT_PINNED", "HOST_WORKSPACE_UNSET", "HOST_PATH",
                 "HOST_PATH_NOT_ALLOWED", "IMAGE_MISSING", "UNAUTHORIZED", "UNREACHABLE",
                 "CREATE_FAILED" -> true;
            default -> false;
        };
    }

    private static boolean isUnreachable(String detail) {
        return detail != null && (detail.contains("连不上沙箱服务") || detail.contains("地址解析不出来")
            || detail.contains("连接被拒绝") || detail.contains("没回话"));
    }

    private static RuntimeProbe.Outcome firstStepFailed(String detail) {
        RuntimeProbe.Step failed = new RuntimeProbe.Step(false, detail);
        RuntimeProbe.Step skipped = new RuntimeProbe.Step(false, "前一步没过，没测");
        return new RuntimeProbe.Outcome(failed, skipped, skipped, null);
    }

    /** 体检小房间的任务号：12 位小写十六进制 */
    private static String hex12() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private static String human(Exception e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : (b == null ? "" : b);
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        String t = s.trim();
        if (t.isEmpty()) {
            return "";
        }
        int i = t.indexOf('\n');
        return (i < 0 ? t : t.substring(0, i)).trim();
    }

    /** 测试目录用完即删（只删自己建的那一个；删不掉也不炸体检） */
    private static void deleteTree(Path root) {
        if (root == null) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 留给工作区清理
                }
            });
        } catch (IOException ignored) {
            // 同上
        }
    }
}

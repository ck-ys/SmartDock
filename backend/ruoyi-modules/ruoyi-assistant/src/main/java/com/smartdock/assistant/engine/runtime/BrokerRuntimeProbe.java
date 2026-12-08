package com.smartdock.assistant.engine.runtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import javax.net.ssl.SSLHandshakeException;

/**
 * broker 路线的三步体检（运行环境与工具链板 R2-1，2026-12-08）：
 * ① 叫得到运行代理（broker）吗（ping，5 秒）→ ② broker 那边连得上 Docker 吗（ping 报的版本）→
 * ③ broker 能跑起加固过的测试小房间吗（后端先在 {@code <根>/tmp/probe-<jobId>}/ 里放一个暗号文件，
 * 请 broker 起一个加固过的小房间把它抄一份回来，比对一致才算「文件进得去出得来」；最后删目录）。
 *
 * <p>第 3 步之前先核对根目录：ping 报的 {@code policy.workspaceRoot} 和后端自己看到的会话文件夹根目录
 * 必须是同一个字符串，不是同一个就明说改 broker 的 {@code BROKER_WORKSPACE_ROOT}。</p>
 *
 * <p>量到的现场（ping 的结果、小房间里量到的墙与映射后的路径）留在 {@link #lastPing()} /
 * {@link #lastProbe()}，service 体检完顺手取走放进内存里的「现场情况」（页面两栏与加固清单从这里拿）。
 * 没量过＝null，页面如实写「没测」，不冒充结论。</p>
 */
public final class BrokerRuntimeProbe implements RuntimeChecker {

    private static final Logger log = LoggerFactory.getLogger(BrokerRuntimeProbe.class);

    /** 第 3 步没过、原因是「工具镜像还没构建」时详情里带这句（service 据此给 image 提示） */
    public static final String IMAGE_MISSING_MARK = "工具镜像还没构建";

    /** 第 1 步没过、原因是「broker 在但不认令牌」时详情里带这句（service 据此不给「启动 broker」那套提示） */
    public static final String TOKEN_MARK = "它不认我们这把令牌";

    /** 第 1 步没过、原因是「那个地址上应答的不是 broker」时详情里带这句（同上） */
    public static final String NOT_A_BROKER_MARK = "上应答的不是运行代理";

    /** 第 3 步没过、原因是「运行代理查不到会话文件夹目录在宿主机上的位置（多半是没挂卷）」时详情里带这句（service 据此给「挂一个卷」的提示） */
    public static final String UNMAPPED_MARK = "换算成宿主机路径";

    /**
     * 第 3 步没过的原话里带这些字样的＝错在「会话文件夹怎么挂进小房间」（映射）。只有这一类才把两栏里
     * 「会话目录由 broker 映射」那一行画成 ✗；别的原因（镜像没构建、小房间压根没起来、超时）没验到映射，画 –
     *（主审对账，2026-12-08）。四句都出自本类 {@link #checkSandbox}，改那边的话术要同步改这里
     */
    private static final List<String> MAPPING_FAULT_MARKS = List.of(
        UNMAPPED_MARK, "会话目录没映射成功", "映射对不上", "BROKER_WORKSPACE_ROOT");

    private static final Duration PING_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(30);

    private final RuntimeBrokerClient client;
    /** 后端自己看到的会话文件夹根目录；null＝后端还没配（第 3 步先挂在根目录比对上，明说怎么修） */
    private final Path workspaceRoot;

    private volatile RuntimeBrokerClient.Ping lastPing;
    private volatile RuntimeBrokerClient.Probe lastProbe;
    /** 最近一次体检里 broker 自己应答过（哪怕回的是错误码）：用来分清「它没应答」和「它应答了、但那边 Docker 不通」 */
    private volatile boolean brokerAnswered;

    public BrokerRuntimeProbe(RuntimeBrokerClient client, Path workspaceRoot) {
        this.client = client;
        this.workspaceRoot = workspaceRoot == null ? null : workspaceRoot.toAbsolutePath().normalize();
    }

    /** 最近一次体检 broker 自己应答过没有（没体检过＝false） */
    public boolean brokerAnswered() {
        return brokerAnswered;
    }

    /** 最近一次体检拿到的 ping；没量过＝null */
    public RuntimeBrokerClient.Ping lastPing() {
        return lastPing;
    }

    /** 最近一次体检跑的测试小房间（量到的墙与映射后的路径在这里）；没跑过＝null */
    public RuntimeBrokerClient.Probe lastProbe() {
        return lastProbe;
    }

    @Override
    public RuntimeProbe.Outcome fullCheck() {
        // ① 叫得到 broker 吗
        RuntimeBrokerClient.Ping ping;
        brokerAnswered = false;
        try {
            ping = client.ping(PING_TIMEOUT);
        } catch (RuntimeBrokerClient.BrokerException e) {
            // 能走到这里说明 broker 自己应答了（回的是带错误码的 JSON）：分清「它不认我们的令牌」「它那边 Docker 不通」
            // 「那个地址上根本不是 broker」——一律说成「叫不到」会让管理员去启动一个已经在跑的 broker（主审对账，2026-12-08）
            brokerAnswered = true;
            return brokerAnsweredWithError(e);
        } catch (IOException | RuntimeException e) {
            log.debug("[runtime] 叫不到 broker: {}", e.toString());
            return firstStepFailed("叫不到运行代理（broker，" + client.baseUrl() + "）：" + connectWords(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return firstStepStopped();
        }
        lastPing = ping;
        RuntimeProbe.Step find = new RuntimeProbe.Step(true, "叫到了运行代理（broker）");

        // ② broker 那边连得上 Docker 吗（ping 是它在自己机器上量的一手）
        String version = ping.dockerVersion();
        if (version == null || version.isBlank()) {
            return new RuntimeProbe.Outcome(find,
                new RuntimeProbe.Step(false, "运行代理在，但它那边连不上 Docker：它没报上 Docker 的版本"),
                new RuntimeProbe.Step(false, "前一步没过，没测"), null);
        }
        RuntimeProbe.Step daemon = new RuntimeProbe.Step(true, "运行代理那边连得上 Docker（" + version + "）");

        // ③ broker 能跑起加固过的测试小房间吗
        return new RuntimeProbe.Outcome(find, daemon, checkSandbox(ping), null);
    }

    /**
     * broker 应答了、但带的是错误码：按码分到第 1 步还是第 2 步。
     * 「它那边 Docker 不通」＝broker 是好的，第 1 步过、第 2 步没过；其余几种都是第 1 步没过，话术各说各的。
     */
    private RuntimeProbe.Outcome brokerAnsweredWithError(RuntimeBrokerClient.BrokerException e) {
        String code = e.code();
        if (RuntimeBrokerClient.CODE_DOCKER_ERROR.equals(code)) {
            return new RuntimeProbe.Outcome(new RuntimeProbe.Step(true, "叫到了运行代理（broker）"),
                new RuntimeProbe.Step(false, "运行代理在，但它那边连不上 Docker（看 broker 容器有没有挂"
                    + " /var/run/docker.sock、宿主机的 Docker 在不在跑）：" + humanOf(e)),
                new RuntimeProbe.Step(false, "前一步没过，没测"), null);
        }
        if (RuntimeBrokerClient.CODE_UNAUTHORIZED.equals(code)) {
            return firstStepFailed("叫到了运行代理（broker，" + client.baseUrl() + "），但" + TOKEN_MARK + "：" + humanOf(e)
                + "。检查后端的 SMARTDOCK_RUNTIME_BROKER_TOKEN 和 broker 的 SMARTDOCK_BROKER_TOKEN 是不是同一把");
        }
        if (RuntimeBrokerClient.CODE_BAD_REPLY.equals(code)) {
            return firstStepFailed(client.baseUrl() + " " + NOT_A_BROKER_MARK + "（broker，HTTP " + e.httpStatus()
                + "）。核对 assistant.runtime.broker-url 填的地址和端口");
        }
        return firstStepFailed("运行代理（broker，" + client.baseUrl() + "）拒绝了探活：" + humanOf(e));
    }

    /** 用前探活：ping 3 秒，只有 broker 说 ready 才算过（话术沿用今天的两句，把 Docker 换成 broker） */
    @Override
    public RuntimeProbe.Step probeBeforeUse() {
        try {
            RuntimeBrokerClient.Ping ping = client.pingQuick(Duration.ofSeconds(3));
            if (ping.ready()) {
                return new RuntimeProbe.Step(true, "已连上运行代理（broker）");
            }
            return new RuntimeProbe.Step(false, "连不上运行代理（broker）："
                + (ping.imagePresent() ? "它那边连不上 Docker" : "工具镜像还没构建（" + ping.imageRef() + "）"));
        } catch (RuntimeBrokerClient.BrokerException e) {
            if (RuntimeBrokerClient.CODE_DOCKER_ERROR.equals(e.code())) {
                return new RuntimeProbe.Step(false, "运行代理在，但它那边连不上 Docker：" + humanOf(e));
            }
            if (RuntimeBrokerClient.CODE_UNAUTHORIZED.equals(e.code())) {
                return new RuntimeProbe.Step(false, "运行代理（broker）不认我们这把令牌：" + humanOf(e));
            }
            return new RuntimeProbe.Step(false, "运行代理（broker）拒绝了这次探活：" + humanOf(e));
        } catch (HttpTimeoutException e) {
            return new RuntimeProbe.Step(false, "连接运行代理（broker）超时（3 秒内没响应）");
        } catch (IOException | RuntimeException e) {
            log.debug("[runtime] 用前探活没叫到 broker: {}", e.toString());
            return new RuntimeProbe.Step(false, "连不上运行代理（broker）：" + connectWords(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return RuntimeProbe.Step.stopped();
        }
    }

    // ------------------------------------------------------------------
    // 第 3 步：先对根目录，再放暗号文件、请 broker 抄回来比对
    // ------------------------------------------------------------------

    private RuntimeProbe.Step checkSandbox(RuntimeBrokerClient.Ping ping) {
        String brokerRoot = ping.workspaceRoot();
        if (workspaceRoot == null || !sameRoot(brokerRoot, workspaceRoot.toString())) {
            return new RuntimeProbe.Step(false, "运行代理配置的会话文件夹根目录（" + orUnset(brokerRoot)
                + "）和后端看到的（" + orUnset(workspaceRoot == null ? null : workspaceRoot.toString())
                + "）不是同一个；请把 broker 的 BROKER_WORKSPACE_ROOT 改成后端看到的这个");
        }
        String jobId = hex12();
        Path probeDir = workspaceRoot.resolve("tmp").resolve("probe-" + jobId);
        String secret = "probe-" + UUID.randomUUID();
        try {
            Files.createDirectories(probeDir);
            Path canary = probeDir.resolve("from-backend.txt");
            Files.writeString(canary, secret, StandardCharsets.UTF_8);
            // 小房间里的用户是 65534，要读得到这个文件：显式给「别人可读」，不赌宿主机的 umask（umask 077 时默认是 600，小房间读不到）
            allowOthersToRead(canary);
            allowOthersToWrite(probeDir);
        } catch (IOException e) {
            return new RuntimeProbe.Step(false, "测试用的临时目录没建出来（" + workspaceRoot + "）：" + humanOf(e));
        }
        try {
            RuntimeBrokerClient.Probe r = client.probe(probeDir, jobId, PROBE_TIMEOUT);
            lastProbe = r;
            if (!r.mountOk() || r.exitCode() == null || r.exitCode() != 0) {
                String words = firstNonBlank(firstLine(r.stderr()), firstLine(r.stdout()));
                return new RuntimeProbe.Step(false, "小房间起来了，但会话目录没映射成功"
                    + (words.isEmpty() ? "" : "：" + words));
            }
            Path answer = probeDir.resolve("answer.txt");
            String back = Files.exists(answer) ? Files.readString(answer, StandardCharsets.UTF_8).trim() : "";
            if (!secret.equals(back)) {
                return new RuntimeProbe.Step(false, "小房间起来了，但文件没原样回来（目录映射对不上）");
            }
            long mb = r.facts() != null && r.facts().memoryMaxBytes() != null
                ? Math.round(r.facts().memoryMaxBytes() / 1048576.0) : 768;
            return new RuntimeProbe.Step(true,
                "加固后的小房间跑通了（断网、非 root、" + mb + " MB，用完即删），文件进得去出得来");
        } catch (RuntimeBrokerClient.BrokerException e) {
            if (RuntimeBrokerClient.CODE_IMAGE_MISSING.equals(e.code())) {
                // 给的命令要和页面上「复制这一条」是同一条（IMAGE_BUILD_LINES）：镜像没构建只要构建，不用把 broker 也重启一遍
                return new RuntimeProbe.Step(false, IMAGE_MISSING_MARK + "（" + ping.imageRef()
                    + "）：在服务器的 deploy/ 目录执行 docker compose --profile tools build tools");
            }
            if (RuntimeBrokerClient.CODE_PATH_UNMAPPED.equals(e.code())) {
                // 带上 UNMAPPED_MARK：service 据此给「挂一个卷」那套提示。不带 PATH_MARK——那是本地路线
                // 「宿主机和容器里得是同一个路径」的病；broker 路线自己会换算路径，修法不是一回事（主审对账，2026-12-08）
                return new RuntimeProbe.Step(false,
                    "运行代理没法把后端的会话文件夹目录" + UNMAPPED_MARK + "：" + humanOf(e));
            }
            return new RuntimeProbe.Step(false, "小房间的体检请求被运行代理拒了：" + humanOf(e));
        } catch (HttpTimeoutException e) {
            return new RuntimeProbe.Step(false, "测试小房间 30 秒内没跑完");
        } catch (IOException e) {
            return new RuntimeProbe.Step(false, "小房间的体检请求没送达运行代理：" + connectWords(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return RuntimeProbe.Step.stopped();
        } finally {
            deleteTree(probeDir);
        }
    }

    /** 两边看到的必须是同一个字符串（掐掉结尾的斜杠再比） */
    private static boolean sameRoot(String brokerRoot, String backendRoot) {
        return !normalizedRoot(brokerRoot).isEmpty()
            && normalizedRoot(brokerRoot).equals(normalizedRoot(backendRoot));
    }

    private static String normalizedRoot(String s) {
        String t = s == null ? "" : s.trim();
        while (t.length() > 1 && (t.endsWith("/") || t.endsWith("\\"))) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }

    private static RuntimeProbe.Outcome firstStepFailed(String detail) {
        RuntimeProbe.Step failed = new RuntimeProbe.Step(false, detail);
        RuntimeProbe.Step skipped = new RuntimeProbe.Step(false, "前一步没过，没测");
        return new RuntimeProbe.Outcome(failed, skipped, skipped, null);
    }

    private static RuntimeProbe.Outcome firstStepStopped() {
        RuntimeProbe.Step skipped = new RuntimeProbe.Step(false, "前一步被叫停，没测");
        return new RuntimeProbe.Outcome(RuntimeProbe.Step.stopped(), skipped, skipped, null);
    }

    /** 体检小房间的任务号：12 位小写十六进制（broker 写死的形状） */
    private static String hex12() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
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

    /**
     * 「连不上运行代理」的几种常见毛病翻成人话——管理员照着这句话去修，模型也照着它讲给用户听
     *（以前直接甩 Java 的原话；DNS 认不出域名时更只剩一个类名 UnresolvedAddressException，主审审 W3b，2026-12-08）。
     * 认不出的原样给（异常消息；为空给类名）。
     *
     * <p>先顺着 cause 链找根因：JDK 的 HttpClient 在域名解析失败时，有的平台直接抛 {@link UnresolvedAddressException}，
     * 有的在外面裹一层 {@link ConnectException}——裹着的话只看最外层会说成「连接被拒绝」，把人支去查 broker 起没起，
     * 可它其实好好地在跑。</p>
     */
    public static String connectWords(Exception e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof UnresolvedAddressException || t instanceof UnknownHostException) {
                return "地址解析不出来——域名写错了，或者这台机器的 DNS 认不出它"
                    + "（后端和 broker 都在 docker compose 里的话：看它们是不是在同一个网络）";
            }
        }
        String words;
        if (e instanceof HttpConnectTimeoutException) {
            // JDK 的 HttpClient 在域名解析不出来时，有的平台抛的就是这一种（解析把连接的超时耗光了）：所以把 DNS 也列上
            words = "网络不通——那个地址和端口连不上：域名解析不出来、防火墙挡着，或者地址、端口写错了";
        } else if (e instanceof HttpTimeoutException) {
            words = "对方一直没回话——连是连上了，可它没在规定时间里回";
        } else if (e instanceof ConnectException) {
            words = "连接被拒绝——那个地址和端口上没有服务在听：broker 没起来，或者端口写错了";
        } else if (e instanceof SSLHandshakeException) {
            words = "加密握手失败——地址写成了 https、可那边不是，或者证书不对";
        } else {
            return humanOf(e);
        }
        // 原文留在括号里，会看的人还能对。真 JDK 的 HttpClient 给的 ConnectException 多半没有消息文本，
        // 那时括号里只剩一个类名（ConnectException）——不如不写
        return e.getMessage() == null || e.getMessage().isBlank() ? words : words + "（" + e.getMessage() + "）";
    }

    private static String humanOf(Exception e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }

    private static String orUnset(String s) {
        return s == null || s.isBlank() ? "没配" : s;
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        return b == null ? "" : b;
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

    /** 小房间里的用户是 65534：暗号文件要让别人读得到（Windows 没有 POSIX 权限，忽略） */
    private static void allowOthersToRead(Path file) {
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-rw-r--"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // 没有 POSIX 权限的系统上也不会有这条路（那里跑不了这个）
        }
    }

    /** 小房间里的用户是 65534：目录要让别人也写得进去（Windows 没有 POSIX 权限，忽略） */
    private static void allowOthersToWrite(Path dir) {
        try {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxrwxrwx"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // 没有 POSIX 权限的系统上也不会有这条路（那里跑不了这个）
        }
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

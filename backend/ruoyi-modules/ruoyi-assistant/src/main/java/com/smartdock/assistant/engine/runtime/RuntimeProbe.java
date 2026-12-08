package com.smartdock.assistant.engine.runtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 运行环境（第二道门）的三步体检（写文件总板 v1.2 Q5-1，2026-12-06）。
 *
 * <p>板上原文：点开开关时三步逐项亮灯——① 找得到 docker 命令吗？② 连得上 Docker 服务吗？
 * ③ 能跑起一个加固过的测试小房间吗（不联网、不用 root、内存 512 MB、限时 10 秒、用完即删）？
 * 其中「限时 10 秒」是板上的说法，代码里每一趟的等待上限是 20 秒（见 {@link #checkSandbox()}，它要跑两趟）。
 * 三步全绿才算开。之后每天凌晨复检、每次使用前再探。</p>
 *
 * <p>纯逻辑：真正起进程由 {@link CommandRunner} 注入（生产= {@link ProcessCommandRunner}，
 * 单测=脚本化替身）。不改任何状态、不落库——状态写入在 service。</p>
 */
public final class RuntimeProbe implements RuntimeChecker {

    private static final Logger log = LoggerFactory.getLogger(RuntimeProbe.class);

    /**
     * 一条命令的结果：exit=0 且没超时才算 ok。
     * interrupted＝等它跑完的那根线程被 {@link Thread#interrupt()} 打断过；此时命令已经被执行器杀掉、输出不可用。
     *
     * <p><b>什么会打断它</b>：本仓代码里没有任何一处主动中断这根线程；能打断它的只有进程关停时线程池被关闭这类外部情况
     * （推断，没做运行时取证）和测试。<b>用户点「停止」不算</b>——停止接口调的是框架的 {@code agent.interrupt(...)}，
     * 那只置一个协作式标记，等这一趟工具调用自己返回后才生效：正在等的命令会跑到结束或超时，脚本产出的文件照常交回。
     * （第五轮多审 dspro 复核，2026-12-07：查的是实际在用的 agentscope-core 2.1.0-ckys3 的源码包——
     * 365 个 Java 源文件里 {@code Thread.interrupt()} 一共 6 处，全是「自己把自己的标记还回去」，没有一处打断别的线程。）</p>
     */
    public record CmdResult(boolean ok, String stdout, String stderr, boolean timedOut, boolean interrupted,
                            Integer exitCode) {

        /** 没被打断过的结果（绝大多数调用点只关心前四项）；退出码没有（超时 / 被打断 / 起不来都是 null） */
        public CmdResult(boolean ok, String stdout, String stderr, boolean timedOut) {
            this(ok, stdout, stderr, timedOut, false, null);
        }

        /** 带打断标记的那一种（W3b 以前只有这一种形状，现有调用点原样保留） */
        public CmdResult(boolean ok, String stdout, String stderr, boolean timedOut, boolean interrupted) {
            this(ok, stdout, stderr, timedOut, interrupted, null);
        }

        static CmdResult of(boolean ok, String out, String err, boolean timedOut) {
            return of(ok, out, err, timedOut, null);
        }

        /** 进程正常结束的那一种：带真实退出码（W3b 附录 A.2 ①）——脚本以非 0 失败时，模型要分得清是怎么败的 */
        static CmdResult of(boolean ok, String out, String err, boolean timedOut, Integer exitCode) {
            return new CmdResult(ok, out == null ? "" : out, err == null ? "" : err, timedOut, false, exitCode);
        }

        /** 被打断的那一趟：ok=false、没有输出、带标记（调用方据此去拆容器，不把它当「脚本自己失败了」） */
        static CmdResult waitInterrupted() {
            return new CmdResult(false, "", "执行被中断", false, true, null);
        }
    }

    /** 跑一条命令（argv 已拆好，绝不拼接成 shell 串） */
    public interface CommandRunner {
        CmdResult run(List<String> argv, Duration timeout);
    }

    /** 一步没测完就被打断时说的话：没得出结论——不是 Docker 的错（「被打断」指什么，见 {@link CmdResult} 的注释） */
    public static final String STOPPED_DETAIL = "这一步没测完就被打断了，没得出结论";

    /**
     * 一步的结果：ok ＋ 人话原因（通过时原因也可以是一句「已找到 docker 26.1.0」）。
     * interrupted＝这一步没测完就被打断（第四轮多审 dspro DS-1）：不算通过、也不算没通过——没测完。
     * 调用方据此不落库「不可用」、不关闸：不能让运行环境因为一趟没测完的检测一直关到凌晨复检
     */
    public record Step(boolean ok, String detail, boolean interrupted) {

        public Step(boolean ok, String detail) {
            this(ok, detail, false);
        }

        /** 没测完就被打断的那一步 */
        public static Step stopped() {
            return new Step(false, STOPPED_DETAIL, true);
        }
    }

    /** 三步合起来的结果；hint=没开成时给管理员的那几行（连不上控制通道＝{@link #SOCKET_HINT}；目录对不上＝{@link #pathHint}） */
    public record Outcome(Step find, Step daemon, Step probe, String hint) {

        public boolean allOk() {
            return find.ok() && daemon.ok() && probe.ok();
        }

        /** 三步里有一步没测完就被打断：这次体检没得出结论，不该拿它落库、关闸 */
        public boolean interrupted() {
            return find.interrupted() || daemon.interrupted() || probe.interrupted();
        }
    }

    /**
     * 没有控制通道时要加的那两行——页面上「复制这两行」复制的就是它，方框里也只显示它。
     * 单独给（2026-12-06 自抓）：以前页面把整段 {@link #SOCKET_HINT} 放进方框、按钮也复制它，
     * 管理员粘进编排文件的是 5 行说明文字。缩进照 compose 的层级写死（服务下 4 格、列表项 6 格），粘进去就能用。
     */
    public static final String SOCKET_LINES = "    volumes:\n      - /var/run/docker.sock:/var/run/docker.sock";

    /** Q12 案 2 的整段说明：默认不接控制通道，检测页明说原因 ＋ 给出要加的两行（{@link #SOCKET_LINES} 原样在里面） */
    public static final String SOCKET_HINT =
        "这一步说明后端容器里没有 Docker 的控制通道。在 deploy/docker-compose.yml 的 backend 服务下加两行"
            + "（已有 volumes: 就只加第二行）：\n" + SOCKET_LINES + "\n"
            + "再执行 docker compose up -d。接上 ＝ 后端容器能控制宿主机的 Docker，等于整台机器的最高权限，请自行决定。\n"
            + "没接上之前：只有「跑脚本」用不了，表格 / 文档照常能改。";

    /** 第 3 步没过、原因是「会话文件夹目录在宿主机上不是同一个位置」时，详情里带这句（页面据此给出要加的那一行） */
    public static final String PATH_MARK = "在宿主机上不是同一个位置";

    /**
     * 本仓起的小房间（体检的测试房间、跑脚本的 {@code sd-exec-*}）都带这个 Docker 标签（第三轮多审 B3，2026-12-06）。
     * 回收只认它：不按名字前缀、不按时间范围去扫，别人的容器永远不在名单上
     */
    public static final String SANDBOX_LABEL = "smartdock.sandbox=1";

    /**
     * 小房间起了多久就算「没人管了」：一趟脚本最长 600 秒 ＋ 10 秒收尾；体检自己起的小房间最多等 20 秒
     * （第 3 步两趟，加上前两步一共 55 秒）。超过它还活着的带标签小房间，
     * 只可能是后端被强杀、{@code --rm} 没来得及收尾留下的
     */
    public static final Duration ORPHAN_MAX_AGE = Duration.ofMinutes(15);

    /**
     * 目录对不上时给管理员的话（2026-12-06 自抓，12 机器实测：后端在容器里、挂了 docker.sock、但会话文件夹目录
     * 没在宿主机上映成同一个路径时，小房间看到的是空目录，脚本写的文件落在宿主机上，后端读不到）。
     *
     * @param workspaceBase 后端这边的会话文件夹根目录（compose 那一行冒号右边必须一字不差）；null＝只给形状
     */
    public static String pathHint(Path workspaceBase) {
        String dir = workspaceBase == null ? "<会话文件夹目录>"
            : workspaceBase.toAbsolutePath().normalize().toString();
        return "后端的会话文件夹目录（" + dir + "）" + PATH_MARK + "。小房间是宿主机的 Docker 起的，它只认宿主机上的路径——"
            + "后端放进去的文件小房间看不到，小房间写出来的文件后端也拿不到。请在 deploy/docker-compose.yml 的 backend 服务"
            + " volumes 下加这一行（冒号两边必须一字不差：右边是后端容器里的这个目录，改不了；左边是宿主机上的目录，"
            + "Docker 只认宿主机上的路径，所以也得是它），再执行 docker compose up -d：\n"
            + "    volumes:\n" + pathLines(workspaceBase);
    }

    /**
     * 目录对不上时要加的那一行——页面上「复制这一行」复制的就是它（冒号两边是同一个绝对路径：左边宿主机上的目录，
     * 右边后端容器里的目录，两边都得是它）。6 格缩进＝接在 compose 的 volumes: 列表下面，和 {@link #SOCKET_LINES} 第二行同一个缩进。
     *
     * @param workspaceBase 后端这边的会话文件夹根目录；null＝只给形状
     */
    public static String pathLines(Path workspaceBase) {
        String dir = workspaceBase == null ? "<会话文件夹目录>"
            : workspaceBase.toAbsolutePath().normalize().toString();
        return "      - " + dir + ":" + dir;
    }

    /**
     * broker 路线下「挂一个卷」时要加的那一行——页面「复制这一行」复制的就是它（运行环境与工具链板 R2-1，2026-12-08）。
     * 冒号右边是后端容器里的目录（一字不差）；左边是宿主机上的目录，放哪都行——运行代理从后端容器的挂载表里查这个目录
     * 在宿主机上的位置，自己换算，所以不用像 {@link #pathLines} 那样两边写成同一个路径。
     *
     * @param workspaceBase 后端这边的会话文件夹根目录；null＝只给形状
     */
    public static String volumeLines(Path workspaceBase) {
        return "      - ./data/" + (workspaceBase == null ? "assistant-workspace" : workspaceBase.getFileName())
            + ":" + dirOf(workspaceBase);
    }

    /**
     * broker 路线下「会话文件夹目录没挂在卷上」时给管理员的话（2026-12-08 主审对账）。
     * 以前这里复用了本地路线的 {@link #pathHint}（「两边得是同一个路径」）——broker 路线自己会换算路径，
     * 那句话是错的，等于让管理员去做一件不必要的事。
     *
     * @param workspaceBase 后端这边的会话文件夹根目录；null＝只给形状
     */
    public static String volumeHint(Path workspaceBase) {
        return "后端容器的会话文件夹目录（" + dirOf(workspaceBase) + "）要挂在一个卷上：跑脚本的小房间由宿主机的 Docker 起，"
            + "运行代理（broker）要从后端容器的挂载表里查这个目录在宿主机上的位置——没挂卷就查不到，小房间挂不上；"
            + "而且没挂卷的话，容器一重建文件就丢。请在 deploy/docker-compose.yml 的 backend 服务 volumes 下加这一行"
            + "（冒号右边是后端容器里的这个目录，一字不差；左边是宿主机上的目录，放哪都行，运行代理会自己换算），"
            + "再执行 docker compose up -d：\n    volumes:\n" + volumeLines(workspaceBase);
    }

    private static String dirOf(Path workspaceBase) {
        return workspaceBase == null ? "<会话文件夹目录>"
            : workspaceBase.toAbsolutePath().normalize().toString().replace('\\', '/');
    }

    private final String dockerBin;
    private final String probeImage;
    private final CommandRunner runner;
    /** 会话文件夹根目录（跑脚本的小房间就挂在它的 tmp/ 下）；null＝第 3 步不挂目录、不验文件进出 */
    private final Path workspaceBase;

    public RuntimeProbe(String dockerBin, String probeImage, CommandRunner runner) {
        this(dockerBin, probeImage, runner, null);
    }

    /**
     * @param workspaceBase 会话文件夹根目录。传了，第 3 步就真挂一个它下面的临时目录，验「文件进得去出得来」——
     *                      后端在容器里、宿主机上的 Docker 起小房间时，两边路径一字不差文件才走得通
     */
    public RuntimeProbe(String dockerBin, String probeImage, CommandRunner runner, Path workspaceBase) {
        this.dockerBin = dockerBin == null || dockerBin.isBlank() ? "docker" : dockerBin.trim();
        this.probeImage = probeImage == null || probeImage.isBlank() ? "alpine:3.20" : probeImage.trim();
        this.runner = runner;
        this.workspaceBase = workspaceBase;
    }

    /** ① 找得到 docker 命令吗 */
    public Step findCommand() {
        CmdResult r = runner.run(List.of(dockerBin, "--version"), Duration.ofSeconds(5));
        if (r.interrupted()) {
            return Step.stopped();
        }
        if (r.timedOut()) {
            return new Step(false, "执行 " + dockerBin + " --version 超时（5 秒）");
        }
        if (!r.ok()) {
            return new Step(false, "没找到可用的 docker 命令（" + dockerBin + "）：" + firstLine(r.stderr()));
        }
        String v = firstLine(r.stdout());
        return new Step(true, v.isEmpty() ? "已找到 docker 命令" : "已找到 " + v);
    }

    /** ② 连得上 Docker 服务吗（也是「每次使用前再探」的那一步） */
    public Step checkDaemon() {
        return checkDaemon(Duration.ofSeconds(10));
    }

    /** 用前探活：给短一点的超时，免得一次探活把一轮对话拖住 */
    public Step checkDaemon(Duration timeout) {
        CmdResult r = runner.run(List.of(dockerBin, "info", "--format", "{{.ServerVersion}}"), timeout);
            if (r.interrupted()) {
                // 线程被打断＝没测完，不是 Docker 的错。以前落到下面当成「连不上 Docker 服务」，
                // service 再把它落库成「不可用」、摘掉「跑脚本」——一直关到凌晨复检（第四轮多审 dspro DS-1）
                return Step.stopped();
            }
            if (r.timedOut()) {
                return new Step(false, "连接 Docker 服务超时（" + timeout.toSeconds() + " 秒内没响应）");
            }
        if (!r.ok()) {
            String err = firstLine(r.stderr());
            if (looksLikeNoSocket(err, r.stdout())) {
                return new Step(false, "连不上 Docker 服务：这个进程没有接到 Docker 的控制通道（" + err + "）");
            }
            return new Step(false, "连不上 Docker 服务：" + err);
        }
        String v = firstLine(r.stdout());
        return new Step(true, "已连上 Docker 服务" + (v.isEmpty() ? "" : "（" + v + "）"));
    }

    /**
     * ③ 跑得起加固过的测试小房间吗：断网、非 root、512 MB、限时、用完即删。
     *
     * <p>分两趟。第一趟只看小房间本身起不起得来（{@code echo ok}）。知道会话文件夹根目录时再跑第二趟：
     * <b>真挂一个它下面的临时目录</b>（跑脚本就是这么挂的）——后端先往里放一个暗号文件，小房间把它抄成另一个文件写回来；
     * 抄回来的和放进去的一样，才算「文件进得去出得来」。</p>
     *
     * <p>为什么要第二趟（2026-12-06 自抓，12 机器实测）：后端在容器里、宿主机的 Docker 起小房间时，两边的目录路径
     * 一字不差文件才走得通。对不上时小房间看到的是空目录——以前这一步不挂目录，照样全绿，开关照开，用的时候才静默失效。
     * 挂目录用 {@code --mount} 不用 {@code -v}：源目录在宿主机上不存在时 Docker 直接报错，不会悄悄建一个空目录留在宿主机上。</p>
     */
    public Step checkSandbox() {
        Path probeDir = null;
        try {
            CmdResult bare = runner.run(hardened(List.of(), probeImage, "sh", "-c", "echo ok"), Duration.ofSeconds(20));
            if (bare.interrupted()) {
                return Step.stopped();
            }
            if (bare.timedOut()) {
                return new Step(false, "测试小房间 20 秒内没跑完（镜像拉取太慢或容器起不来）");
            }
            if (!bare.ok()) {
                return new Step(false, "加固后的小房间跑不起来（" + probeImage + "）：" + firstLine(bare.stderr()));
            }
            if (!bare.stdout().toLowerCase(Locale.ROOT).contains("ok")) {
                return new Step(false, "小房间起来了但没输出预期结果（" + probeImage + "）");
            }
            if (workspaceBase == null) {
                return new Step(true, "加固后的小房间跑通了（断网、非 root、512 MB、用完即删）");
            }
            Path base = workspaceBase.toAbsolutePath().normalize();
            probeDir = Files.createDirectories(base.resolve("tmp").resolve("probe-" + UUID.randomUUID().toString().substring(0, 12)));
            String token = "probe-" + UUID.randomUUID();
            Files.writeString(probeDir.resolve("from-backend.txt"), token, StandardCharsets.UTF_8);
            allowOthersToWrite(probeDir);
            CmdResult r = runner.run(hardened(List.of("--mount", "type=bind,src=" + probeDir + ",dst=/work"),
                probeImage, "sh", "-c", "cat /work/from-backend.txt > /work/answer.txt"), Duration.ofSeconds(20));
            if (r.interrupted()) {
                return Step.stopped();
            }
            if (r.timedOut()) {
                return new Step(false, "测试小房间 20 秒内没跑完（镜像拉取太慢或容器起不来）");
            }
            Path answer = probeDir.resolve("answer.txt");
            String back = Files.exists(answer) ? Files.readString(answer, StandardCharsets.UTF_8).trim() : "";
            if (!r.ok() || !token.equals(back)) {
                // 第一趟已经证明小房间本身起得来，这一趟只剩挂目录一件事——没成就是目录对不上
                return new Step(false, "小房间起来了，但后端的会话文件夹目录（" + base + "）" + PATH_MARK
                    + "：后端放进去的文件小房间看不到，小房间写出来的文件后端也拿不到");
            }
            return new Step(true, "加固后的小房间跑通了（断网、非 root、512 MB、用完即删）");
        } catch (IOException e) {
            return new Step(false, "测试用的临时目录没建出来（" + workspaceBase + "）：" + e.getMessage());
        } finally {
            deleteTree(probeDir);
        }
    }

    /**
     * 加固过的 docker run（参数一个不少），extra 插在镜像名前面。
     * 和跑脚本的小房间（{@code RuntimeExecTool}）是同一套：只读根 ＋ /tmp 64 MB 临时盘 ＋ HOME 指到 /tmp——
     * 体检量的就是真跑时的样子（主审审 W3b，2026-12-08：以前体检这边还是可写根）
     */
    private List<String> hardened(List<String> extra, String image, String... command) {
        List<String> argv = new ArrayList<>(List.of(
            dockerBin, "run", "--rm",
            "--label", SANDBOX_LABEL,
            "--network", "none",
            "--user", "65534:65534",
            "--memory", "512m",
            // 内存是硬上限：--memory-swap 与 --memory 相等，小房间没有交换分区可用（与 RuntimeExecTool 一致）
            "--memory-swap", "512m",
            "--cpus", "1",
            "--pids-limit", "128",
            "--cap-drop", "ALL",
            "--security-opt", "no-new-privileges",
            "--read-only",
            "--tmpfs", "/tmp:size=64m,mode=1777,noexec",
            "--env", "HOME=/tmp",
            // 板 v2.3（2026-12-09）：体检房与跑脚本房同一套参数，时区也一起对齐（后端 GMT+8）
            "--env", "TZ=Asia/Shanghai"));
        argv.addAll(extra);
        argv.add(image);
        argv.addAll(List.of(command));
        return argv;
    }

    /** 三步全跑（打开开关 / 每天复检用） */
    public Outcome fullCheck() {
        Step find = findCommand();
        if (!find.ok()) {
            String later = find.interrupted() ? "前一步被叫停，没测" : "没找到 docker 命令，第 2、3 步没测";
            return new Outcome(find, new Step(false, later), new Step(false, later), null);
        }
        Step daemon = checkDaemon();
        if (!daemon.ok()) {
            String hint = looksLikeNoSocket(daemon.detail(), "") ? SOCKET_HINT : null;
            return new Outcome(find, daemon, new Step(false, daemon.interrupted() ? "前一步被叫停，没测" : "Docker 服务连不上，第 3 步没测"), hint);
        }
        Step probe = checkSandbox();
        String hint = !probe.ok() && probe.detail() != null && probe.detail().contains(PATH_MARK)
            ? pathHint(workspaceBase) : null;
        // 收尾顺手回收没人管的小房间。放在三步之后：它是顺带的事，查不出毛病也不能把体检带倒。
        // 这趟是被叫停的就不扫了：线程身上还带着「被打断」的标记，再起命令一进去就又被叫停
        boolean stopped = find.interrupted() || daemon.interrupted() || probe.interrupted();
        int swept = stopped ? 0 : sweepOrphans();
        if (swept > 0) {
            log.info("[runtime] 体检收尾回收了 {} 个没人管的小房间（带标签 {}、起了超过 {} 分钟）", swept, SANDBOX_LABEL,
                ORPHAN_MAX_AGE.toMinutes());
        }
        return new Outcome(find, daemon, probe, hint);
    }

    /**
     * 回收没人管的小房间（第三轮多审 B3，2026-12-06）。
     *
     * <p>病根：跑脚本的小房间靠 {@code --rm} 用完即删，但后端被强杀时（{@code kill -9}、容器被重建）finally 走不到，
     * 正在跑的那一个就留在机器上，占着内存限额一直跑到脚本自己结束（最长 10 分钟；脚本死循环的就一直占着）。
     * 以前没人回收。</p>
     *
     * <p>规矩：① 只认 {@link #SANDBOX_LABEL}；② 起了不到 {@link #ORPHAN_MAX_AGE} 的可能是正在跑的，不动；
     * ③ 查不到它是什么时候起的，也不动——拿不准就不删。Docker 不答、删失败都不抛：它不能影响体检结论。</p>
     *
     * @return 拆掉几个
     */
    public int sweepOrphans() {
        try {
            CmdResult listed = runner.run(
                List.of(dockerBin, "ps", "-aq", "--filter", "label=" + SANDBOX_LABEL), Duration.ofSeconds(10));
            if (!listed.ok()) {
                return 0;
            }
            int removed = 0;
            for (String id : listed.stdout().trim().split("\\s+")) {
                if (!id.matches("[0-9a-f]{6,64}")) {
                    continue;
                }
                CmdResult inspected = runner.run(
                    List.of(dockerBin, "inspect", "-f", "{{.State.StartedAt}}", id), Duration.ofSeconds(5));
                Instant startedAt = startedAtOf(inspected.ok() ? inspected.stdout() : "");
                if (startedAt == null || Duration.between(startedAt, Instant.now()).compareTo(ORPHAN_MAX_AGE) < 0) {
                    continue;
                }
                if (runner.run(List.of(dockerBin, "rm", "-f", id), Duration.ofSeconds(15)).ok()) {
                    removed++;
                }
            }
            return removed;
        } catch (RuntimeException e) {
            log.debug("[runtime] 回收小房间时出错（不影响体检）: {}", e.toString());
            return 0;
        }
    }

    /**
     * Docker 报的启动时间（{@code 2026-12-06T12:34:56.123456789Z}）换成时间。
     * 空的、看不懂的、从来没启动过的（Docker 记成 0001-01-01）都回 null＝调用方不动它
     */
    static Instant startedAtOf(String dockerTime) {
        try {
            Instant t = Instant.parse(dockerTime.trim());
            return t.isBefore(Instant.EPOCH) ? null : t;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** 用前探活：只做第 2 步 */
    public Step probeBeforeUse() {
        return checkDaemon(Duration.ofSeconds(3));
    }

    /** docker 报的是「挂不上源目录」（后端在容器里、会话文件夹目录没在宿主机上映成同一个路径时的原话） */
    public static boolean looksLikeBindSourceMissing(String err) {
        String s = err == null ? "" : err.toLowerCase(Locale.ROOT);
        return s.contains("bind source path does not exist") || s.contains("mount source path");
    }

    private static boolean looksLikeNoSocket(String err, String stdout) {
        String s = ((err == null ? "" : err) + " " + (stdout == null ? "" : stdout)).toLowerCase(Locale.ROOT);
        return s.contains("cannot connect to the docker daemon")
            || s.contains("/var/run/docker.sock")
            || s.contains("docker.sock")
            || s.contains("permission denied while trying to connect");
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
}

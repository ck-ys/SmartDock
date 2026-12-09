package com.smartdock.assistant.engine.runtime;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第 3 步「测试小房间」要真挂一个目录、验「文件进得去出得来」（2026-12-06 自抓，12 机器实测复现）。
 *
 * <p>病根：后端跑在容器里、靠挂进来的 docker.sock 控制宿主机的 Docker 时，它交给宿主机的「小房间目录」是
 * <b>后端容器里</b>的路径，宿主机上没有这个目录——脚本看到的工作目录是空的，写出来的文件落在宿主机上，
 * 后端永远读不到。原来的第 3 步只 {@code echo ok}、不挂目录，所以照样全绿，开关照开，用的时候才静默失效。</p>
 *
 * <p>这一步分两趟：先看小房间本身起不起得来，再真挂目录验文件进出。这里的替身按两种「拓扑」演第二趟：
 * 对得上（宿主机上的目录和后端用的是同一个）＝小房间看得到后端放进来的暗号文件、抄一份写回来；
 * 对不上＝宿主机上没有这个目录，Docker 直接报错。</p>
 */
@Tag("local")
class RuntimeProbeTest {

    /** 小房间里的 /work 在宿主机上到底是哪个目录：true＝就是后端用的那个；false＝宿主机上另有一个空目录 */
    private static final class TopologyRunner implements RuntimeProbe.CommandRunner {
        final List<List<String>> calls = new ArrayList<>();
        final boolean samePlace;
        /** 小房间抄回来的内容写死成别的（null＝照抄） */
        String answerOverride;
        /** 巡检那一步 {@code docker ps} 报回来的小房间（一行一个编号；默认一个都没有） */
        String sandboxRooms = "";
        /** 每个小房间是什么时候起的（Docker 的 StartedAt）；没登记的＝查不到 */
        final Map<String, String> startedAt = new HashMap<>();
        /** 被 {@code docker rm -f} 掉的小房间编号 */
        final List<String> removed = new ArrayList<>();

        TopologyRunner(boolean samePlace) {
            this.samePlace = samePlace;
        }

        @Override
        public RuntimeProbe.CmdResult run(List<String> argv, Duration timeout) {
            calls.add(argv);
            if (argv.size() > 1 && "ps".equals(argv.get(1))) {
                return RuntimeProbe.CmdResult.of(true, sandboxRooms, "", false);
            }
            if (argv.size() > 1 && "inspect".equals(argv.get(1))) {
                String id = argv.get(argv.size() - 1);
                return RuntimeProbe.CmdResult.of(true, startedAt.getOrDefault(id, "") + "\n", "", false);
            }
            if (argv.size() > 1 && "rm".equals(argv.get(1))) {
                String id = argv.get(argv.size() - 1);
                removed.add(id);
                return RuntimeProbe.CmdResult.of(true, id + "\n", "", false);
            }
            if (argv.size() > 1 && "run".equals(argv.get(1))) {
                int i = argv.indexOf("--mount");
                if (i < 0) {
                    // 第一趟：不挂目录，小房间只会说 ok
                    return RuntimeProbe.CmdResult.of(true, "ok\n", "", false);
                }
                // 第二趟：type=bind,src=<后端用的目录>,dst=/work
                String spec = argv.get(i + 1);
                String hostDir = spec.substring("type=bind,src=".length(), spec.indexOf(",dst="));
                if (!samePlace) {
                    // 宿主机上没有这个目录：--mount 直接报错（换成 -v 的话 Docker 会悄悄建一个空目录）
                    return RuntimeProbe.CmdResult.of(false, "",
                        "docker: Error response from daemon: bind source path does not exist: " + hostDir + "\n", false);
                }
                try {
                    String token = Files.readString(Path.of(hostDir).resolve("from-backend.txt"));
                    Files.writeString(Path.of(hostDir).resolve("answer.txt"),
                        answerOverride == null ? token : answerOverride, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
                return RuntimeProbe.CmdResult.of(true, "", "", false);
            }
            if (argv.size() > 1 && "--version".equals(argv.get(1))) {
                return RuntimeProbe.CmdResult.of(true, "Docker version 27.0.0, build deadbeef\n", "", false);
            }
            return RuntimeProbe.CmdResult.of(true, "27.0.0\n", "", false);
        }
    }

    @Test
    void whenTheWorkspaceIsNotAtTheSamePlaceOnTheHostStepThreeGoesRedAndSaysWhatToAdd(@TempDir Path base) throws Exception {
        Files.createDirectories(base.resolve("tmp"));
        TopologyRunner runner = new TopologyRunner(false);
        RuntimeProbe probe = new RuntimeProbe("docker", "alpine:3.20", runner, base);

        RuntimeProbe.Outcome outcome = probe.fullCheck();

        assertTrue(outcome.find().ok() && outcome.daemon().ok(), "前两步是好的：" + outcome);
        assertFalse(outcome.probe().ok(), "目录对不上时第 3 步必须红，不能像以前那样照样全绿：" + outcome.probe());
        assertTrue(outcome.probe().detail().contains(RuntimeProbe.PATH_MARK), outcome.probe().detail());
        assertNotNull(outcome.hint(), "要给出怎么修：" + outcome);
        assertTrue(outcome.hint().contains("deploy/docker-compose.yml"), outcome.hint());
        assertTrue(outcome.hint().contains(base.toAbsolutePath().normalize().toString()),
            "提示里要写清后端这边的目录（compose 那一行冒号右边必须一字不差）：" + outcome.hint());
        // 冒号两边是同一个绝对路径：Docker 只认宿主机上的路径，写成 ./data/…:… 两边不一样，等于没修
        String dir = base.toAbsolutePath().normalize().toString();
        assertTrue(outcome.hint().contains("- " + dir + ":" + dir), outcome.hint());
        try (Stream<Path> left = Files.list(base.resolve("tmp"))) {
            assertEquals(List.of(), left.toList(), "测试目录用完要删，不能在工作区里留垃圾");
        }
    }

    @Test
    void theLinesToPasteAreGivenOnTheirOwnAndTheExplanationCarriesThem(@TempDir Path base) {
        // 页面「复制这两行 / 复制这一行」复制的是单独给的那几行，不是整段说明（2026-12-06 自抓）：
        // 以前按钮复制的是整段说明，管理员粘进编排文件的是 5 行不是配置的句子
        assertEquals("    volumes:\n      - /var/run/docker.sock:/var/run/docker.sock", RuntimeProbe.SOCKET_LINES);
        assertEquals(2, RuntimeProbe.SOCKET_LINES.lines().count());
        // 整段说明一个字没动（2026-12-06 改成「拼上那两行」之前的原文，逐字钉住）
        assertEquals("这一步说明后端容器里没有 Docker 的控制通道。在 deploy/docker-compose.yml 的 backend 服务下加两行"
                + "（已有 volumes: 就只加第二行）：\n    volumes:\n      - /var/run/docker.sock:/var/run/docker.sock\n"
                + "再执行 docker compose up -d。接上 ＝ 后端容器能控制宿主机的 Docker，等于整台机器的最高权限，请自行决定。\n"
                + "没接上之前：只有「跑脚本」用不了，表格 / 文档照常能改。", RuntimeProbe.SOCKET_HINT);
        String dir = base.toAbsolutePath().normalize().toString();
        assertEquals("      - " + dir + ":" + dir, RuntimeProbe.pathLines(base));
        assertEquals(1, RuntimeProbe.pathLines(base).lines().count(), "目录对不上是加一行");
        assertTrue(RuntimeProbe.pathHint(base).endsWith("    volumes:\n" + RuntimeProbe.pathLines(base)));
        assertEquals("      - <会话文件夹目录>:<会话文件夹目录>", RuntimeProbe.pathLines(null), "不给目录时只给形状");
    }

    @Test
    void whenTheWorkspaceIsTheSamePlaceStepThreeIsGreenAfterARealFileRoundTrip(@TempDir Path base) throws Exception {
        TopologyRunner runner = new TopologyRunner(true);
        RuntimeProbe probe = new RuntimeProbe("docker", "alpine:3.20", runner, base);

        RuntimeProbe.Step step = probe.checkSandbox();

        assertTrue(step.ok(), String.valueOf(step));
        assertEquals(2, runner.calls.size(), "两趟：先看小房间起不起得来，再挂目录验文件进出");
        assertFalse(runner.calls.get(0).contains("--mount"), "第一趟不挂目录");
        List<String> argv = runner.calls.get(1);
        int m = argv.indexOf("--mount");
        assertTrue(m > 0, "第二趟要真挂目录：" + argv);
        String spec = argv.get(m + 1);
        assertTrue(spec.startsWith("type=bind,src=") && spec.endsWith(",dst=/work"), spec);
        String hostDir = spec.substring("type=bind,src=".length(), spec.indexOf(",dst="));
        assertTrue(Path.of(hostDir).startsWith(base.toAbsolutePath().normalize().resolve("tmp")),
            "挂的必须是工作区根目录下的临时目录：" + hostDir);
        try (Stream<Path> left = Files.list(base.resolve("tmp"))) {
            assertEquals(List.of(), left.toList(), "测试目录用完要删");
        }
    }

    @Test
    void anAnswerThatIsNotTheTokenWePutInIsNotTrusted(@TempDir Path base) throws Exception {
        TopologyRunner runner = new TopologyRunner(true);
        runner.answerOverride = "probe-someone-else";
        RuntimeProbe probe = new RuntimeProbe("docker", "alpine:3.20", runner, base);

        RuntimeProbe.Step step = probe.checkSandbox();

        assertFalse(step.ok(), "抄回来的不是自己放进去的暗号，就不能算「文件进得去出得来」：" + step);
    }

    @Test
    void withoutAWorkspaceTheOldEchoCheckStillWorks() {
        // 老式三参构造（单测、没有工作区根目录的地方）：不挂目录，只看小房间能不能说 ok——行为不变
        TopologyRunner runner = new TopologyRunner(false);
        RuntimeProbe probe = new RuntimeProbe("docker", "alpine:3.20", runner);

        RuntimeProbe.Outcome outcome = probe.fullCheck();

        assertTrue(outcome.allOk(), String.valueOf(outcome));
        assertNull(outcome.hint());
    }

    @Test
    void aSandboxThatCannotEvenStartIsReportedAsThatNotAsAPathProblem(@TempDir Path base) throws Exception {
        // 镜像拉不下来这类失败：报「跑不起来」，别一律说成目录对不上
        RuntimeProbe.CommandRunner broken = (argv, timeout) -> (argv.size() > 1 && "run".equals(argv.get(1)))
            ? RuntimeProbe.CmdResult.of(false, "", "Unable to find image 'alpine:3.20' locally\n", false)
            : RuntimeProbe.CmdResult.of(true, "27.0.0\n", "", false);
        RuntimeProbe probe = new RuntimeProbe("docker", "alpine:3.20", broken, base);

        RuntimeProbe.Step step = probe.checkSandbox();

        assertFalse(step.ok());
        assertTrue(step.detail().contains("跑不起来"), step.detail());
        assertFalse(step.detail().contains(RuntimeProbe.PATH_MARK), step.detail());
    }

    // ------------------------------------------------------------------
    // 第三轮多审 B3（2026-12-06）：小房间带标签；体检收尾顺手回收没人管的小房间
    // ------------------------------------------------------------------

    /** 体检自己起的小房间也带标签：回收只认这个标签，不按名字、不按时间范围去扫别人的容器 */
    @Test
    void roomsStartedByTheProbeCarryTheLabelToo(@TempDir Path base) {
        TopologyRunner runner = new TopologyRunner(true);

        new RuntimeProbe("docker", "alpine:3.20", runner, base).fullCheck();

        List<List<String>> runs = runner.calls.stream().filter(a -> a.size() > 1 && "run".equals(a.get(1))).toList();
        assertEquals(2, runs.size(), "两趟都要查：" + runner.calls.size());
        for (List<String> argv : runs) {
            int i = argv.indexOf("--label");
            assertTrue(i >= 0, "体检起的小房间也要带标签：" + argv);
            assertEquals("smartdock.sandbox=1", argv.get(i + 1));
        }
    }

    /**
     * 体检起的小房间要和跑脚本的小房间是同一套加固（主审审 W3b，2026-12-08）：跑脚本那边补了只读根 ＋ /tmp 临时盘 ＋ HOME，
     * 体检这边还是可写根——体检量的就不是真跑时的样子，真跑时因为根目录只读出岔子就晚了
     */
    @Test
    void roomsStartedByTheProbeAreHardenedExactlyLikeTheOnesThatRunScripts(@TempDir Path base) {
        TopologyRunner runner = new TopologyRunner(true);

        new RuntimeProbe("docker", "alpine:3.20", runner, base).fullCheck();

        List<List<String>> runs = runner.calls.stream().filter(a -> a.size() > 1 && "run".equals(a.get(1))).toList();
        assertEquals(2, runs.size(), "两趟都要查：" + runner.calls.size());
        for (List<String> argv : runs) {
            assertTrue(argv.contains("--read-only"), "根目录只读（和跑脚本的小房间一字不差）：" + argv);
            int tmpfs = argv.indexOf("--tmpfs");
            assertTrue(tmpfs >= 0 && tmpfs + 1 < argv.size()
                && "/tmp:size=64m,mode=1777,noexec".equals(argv.get(tmpfs + 1)), "/tmp 是 64 MB 的临时盘：" + argv);
            int env = argv.indexOf("--env");
            assertTrue(env >= 0 && env + 1 < argv.size() && "HOME=/tmp".equals(argv.get(env + 1)),
                "HOME 要指到 /tmp（只读根下写不进家目录）：" + argv);
            assertTrue(argv.contains("TZ=Asia/Shanghai"),
                "体检房也要显式拿时区（多审：删掉这条 17 条全绿，等于没测）：" + argv);
        }
    }

    /** 清场线必须永远大于「命令硬上限 ＋ 宽限」——上限以后放宽了，忘了改清场线就在这里红 */
    @Test
    void orphanAgeExceedsMaxCommandLife() {
        assertTrue(RuntimeProbe.ORPHAN_MAX_AGE.getSeconds()
                > com.smartdock.assistant.engine.core.AssistantRuntimeLimits.UPPER + 60,
            "清场线 " + RuntimeProbe.ORPHAN_MAX_AGE + " 必须大于命令上限 "
                + com.smartdock.assistant.engine.core.AssistantRuntimeLimits.UPPER + " 秒");
    }

    /**
     * 4 小时硬上限内的长任务不能被当成孤儿清掉（2026-12-09 多审活体席 P0）：
     * 清场原来是「起了超过 15 分钟就删」，模型把 timeout 调到 1800 秒照样会在第 16 分钟被删，
     * 还以退出码 137 冒充内存超限。清场的年龄必须大于「命令上限 ＋ 宽限」。
     */
    @Test
    void aLongJobIsNotMistakenForAnOrphan(@TempDir Path base) {
        TopologyRunner runner = new TopologyRunner(true);
        runner.sandboxRooms = "aaaa3333bbbb\n";
        runner.startedAt.put("aaaa3333bbbb", Instant.now().minus(Duration.ofHours(3)).toString());

        new RuntimeProbe("docker", "alpine:3.20", runner, base).fullCheck();

        assertEquals(List.of(), runner.removed, "4 小时上限内的任务不能被清场杀掉：" + runner.removed);
    }

    /** 后端被强杀时 finally 没走到，小房间会留在机器上：三步体检的收尾顺手把「起了很久的」拆掉 */
    @Test
    void aFullCheckSweepsRoomsLeftBehindByAKilledBackend(@TempDir Path base) {
        TopologyRunner runner = new TopologyRunner(true);
        runner.sandboxRooms = "aaaa1111bbbb\ncccc2222dddd\n";
        runner.startedAt.put("aaaa1111bbbb", Instant.now().minus(Duration.ofHours(6)).toString());
        runner.startedAt.put("cccc2222dddd", Instant.now().minus(Duration.ofSeconds(30)).toString());

        new RuntimeProbe("docker", "alpine:3.20", runner, base).fullCheck();

        List<List<String>> ps = runner.calls.stream().filter(a -> a.size() > 1 && "ps".equals(a.get(1))).toList();
        assertEquals(1, ps.size(), "体检收尾要巡检一遍：" + runner.calls.size());
        assertTrue(ps.get(0).contains("label=smartdock.sandbox=1"), "只列自己带标签的小房间，别人的容器不在名单上：" + ps.get(0));
        assertEquals(List.of("aaaa1111bbbb"), runner.removed, "六小时前留下的拆掉；半分钟前的可能正在跑，不动：" + runner.removed);
    }

    /** 拿不准的不删：没有带标签的小房间、或者查不到它是什么时候起的 */
    @Test
    void nothingIsRemovedWhenThereIsNothingToSweepOrItsAgeIsUnknown(@TempDir Path base) {
        TopologyRunner runner = new TopologyRunner(true);
        RuntimeProbe probe = new RuntimeProbe("docker", "alpine:3.20", runner, base);

        probe.fullCheck();
        assertEquals(List.of(), runner.removed, "没有带标签的小房间：不查不删");

        runner.sandboxRooms = "dddd4444eeee\n";
        probe.fullCheck();
        assertEquals(List.of(), runner.removed, "查不到它是什么时候起的：不删");

        // 查不到时间的排在前面，后面还跟着一个该拆的：这一个「不动」不等于整趟收工（第四轮多审 glm54 V-2）
        runner.sandboxRooms = "dddd4444eeee\naaaa1111bbbb\n";
        runner.startedAt.put("aaaa1111bbbb", Instant.now().minus(Duration.ofHours(6)).toString());
        probe.fullCheck();
        assertEquals(List.of("aaaa1111bbbb"), runner.removed,
            "查不到时间的那个不动，排在它后面的照常扫——不能碰到它就整趟收工：" + runner.removed);
    }

    // ------------------------------------------------------------------
    // 第四轮多审 dspro DS-1 ＋ dsflash D3：检测被叫停 = 没得出结论，不是 Docker 故障
    //（「被叫停」指等命令的那根线程被 Thread.interrupt() 打断，见 RuntimeProbe.CmdResult 的注释）
    // 第五轮多审 glm54 G1：以前一条测试串着五个位置，第一处断了后面四处的断言就都看不到——
    // 「找命令 / 第 3 步两趟」从没单独红过。这里按位置各拆一条，哪处被改坏就红哪条
    // ------------------------------------------------------------------

    private static final String VERSION_OK = "Docker version 27.0.0\n";
    private static final String DAEMON_OK = "27.0.0\n";

    /** 第 1、2 步都过，只把某一处换成「被叫停」 */
    private static RuntimeProbe.CommandRunner stoppedOnly(java.util.function.Predicate<List<String>> where) {
        return (argv, timeout) -> {
            if (argv.size() > 1 && where.test(argv)) {
                return RuntimeProbe.CmdResult.waitInterrupted();
            }
            if (argv.size() > 1 && "run".equals(argv.get(1))) {
                return RuntimeProbe.CmdResult.of(true, "ok\n", "", false);
            }
            return RuntimeProbe.CmdResult.of(true, "--version".equals(argv.get(1)) ? VERSION_OK : DAEMON_OK, "", false);
        };
    }

    /**
     * 用前探活（只做第 2 步，3 秒档）那一趟线程被叫停：执行器回的结果带「被打断」标记，这一步得明说「没得出结论」，
     * 不能说成「连不上 Docker 服务」——service 据此才不会落库「不可用」、关闸。
     * 修以前：被叫停的那一趟落到底下当成超时，运行环境被记成不可用、摘掉「跑脚本」，一直关到凌晨复检
     */
    @Test
    void aStoppedPreUseCheckSaysItWasStoppedNotThatDockerIsDown(@TempDir Path base) {
        RuntimeProbe.CommandRunner stopped = (argv, timeout) -> RuntimeProbe.CmdResult.waitInterrupted();
        RuntimeProbe probe = new RuntimeProbe("docker", "alpine:3.20", stopped, base);

        RuntimeProbe.Step daemon = probe.checkDaemon(Duration.ofSeconds(3));
        assertFalse(daemon.ok(), "被叫停的这一趟不算通过");
        assertTrue(daemon.interrupted(), "用前探活被叫停：要带「被叫停」的标记：" + daemon);
        assertFalse(daemon.detail().contains("连不上 Docker 服务"), "被叫停不是 Docker 的错：" + daemon.detail());

        RuntimeProbe.Step room = probe.checkSandbox();
        assertTrue(room.interrupted(), "第 3 步直接调时被叫停：" + room);
        assertFalse(room.detail().contains("跑不起来"), room.detail());
    }

    /** 第 1 步「找 docker 命令」被叫停：明说没测完，不能说成「没找到 docker 命令」，也不给「没有控制通道」的修法 */
    @Test
    void aStoppedFindCommandIsReportedAsStopped(@TempDir Path base) {
        RuntimeProbe.CommandRunner stopped = (argv, timeout) -> RuntimeProbe.CmdResult.waitInterrupted();

        RuntimeProbe.Outcome outcome = new RuntimeProbe("docker", "alpine:3.20", stopped, base).fullCheck();

        assertTrue(outcome.interrupted() && outcome.find().interrupted(), "第一步就被叫停：" + outcome);
        assertFalse(outcome.find().detail().contains("没找到可用的 docker 命令"), outcome.find().detail());
        assertNull(outcome.hint(), "被叫停不该给出「没有控制通道」的修法");
    }

    /** 第 2 步「连 Docker 服务」被叫停：明说没测完，不能说成「连不上 Docker 服务」 */
    @Test
    void aStoppedDaemonCheckIsReportedAsStopped(@TempDir Path base) {
        // 只有 --version 过；其后第一条命令（docker info）就被叫停
        RuntimeProbe.CommandRunner stoppedAtDaemon = stoppedOnly(a -> !"--version".equals(a.get(1)) && !"run".equals(a.get(1)));

        RuntimeProbe.Outcome outcome = new RuntimeProbe("docker", "alpine:3.20", stoppedAtDaemon, base).fullCheck();

        assertTrue(outcome.interrupted() && outcome.daemon().interrupted(), "第 2 步被叫停：" + outcome.daemon());
        assertFalse(outcome.daemon().detail().contains("连不上 Docker 服务"), outcome.daemon().detail());
        assertNull(outcome.hint(), "被叫停不该给出「没有控制通道」的修法");
    }

    /** 第 3 步第一趟（小房间起不起得来）被叫停：明说没测完，不能说成「小房间跑不起来」 */
    @Test
    void aStoppedRoomCheckIsReportedAsStopped(@TempDir Path base) {
        RuntimeProbe.CommandRunner stoppedAtRoom = stoppedOnly(a -> "run".equals(a.get(1)));

        RuntimeProbe.Outcome outcome = new RuntimeProbe("docker", "alpine:3.20", stoppedAtRoom, base).fullCheck();

        assertTrue(outcome.interrupted() && outcome.probe().interrupted(), "第 3 步被叫停：" + outcome.probe());
        assertFalse(outcome.probe().detail().contains("跑不起来"), outcome.probe().detail());
        assertNull(outcome.hint(), "被叫停不是目录对不上");
    }

    /** 第 3 步第二趟（真挂目录验文件进出那一趟）被叫停：同样明说没测完，不能说成目录对不上 */
    @Test
    void aStoppedSecondTripIsReportedAsStoppedNotAsAMountProblem(@TempDir Path base) {
        RuntimeProbe.CommandRunner stoppedOnTheSecondTrip = stoppedOnly(a -> a.contains("--mount"));

        RuntimeProbe.Outcome outcome = new RuntimeProbe("docker", "alpine:3.20", stoppedOnTheSecondTrip, base).fullCheck();

        assertTrue(outcome.interrupted() && outcome.probe().interrupted(), "挂目录那一趟被叫停：" + outcome.probe());
        assertFalse(outcome.probe().detail().contains(RuntimeProbe.PATH_MARK), outcome.probe().detail());
        assertNull(outcome.hint(), "被叫停不该给出「目录对不上」的修法");
    }

    /**
     * 第五轮多审 glm54 G2：「这趟被叫停就不巡检了」以前没有能变红的测试（把那行判断去掉，回出来的结果一个字不差）。
     * 线程身上还带着「被打断」的标记，再起一条命令一进去就又被打断——白起一趟。所以被叫停后不许再发任何命令，
     * 哪怕机器上正躺着一个该拆的小房间
     */
    @Test
    void aStoppedCheckDoesNotStartTheSweepOnItsWayOut(@TempDir Path base) {
        List<List<String>> calls = new ArrayList<>();
        RuntimeProbe.CommandRunner stoppedOnTheSecondTrip = (argv, timeout) -> {
            calls.add(argv);
            if (argv.size() > 1 && "ps".equals(argv.get(1))) {
                return RuntimeProbe.CmdResult.of(true, "aaaa1111bbbb\n", "", false);
            }
            if (argv.size() > 1 && "run".equals(argv.get(1))) {
                return argv.contains("--mount") ? RuntimeProbe.CmdResult.waitInterrupted()
                    : RuntimeProbe.CmdResult.of(true, "ok\n", "", false);
            }
            return RuntimeProbe.CmdResult.of(true, "--version".equals(argv.get(1)) ? VERSION_OK : DAEMON_OK, "", false);
        };

        RuntimeProbe.Outcome outcome = new RuntimeProbe("docker", "alpine:3.20", stoppedOnTheSecondTrip, base).fullCheck();

        assertTrue(outcome.interrupted(), "这一趟是被叫停的：" + outcome);
        assertEquals(List.of(), calls.stream().filter(a -> a.size() > 1 && "ps".equals(a.get(1))).toList(),
            "被叫停的这一趟不许再巡检（再起命令一进去就又被打断）：" + calls.size());
    }
}

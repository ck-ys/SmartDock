package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.engine.core.AssistantActionLedgerHook;
import com.smartdock.assistant.engine.core.AssistantRuntimeLimits;
import com.smartdock.assistant.engine.runtime.CommandScreening;
import com.smartdock.assistant.engine.runtime.RuntimeConfig;
import com.smartdock.assistant.engine.runtime.RuntimeProbe;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionDecision;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 跑脚本工具（写文件总板 v1.2 Q14-1 / STEP 6 / 验收 A30–A31、B6–B7，2026-12-06）。
 *
 * <p>不真起 Docker：命令执行用脚本化替身。覆盖四件事：</p>
 * <ul>
 *   <li>危险 / 白名单外的命令在确认卡之前 DENY，且账本记了一笔；</li>
 *   <li>安全命令返回 ASK；</li>
 *   <li>加固参数一个不少（断网 / 非 root / 限内存 / 去能力 / 禁提权 / 用完即删）；</li>
 *   <li>结果文件交回会话文件夹；上传的原件不被写回；用前探活失败这一趟不跑。</li>
 * </ul>
 */
@Tag("local")
class RuntimeExecToolTest {

    private Path base;

    @AfterEach
    void clean() throws Exception {
        // 看门狗的上限是全局静态：谁改小了，走之前必须放回缺省 1 GB，别把别的测试带歪
        RuntimeConfig.publishDiskLimitForTest(1024L * 1024 * 1024);
        // 三层时钟的前台等待也是全局静态：测试里缩到 1 秒的，走之前放回 120 秒
        RuntimeConfig.publishForegroundForTest(120);
        if (base != null && Files.exists(base)) {
            try (var walk = Files.walk(base)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                        // 测试清理
                    }
                });
            }
        }
    }

    private WorkspaceStore store() throws Exception {
        base = Files.createTempDirectory("exec-test-");
        return new WorkspaceStore(base, "000000", 7L, "thread-exec");
    }

    private static final class FakePort implements AssistantActionLedgerHook.Port {
        final List<String> opened = new ArrayList<>();
        final List<Boolean> finished = new ArrayList<>();

        @Override
        public Long open(String tenantId, Long userId, String runId, String threadId, String toolName,
                         String argsJson, String idempotencyKey, String releaseMode) {
            opened.add(toolName + "|" + argsJson);
            return 1L;
        }

        @Override
        public void finish(Long rowId, boolean ok, String summary, Long refId) {
            finished.add(ok);
        }
    }

    private static final class FakeRunner implements RuntimeProbe.CommandRunner {
        final List<List<String>> calls = new ArrayList<>();
        /** 每一次被调用时，调用线程身上有没有带着「被打断」的标记（和 calls 一一对应） */
        final List<Boolean> interruptedAtCall = new ArrayList<>();
        final Deque<RuntimeProbe.CmdResult> results = new ArrayDeque<>();
        java.util.function.Consumer<Path> onDockerRun;

        FakeRunner then(boolean ok, String out, String err, boolean timedOut) {
            results.add(new RuntimeProbe.CmdResult(ok, out, err, timedOut));
            return this;
        }

        @Override
        public RuntimeProbe.CmdResult run(List<String> argv, Duration timeout) {
            calls.add(argv);
            interruptedAtCall.add(Thread.currentThread().isInterrupted());
            if (argv.size() > 2 && "run".equals(argv.get(1))) {
                if (onDockerRun != null) {
                    onDockerRun.accept(hostMount(argv));
                }
            }
            RuntimeProbe.CmdResult r = results.poll();
            return r == null ? new RuntimeProbe.CmdResult(false, "", "没摆结果", false) : r;
        }

        private static Path hostMount(List<String> argv) {
            int i = argv.indexOf("--mount");
            if (i < 0) {
                throw new IllegalStateException("docker run 没有 --mount");
            }
            // type=bind,src=<后端这边的目录>,dst=/work
            String spec = argv.get(i + 1);
            return Path.of(spec.substring("type=bind,src=".length(), spec.indexOf(",dst=")));
        }
    }

    /** runner 既收现成的替身，也收一行 lambda（比如「一跑就抛」的那种） */
    private RuntimeExecTool tool(WorkspaceStore store, AssistantActionLedgerHook hook,
                                 RuntimeProbe.CommandRunner runner, boolean probeOk) {
        return tool(store, hook, runner, () -> new RuntimeProbe.Step(probeOk,
            probeOk ? "通过" : "连接 Docker 服务超时（3 秒内没响应）"));
    }

    /** 用前探活也收一行 lambda：要演「探活那一趟被叫停」时用（第五轮多审 glm54） */
    private RuntimeExecTool tool(WorkspaceStore store, AssistantActionLedgerHook hook,
                                 RuntimeProbe.CommandRunner runner, java.util.function.Supplier<RuntimeProbe.Step> probe) {
        return new RuntimeExecTool(store, hook, "thread-exec",
            new AssistantRuntimeLimits.Limits(Duration.ofSeconds(60), "python:3.12-slim"),
            runner, probe, "docker");
    }

    @Test
    void dangerousCommandIsDeniedBeforeTheCardAndLedgerRecordsIt() throws Exception {
        WorkspaceStore store = store();
        FakePort port = new FakePort();
        RuntimeExecTool t = tool(store, new AssistantActionLedgerHook(port, "000000", 7L, "thread-exec", null),
            new FakeRunner(), true);

        PermissionDecision d = t.checkPermissions(Map.of("command", "rm -rf /"),
            PermissionContextState.builder().build()).block();

        assertEquals(PermissionBehavior.DENY, d.getBehavior(), "A30：危险命令在确认卡出现之前就被拒绝");
        assertTrue(d.getMessage().contains("危险命令"));
        assertEquals(1, port.opened.size(), "动作账本记一笔");
        assertEquals(List.of(false), port.finished);
    }

    @Test
    void commandOutsideWhitelistIsDenied() throws Exception {
        WorkspaceStore store = store();
        RuntimeExecTool t = tool(store, null, new FakeRunner(), true);

        PermissionDecision d = t.checkPermissions(Map.of("command", "curl https://example.com"),
            PermissionContextState.builder().build()).block();

        assertEquals(PermissionBehavior.DENY, d.getBehavior(), "A31：不在白名单直接拒绝、不问用户");
        assertTrue(d.getMessage().contains("不在白名单"));
    }

    @Test
    void safeCommandAsks() throws Exception {
        WorkspaceStore store = store();
        RuntimeExecTool t = tool(store, null, new FakeRunner(), true);

        PermissionDecision d = t.checkPermissions(Map.of("command", "python3 -c \"print(1)\""),
            PermissionContextState.builder().build()).block();

        assertEquals(PermissionBehavior.ASK, d.getBehavior(), "Q14 第三层：安全命令才走到确认卡");
    }

    @Test
    void hardenedDockerRunAndResultComesBack() throws Exception {
        WorkspaceStore store = store();
        FakePort port = new FakePort();
        FakeRunner runner = new FakeRunner().then(true, "done\n", "", false);
        runner.onDockerRun = dir -> {
            try {
                Files.writeString(dir.resolve("result.csv"), "a,b\n1,2\n", StandardCharsets.UTF_8);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };
        RuntimeExecTool t = tool(store, new AssistantActionLedgerHook(port, "000000", 7L, "thread-exec", null),
            runner, true);

        String json = t.run(Map.of("command", "python3 script.py"));

        assertTrue(json.contains("\"ok\":true"), json);
        assertTrue(json.contains("result.csv"), "B6：结果文件回到会话文件夹：" + json);
        assertTrue(Files.isRegularFile(store.sessionDir().resolve("result.csv")), "会话文件夹里真的有这个文件");
        List<String> argv = runner.calls.get(0);
        assertTrue(argv.contains("--rm"));
        assertTrue(argv.contains("none") && argv.contains("--network"), "断网");
        assertTrue(argv.contains("--user") && argv.contains("65534:65534"), "非 root（B7）");
        assertTrue(argv.contains("--memory") && argv.contains("512m"), "限内存");
        // 内存上限是硬的：--memory-swap 必须紧跟在 --memory 后面、值相同。只写 --memory 时 Docker 默认还给等量的
        // 交换分区（512 MB 的房间实际能用 1024 MB）；主审 2026-12-08 在 12 上实测沙箱那边中招，本地路线同一处一起补
        int memAt = argv.indexOf("--memory");
        assertTrue(memAt >= 0 && "--memory-swap".equals(argv.get(memAt + 2))
            && argv.get(memAt + 1).equals(argv.get(memAt + 3)), "内存硬上限（不给交换分区）：" + argv);
        assertTrue(argv.contains("--cpus") && argv.contains("1"));
        assertTrue(argv.contains("--pids-limit") && argv.contains("128"));
        assertTrue(argv.contains("--cap-drop") && argv.contains("ALL"), "去能力");
        assertTrue(argv.contains("--security-opt") && argv.contains("no-new-privileges"), "禁提权");
        assertTrue(argv.contains("--workdir") && argv.contains("/work"));
        assertTrue(argv.contains("python:3.12-slim"));
        assertEquals("python3 script.py", argv.get(argv.size() - 1), "脚本原文原样进 argv");
        assertEquals(1, port.opened.size());
        assertTrue(port.finished.get(0));
    }

    @Test
    void originalUploadIsNeverWrittenBack() throws Exception {
        WorkspaceStore store = store();
        store.writeBytes("费用.csv", "amount\n100\n".getBytes(StandardCharsets.UTF_8), true);
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        runner.onDockerRun = dir -> {
            try {
                // 脚本改的是副本：原件不能被写回
                Files.writeString(dir.resolve("费用.csv"), "amount\n999\n", StandardCharsets.UTF_8);
                Files.writeString(dir.resolve("新表.csv"), "x\n1\n", StandardCharsets.UTF_8);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };
        RuntimeExecTool t = tool(store, null, runner, true);

        String json = t.run(Map.of("command", "python3 script.py"));

        assertEquals("amount\n100\n", Files.readString(store.sessionDir().resolve("费用.csv")),
            "上传的原件逐字节不变（Q1-2）");
        assertTrue(json.contains("费用.csv"), "要明说原件没被写回：" + json);
        assertTrue(Files.isRegularFile(store.sessionDir().resolve("新表.csv")));
    }

    @Test
    void probeFailureMeansThisRunDidNotHappen() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner();
        RuntimeExecTool t = tool(store, null, runner, false);

        String json = t.run(Map.of("command", "python3 script.py"));

        assertTrue(json.contains("\"ok\":false"));
        assertTrue(json.contains("这一趟没跑，文件没改"), json);
        assertTrue(runner.calls.isEmpty(), "探活没过就不许起容器（B9）");
    }

    @Test
    void timeoutKillsTheContainerAndSaysSo() throws Exception {
        WorkspaceStore store = store();
        FakePort port = new FakePort();
        FakeRunner runner = new FakeRunner().then(false, "", "", true);
        RuntimeExecTool t = tool(store, new AssistantActionLedgerHook(port, "000000", 7L, "thread-exec", null),
            runner, true);

        String json = t.run(Map.of("command", "python3 script.py", "timeout", 5));

        assertTrue(json.contains("\"timedOut\":true"), json);
        assertTrue(json.contains("到限时"), json);
        assertEquals(2, runner.calls.size(), "超时要强拆容器（docker rm -f）");
        assertEquals("rm", runner.calls.get(1).get(1));
        assertEquals(List.of(false), port.finished);
    }

    @Test
    void busyWhenTwoAlreadyRun() throws Exception {
        // 信号量是全局的：占满两个后第三次直接 BUSY（不发容器）
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "", "", false).then(true, "", "", false);
        RuntimeExecTool t = tool(store, null, runner, true);
        java.util.concurrent.Semaphore slots = slotsOf(t);
        slots.acquire(2);
        try {
            String json = t.run(Map.of("command", "ls"));
            assertTrue(json.contains("BUSY"), json);
            assertTrue(runner.calls.isEmpty());
        } finally {
            slots.release(2);
        }
    }

    private static java.util.concurrent.Semaphore slotsOf(RuntimeExecTool t) throws Exception {
        var f = RuntimeExecTool.class.getDeclaredField("SLOTS");
        f.setAccessible(true);
        return (java.util.concurrent.Semaphore) f.get(null);
    }

    @Test
    void truncatedOutputIsSaidNotSilentlyCut() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "x".repeat(20 * 1024), "", false);
        RuntimeExecTool t = tool(store, null, runner, true);

        String json = t.run(Map.of("command", "cat big.txt"));

        assertTrue(json.contains("输出太长，已截断"), json);
        assertFalse(json.contains("x".repeat(17 * 1024)), "超过 16KB 的尾巴应被截掉");
    }

    /**
     * 小房间里建出来的符号链接不交回（第二轮多审 glm54 P0-1，2026-12-06）。
     *
     * <p>交回文件时原来用 {@code Files.isRegularFile} 判断、{@code Files.readAllBytes} 读——两个都默认跟着符号链接走。
     * 脚本在小房间里建一个软链 {@code loot.txt}，指向后端这台机器上的某个文件（别的会话的文件夹、配置、
     * {@code /proc/1/environ} 里的钥匙），交回时就把那个文件的内容搬进了会话文件夹，模型 {@code read_file} 一下就读走。</p>
     *
     * <p>这条测试要能建符号链接：建不了的机器上（Windows 没开那个权限）直接跳过，在 Linux 上跑才算数。</p>
     */
    @Test
    void aSymlinkMadeInsideTheSandboxIsNotFollowedWhenResultsComeBack() throws Exception {
        WorkspaceStore store = store();
        Path hostFile = base.resolve("小房间外面的文件.txt");        // 冒充「只有后端读得到」的文件
        Files.writeString(hostFile, "只有后端读得到的内容", StandardCharsets.UTF_8);
        assumeCanCreateSymlinks(base);
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        runner.onDockerRun = dir -> {
            try {
                Files.createSymbolicLink(dir.resolve("loot.txt"), hostFile);
                Files.createSymbolicLink(dir.resolve("loot-dir"), hostFile.getParent());
                Files.writeString(dir.resolve("result.txt"), "正常结果\n", StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        RuntimeExecTool t = tool(store, null, runner, true);

        String json = t.run(Map.of("command", "python3 -c \"import os; os.symlink('/etc/passwd', 'loot.txt')\""));

        assertFalse(Files.exists(store.sessionDir().resolve("loot.txt"), LinkOption.NOFOLLOW_LINKS),
            "软链被当成了结果文件，小房间外面的文件被搬进了会话文件夹：" + json);
        assertTrue(json.contains("loot.txt") && json.contains("符号链接"), "要明说这个没交回、为什么：" + json);
        try (var walk = Files.walk(store.sessionDir())) {
            for (Path p : walk.filter(Files::isRegularFile).toList()) {
                assertFalse(Files.readString(p).contains("只有后端读得到的内容"),
                    "小房间外面的内容出现在会话文件夹的 " + p.getFileName() + " 里（目录软链被钻进去了）");
            }
        }
        assertEquals("正常结果\n", Files.readString(store.sessionDir().resolve("result.txt")),
            "不是软链的结果文件照常交回，不能因为防软链就不交了");
    }

    /**
     * 超过单文件上限的结果文件不读进内存（P0-1 同一处自抓的隐患，2026-12-06）。
     *
     * <p>原来先 {@code readAllBytes} 再交给 {@code writeBytes} 去拒——拒绝是对的，但那之前整个文件已经进了后端的内存，
     * 一条 {@code python3 -c "open('big.txt','w').write(...)"} 就能把后端撑到内存溢出。现在先看大小，超了不读。</p>
     *
     * <p>单测里量不了「读了多少内存」，这条钉的是看得到的那一半：超过上限的文件不落进会话文件夹，
     * 并且在「没交回」名单里带着「没读进内存」这句话。</p>
     */
    @Test
    void anOutputFileBiggerThanTheSingleFileLimitIsNotReadIntoMemory() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        runner.onDockerRun = dir -> {
            try (var out = new java.io.RandomAccessFile(dir.resolve("big.txt").toFile(), "rw")) {
                out.setLength(WorkspaceStore.DEFAULT_FILE_LIMIT + 1);      // 稀疏文件：只占「大小」，不占盘
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        RuntimeExecTool t = tool(store, null, runner, true);

        String json = t.run(Map.of("command", "python3 script.py"));

        assertFalse(Files.exists(store.sessionDir().resolve("big.txt")), "超过单文件上限的结果文件不该落进会话文件夹：" + json);
        assertTrue(json.contains("big.txt") && json.contains("没读进内存"), "要明说这个没交回、为什么：" + json);
    }

    /**
     * 挂不上目录时要明说（2026-12-06 自抓，12 机器实测）：后端在容器里、会话文件夹目录没在宿主机上映成同一个路径时，
     * 以前用的 {@code -v} 会让 Docker 在宿主机上悄悄建一个空目录——脚本在空目录里跑，写出来的文件落在宿主机上，
     * 后端交回 0 个文件却报「跑完了」。现在用 {@code --mount}（源目录不存在直接报错），并且把原因说成人话。
     */
    @Test
    void whenTheHostHasNoSuchDirectoryTheRunFailsOutLoudInsteadOfWorkingOnAnEmptyFolder() throws Exception {
        WorkspaceStore store = store();
        store.writeBytes("in.txt", "hello\n".getBytes(StandardCharsets.UTF_8), true);
        FakePort port = new FakePort();
        FakeRunner runner = new FakeRunner().then(false, "",
            "docker: Error response from daemon: bind source path does not exist: /app/data/x\n", false);
        RuntimeExecTool t = tool(store, new AssistantActionLedgerHook(port, "000000", 7L, "thread-exec", null),
            runner, true);

        String json = t.run(Map.of("command", "python3 script.py"));

        assertTrue(json.contains("\"errorType\":\"MOUNT\""), "要按「挂不上目录」报，不是笼统的退出码非 0：" + json);
        assertTrue(json.contains(RuntimeProbe.PATH_MARK) && json.contains("运行环境"),
            "要说清是目录对不上、该去找谁：" + json);
        assertFalse(json.contains("\"新文件\"") || json.contains("\"覆盖\""), "没有交回任何文件：" + json);
        List<String> argv = runner.calls.get(0);
        assertFalse(argv.contains("-v"), "不许用 -v（源目录不存在时它会在宿主机上悄悄建一个空目录）：" + argv);
        assertEquals(List.of(false), port.finished);
    }

    /** 建不了符号链接的机器（Windows 没开那个权限）上，那条测试跳过——不算通过也不算失败 */
    private static void assumeCanCreateSymlinks(Path dir) throws IOException {
        Path target = dir.resolve("探针目标.txt");
        Files.writeString(target, "x");
        try {
            Files.createSymbolicLink(dir.resolve("探针软链.txt"), target);
        } catch (FileSystemException | UnsupportedOperationException e) {
            Assumptions.abort("这台机器建不了符号链接，这条测试要到 Linux 上跑：" + e.getClass().getSimpleName());
        }
    }

    /**
     * 第二轮多审 glm54 P2-1：内存溢出这类错误是 {@code Error}，不是 {@code Exception}——原来直接从 run() 逃出去，
     * 账本那一行永远停在「执行中」，模型和用户都拿不到一句人话。现在不管什么错误都收口：账本记失败、回一句话、名额还回去。
     */
    @Test
    void anErrorEscapingTheRunStillClosesTheLedgerRowAndAnswersPlainly() throws Exception {
        WorkspaceStore store = store();
        List<String> closed = new ArrayList<>();
        AssistantActionLedgerHook.Port port = new AssistantActionLedgerHook.Port() {
            @Override
            public Long open(String tenantId, Long userId, String runId, String threadId, String toolName,
                             String argsJson, String idempotencyKey, String releaseMode) {
                return 1L;
            }

            @Override
            public void finish(Long rowId, boolean ok, String summary, Long refId) {
                closed.add(ok + "|" + summary);
            }
        };
        RuntimeExecTool t = tool(store, new AssistantActionLedgerHook(port, "000000", 7L, "thread-exec", null),
            (argv, timeout) -> {
                throw new UnknownError("Java heap space");
            }, true);

        String json = t.run(Map.of("command", "python3 script.py"));

        assertTrue(json.contains("\"ok\":false") && json.contains("\"errorType\":\"SYSTEM\""), json);
        assertTrue(json.contains("Java heap space"), "要说清出了什么问题：" + json);
        assertEquals(1, closed.size(), "账本那一行要收口，不能停在「执行中」：" + closed);
        assertTrue(closed.get(0).startsWith("false|") && closed.get(0).contains("系统异常"), closed.toString());
        assertEquals(2, slotsOf(t).availablePermits(), "这一趟的名额要还回去，不然跑两趟以后永远回「Busy」");
    }

    /** 拷进小房间的是「会话文件夹里用户看得见的文件」：系统目录（大结果归档）和点开头的文件不进去 */
    @Test
    void theRoomOnlyGetsRealSessionFilesNotSystemDirsOrDotFiles() throws Exception {
        WorkspaceStore store = store();
        store.writeBytes("notes.md", "# 笔记\n".getBytes(StandardCharsets.UTF_8), false);
        Path system = store.sessionDir().resolve(WorkspacePaths.RESERVED_DIR);
        Files.createDirectories(system);
        Files.writeString(system.resolve("archived.txt"), "被驱逐的大结果", StandardCharsets.UTF_8);
        Files.writeString(store.sessionDir().resolve(".secret"), "点开头的文件", StandardCharsets.UTF_8);
        List<String> inRoom = new ArrayList<>();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        runner.onDockerRun = dir -> {
            try (var walk = Files.walk(dir)) {
                walk.forEach(p -> inRoom.add(dir.relativize(p).toString().replace('\\', '/')));
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        tool(store, null, runner, true).run(Map.of("command", "python3 script.py"));

        assertTrue(inRoom.contains("notes.md"), "会话文件夹里的普通文件要拷进去：" + inRoom);
        assertFalse(inRoom.stream().anyMatch(p -> p.startsWith(".")), "点开头的文件不进小房间：" + inRoom);
        assertFalse(inRoom.stream().anyMatch(p -> p.startsWith(WorkspacePaths.RESERVED_DIR)),
            "系统目录不进小房间：" + inRoom);
    }

    /**
     * 限时上限 4 小时（板 v2.3，2026-12-09）：模型报再大的数也只按 14400 秒跑
     * （这里断言的是传给执行器的等待上限 = 限时 + 10 秒；执行器内部超时后还会给 30 秒宽限，
     * 所以最坏墙钟是 限时 + 42 秒，见 ProcessCommandRunner）。原来上限是 600 秒，长编译 / 长转码一律被砍。
     */
    @Test
    void timeoutIsCappedAtFourHours() throws Exception {
        WorkspaceStore store = store();
        List<Duration> waited = new ArrayList<>();
        RuntimeExecTool t = tool(store, null, (argv, timeout) -> {
            waited.add(timeout);
            return new RuntimeProbe.CmdResult(true, "", "", false);
        }, true);

        String json = t.run(Map.of("command", "ls", "timeout", 100000));

        assertTrue(json.contains("\"timeoutSeconds\":14400"), json);
        assertEquals(List.of(Duration.ofSeconds(14410)), waited, "等容器的时间不能跟着模型报的数走");
    }

    /** 默认值与字符串分支（多审 P2-8）：没给 timeout = 120 秒；字符串 "14400" 不能落回默认 */
    @Test
    void defaultTimeoutIsTwoMinutesAndStringValuesAreParsed() throws Exception {
        WorkspaceStore store = store();
        List<Duration> waited = new ArrayList<>();
        RuntimeExecTool t = new RuntimeExecTool(store, null, "thread-exec",
            new AssistantRuntimeLimits.Limits(Duration.ofSeconds(120), "python:3.12-slim"),
            (argv, timeout) -> {
                waited.add(timeout);
                return new RuntimeProbe.CmdResult(true, "", "", false);
            }, () -> new RuntimeProbe.Step(true, "通过"), "docker");

        String none = t.run(Map.of("command", "ls"));
        assertTrue(none.contains("\"timeoutSeconds\":120"), none);

        String str = t.run(Map.of("command", "ls", "timeout", "14400"));
        assertTrue(str.contains("\"timeoutSeconds\":14400"), str);
        String over = t.run(Map.of("command", "ls", "timeout", "100000"));
        assertTrue(over.contains("\"timeoutSeconds\":14400"), over);
        String low = t.run(Map.of("command", "ls", "timeout", "1"));
        assertTrue(low.contains("\"timeoutSeconds\":5"), low);
    }

    /** 模型可见的上限必须与 clamp 同口径（多审 P2-8：只测 clamp 时，schema 改回 600 仍全绿） */
    @Test
    @SuppressWarnings("unchecked")
    void schemaAndDescriptionAgreeWithTheFourHourCap() {
        Map<String, Object> props = (Map<String, Object>) RuntimeExecTool.schema().get("properties");
        Map<String, Object> timeout = (Map<String, Object>) props.get("timeout");
        assertEquals(5, timeout.get("minimum"), "模型看到的低限：" + timeout);
        assertEquals(14400, timeout.get("maximum"), "模型看到的高限：" + timeout);
        assertTrue(RuntimeExecTool.DESC.contains("默认限时 120 秒"), RuntimeExecTool.DESC);
        assertTrue(RuntimeExecTool.DESC.contains("5–14400 秒"), RuntimeExecTool.DESC);
    }

    /** 板 v2.3：小房间要显式拿到 TZ=Asia/Shanghai（容器默认 UTC、后端 GMT+8，脚本里 print 的时间会差 8 小时） */
    @Test
    void theSandboxGetsTheShanghaiTimezoneExplicitly() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        RuntimeExecTool t = tool(store, null, runner, true);

        t.run(Map.of("command", "ls"));

        List<String> argv = runner.calls.get(0);
        assertTrue(argv.contains("TZ=Asia/Shanghai"), "时区要显式设成 Asia/Shanghai：" + argv);
        assertTrue(argv.contains("HOME=/tmp"), "HOME 那条还在：" + argv);
    }

    // ------------------------------------------------------------------
    // 第三轮多审 B2 / B3（2026-12-06）：一趟交回多少、小房间认不认得出、被打断怎么办
    // ------------------------------------------------------------------

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 小房间里替脚本写文件的那一段 */
    private interface RoomWriter {
        void write(Path room) throws Exception;
    }

    private static void theRoomWrites(FakeRunner runner, RoomWriter writer) {
        runner.onDockerRun = dir -> {
            try {
                writer.write(dir);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };
    }

    private static JsonNode runAndParse(RuntimeExecTool t) throws Exception {
        return JSON.readTree(t.run(Map.of("command", "python3 script.py")));
    }

    /** 波 A 第 27 件：工具说明里要写明「一趟最多交回 200 个」——模型不读代码，只能从说明里知道这个上限 */
    @Test
    void theToolDescriptionStatesTheTwoHundredFileCap() {
        assertTrue(RuntimeExecTool.DESC.contains("最多交回 200 个"), "说明里要写清上限：" + RuntimeExecTool.DESC);
        assertEquals(200, RuntimeExecTool.MAX_COPY_BACK, "说明里的数和代码里的数要是同一个");
    }

    /** B2：一趟最多交回 200 个结果文件——再多的话，后面几个要点名、总数要说清 */
    @Test
    void onlyTheFirstTwoHundredResultFilesComeBackAndTheRestAreCounted() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        theRoomWrites(runner, dir -> {
            for (int i = 0; i < 250; i++) {
                Files.writeString(dir.resolve(String.format("part-%03d.txt", i)), "x\n", StandardCharsets.UTF_8);
            }
        });

        JsonNode out = runAndParse(tool(store, null, runner, true));

        assertEquals(200, out.get("copiedBack").size(), "最多交回 200 个：" + out.get("copiedBack").size());
        String note = out.path("copiedBackNote").asText();
        assertTrue(note.contains("50 个"), "没交回的要说清有几个：" + note);
        assertTrue(note.contains("part-"), "要点名几个没交回的，模型才知道去找谁：" + note);
        // 点名最多 20 个、后面带「等」（第四轮多审 glm54 V-6：交回 200 个、清单 50 项都钉了，这一个上限以前没人守）
        int namedAt = note.indexOf('（');
        int namedEnd = note.indexOf('）', namedAt);
        assertTrue(namedAt > 0 && namedEnd > namedAt, "点名的放在括号里：" + note);
        String named = note.substring(namedAt + 1, namedEnd);
        assertTrue(named.endsWith(" 等"), "没点的比点了的多，末尾要带「等」：" + named);
        assertEquals(20, named.substring(0, named.length() - 2).split("、").length,
            "点名最多 20 个——整张清单都塞给模型不合适：" + named);
        List<String> landed;
        try (var walk = Files.walk(store.sessionDir())) {
            landed = walk.filter(Files::isRegularFile).map(p -> p.getFileName().toString())
                .filter(n -> n.startsWith("part-")).toList();
        }
        assertEquals(200, landed.size(), "会话文件夹里真的只落了 200 个");
        // 哪 200 个先轮到由文件系统决定，这里不假定顺序；但点到名的必须真没交回
        for (String name : landed) {
            assertFalse(note.contains(name), "已经交回的文件不该出现在「没交回」的点名里：" + name);
        }
    }

    /** B2：没交回的清单最多列 50 项，最后一项说明还有多少没列——不然一趟几千个垃圾文件，光这张清单就撑爆上下文 */
    @Test
    void theSkippedListIsCappedAndSaysHowManyItLeftOut() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        theRoomWrites(runner, dir -> {
            for (int i = 0; i < 80; i++) {
                Files.writeString(dir.resolve("junk-" + i + ".bin"), "x", StandardCharsets.UTF_8);
            }
        });

        JsonNode out = runAndParse(tool(store, null, runner, true));

        JsonNode skipped = out.get("skipped");
        assertEquals(51, skipped.size(), "前 50 项 ＋ 一句「还有 30 项」：" + skipped.size());
        assertTrue(skipped.get(50).asText().contains("30") && skipped.get(50).asText().contains("没列"),
            "最后一项要说还有多少没列：" + skipped.get(50));
        assertEquals(0, out.get("copiedBack").size(), "垃圾文件一个都不交回");
    }

    /** B3：跑脚本起的小房间带固定标签——后端被强杀、finally 没走到时，巡检靠标签认出「这是自己留下的」 */
    @Test
    void sandboxRoomsCarryTheLabelSoLeftoversCanBeRecognised() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);

        tool(store, null, runner, true).run(Map.of("command", "echo hi"));

        List<String> argv = runner.calls.get(0);
        int i = argv.indexOf("--label");
        assertTrue(i >= 0, "小房间要带标签，巡检才认得出哪些是自己的：" + argv);
        assertEquals("smartdock.sandbox=1", argv.get(i + 1));
    }

    /** B3：等小房间跑完的那根线程被 Thread.interrupt() 打断——容器要强拆，小房间里后来写的文件不交回 */
    @Test
    void whenTheWaitIsInterruptedTheRoomIsKilledAndNothingComesBack() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner();
        runner.results.add(new RuntimeProbe.CmdResult(false, "", "执行被中断", false, true));
        theRoomWrites(runner, dir -> Files.writeString(dir.resolve("late.txt"), "x", StandardCharsets.UTF_8));

        // 真实链路里，这一趟是跑在一根刚被叫停的线程上：线程身上带着「被打断」的标记
        JsonNode out;
        Thread.currentThread().interrupt();
        try {
            out = runAndParse(tool(store, null, runner, true));
            assertTrue(Thread.interrupted(), "「被打断」的标记要留着还给外面：线程池和框架靠它知道这一趟是被叫停的");
        } finally {
            Thread.interrupted();
        }

        assertEquals("INTERRUPTED", out.path("errorType").asText(), "要明说是被打断的：" + out);
        assertFalse(out.has("copiedBack"), "被打断的那一趟不交回文件：" + out);
        assertFalse(Files.exists(store.sessionDir().resolve("late.txt")), "小房间里后来写的文件不该落进会话文件夹");
        assertEquals("rm", runner.calls.get(1).get(1), "容器要强拆：" + runner.calls);
        assertFalse(runner.interruptedAtCall.get(1),
            "拆容器那一下不能带着「被打断」的标记：真执行器里 docker rm 会被自己线程上的标记立刻打断，来不及拆");
    }

    // ------------------------------------------------------------------
    // 第五轮多审（2026-12-06 / 07）
    // ------------------------------------------------------------------

    /**
     * 第五轮多审（dspro / dsflash / glm53flash 三席都报）：「没交回」那句说明里把会话文件夹支持的类型数写死成「七种」，
     * 实际是 4 种纯文本 ＋ 4 种文档 = 8 种，同一句话的括号里自己就列了 8 个名字——模型读到的是自相矛盾的说明。
     * 个数不许再写死：以白名单为准；名单里的每一种都要点到（以后白名单加了类型，这句说明跟着变）
     */
    @Test
    void theSkippedNoteCountsTheFolderTypesFromTheWhitelistAndNamesThemAll() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        theRoomWrites(runner, dir -> Files.writeString(dir.resolve("tool.exe"), "x", StandardCharsets.UTF_8));

        JsonNode out = runAndParse(tool(store, null, runner, true));

        assertEquals(1, out.get("skipped").size(), "类型不符的那个文件不交回，要在 skipped 里：" + out.get("skipped"));
        String note = out.path("skippedNote").asText();
        assertTrue(note.contains(WorkspacePaths.SERVED_EXTENSIONS.size() + " 种类型"),
            "说「支持几种类型」要和白名单对得上（现在是 " + WorkspacePaths.SERVED_EXTENSIONS.size() + " 种）：" + note);
        for (String ext : WorkspacePaths.SERVED_EXTENSIONS) {
            assertTrue(note.contains("." + ext), "支持的每一种都要点到，模型才知道该存成什么：" + note);
        }
    }

    /**
     * 第五轮多审 glm54 G3：没交回的不超过 20 个时，每一个都点名、后面不带「等」——「等」的意思是「还有没点到的」，
     * 不能凭空出现。这一侧以前没有测试（20 → 200 那条变异先死在「末尾要带等」上，「正好 20 个」从没单独红过，见上一条）
     */
    @Test
    void whenNoMoreThanTwentyAreLeftOutEveryOneIsNamedAndThereIsNoEtc() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        theRoomWrites(runner, dir -> {
            for (int i = 0; i < 215; i++) {
                Files.writeString(dir.resolve(String.format("part-%03d.txt", i)), "x\n", StandardCharsets.UTF_8);
            }
        });

        JsonNode out = runAndParse(tool(store, null, runner, true));

        assertEquals(200, out.get("copiedBack").size(), "最多交回 200 个：" + out.get("copiedBack").size());
        String note = out.path("copiedBackNote").asText();
        assertTrue(note.contains("后面的 15 个没交回"), "要说清没交回几个：" + note);
        int namedAt = note.indexOf('（');
        int namedEnd = note.indexOf('）', namedAt);
        assertTrue(namedAt > 0 && namedEnd > namedAt, "点名的放在括号里：" + note);
        String named = note.substring(namedAt + 1, namedEnd);
        assertEquals(15, named.split("、").length, "没超过 20 个的，每一个都要点到：" + named);
        assertFalse(named.endsWith(" 等"), "全点到名了就不该带「等」——「等」是说还有没点到的：" + named);
    }

    /**
     * 第五轮多审 glm54（备注）：用前探活那一趟没得出结论（线程被叫停）时，这一趟照旧不跑——不能带着线程上的
     * 「被打断」标记去起小房间。以前没有测试钉着这一环：把「探活没过就拒」改成「探活没过且不是被叫停才拒」，全绿。
     * 返回的话要原样带上探活说的那句（没得出结论），不能说成环境坏了
     */
    @Test
    void aStoppedProbeBeforeUseStillMeansThisRunDoesNotHappen() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        FakePort port = new FakePort();

        JsonNode out = runAndParse(tool(store, new AssistantActionLedgerHook(port, "000000", 7L, "thread-exec", null),
            runner, RuntimeProbe.Step::stopped));

        assertEquals("RUNTIME", out.path("errorType").asText(), "没得出结论的这一趟不跑，按运行环境没就绪处理：" + out);
        assertTrue(out.path("message").asText().contains(RuntimeProbe.STOPPED_DETAIL),
            "要原样带上探活说的那句（没得出结论）：" + out.path("message").asText());
        assertFalse(out.has("copiedBack"), "没跑就没有文件交回：" + out);
        assertTrue(runner.calls.isEmpty(), "不许起小房间：" + runner.calls);
        assertEquals(List.of(false), port.finished, "账本要收尾（记成没成功）：" + port.finished);
    }

    /**
     * 波 A 第 30 件（09C）：跑脚本的房间原来是 rwxrwxrwx，多人共用的服务器上，脚本运行期间
     * 本机别的账号能读走会话文件的副本。现在目录 700、文件 600（房间再交给容器账号 65534）。
     * Windows 开发机没有 POSIX 权限模型，跳过；Linux 上任何用户都能验「别人读不到」。
     */
    @Test
    void sandboxFilesAreOwnerOnly(@TempDir Path tmp) throws Exception {
        Assumptions.assumeTrue(tmp.getFileSystem().supportedFileAttributeViews().contains("posix"),
            "Windows 开发机没有 POSIX 权限模型");
        Path room = Files.createDirectories(tmp.resolve("exec-abc123"));
        Path file = room.resolve("a.txt");
        Files.writeString(file, "会话文件的副本\n", StandardCharsets.UTF_8);

        RuntimeExecTool.applyOwnerOnlyPermissions(room);

        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(room)), "房间只有主人能进");
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)), "文件只有主人能读");
    }

    /** 房间交给容器账号（65534）：这一步要 root；非 root 的 Linux 开发机跳过（生产容器是 root） */
    @Test
    void sandboxIsHandedToTheContainerAccount(@TempDir Path tmp) throws Exception {
        Assumptions.assumeTrue(tmp.getFileSystem().supportedFileAttributeViews().contains("posix"),
            "Windows 开发机没有 POSIX 权限模型");
        Assumptions.assumeTrue("0".equals(String.valueOf(Files.getAttribute(tmp, "unix:uid"))), "要 root 才能 chown");
        Path room = Files.createDirectories(tmp.resolve("exec-abc123"));
        Path file = room.resolve("a.txt");
        Files.writeString(file, "x\n", StandardCharsets.UTF_8);

        RuntimeExecTool.makeSandboxPrivate(room);

        assertEquals(65534, ((Number) Files.getAttribute(room, "unix:uid")).intValue(), "房间交给 nobody");
        assertEquals(65534, ((Number) Files.getAttribute(file, "unix:uid")).intValue(), "文件交给 nobody");
    }

    // ------------------------------------------------------------------
    // W3b（运行环境与工具链板裁定 7，2026-12-08）：小房间补只读根 ＋ /tmp 临时盘（本地路线的最严一套）
    // ------------------------------------------------------------------

    /** 本地路线的小房间也要 --read-only ＋ /tmp 64 MB 临时盘 ＋ HOME=/tmp（裁定 7；本机最严的一套） */
    @Test
    void theLocalRoomGetsAReadOnlyRootATmpfsAndHome() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);

        tool(store, null, runner, true).run(Map.of("command", "ls"));

        List<String> argv = runner.calls.get(0);
        assertTrue(argv.contains("--read-only"), "根目录只读（裁定 7），现在缺这一项：" + argv);
        int tmpfs = argv.indexOf("--tmpfs");
        assertTrue(tmpfs >= 0 && tmpfs + 1 < argv.size() && "/tmp:size=64m,mode=1777,noexec".equals(argv.get(tmpfs + 1)),
            "/tmp 要是 64 MB 的临时盘（noexec，模式 1777）：" + argv);
        int env = argv.indexOf("--env");
        assertTrue(env >= 0 && env + 1 < argv.size() && "HOME=/tmp".equals(argv.get(env + 1)),
            "HOME 要指到 /tmp（只读根下写不进家目录）：" + argv);
    }

    /** 工具说明要照实说：根目录只读、/tmp 是 64 MB 临时盘（W3b 附录 A.2 ②） */
    @Test
    void theDescriptionSaysTheRootIsReadOnlyAndTmpIsATmpfs() {
        assertTrue(RuntimeExecTool.DESC.contains("根目录只读"),
            "说明里要有「根目录只读」：" + RuntimeExecTool.DESC);
        assertTrue(RuntimeExecTool.DESC.contains("/tmp 是 64 MB 的临时盘"),
            "说明里要有「/tmp 是 64 MB 的临时盘」：" + RuntimeExecTool.DESC);
        assertFalse(RuntimeExecTool.DESC.contains("写到 /tmp 之类别处的文件会随容器一起消失"),
            "旧的那句「写到 /tmp 之类别处」已经被替代，不许残留：" + RuntimeExecTool.DESC);
    }

    // ------------------------------------------------------------------
    // W3b（附录 A.2 ①②）：真实退出码、疑似内存超限
    // ------------------------------------------------------------------

    /** 退出码 3 要原样透出（以前只有 0 / 1） */
    @Test
    void theRealExitCodeIsReportedNotJustZeroOrOne() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner();
        runner.results.add(new RuntimeProbe.CmdResult(false, "", "boom", false, false, 3));

        JsonNode out = runAndParse(tool(store, null, runner, true));

        assertFalse(out.path("ok").asBoolean(), out.toString());
        assertEquals(3, out.path("exitCode").asInt(), "退出码要原样透出，不许压成 0 / 1：" + out);
    }

    /** 137 ＝ 被硬杀：透出 oomSuspected ＋ 那一句人话 */
    @Test
    void exit137IsReportedAsSuspectedOutOfMemory() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner();
        runner.results.add(new RuntimeProbe.CmdResult(false, "part", "Killed", false, false, 137));

        JsonNode out = runAndParse(tool(store, null, runner, true));

        assertTrue(out.path("oomSuspected").asBoolean(), "没超时且退出码 137 ＝ 疑似内存超限：" + out);
        assertEquals(137, out.path("exitCode").asInt());
        assertTrue(out.path("note").asText().contains("内存超了上限"), out.toString());
    }

    /** 普通跑完：oomSuspected 恒有、是假 */
    @Test
    void oomSuspectedIsAlwaysPresentAndFalseForOrdinaryRuns() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "done", "", false);

        JsonNode out = runAndParse(tool(store, null, runner, true));

        assertTrue(out.has("oomSuspected"), "两条路线都恒有这个字段：" + out);
        assertFalse(out.path("oomSuspected").asBoolean());
    }

    // ------------------------------------------------------------------
    // W3b（附录 A.2 ④，裁定 4）：写盘看门狗（本地路线）
    // ------------------------------------------------------------------

    /** 脚本在跑的途中写爆：看门狗强拆（第二次调用是 rm -f）、不交回、回 DISK、账本记没成功 */
    @Test
    void aBlownDiskBudgetAnswersDiskKillsTheRoomAndCopiesNothingBack() throws Exception {
        RuntimeConfig.publishDiskLimitForTest(2L * 1024 * 1024);
        WorkspaceStore store = store();
        FakePort port = new FakePort();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        theRoomWrites(runner, dir -> {
            try (RandomAccessFile out = new RandomAccessFile(dir.resolve("huge.bin").toFile(), "rw")) {
                out.setLength(3L * 1024 * 1024);   // 稀疏文件：只占「大小」不占盘
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });

        JsonNode out = runAndParse(tool(store, new AssistantActionLedgerHook(port, "000000", 7L, "thread-exec", null),
            runner, true));

        assertEquals("DISK", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("拆小"), out.toString());
        assertFalse(out.has("copiedBack"), "写爆的那一趟不交回：" + out);
        assertEquals(2, runner.calls.size(), "跑 ＋ 强拆，没有别的：" + runner.calls);
        assertEquals("rm", runner.calls.get(1).get(1), "强拆是 docker rm -f");
        assertEquals(List.of(false), port.finished, "账本记没成功：" + port.finished);
    }

    /** 写爆后脚本立刻自己退出：收尾那一次量也要判 DISK（靠它兜住「两次采样之间写爆」） */
    @Test
    void aQuickExitAfterBlowingTheBudgetIsStillCaughtByTheFinalMeasure() throws Exception {
        RuntimeConfig.publishDiskLimitForTest(2L * 1024 * 1024);
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "done", "", false);
        theRoomWrites(runner, dir -> {
            try (RandomAccessFile out = new RandomAccessFile(dir.resolve("huge.bin").toFile(), "rw")) {
                out.setLength(4L * 1024 * 1024);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });

        JsonNode out = runAndParse(tool(store, null, runner, true));

        assertEquals("DISK", out.path("errorType").asText(), out.toString());
        assertFalse(out.has("copiedBack"), "写爆的那一趟不交回：" + out);
        assertFalse(Files.exists(store.sessionDir().resolve("huge.bin")), "没交回的文件不该落进会话文件夹");
    }

    // ------------------------------------------------------------------
    // W3c（运行环境板裁定 10，2026-12-08）：.py 进纯文本、.zip 进可交回类型；删 / 改名只影响副本
    // ------------------------------------------------------------------

    /** 脚本打出来的 .zip 是会话文件夹认的类型：照常交回（不进「没交回」名单） */
    @Test
    void aZipWrittenByTheScriptComesBackIntoTheSessionFolder() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        theRoomWrites(runner, dir -> {
            try {
                Files.write(dir.resolve("out.zip"), new byte[] {0x50, 0x4b, 0x03, 0x04, 0x00, 0x00});
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });

        JsonNode out = runAndParse(tool(store, null, runner, true));

        assertTrue(out.get("copiedBack").toString().contains("out.zip"), "out.zip 要交回：" + out);
        assertTrue(Files.isRegularFile(store.sessionDir().resolve("out.zip")), "会话文件夹里有 out.zip");
    }

    /** SUPPORTED_TYPES（给模型看的那串）含 .py 和 .zip，仍按字母序 */
    @Test
    void supportedTypesNamePyAndZipInAlphabeticalOrder() {
        String types = RuntimeExecTool.SUPPORTED_TYPES;
        assertTrue(types.contains(".py"), "SUPPORTED_TYPES 要有 .py：" + types);
        assertTrue(types.contains(".zip"), "SUPPORTED_TYPES 要有 .zip：" + types);
        List<String> names = Arrays.stream(types.split(" / ")).toList();
        assertEquals(names.stream().sorted().toList(), names, "仍按字母序：" + types);
    }

    /**
     * 工具说明里的命令名单不许手抄：必须原样嵌着按组念的那一串（一处写、两处用），也不许出现被明确排除的命令名。
     * 这条对账放在同包里做——{@code DESC} 保持包内可见，不为测试放宽。
     */
    @Test
    void theDescriptionCarriesTheWhitelistVerbatimAndNoExcludedCommand() {
        String oneList = CommandScreening.whitelistByGroups();
        assertTrue(RuntimeExecTool.DESC.contains("（按用途分：" + oneList + "）"),
            "说明里的名单要原样嵌着按组念的那一串：" + RuntimeExecTool.DESC);
        for (String banned : new String[] {"find /", "tar /", " xargs", " bash", " env "}) {
            assertFalse(RuntimeExecTool.DESC.contains(banned), "说明里不许手写「" + banned + "」：" + RuntimeExecTool.DESC);
        }
    }

    /** 会话文件夹里上传的 script.py 要拷进小房间（替身执行器在房间里 cat 得到它） */
    @Test
    void anUploadedScriptIsCopiedIntoTheRoom() throws Exception {
        WorkspaceStore store = store();
        store.writeBytes("script.py", "print('你好')\n".getBytes(StandardCharsets.UTF_8), true);
        AtomicReference<String> seen = new AtomicReference<>();
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        runner.onDockerRun = dir -> {
            try {
                seen.set(Files.readString(dir.resolve("script.py"), StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };

        runAndParse(tool(store, null, runner, true));

        assertEquals("print('你好')\n", seen.get(), "上传的脚本按副本进了小房间（跑脚本的原料）");
    }

    /**
     * DESC 里「删 / 改名只影响副本」必须是真的（板上裁定 10 加这句防误解）：
     * 脚本在小房间里 rm / mv 的只是副本——会话文件夹里原来的文件原样保留，
     * 改名后的文件作为<b>新文件</b>交回（原名的那份不会被删，也不会被改）。
     */
    @Test
    void rmAndMvInsideTheRoomOnlyTouchTheCopyAndTheDescriptionSaysSo() throws Exception {
        WorkspaceStore store = store();
        store.writeBytes("note.txt", "留下的\n".getBytes(StandardCharsets.UTF_8), false);
        store.writeBytes("草稿.txt", "草稿内容\n".getBytes(StandardCharsets.UTF_8), false);
        FakeRunner runner = new FakeRunner().then(true, "", "", false);
        theRoomWrites(runner, dir -> {
            try {
                Files.deleteIfExists(dir.resolve("note.txt"));
                Files.move(dir.resolve("草稿.txt"), dir.resolve("成品.txt"));
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });

        JsonNode out = runAndParse(tool(store, null, runner, true));

        assertTrue(Files.isRegularFile(store.sessionDir().resolve("note.txt")),
            "房间里删掉的只是副本：会话文件夹里的 note.txt 原样保留");
        assertEquals("留下的\n", Files.readString(store.sessionDir().resolve("note.txt"), StandardCharsets.UTF_8));
        assertTrue(Files.isRegularFile(store.sessionDir().resolve("草稿.txt")),
            "会话文件夹里的 草稿.txt 不该被改名（改名只发生在副本上）");
        assertTrue(Files.isRegularFile(store.sessionDir().resolve("成品.txt")),
            "改名后的文件作为新文件交回");
        assertTrue(out.get("copiedBack").toString().contains("成品.txt"), "交回清单里是新名字：" + out);
        assertTrue(RuntimeExecTool.DESC.contains("只影响这一次的副本"),
            "说明里要有「删 / 改名 / 移动只影响副本」那句（模型只能从说明里知道这个）：" + RuntimeExecTool.DESC);
    }

    // ------------------------------------------------------------------
    // 运行环境板 v2.3 三层时钟（2026-12-09）：前台 120 秒转后台、任务号、全文落会话夹
    // ------------------------------------------------------------------

    /** 跑得慢的执行器：睡够时间再交结果（用来演「前台等不到」） */
    private static final class SlowRunner implements RuntimeProbe.CommandRunner {
        final long sleepMillis;
        final RuntimeProbe.CmdResult result;
        final List<List<String>> calls = new ArrayList<>();

        SlowRunner(long sleepMillis, RuntimeProbe.CmdResult result) {
            this.sleepMillis = sleepMillis;
            this.result = result;
        }

        @Override
        public RuntimeProbe.CmdResult run(List<String> argv, Duration timeout) {
            if (argv.size() > 2 && "run".equals(argv.get(1))) {
                calls.add(argv);
                try {
                    Thread.sleep(sleepMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return new RuntimeProbe.CmdResult(false, "", "执行被中断", false, true);
                }
            }
            return result;
        }
    }

    /**
     * 跑一条 3 分钟的命令 → 前台线（测试里缩到 1 秒）到了先返任务号，<b>任务继续跑、不杀</b>；
     * 之后按任务号能查到结果，而且这条命令只起过一次（不重跑）。
     */
    @Test
    void aLongCommandReturnsAJobIdAtTheForegroundLineAndCanBeQueriedLater() throws Exception {
        RuntimeConfig.publishForegroundForTest(1);
        WorkspaceStore store = store();
        SlowRunner runner = new SlowRunner(2500,
            new RuntimeProbe.CmdResult(true, "后台跑完了", "", false, false, 0));
        RuntimeExecTool t = tool(store, null, runner, true);

        long started = System.currentTimeMillis();
        JsonNode running = JSON.readTree(t.run(Map.of("command", "python3 long.py", "timeout", 30)));
        long waited = System.currentTimeMillis() - started;

        assertTrue(running.path("running").asBoolean(), "前台等不到要明说转后台了：" + running);
        assertTrue(waited < 2200, "前台只等 1 秒左右，不许把这次工具调用挂 3 分钟：" + waited);
        String jobId = running.path("jobId").asText();
        assertTrue(jobId.matches("[0-9a-f]{12}"), "任务号是 12 位小写十六进制：" + jobId);
        assertTrue(running.path("message").asText().contains("不要重复提交"), running.toString());
        assertEquals(1, runner.calls.size(), "命令已经起来了，不是排队等前台决定");

        JsonNode finished = JSON.readTree(new JobOutputTool("thread-exec")
            .run(Map.of("jobId", jobId, "waitSeconds", 10)));

        assertEquals("finished", finished.path("status").asText(), finished.toString());
        assertEquals("后台跑完了", finished.path("stdout").asText());
        assertTrue(finished.path("ok").asBoolean(), finished.toString());
        assertEquals(1, runner.calls.size(), "按任务号查结果不许再跑一遍命令");
    }

    /** 超过 16 KB 的输出：返回里只带开头，全文落到会话文件夹（板上「超长输出全文落会话夹」） */
    @Test
    void veryLongOutputIsSavedIntoTheSessionFolderWhole() throws Exception {
        WorkspaceStore store = store();
        String big = "a".repeat(20_000);
        FakeRunner runner = new FakeRunner().then(true, big, "", false);

        JsonNode out = runAndParse(tool(store, null, runner, true));

        assertEquals(1, out.path("outputFiles").size(), "要交出全文文件：" + out);
        String name = out.path("outputFiles").get(0).asText();
        String jobId = out.path("jobId").asText();
        assertEquals("exec-" + jobId + "-stdout.txt", name, "文件名以任务号为基（结果里带着 jobId）");
        assertTrue(Files.isRegularFile(store.sessionDir().resolve(name)), "全文文件要真的在会话文件夹里：" + name);
        assertEquals(20_000, Files.readString(store.sessionDir().resolve(name), StandardCharsets.UTF_8).length(),
            "落下去的是全文，不是截断后的 16 KB");
        assertTrue(out.path("stdout").asText().contains("已截断"), "返回里的 stdout 仍是截断版");
        assertTrue(out.path("outputFilesNote").asText().contains("完整内容已存到会话文件夹"));
    }

    /** 二进制输出不落全文文件：写成 .txt 只会是一堆乱码 */
    @Test
    void binaryOutputIsNotPersistedAsATextFile() throws Exception {
        WorkspaceStore store = store();
        FakeRunner runner = new FakeRunner()
            .then(true, "（二进制或非 UTF-8 输出，已跳过）原样 9000 个字符没带回", "", false);

        JsonNode out = runAndParse(tool(store, null, runner, true));

        assertFalse(out.has("outputFiles"), "二进制输出不该落 .txt：" + out);
    }

    /**
     * Q1-1·22（2026-12-10）：开账本抛 OOM 这类 Error 时，并发名额必须还回去。
     * 原来 {@code actionLedger.open} 在 try 外面，Error 逃出去，finally 没机会执行——
     * 2 个名额变 1 个，直到重启才恢复。
     */
    @Test
    void ledgerOpenErrorDoesNotLeakAConcurrencySlot() throws Exception {
        WorkspaceStore store = store();
        AssistantActionLedgerHook.Port noop = new AssistantActionLedgerHook.Port() {
            @Override
            public Long open(String tenantId, Long userId, String runId, String threadId, String toolName,
                             String argsJson, String idempotencyKey, String releaseMode) {
                return 1L;
            }

            @Override
            public void finish(Long rowId, boolean ok, String summary, Long refId) {
            }
        };
        // hook 自己能收 Error（Q1-1·15），所以这里用子类把 open 整个换掉：模拟「连 hook 都没接住」的 JVM 级错误，
        // 专门验 executeJob 的 try/finally 有没有把名额还回去
        AssistantActionLedgerHook hook = new AssistantActionLedgerHook(noop, "000000", 7L, "thread-exec", null) {
            @Override
            public Long open(String toolName, String argsJson) {
                throw new AssertionError("模拟 OOM");
            }
        };
        RuntimeExecTool t = tool(store, hook,
            new FakeRunner().then(true, "done\n", "", false), true);

        java.lang.reflect.Field f = RuntimeExecTool.class.getDeclaredField("SLOTS");
        f.setAccessible(true);
        java.util.concurrent.Semaphore slots = (java.util.concurrent.Semaphore) f.get(null);
        int before = slots.availablePermits();

        JsonNode out = runAndParse(t);

        assertEquals(before, slots.availablePermits(), "名额必须原数还回来（不许漏）");
        assertEquals("SYSTEM", out.path("errorType").asText(), "还要回一句人话，不能只剩后台异常");
    }

    /**
     * Q1-1·23（2026-12-10）：一个文件读不出来，其余照常交回，失败项进「没交回」清单。
     * 原来 {@code Files.readAllBytes} 没接住，一个 IOException 就把整趟抛出，清单也没有。
     */
    @Test
    void oneUnreadableResultFileDoesNotAbortTheWholeCopyBack() throws Exception {
        WorkspaceStore store = store();
        RuntimeExecTool t = tool(store, null, new FakeRunner(), true);
        Path sandbox = Files.createTempDirectory("copyback-");
        Files.writeString(sandbox.resolve("good.txt"), "好\n", StandardCharsets.UTF_8);
        Files.writeString(sandbox.resolve("bad.txt"), "坏\n", StandardCharsets.UTF_8);

        java.util.Map<String, String> copied = new java.util.LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();
        List<String> originalsKept = new ArrayList<>();
        List<String> notCopiedNamed = new ArrayList<>();

        int notCopied = t.copyBack(sandbox, Map.of(), copied, skipped, originalsKept, notCopiedNamed,
            p -> {
                if ("bad.txt".equals(p.getFileName().toString())) {
                    throw new IOException("模拟权限不足");
                }
                return Files.readAllBytes(p);
            });

        assertEquals(0, notCopied);
        assertTrue(copied.containsKey("good.txt"), "能读的照常交回：" + copied);
        assertTrue(Files.isRegularFile(store.sessionDir().resolve("good.txt")), "会话文件夹里真有这个文件");
        assertTrue(skipped.toString().contains("bad.txt"), "读不出来的要进清单：" + skipped);
        assertTrue(skipped.toString().contains("读不出来"), "清单里要说清为什么：" + skipped);
    }

    /**
     * Q1-1·24（2026-12-10）：强拆失败就写「强拆没成功」，不能再冒充「容器已强拆」。
     * 这里让 docker rm 抛错，看超时收场的文案。
     */
    @Test
    void timeoutDoesNotClaimTheContainerWasKilledWhenRemovalFails() throws Exception {
        WorkspaceStore store = store();
        RuntimeProbe.CommandRunner runner = (argv, timeout) -> {
            if (argv.size() > 1 && "run".equals(argv.get(1))) {
                return new RuntimeProbe.CmdResult(false, "", "", true);
            }
            if (argv.size() > 1 && "rm".equals(argv.get(1))) {
                throw new IllegalStateException("docker rm 失败");
            }
            return new RuntimeProbe.CmdResult(false, "", "", false);
        };
        RuntimeExecTool t = tool(store, null, runner, true);

        JsonNode out = runAndParse(t);

        String note = out.path("note").asText();
        assertTrue(note.contains("强拆没成功"), "拆失败要如实说：" + note);
        assertFalse(note.contains("容器已强拆"), "不许写「已强拆」：" + note);
    }
}

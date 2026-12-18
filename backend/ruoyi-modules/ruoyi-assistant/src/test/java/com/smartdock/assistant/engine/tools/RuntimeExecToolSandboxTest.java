package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.engine.core.AssistantRuntimeLimits;
import com.smartdock.assistant.engine.runtime.RuntimeConfig;
import com.smartdock.assistant.engine.runtime.RuntimeProbe;
import com.smartdock.assistant.engine.runtime.SandboxResourceConfig;
import com.smartdock.assistant.engine.runtime.SandboxRunner;
import com.smartdock.assistant.engine.runtime.StreamingCommandRunner;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 跑脚本工具的沙箱路线（运行环境与工具链板 R16-2 / R13，2026-12-09；替代旧的运行代理那一版）。
 *
 * <p>不连网、不起容器：{@link SandboxRunner} 用脚本化替身。钉住的是路线纪律：</p>
 * <ul>
 *   <li>绑了沙箱就走沙箱：一刀都不许落到本地执行器；命令、限时、任务号原样交过去；交回文件、退出码照实说；</li>
 *   <li>沙箱的错误码各说各的话（镜像 / 宿主目录 / 钥匙 / 连不上），没拿到回包先尽力杀；</li>
 *   <li>被打断先清标记再杀；写盘看门狗在沙箱路线强拆走 {@code kill}；没绑客户端＝本地路线照旧。</li>
 * </ul>
 */
@Tag("local")
class RuntimeExecToolSandboxTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    /** RuntimeConfig 的缺省上限（1 GB）：每个用例改小了必须在 @AfterEach 放回去 */
    private static final long DEFAULT_DISK_LIMIT_BYTES = 1024L * 1024 * 1024;

    private Path base;

    @AfterEach
    void clean() throws Exception {
        RuntimeConfig.publishDiskLimitForTest(DEFAULT_DISK_LIMIT_BYTES);
        if (base != null && Files.exists(base)) {
            try (var walk = Files.walk(base)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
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
        base = Files.createTempDirectory("exec-sandbox-");
        return new WorkspaceStore(base, "000000", 7L, "thread-sandbox");
    }

    /** 本地执行器的替身：沙箱路线下一刀都不许落到它身上；没绑客户端的那条测试拿它当真执行器用 */
    private static final class FakeLocalRunner implements RuntimeProbe.CommandRunner {
        final List<List<String>> calls = new ArrayList<>();
        private final Deque<RuntimeProbe.CmdResult> results = new ArrayDeque<>();

        FakeLocalRunner then(boolean ok, String out, String err, boolean timedOut) {
            results.add(new RuntimeProbe.CmdResult(ok, out, err, timedOut));
            return this;
        }

        @Override
        public RuntimeProbe.CmdResult run(List<String> argv, Duration timeout) {
            calls.add(argv);
            RuntimeProbe.CmdResult r = results.poll();
            return r == null ? new RuntimeProbe.CmdResult(false, "", "没摆结果", false) : r;
        }
    }

    /** 沙箱执行者的替身：主线程和看门狗线程会同时碰它，所以全程加锁 */
    private static final class ScriptedSandbox implements SandboxRunner {

        record Call(String jobId, String command, int timeoutSeconds, Path dir) {
        }

        final List<Call> runs = new ArrayList<>();
        final List<String> kills = new ArrayList<>();
        /** 替身「沙箱真跑了脚本」的那一下：往房间目录里写文件（默认什么都不做） */
        Consumer<Path> onRun;
        private final Deque<Object> script = new ArrayDeque<>();

        synchronized ScriptedSandbox then(Run run) {
            script.add(run);
            return this;
        }

        synchronized ScriptedSandbox thenThrow(SandboxRunException e) {
            script.add(e);
            return this;
        }

        synchronized ScriptedSandbox thenInterrupt() {
            script.add(new InterruptedException("测试摆的打断"));
            return this;
        }

        @Override
        public boolean configured() {
            return true;
        }

        @Override
        public Ping ping(Duration timeout) {
            return new Ping(true, "测试替身", "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", "/host/ws");
        }

        @Override
        public Ping pingQuick(Duration timeout) {
            return ping(timeout);
        }

        @Override
        public Probe probe(Path localDir, String jobId, Duration timeout) {
            return new Probe(true, 0, null, localDir.toString(), "", "", 1, List.of(), List.of());
        }

        @Override
        public Run run(Path localDir, String jobId, String command, int timeoutSeconds,
                       StreamingCommandRunner.OutputListener listener)
                throws SandboxRunException, InterruptedException {
            synchronized (this) {
                runs.add(new Call(jobId, command, timeoutSeconds, localDir));
            }
            if (onRun != null) {
                onRun.accept(localDir);
            }
            Object next;
            synchronized (this) {
                next = script.poll();
            }
            if (next instanceof SandboxRunException e) {
                throw e;
            }
            if (next instanceof InterruptedException e) {
                throw e;
            }
            if (next == null) {
                throw new SandboxRunException("INTERNAL", 0, "脚本没摆结果");
            }
            return (Run) next;
        }

        @Override
        public boolean kill(String jobId, Duration timeout) {
            synchronized (kills) {
                kills.add(jobId);
            }
            return true;
        }

        @Override
        public int sweepOrphans(Duration maxAge) {
            return 0;
        }

        synchronized List<Call> snapshot() {
            return new ArrayList<>(runs);
        }

        List<String> killed() {
            synchronized (kills) {
                return new ArrayList<>(kills);
            }
        }
    }

    private static RuntimeExecTool sandboxTool(WorkspaceStore store, SandboxRunner client,
                                               RuntimeProbe.CommandRunner runner) {
        return new RuntimeExecTool(store, null, "thread-sandbox",
            new AssistantRuntimeLimits.Limits(Duration.ofSeconds(60), "python:3.12-slim"),
            runner, () -> new RuntimeProbe.Step(true, "通过"), "docker", () -> client);
    }

    private static JsonNode runAndParse(RuntimeExecTool t) throws Exception {
        return JSON.readTree(t.run(Map.of("command", "python3 script.py")));
    }

    private static SandboxRunner.Run done(int exitCode, String stdout) {
        return new SandboxRunner.Run(exitCode == 0, exitCode, false, false, stdout, "", 350);
    }

    // ------------------------------------------------------------------
    // ① 跑通：命令、限时、任务号原样交过去；真实退出码；不带 image；文件交回
    // ------------------------------------------------------------------

    @Test
    void aSandboxRunPassesTheCommandThroughAndCopiesFilesBack() throws Exception {
        WorkspaceStore store = store();
        store.writeBytes("in.csv", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8), true);
        ScriptedSandbox sandbox = new ScriptedSandbox().then(done(3, "done\n"));
        sandbox.onRun = dir -> {
            try {
                Files.writeString(dir.resolve("result.csv"), "x\n1\n", StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        FakeLocalRunner localRunner = new FakeLocalRunner();

        JsonNode out = runAndParse(sandboxTool(store, sandbox, localRunner));

        assertEquals(0, localRunner.calls.size(), "绑了沙箱就不许在本机起 docker：" + localRunner.calls);
        List<ScriptedSandbox.Call> calls = sandbox.snapshot();
        assertEquals(1, calls.size(), "跑一次只调一次沙箱：" + calls.size());
        ScriptedSandbox.Call run = calls.get(0);
        assertTrue(run.jobId().matches("[0-9a-f]{12}"), "任务号是 12 位小写十六进制（不许带横线）：" + run.jobId());
        assertEquals("python3 script.py", run.command());
        assertEquals(60, run.timeoutSeconds(), "限时原样交过去");
        assertTrue(run.dir().toString().contains("exec-" + run.jobId()), "房间目录带任务号：" + run.dir());
        assertFalse(out.path("ok").asBoolean(), "退出码非 0 ＝ 脚本失败（和本地路线同一口径）：" + out);
        assertEquals(3, out.path("exitCode").asInt(), "exitCode 用沙箱回的真实值：" + out);
        assertFalse(out.has("image"), "沙箱路线不带 image（镜像由后端配置固定）：" + out);
        assertTrue(out.has("oomSuspected"), "oomSuspected 恒有：" + out);
        assertTrue(out.path("copiedBack").toString().contains("result.csv"), "结果文件交回会话文件夹：" + out);
        assertTrue(Files.isRegularFile(store.sessionDir().resolve("result.csv")), "结果文件交回会话文件夹");
        assertTrue(sandbox.killed().isEmpty(), "正常跑完不杀（server 自己拆）：" + sandbox.killed());
    }

    /** ② 服务端说 oom 就透出 oom */
    @Test
    void exit137FromTheSandboxIsReportedAsSuspectedOutOfMemory() throws Exception {
        WorkspaceStore store = store();
        ScriptedSandbox sandbox = new ScriptedSandbox()
            .then(new SandboxRunner.Run(false, 137, false, true, "", "", 100));

        JsonNode out = runAndParse(sandboxTool(store, sandbox, new FakeLocalRunner()));

        assertTrue(out.path("oomSuspected").asBoolean(), "服务端说 oom 就透出 oom：" + out);
        assertEquals(137, out.path("exitCode").asInt());
    }

    /** ②b 退出码 137 但服务端没说 oom：不许自己猜成内存超限（取证席 2026-12-09 P2-10） */
    @Test
    void exit137WithoutTheServerSayingOomIsNotReportedAsOutOfMemory() throws Exception {
        WorkspaceStore store = store();
        ScriptedSandbox sandbox = new ScriptedSandbox()
            .then(new SandboxRunner.Run(false, 137, false, false, "", "", 100));

        JsonNode out = runAndParse(sandboxTool(store, sandbox, new FakeLocalRunner()));

        assertFalse(out.path("oomSuspected").asBoolean(), "服务端没说 oom，不许自己猜：" + out);
        assertEquals(137, out.path("exitCode").asInt());
    }

    /** ③ 超时：和本地路线超时同一个样子，不交回 */
    @Test
    void aTimedOutSandboxRunComesBackLikeALocalTimeoutAndCopiesNothingBack() throws Exception {
        WorkspaceStore store = store();
        ScriptedSandbox sandbox = new ScriptedSandbox()
            .then(new SandboxRunner.Run(false, null, true, false, "partial", "", 60000));
        sandbox.onRun = dir -> {
            try {
                Files.writeString(dir.resolve("late.txt"), "x", StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };

        JsonNode out = runAndParse(sandboxTool(store, sandbox, new FakeLocalRunner()));

        assertTrue(out.path("timedOut").asBoolean(), out.toString());
        assertTrue(out.path("note").asText().contains("到限时"), out.toString());
        assertFalse(out.has("copiedBack"), "超时不交回：" + out);
        assertFalse(Files.exists(store.sessionDir().resolve("late.txt")), "没交回的文件不该落进会话文件夹");
        assertTrue(sandbox.killed().isEmpty(), "到点由 server 自己强杀，工具这边不再补刀：" + sandbox.killed());
    }

    // ------------------------------------------------------------------
    // ④ 沙箱的错误码各说各的话（一律先尽力杀、不交回）
    // ------------------------------------------------------------------

    private JsonNode runWithSandboxError(String code, int status, String words) throws Exception {
        WorkspaceStore store = store();
        ScriptedSandbox sandbox = new ScriptedSandbox()
            .thenThrow(new SandboxRunner.SandboxRunException(code, status, words));
        return runAndParse(sandboxTool(store, sandbox, new FakeLocalRunner()));
    }

    @Test
    void imageMissingSaysHowToBuildIt() throws Exception {
        JsonNode out = runWithSandboxError("IMAGE_MISSING", 409, "工具镜像 smartdock-tools:1.0 不在服务器上");
        assertEquals("RUNTIME", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("不在服务器上"), out.toString());
        assertFalse(out.has("copiedBack"));
    }

    @Test
    void imageNotPinnedSaysHowToPinIt() throws Exception {
        JsonNode out = runWithSandboxError("IMAGE_NOT_PINNED", 0, "镜像没按 digest 钉死");
        assertEquals("RUNTIME", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("digest"), out.toString());
    }

    /** HOST_PATH 不许出现本地路线的那句「宿主机上不是同一个位置」——沙箱路线的修法是把宿主目录告诉 server */
    @Test
    void hostPathSpeaksTheSandboxFixWithoutTheLocalPathMark() throws Exception {
        String json = runWithSandboxError("HOST_PATH_NOT_ALLOWED", 403,
            "沙箱服务不允许挂这个宿主目录").toString();
        JsonNode out = JSON.readTree(json);
        assertEquals("MOUNT", out.path("errorType").asText(), json);
        assertTrue(out.path("message").asText().contains("重新检测"), json);
        assertFalse(json.contains(RuntimeProbe.PATH_MARK),
            "「宿主机和容器里得是同一个路径」是本地路线的病，沙箱路线不许出现那句话：" + json);
    }

    @Test
    void hostWorkspaceUnsetSaysWhatToConfigure() throws Exception {
        JsonNode out = runWithSandboxError("HOST_WORKSPACE_UNSET", 0,
            "没配会话文件夹在宿主机上的位置");
        assertEquals("MOUNT", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("没挂进沙箱"), out.toString());
    }

    @Test
    void unauthorizedSaysCheckTheKeyWithoutEchoingIt() throws Exception {
        String json = runWithSandboxError("UNAUTHORIZED", 401, "沙箱服务不认这把钥匙").toString();
        JsonNode out = JSON.readTree(json);
        assertEquals("RUNTIME", out.path("errorType").asText(), json);
        assertTrue(out.path("message").asText().contains("SMARTDOCK_RUNTIME_SANDBOX_API_KEY"), json);
        assertFalse(json.contains("这把钥匙本身"), "话里不许出现钥匙本身：" + json);
        assertFalse(out.has("copiedBack"));
    }

    @Test
    void unreachableSaysTheResultWasNotCopiedBack() throws Exception {
        JsonNode out = runWithSandboxError("UNREACHABLE", 0, "连不上沙箱服务（OpenSandbox）");
        assertEquals("RUNTIME", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("没有交回"), out.toString());
        assertFalse(out.has("copiedBack"));
    }

    @Test
    void anUnknownCodeStillGetsAPlainSentence() throws Exception {
        JsonNode out = runWithSandboxError("CREATE_FAILED", 500, "服务端建不出房");
        assertEquals("SYSTEM", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("（CREATE_FAILED）"), out.toString());
        assertTrue(out.path("message").asText().contains("服务端建不出房"), "要带上服务端的原话：" + out);
    }

    /** 说不准房起没起：先尽力杀一刀再说话 */
    @Test
    void aSandboxErrorKillsBestEffortFirst() throws Exception {
        WorkspaceStore store = store();
        ScriptedSandbox sandbox = new ScriptedSandbox()
            .thenThrow(new SandboxRunner.SandboxRunException("INTERNAL", 500, "说不准"));
        runAndParse(sandboxTool(store, sandbox, new FakeLocalRunner()));
        assertEquals(1, sandbox.killed().size(), "报错后先尽力杀一刀：" + sandbox.killed());
        assertEquals(sandbox.snapshot().get(0).jobId(), sandbox.killed().get(0), "杀的是同一个任务号");
    }

    // ------------------------------------------------------------------
    // ⑤ 线程被打断：先清标记再杀，回 INTERRUPTED，标记还给外面
    // ------------------------------------------------------------------

    @Test
    void anInterruptedSandboxRunKillsTheRoomWithACleanFlagAndAnswersInterrupted() throws Exception {
        WorkspaceStore store = store();
        ScriptedSandbox sandbox = new ScriptedSandbox().thenInterrupt();
        sandbox.onRun = dir -> {
            try {
                Files.writeString(dir.resolve("late.txt"), "x", StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };

        JsonNode out;
        Thread.currentThread().interrupt();
        try {
            out = runAndParse(sandboxTool(store, sandbox, new FakeLocalRunner()));
            assertTrue(Thread.interrupted(), "「被打断」的标记要还给外面");
        } finally {
            Thread.interrupted();
        }

        assertEquals("INTERRUPTED", out.path("errorType").asText(), out.toString());
        assertFalse(out.has("copiedBack"), "被打断不交回：" + out);
        assertFalse(Files.exists(store.sessionDir().resolve("late.txt")), "没交回的文件不该落进会话文件夹");
        assertEquals(1, sandbox.killed().size(), "被打断要请 server 杀：" + sandbox.killed());
    }

    // ------------------------------------------------------------------
    // ⑥ 有没有绑客户端，决定走哪条路
    // ------------------------------------------------------------------

    @Test
    void withoutASandboxTheLocalRunnerIsUsedAndWithOneItIsNot() throws Exception {
        WorkspaceStore store = store();
        FakeLocalRunner localRunner = new FakeLocalRunner().then(true, "", "", false);
        RuntimeExecTool localTool = new RuntimeExecTool(store, null, "thread-sandbox",
            new AssistantRuntimeLimits.Limits(Duration.ofSeconds(60), "python:3.12-slim"),
            localRunner, () -> new RuntimeProbe.Step(true, "通过"), "docker", () -> null);
        assertTrue(JSON.readTree(localTool.run(Map.of("command", "ls"))).path("ok").asBoolean());
        assertEquals(1, localRunner.calls.size(), "没绑沙箱 ＝ 本地路线照旧");

        ScriptedSandbox sandbox = new ScriptedSandbox().then(done(0, ""));
        JsonNode out = runAndParse(sandboxTool(store, sandbox, localRunner));
        assertTrue(out.path("ok").asBoolean(), "退出码 0 ＝ 跑完：" + out);
        assertEquals(1, localRunner.calls.size(), "绑了沙箱 ＝ 本地执行器一次都不调：" + localRunner.calls);
    }

    // ------------------------------------------------------------------
    // ⑦ 写盘看门狗在沙箱路线：强拆走 kill，回 DISK
    // ------------------------------------------------------------------

    @Test
    void aBlownDiskBudgetOnTheSandboxRouteKillsTheSandboxAndAnswersDisk() throws Exception {
        RuntimeConfig.publishDiskLimitForTest(2L * 1024 * 1024);
        WorkspaceStore store = store();
        ScriptedSandbox sandbox = new ScriptedSandbox().then(done(0, ""));
        sandbox.onRun = dir -> {
            try (RandomAccessFile out = new RandomAccessFile(dir.resolve("huge.bin").toFile(), "rw")) {
                out.setLength(3L * 1024 * 1024);   // 稀疏文件：上限 2 MB，一上来写 3 MB
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };

        JsonNode out = runAndParse(sandboxTool(store, sandbox, new FakeLocalRunner()));

        assertEquals("DISK", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("拆小"), out.toString());
        assertFalse(out.has("copiedBack"), "写爆的那一趟不交回：" + out);
        assertEquals(1, sandbox.killed().size(), "看门狗强拆走沙箱的 kill：" + sandbox.killed());
        assertEquals(sandbox.snapshot().get(0).jobId(), sandbox.killed().get(0));
    }

    @Test
    void aDiskLimitSavedMidRunDoesNotChangeTheRunningSandboxLimitOrMessage() throws Exception {
        RuntimeConfig.publishDiskLimitForTest(2L * 1024 * 1024);
        WorkspaceStore store = store();
        ScriptedSandbox sandbox = new ScriptedSandbox().then(done(0, ""));
        sandbox.onRun = dir -> {
            // 脚本运行期间管理员保存了更大的磁盘上限：这一趟已按 2 MB 起跑，超限判定与文案仍用 2 MB
            SandboxResourceConfig.apply(1, 512, 2048);
            try (RandomAccessFile out = new RandomAccessFile(dir.resolve("huge.bin").toFile(), "rw")) {
                out.setLength(3L * 1024 * 1024);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };

        try {
            JsonNode out = runAndParse(sandboxTool(store, sandbox, new FakeLocalRunner()));
            assertEquals("DISK", out.path("errorType").asText(), out.toString());
            assertTrue(out.path("message").asText().contains("上限（2 MB"), out.toString());
        } finally {
            SandboxResourceConfig.applyDefaults();
        }
    }

    // ------------------------------------------------------------------
    // ⑧ 看门狗先动手（服务端回 137、还说像内存超限）：回 DISK，不许说成内存超限
    // ------------------------------------------------------------------

    @Test
    void aDiskKillIsNotReportedAsOutOfMemoryOnTheSandboxRoute() throws Exception {
        RuntimeConfig.publishDiskLimitForTest(2L * 1024 * 1024);
        WorkspaceStore store = store();
        ScriptedSandbox sandbox = new ScriptedSandbox()
            .then(new SandboxRunner.Run(false, 137, false, true, "", "", 50));
        sandbox.onRun = dir -> {
            try (RandomAccessFile out = new RandomAccessFile(dir.resolve("huge.bin").toFile(), "rw")) {
                out.setLength(3L * 1024 * 1024);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };

        JsonNode out = runAndParse(sandboxTool(store, sandbox, new FakeLocalRunner()));

        assertEquals("DISK", out.path("errorType").asText(), out.toString());
        assertFalse(out.path("oomSuspected").asBoolean(), "写盘超限不是内存超限：" + out);
        assertFalse(out.has("note") && out.path("note").asText().contains("内存超了上限"), out.toString());
        assertFalse(out.has("copiedBack"), out.toString());
    }
}

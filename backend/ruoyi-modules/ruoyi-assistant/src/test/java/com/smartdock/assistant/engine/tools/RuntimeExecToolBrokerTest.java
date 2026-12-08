package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.engine.core.AssistantRuntimeLimits;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeBrokerHolder;
import com.smartdock.assistant.engine.runtime.RuntimeBrokerClient;
import com.smartdock.assistant.engine.runtime.RuntimeConfig;
import com.smartdock.assistant.engine.runtime.RuntimeProbe;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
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
 * 跑脚本工具的 broker 路线（W3b 附录 A.2 ③ / A.3，2026-12-08）。
 *
 * <p>不连网：{@link RuntimeBrokerClient.Transport} 用脚本化替身（照 {@code RuntimeBrokerClientTest} 的写法），
 * 本地执行器换成一个「被调就记账」的替身——broker 路线下一刀都不许落到它身上。钉住的是路线纪律：</p>
 * <ul>
 *   <li>绑了客户端就走 broker：领票 → 跑（票不是长期令牌、dir 是 {@code <根>/tmp/exec-<jobId>}、等 timeout+45 秒）→ 交回；</li>
 *   <li>broker 的错误码各说各的话；没拿到回包先尽力杀，再说「这一趟没跑」；被打断先清标记再杀；</li>
 *   <li>没绑客户端＝本地路线照旧；写盘看门狗在 broker 路线强拆走 {@code /v1/kill}。</li>
 * </ul>
 */
@Tag("local")
class RuntimeExecToolBrokerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    /** 长期令牌（假货）：只允许出现在领票那一发请求的鉴权头里，跑 / 杀都必须用票 */
    private static final String TOKEN = "long-term-token-for-tests";
    private static final String BASE = "http://127.0.0.1:8090";
    private static final String TICKET_JSON =
        "{\"ok\":true,\"ticket\":\"broker-ticket-for-test\",\"expiresInSeconds\":30}";
    private static final String KILL_JSON = "{\"ok\":true,\"killed\":true}";
    /** RuntimeConfig 的缺省上限（1 GB）：每个用例改小了必须在 @AfterEach 放回去 */
    private static final long DEFAULT_DISK_LIMIT_BYTES = 1024L * 1024 * 1024;

    private Path base;

    @AfterEach
    void clean() throws Exception {
        AssistantRuntimeBrokerHolder.bind(null);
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
        base = Files.createTempDirectory("exec-broker-");
        return new WorkspaceStore(base, "000000", 7L, "thread-broker");
    }

    /** 本地执行器的替身：broker 路线下一刀都不许落到它身上；没绑客户端的那条测试拿它当真执行器用 */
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

    /** 脚本化替身（照 RuntimeBrokerClientTest 的写法）。看门狗线程和主线程会同时碰它，所以全程加锁 */
    private static final class ScriptedTransport implements RuntimeBrokerClient.Transport {

        record Call(String method, String url, String authorization, String body, Duration timeout,
                    boolean threadInterrupted) {
        }

        private final List<Call> calls = new ArrayList<>();
        /** 替身「broker 真跑了脚本」的那一下：往房间目录里写文件（默认什么都不做） */
        Consumer<Path> onRun;
        private final Deque<Object> script = new ArrayDeque<>();

        synchronized ScriptedTransport then(RuntimeBrokerClient.Reply reply) {
            script.add(reply);
            return this;
        }

        synchronized ScriptedTransport thenThrow(IOException e) {
            script.add(e);
            return this;
        }

        synchronized ScriptedTransport thenInterrupt() {
            script.add(new InterruptedException("测试摆的打断"));
            return this;
        }

        @Override
        public synchronized RuntimeBrokerClient.Reply call(String method, String url, String authorization,
                                                           String bodyJson, Duration timeout)
                throws IOException, InterruptedException {
            synchronized (calls) {
                calls.add(new Call(method, url, authorization, bodyJson, timeout, Thread.currentThread().isInterrupted()));
            }
            if (onRun != null && bodyJson != null && url.endsWith("/v1/run")) {
                try {
                    onRun.accept(Path.of(JSON.readTree(bodyJson).path("dir").asText()));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
            Object next = script.poll();
            if (next instanceof IOException e) {
                throw e;
            }
            if (next instanceof InterruptedException e) {
                throw e;
            }
            if (next == null) {
                throw new IOException("脚本没摆结果");
            }
            return (RuntimeBrokerClient.Reply) next;
        }

        private List<Call> snapshot() {
            synchronized (calls) {
                return new ArrayList<>(calls);
            }
        }
    }

    private static RuntimeBrokerClient client(ScriptedTransport transport) {
        return new RuntimeBrokerClient(BASE, TOKEN, transport);
    }

    private static RuntimeBrokerClient.Reply ok(String json) {
        return new RuntimeBrokerClient.Reply(200, json);
    }

    private static RuntimeBrokerClient.Reply error(int status, String code, String message) {
        ObjectNode n = JSON.createObjectNode();
        n.put("ok", false);
        n.put("error", code);
        n.put("message", message);
        return new RuntimeBrokerClient.Reply(status, n.toString());
    }

    /** 绑了 broker 的工具（supplier 显式传入，不走静态桥） */
    private static RuntimeExecTool brokerTool(WorkspaceStore store, RuntimeBrokerClient brokerClient,
                                              RuntimeProbe.CommandRunner runner) {
        return new RuntimeExecTool(store, null, "thread-broker",
            new AssistantRuntimeLimits.Limits(Duration.ofSeconds(60), "python:3.12-slim"),
            runner, () -> new RuntimeProbe.Step(true, "通过"), "docker", () -> brokerClient);
    }

    private static JsonNode runAndParse(RuntimeExecTool t) throws Exception {
        return JSON.readTree(t.run(Map.of("command", "python3 script.py")));
    }

    // ------------------------------------------------------------------
    // ① 跑通：领票 → 跑（票、任务号、目录形状、等待时长）→ 真实退出码、不带 image、文件交回
    // ------------------------------------------------------------------

    @Test
    void aBrokerRunTicketsRunsAndCopiesFilesBack() throws Exception {
        WorkspaceStore store = store();
        store.writeBytes("in.csv", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8), true);
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .then(ok("{\"ok\":true,\"exitCode\":3,\"timedOut\":false,\"oomSuspected\":false,"
                + "\"stdout\":\"done\\n\",\"stderr\":\"\",\"durationMs\":350}"));
        transport.onRun = dir -> {
            try {
                Files.writeString(dir.resolve("result.csv"), "x\n1\n", StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        FakeLocalRunner localRunner = new FakeLocalRunner();

        JsonNode out = runAndParse(brokerTool(store, client(transport), localRunner));

        assertEquals(0, localRunner.calls.size(), "绑了 broker 就不许在本机起 docker：" + localRunner.calls);
        List<ScriptedTransport.Call> calls = transport.snapshot();
        assertEquals(2, calls.size(), "先领票、再跑：" + calls.size());
        ScriptedTransport.Call ticket = calls.get(0);
        assertTrue(ticket.url().endsWith("/v1/ticket"), ticket.url());
        assertEquals("Bearer " + TOKEN, ticket.authorization(), "领票用长期令牌");
        String jobId = JSON.readTree(ticket.body()).path("jobId").asText();
        assertTrue(jobId.matches("[0-9a-f]{12}"), "任务号是 12 位小写十六进制（不许带横线）：" + jobId);
        ScriptedTransport.Call run = calls.get(1);
        assertTrue(run.url().endsWith("/v1/run"), run.url());
        assertTrue(run.body().contains("\"jobId\":\"" + jobId + "\""), "跑的任务号和票绑的是同一个：" + run.body());
        String expectedDir = WorkspacePaths.baseOf(store.sessionDir()).resolve("tmp").resolve("exec-" + jobId)
            .toString().replace('\\', '/');
        assertTrue(run.body().contains("\"dir\":\"" + expectedDir + "\""), "目录恰好是 <根>/tmp/exec-<jobId>：" + run.body());
        assertTrue(run.body().contains("\"command\":\"python3 script.py\""), run.body());
        assertTrue(run.body().contains("\"timeoutSeconds\":60"), run.body());
        assertEquals("Bearer broker-ticket-for-test", run.authorization(), "跑用的是票，不是长期令牌");
        assertFalse(run.authorization().equals("Bearer " + TOKEN), "长期令牌不许出现在 /v1/run 上");
        assertEquals(Duration.ofSeconds(105), run.timeout(), "等 broker 的时间是 timeoutSeconds + 45");
        assertFalse(out.path("ok").asBoolean(), "退出码非 0 ＝ 脚本失败（和本地路线同一口径）：" + out);
        assertEquals(3, out.path("exitCode").asInt(), "exitCode 用 broker 回的真实值：" + out);
        assertFalse(out.has("image"), "broker 路线不带 image（镜像由 broker 固定）：" + out);
        assertTrue(out.has("oomSuspected"), "oomSuspected 恒有：" + out);
        assertTrue(Files.isRegularFile(store.sessionDir().resolve("result.csv")), "结果文件交回会话文件夹");
    }

    /** ② broker 说 oom 就透出 oom */
    @Test
    void exit137FromTheBrokerIsReportedAsSuspectedOutOfMemory() throws Exception {
        WorkspaceStore store = store();
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .then(ok("{\"ok\":true,\"exitCode\":137,\"timedOut\":false,\"oomSuspected\":true,"
                + "\"stdout\":\"\",\"stderr\":\"\",\"durationMs\":100}"));

        JsonNode out = runAndParse(brokerTool(store, client(transport), new FakeLocalRunner()));

        assertTrue(out.path("oomSuspected").asBoolean(), "broker 说 oom 就透出 oom：" + out);
        assertEquals(137, out.path("exitCode").asInt());
    }

    /** ③ broker 说超时：和本地路线超时同一个样子，不交回 */
    @Test
    void aTimedOutBrokerRunComesBackLikeALocalTimeoutAndCopiesNothingBack() throws Exception {
        WorkspaceStore store = store();
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .then(ok("{\"ok\":true,\"exitCode\":null,\"timedOut\":true,\"oomSuspected\":false,"
                + "\"stdout\":\"partial\",\"stderr\":\"\",\"durationMs\":60000}"));
        transport.onRun = dir -> {
            try {
                Files.writeString(dir.resolve("late.txt"), "x", StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };

        JsonNode out = runAndParse(brokerTool(store, client(transport), new FakeLocalRunner()));

        assertTrue(out.path("timedOut").asBoolean(), out.toString());
        assertTrue(out.path("note").asText().contains("到限时"), out.toString());
        assertFalse(out.has("copiedBack"), "超时不交回：" + out);
        assertFalse(Files.exists(store.sessionDir().resolve("late.txt")), "没交回的文件不该落进会话文件夹");
    }

    // ------------------------------------------------------------------
    // ④ broker 的错误码各说各的话（附录 A.2 ③ 的表，一律不交回）
    // ------------------------------------------------------------------

    private JsonNode runWithBrokerError(String code, int status, String brokerWords) throws Exception {
        WorkspaceStore store = store();
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .then(error(status, code, brokerWords));
        return runAndParse(brokerTool(store, client(transport), new FakeLocalRunner()));
    }

    @Test
    void busySaysComeBackLater() throws Exception {
        JsonNode out = runWithBrokerError("BUSY", 200, "并发名额已满");
        assertEquals("BUSY", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("已经有别的脚本在跑"), out.toString());
        assertTrue(out.path("message").asText().contains("并发名额已满"), "要带上 broker 的原话：" + out);
        assertFalse(out.has("copiedBack"));
    }

    @Test
    void imageMissingSaysHowToBuildIt() throws Exception {
        JsonNode out = runWithBrokerError("IMAGE_MISSING", 409, "工具镜像 smartdock-tools:1.0 还没构建");
        assertEquals("RUNTIME", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("还没构建"), out.toString());
        assertFalse(out.has("copiedBack"));
    }

    /** PATH_UNMAPPED 不许出现本地路线的那句「宿主机上不是同一个位置」——broker 路线的修法是挂卷 */
    @Test
    void pathUnmappedSpeaksTheVolumeFixWithoutTheLocalPathMark() throws Exception {
        String json = runWithBrokerError("PATH_UNMAPPED", 409, "后端容器的 /app/data/assistant-workspace 不在任何挂载上").toString();
        JsonNode out = JSON.readTree(json);
        assertEquals("MOUNT", out.path("errorType").asText(), json);
        assertTrue(out.path("message").asText().contains("重新检测"), json);
        assertFalse(json.contains(RuntimeProbe.PATH_MARK),
            "「宿主机和容器里得是同一个路径」是本地路线的病，broker 路线不许出现那句话：" + json);
    }

    @Test
    void unauthorizedSaysCheckTheTokensWithoutEchoingIt() throws Exception {
        String json = runWithBrokerError("UNAUTHORIZED", 401, "令牌不对").toString();
        JsonNode out = JSON.readTree(json);
        assertEquals("RUNTIME", out.path("errorType").asText(), json);
        assertTrue(out.path("message").asText().contains("SMARTDOCK_RUNTIME_BROKER_TOKEN"), json);
        assertFalse(json.contains(TOKEN), "话里不许出现令牌本身：" + json);
        assertFalse(out.has("copiedBack"));
    }

    @Test
    void dockerErrorSaysTheBrokerSideDockerIsDown() throws Exception {
        JsonNode out = runWithBrokerError("DOCKER_ERROR", 502, "docker version 没成功：cannot connect to daemon");
        assertEquals("RUNTIME", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("连不上 Docker"), out.toString());
        assertFalse(out.has("copiedBack"));
    }

    // ------------------------------------------------------------------
    // 主审审 W3b（2026-12-08）：哪些错误码要先尽力杀一次；看门狗的结论不被内存超限盖掉；给模型的话也是人话
    // ------------------------------------------------------------------

    /** 认识的「小房间还没起就拒了」的码：不杀（白跑两趟请求，还多领一张票） */
    private static final List<String> REJECTED_BEFORE_START = List.of(
        "BUSY", "IMAGE_MISSING", "PATH_UNMAPPED", "PATH_FORBIDDEN", "UNAUTHORIZED",
        "TICKET_EXPIRED", "TICKET_USED", "TICKET_MISMATCH", "BAD_REQUEST", "NOT_FOUND", "DOCKER_ERROR");

    @Test
    void codesThatRejectBeforeTheRoomStartsDoNotKill() throws Exception {
        WorkspaceStore store = store();
        for (String code : REJECTED_BEFORE_START) {
            ScriptedTransport transport = new ScriptedTransport()
                .then(ok(TICKET_JSON))
                .then(error(409, code, "拒了"));

            runAndParse(brokerTool(store, client(transport), new FakeLocalRunner()));

            List<ScriptedTransport.Call> calls = transport.snapshot();
            assertEquals(2, calls.size(), code + "：小房间没起就拒了，只许有领票和跑这两趟：" + calls.size());
        }
    }

    /** 说不准小房间起没起的码（broker 内部错误、看不懂的回包、以后新加的码）：先尽力杀一次再说话，宁可贵一刀 */
    @Test
    void codesThatLeaveTheRoomStateUnknownKillBestEffortFirst() throws Exception {
        WorkspaceStore store = store();
        for (String code : List.of("INTERNAL", "BAD_REPLY", "SOMETHING_NEW")) {
            ScriptedTransport transport = new ScriptedTransport()
                .then(ok(TICKET_JSON))
                .then(error(500, code, "说不准"))
                .then(ok(TICKET_JSON))
                .then(ok(KILL_JSON));

            JsonNode out = runAndParse(brokerTool(store, client(transport), new FakeLocalRunner()));

            List<ScriptedTransport.Call> calls = transport.snapshot();
            assertEquals(4, calls.size(), code + "：跑 ＋ 尽力杀（杀自己也要先领票）：" + calls.size());
            assertTrue(calls.get(3).url().endsWith("/v1/kill"), code + "：" + calls.get(3).url());
            assertFalse(out.has("copiedBack"), code + "：" + out);
        }
    }

    /** 看门狗先动了手（broker 回 137、还说像内存超限）：这一趟回 DISK，不许说成内存超限、不许带「内存超了上限」那句 */
    @Test
    void aDiskKillIsNotReportedAsOutOfMemoryOnTheBrokerRoute() throws Exception {
        RuntimeConfig.publishDiskLimitForTest(2L * 1024 * 1024);
        WorkspaceStore store = store();
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .then(ok("{\"ok\":true,\"exitCode\":137,\"timedOut\":false,\"oomSuspected\":true,"
                + "\"stdout\":\"\",\"stderr\":\"\",\"durationMs\":50}"))
            .then(ok(TICKET_JSON))
            .then(ok(KILL_JSON));
        transport.onRun = dir -> {
            try (RandomAccessFile out = new RandomAccessFile(dir.resolve("huge.bin").toFile(), "rw")) {
                out.setLength(3L * 1024 * 1024);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };

        JsonNode out = runAndParse(brokerTool(store, client(transport), new FakeLocalRunner()));

        assertEquals("DISK", out.path("errorType").asText(), out.toString());
        assertFalse(out.path("oomSuspected").asBoolean(), "写盘超限不是内存超限：" + out);
        assertFalse(out.has("note") && out.path("note").asText().contains("内存超了上限"), out.toString());
        assertFalse(out.has("copiedBack"), out.toString());
    }

    /** 给模型看的话也要翻成人话：连接被拒绝不能只甩 Java 的原话（模型照着讲给用户听） */
    @Test
    void aRefusedConnectionIsTranslatedForTheModelToo() throws Exception {
        WorkspaceStore store = store();
        ScriptedTransport transport = new ScriptedTransport()
            .thenThrow(new ConnectException("Connection refused: no further information"))
            .thenThrow(new ConnectException("Connection refused: no further information"));

        JsonNode out = runAndParse(brokerTool(store, client(transport), new FakeLocalRunner()));

        assertEquals("RUNTIME", out.path("errorType").asText(), out.toString());
        String message = out.path("message").asText();
        assertTrue(message.contains("连接被拒绝"), message);
        assertTrue(message.contains("没有服务在听"), message);
        assertTrue(message.contains("Connection refused"), "原文也要留：" + message);
    }

    @Test
    void ticketExpiredSaysRetry() throws Exception {
        JsonNode out = runWithBrokerError("TICKET_EXPIRED", 401, "票过期了");
        assertEquals("SYSTEM", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("没认这一趟的票"), out.toString());
        assertTrue(out.path("message").asText().contains("再试一次"), out.toString());
    }

    @Test
    void ticketUsedSaysRetry() throws Exception {
        JsonNode out = runWithBrokerError("TICKET_USED", 401, "票已经被人用掉");
        assertEquals("SYSTEM", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("没认这一趟的票"), out.toString());
    }

    @Test
    void ticketMismatchSaysRetry() throws Exception {
        JsonNode out = runWithBrokerError("TICKET_MISMATCH", 403, "票和任务号对不上");
        assertEquals("SYSTEM", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("没认这一趟的票"), out.toString());
    }

    @Test
    void badRequestSaysTheBrokerRefusedIt() throws Exception {
        JsonNode out = runWithBrokerError("BAD_REQUEST", 400, "timeoutSeconds 必须是 1–600 的整数");
        assertEquals("SYSTEM", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("不接受这次请求"), out.toString());
        assertFalse(out.has("copiedBack"));
    }

    @Test
    void badReplyNamesTheHttpStatus() throws Exception {
        JsonNode out = runWithBrokerError("BAD_REPLY", 502, "运行代理回了看不懂的内容");
        assertEquals("SYSTEM", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("看不懂的内容（HTTP 502）"), out.toString());
    }

    @Test
    void anUnknownCodeStillGetsAPlainSentence() throws Exception {
        JsonNode out = runWithBrokerError("PATH_FORBIDDEN", 403, "目录越界");
        assertEquals("SYSTEM", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("（PATH_FORBIDDEN）"), out.toString());
        assertTrue(out.path("message").asText().contains("目录越界"), "要带上 broker 的原话：" + out);
    }

    // ------------------------------------------------------------------
    // ⑤⑥ 没拿到回包：先尽力杀，再说话
    // ------------------------------------------------------------------

    /** 等回话超时：RUNTIME ＋ 之后有领票 ＋ 有 kill（这一趟可能已经在 broker 那边跑起来了） */
    @Test
    void whenTheBrokerNeverAnswersTheJobIsKilledAndTheRunIsReported() throws Exception {
        WorkspaceStore store = store();
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .thenThrow(new HttpTimeoutException("request timeout"))
            .then(ok(TICKET_JSON))
            .then(ok(KILL_JSON));

        JsonNode out = runAndParse(brokerTool(store, client(transport), new FakeLocalRunner()));

        assertEquals("RUNTIME", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("等运行代理回话超过了 105 秒"), out.toString());
        assertFalse(out.has("copiedBack"));
        List<ScriptedTransport.Call> calls = transport.snapshot();
        assertEquals(4, calls.size(), "跑 ＋ 杀（杀自己也要先领票）：" + calls.size());
        assertTrue(calls.get(2).url().endsWith("/v1/ticket"), calls.get(2).url());
        assertTrue(calls.get(3).url().endsWith("/v1/kill"), calls.get(3).url());
        assertTrue(calls.get(3).authorization().startsWith("Bearer broker-ticket-for-test"), "杀用票：" + calls.get(3).authorization());
    }

    /** 连不上 broker：同样先杀，话里带「叫不到运行代理」和地址 */
    @Test
    void whenTheBrokerIsUnreachableTheReplySaysSo() throws Exception {
        WorkspaceStore store = store();
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .thenThrow(new IOException("Connection refused: no further information"))
            .then(ok(TICKET_JSON))
            .then(ok(KILL_JSON));

        JsonNode out = runAndParse(brokerTool(store, client(transport), new FakeLocalRunner()));

        assertEquals("RUNTIME", out.path("errorType").asText(), out.toString());
        String message = out.path("message").asText();
        assertTrue(message.contains("叫不到运行代理"), message);
        assertTrue(message.contains(BASE), "要说清是哪个地址叫不到：" + message);
        assertFalse(message.contains(TOKEN), "话里不许出现令牌：" + message);
        List<ScriptedTransport.Call> calls = transport.snapshot();
        assertEquals(4, calls.size(), "跑 ＋ 尽力杀：" + calls.size());
        assertTrue(calls.get(3).url().endsWith("/v1/kill"), calls.get(3).url());
    }

    // ------------------------------------------------------------------
    // ⑦ 线程被打断：先清标记再杀，回 INTERRUPTED，标记还给外面
    // ------------------------------------------------------------------

    @Test
    void anInterruptedBrokerRunKillsTheRoomWithACleanFlagAndAnswersInterrupted() throws Exception {
        WorkspaceStore store = store();
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .thenInterrupt()
            .then(ok(TICKET_JSON))
            .then(ok(KILL_JSON));
        transport.onRun = dir -> {
            try {
                Files.writeString(dir.resolve("late.txt"), "x", StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };

        JsonNode out;
        Thread.currentThread().interrupt();
        try {
            out = runAndParse(brokerTool(store, client(transport), new FakeLocalRunner()));
            assertTrue(Thread.interrupted(), "「被打断」的标记要还给外面");
        } finally {
            Thread.interrupted();
        }

        assertEquals("INTERRUPTED", out.path("errorType").asText(), out.toString());
        assertFalse(out.has("copiedBack"), "被打断不交回：" + out);
        assertFalse(Files.exists(store.sessionDir().resolve("late.txt")), "没交回的文件不该落进会话文件夹");
        List<ScriptedTransport.Call> calls = transport.snapshot();
        assertEquals(4, calls.size());
        assertFalse(calls.get(2).threadInterrupted(), "领 kill 的票时线程身上不许带打断标记（带标记发请求会被立刻打断）");
        assertFalse(calls.get(3).threadInterrupted(), "发 kill 时线程身上不许带打断标记");
    }

    // ------------------------------------------------------------------
    // ⑧ 有没有绑客户端，决定走哪条路
    // ------------------------------------------------------------------

    @Test
    void withoutABrokerTheLocalRunnerIsUsedAndWithOneItIsNot() throws Exception {
        // 没绑（静态桥是 null）：走本地路线，本地执行器被调
        AssistantRuntimeBrokerHolder.bind(null);
        WorkspaceStore store = store();
        FakeLocalRunner localRunner = new FakeLocalRunner().then(true, "", "", false);
        RuntimeExecTool localTool = new RuntimeExecTool(store, null, "thread-broker",
            new AssistantRuntimeLimits.Limits(Duration.ofSeconds(60), "python:3.12-slim"),
            localRunner, () -> new RuntimeProbe.Step(true, "通过"), "docker");
        assertTrue(JSON.readTree(localTool.run(Map.of("command", "ls"))).path("ok").asBoolean());
        assertEquals(1, localRunner.calls.size(), "没绑 broker ＝ 本地路线照旧");

        // 绑了：本地执行器一次都不调
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .then(ok("{\"ok\":true,\"exitCode\":0,\"timedOut\":false,\"oomSuspected\":false,"
                + "\"stdout\":\"\",\"stderr\":\"\",\"durationMs\":20}"));
        JsonNode out = runAndParse(brokerTool(store, client(transport), localRunner));
        assertTrue(out.path("ok").asBoolean(), "退出码 0 ＝ 跑完：" + out);
        assertEquals(1, localRunner.calls.size(), "绑了 broker ＝ 本地执行器一次都不调：" + localRunner.calls);
    }

    // ------------------------------------------------------------------
    // ⑨ 写盘看门狗在 broker 路线：强拆走 /v1/kill，回 DISK
    // ------------------------------------------------------------------

    @Test
    void aBlownDiskBudgetOnTheBrokerRouteKillsViaTheBrokerAndAnswersDisk() throws Exception {
        RuntimeConfig.publishDiskLimitForTest(2L * 1024 * 1024);
        WorkspaceStore store = store();
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .then(ok("{\"ok\":true,\"exitCode\":0,\"timedOut\":false,\"oomSuspected\":false,"
                + "\"stdout\":\"\",\"stderr\":\"\",\"durationMs\":50}"))
            .then(ok(TICKET_JSON))
            .then(ok(KILL_JSON));
        transport.onRun = dir -> {
            try (RandomAccessFile out = new RandomAccessFile(dir.resolve("huge.bin").toFile(), "rw")) {
                out.setLength(3L * 1024 * 1024);   // 稀疏文件：上限 2 MB，一上来写 3 MB
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };

        JsonNode out = runAndParse(brokerTool(store, client(transport), new FakeLocalRunner()));

        assertEquals("DISK", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("拆小"), out.toString());
        assertFalse(out.has("copiedBack"), "写爆的那一趟不交回：" + out);
        List<ScriptedTransport.Call> calls = transport.snapshot();
        assertEquals(4, calls.size(), "跑 ＋ broker 杀（含领票）：" + calls.size());
        assertTrue(calls.get(2).url().endsWith("/v1/ticket"), calls.get(2).url());
        assertTrue(calls.get(3).url().endsWith("/v1/kill"), "看门狗强拆走的是 broker 的 kill：" + calls.get(3).url());
    }
}

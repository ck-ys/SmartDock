package com.smartdock.assistant.engine.runtime;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 运行代理（broker）客户端（运行环境与工具链板 R2-1，2026-12-08）。
 *
 * <p>不连网：{@link RuntimeBrokerClient.Transport} 用脚本化替身，把 broker 的回包摆成队列。
 * 钉住的是协议纪律：跑 / 体检 / 杀 之前先领票、票绑任务号、令牌只出现在鉴权头、
 * broker 的错误码原样带到 {@link RuntimeBrokerClient.BrokerException} 上。</p>
 */
@Tag("local")
class RuntimeBrokerClientTest {

    private static final String TOKEN = "sekret-token-16chars";
    private static final String BASE = "http://127.0.0.1:8090";

    /** 脚本化替身：记录每次调用（method / url / authorization / body），按队列回 Reply 或抛异常 */
    private static final class ScriptedTransport implements RuntimeBrokerClient.Transport {
        record Call(String method, String url, String authorization, String body) {
        }

        final List<Call> calls = new ArrayList<>();
        private final Deque<Object> script = new ArrayDeque<>();

        ScriptedTransport then(RuntimeBrokerClient.Reply reply) {
            script.add(reply);
            return this;
        }

        ScriptedTransport thenThrow(IOException e) {
            script.add(e);
            return this;
        }

        ScriptedTransport thenInterrupt() {
            script.add(new InterruptedException("测试摆的打断"));
            return this;
        }

        @Override
        public RuntimeBrokerClient.Reply call(String method, String url, String authorization, String bodyJson,
                                              Duration timeout) throws IOException, InterruptedException {
            calls.add(new Call(method, url, authorization, bodyJson));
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
    }

    private static RuntimeBrokerClient client(ScriptedTransport transport) {
        return new RuntimeBrokerClient(BASE, TOKEN, transport);
    }

    private static RuntimeBrokerClient.Reply ok(String json) {
        return new RuntimeBrokerClient.Reply(200, json);
    }

    private static RuntimeBrokerClient.Reply error(int status, String code, String message) {
        return new RuntimeBrokerClient.Reply(status,
            "{\"ok\":false,\"error\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }

    private static final String PING_JSON = "{\"ok\":true,"
        + "\"docker\":{\"serverVersion\":\"27.1.1\"},"
        + "\"image\":{\"ref\":\"smartdock-tools:1.0\",\"present\":true},"
        + "\"policy\":{\"workspaceRoot\":\"/app/data/assistant-workspace\"},"
        + "\"host\":{\"diskFreeBytes\":13958643712,\"diskTotalBytes\":512110190592,\"buildCacheReclaimable\":\"1.2GB\"},"
        + "\"jobs\":{\"running\":1,\"max\":2},"
        + "\"missing\":[{\"key\":\"libreoffice\",\"label\":\"LibreOffice\",\"impact\":\"docx / xlsx / pptx 转 PDF 会失败。\"}],"
        + "\"readyTools\":[\"python\",\"pandas\"],"
        + "\"ready\":false}";

    @Test
    void pingSendsBearerTokenAndParsesEverySection() throws Exception {
        ScriptedTransport transport = new ScriptedTransport().then(ok(PING_JSON));

        RuntimeBrokerClient.Ping ping = client(transport).ping(Duration.ofSeconds(5));

        assertEquals(1, transport.calls.size());
        ScriptedTransport.Call call = transport.calls.get(0);
        assertEquals("GET", call.method());
        assertTrue(call.url().startsWith(BASE) && call.url().endsWith("/v1/ping"), call.url());
        assertEquals("Bearer " + TOKEN, call.authorization(), "长期密钥只出现在鉴权头");
        assertNull(call.body(), "ping 没有请求体");
        assertTrue(ping.imagePresent());
        assertEquals("smartdock-tools:1.0", ping.imageRef());
        assertEquals("27.1.1", ping.dockerVersion());
        assertEquals(13958643712L, ping.diskFreeBytes());
        assertEquals(512110190592L, ping.diskTotalBytes());
        assertEquals("1.2GB", ping.buildCacheReclaimable());
        assertEquals(1, ping.jobsRunning());
        assertEquals(2, ping.jobsMax());
        assertEquals(1, ping.missing().size());
        assertEquals("LibreOffice", ping.missing().get(0).label());
        assertTrue(ping.missing().get(0).impact().contains("转 PDF 会失败"));
        assertEquals(List.of("python", "pandas"), ping.readyTools());
        assertFalse(ping.ready(), "ready 照 broker 报的来，客户端不自己加工");
        assertEquals("/app/data/assistant-workspace", ping.workspaceRoot());
    }

    @Test
    void unauthorizedSurfacesAsBrokerExceptionWithoutEchoingTheToken() throws Exception {
        ScriptedTransport transport = new ScriptedTransport()
            .then(error(401, "UNAUTHORIZED", "令牌不对"));

        RuntimeBrokerClient.BrokerException e = assertThrows(RuntimeBrokerClient.BrokerException.class,
            () -> client(transport).ping(Duration.ofSeconds(5)));

        assertEquals("UNAUTHORIZED", e.code());
        assertEquals(401, e.httpStatus());
        assertTrue(e.getMessage().contains("令牌不对"), e.getMessage());
        assertFalse(String.valueOf(e.getMessage()).contains(TOKEN), "异常消息里不许出现令牌本身");
    }

    private static final String TICKET_JSON = "{\"ok\":true,\"ticket\":\"ticket-abc123\",\"expiresInSeconds\":30}";
    private static final String RUN_JSON = "{\"ok\":true,\"exitCode\":0,\"timedOut\":false,\"oomSuspected\":false,"
        + "\"stdout\":\"hi\\n\",\"stderr\":\"\",\"durationMs\":300}";

    @Test
    void runTakesATicketFirstThenSpendsItOnRun() throws Exception {
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .then(ok(RUN_JSON));

        RuntimeBrokerClient.Run run = client(transport)
            .run(Path.of("/app/data/assistant-workspace/tmp/exec-aaaaaaaaaaaa"), "aaaaaaaaaaaa", "echo hi", 60,
                Duration.ofSeconds(10));

        assertEquals(2, transport.calls.size(), "先领票、再跑");
        ScriptedTransport.Call ticket = transport.calls.get(0);
        assertEquals("POST", ticket.method());
        assertTrue(ticket.url().endsWith("/v1/ticket"), ticket.url());
        assertEquals("Bearer " + TOKEN, ticket.authorization(), "领票用长期密钥");
        assertTrue(ticket.body().contains("aaaaaaaaaaaa"), "票绑任务号：" + ticket.body());
        ScriptedTransport.Call runCall = transport.calls.get(1);
        assertEquals("POST", runCall.method());
        assertTrue(runCall.url().endsWith("/v1/run"), runCall.url());
        assertEquals("Bearer ticket-abc123", runCall.authorization(), "跑用刚领的票，不是长期密钥");
        assertTrue(runCall.body().contains("\"command\":\"echo hi\""), runCall.body());
        assertTrue(runCall.body().contains("\"timeoutSeconds\":60"), runCall.body());
        assertEquals(0, run.exitCode());
        assertFalse(run.timedOut());
        assertFalse(run.oomSuspected());
        assertEquals("hi", run.stdout().trim());
    }

    @Test
    void probeBodyHasForwardSlashesAndTheFixedFileName() throws Exception {
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .then(ok("{\"ok\":true,\"mountOk\":true,\"exitCode\":0,"
                + "\"facts\":{\"uid\":\"65534\",\"net\":[\"lo\"],\"memoryMaxBytes\":805306368,\"pidsMax\":128,"
                + "\"capEff\":\"0000000000000000\",\"rootReadOnly\":true},"
                + "\"mappedDir\":\"/host/work\",\"stdout\":\"\",\"stderr\":\"\",\"durationMs\":900}"));

        RuntimeBrokerClient.Probe probe = client(transport)
            .probe(Path.of("\\app\\data\\tmp\\probe-bbbbbbbbbbbb"), "bbbbbbbbbbbb", Duration.ofSeconds(30));

        ScriptedTransport.Call probeCall = transport.calls.get(1);
        assertTrue(probeCall.url().endsWith("/v1/probe"), probeCall.url());
        assertTrue(probeCall.body().contains("\"fileName\":\"from-backend.txt\""), probeCall.body());
        assertTrue(probeCall.body().contains("/app/data/tmp/probe-bbbbbbbbbbbb"),
            "目录分隔符一律正斜杠（broker 只认它）：" + probeCall.body());
        assertFalse(probeCall.body().contains("\\"), "不许把平台反斜杠发给 broker");
        assertTrue(probe.mountOk());
        assertEquals("65534", probe.facts().uid());
        assertEquals(List.of("lo"), probe.facts().net());
        assertEquals(805306368L, probe.facts().memoryMaxBytes());
        assertEquals(128, probe.facts().pidsMax());
        assertTrue(probe.facts().rootReadOnly());
        assertEquals("/host/work", probe.mappedDir());
    }

    @Test
    void brokerErrorCodesKeepTheirCodeAndStatus() throws Exception {
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .then(error(409, "PATH_FORBIDDEN", "目录越界"));

        RuntimeBrokerClient.BrokerException e = assertThrows(RuntimeBrokerClient.BrokerException.class,
            () -> client(transport).run(Path.of("/tmp/x"), "aaaaaaaaaaaa", "ls", 60, Duration.ofSeconds(10)));

        assertEquals("PATH_FORBIDDEN", e.code());
        assertEquals(409, e.httpStatus());
        assertTrue(e.getMessage().contains("目录越界"));
    }

    @Test
    void ticketErrorsFromTheRunCallKeepTheirCode() throws Exception {
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .then(error(401, "TICKET_EXPIRED", "票过期了"));

        RuntimeBrokerClient.BrokerException e = assertThrows(RuntimeBrokerClient.BrokerException.class,
            () -> client(transport).run(Path.of("/tmp/x"), "aaaaaaaaaaaa", "ls", 60, Duration.ofSeconds(10)));

        assertEquals("TICKET_EXPIRED", e.code());
        assertEquals(401, e.httpStatus());
    }

    @Test
    void killSendsTheJobIdUnderItsOwnTicket() throws Exception {
        ScriptedTransport transport = new ScriptedTransport()
            .then(ok(TICKET_JSON))
            .then(ok("{\"ok\":true,\"killed\":true}"));

        client(transport).kill("cccccccccccc", Duration.ofSeconds(10));

        assertEquals(2, transport.calls.size());
        ScriptedTransport.Call kill = transport.calls.get(1);
        assertTrue(kill.url().endsWith("/v1/kill"), kill.url());
        assertEquals("Bearer ticket-abc123", kill.authorization());
        assertTrue(kill.body().contains("cccccccccccc"), kill.body());
    }

    @Test
    void okFalseWithHttp200IsAlsoAnError() {
        ScriptedTransport transport = new ScriptedTransport()
            .then(error(200, "BUSY", "并发名额已满"));

        RuntimeBrokerClient.BrokerException e = assertThrows(RuntimeBrokerClient.BrokerException.class,
            () -> client(transport).ping(Duration.ofSeconds(5)));

        assertEquals("BUSY", e.code());
        assertEquals(200, e.httpStatus());
    }

    @Test
    void unreadableBodyIsABadReplyNotACrash() {
        ScriptedTransport transport = new ScriptedTransport().then(new RuntimeBrokerClient.Reply(200, "不是 JSON"));

        RuntimeBrokerClient.BrokerException e = assertThrows(RuntimeBrokerClient.BrokerException.class,
            () -> client(transport).ping(Duration.ofSeconds(5)));

        assertEquals("BAD_REPLY", e.code());
    }

    @Test
    void ticketReplyWithoutATicketIsABadReply() {
        ScriptedTransport transport = new ScriptedTransport().then(ok("{\"ok\":true}"));

        RuntimeBrokerClient.BrokerException e = assertThrows(RuntimeBrokerClient.BrokerException.class,
            () -> client(transport).kill("aaaaaaaaaaaa", Duration.ofSeconds(5)));

        assertEquals("BAD_REPLY", e.code());
        assertEquals(1, transport.calls.size(), "没拿到票就不发第二个请求");
    }

    @Test
    void badJobIdIsRejectedBeforeAnyHttpCall() {
        ScriptedTransport transport = new ScriptedTransport();

        assertThrows(IllegalArgumentException.class,
            () -> client(transport).kill("ZZZ", Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class,
            () -> client(transport).kill("aaaaaaaaaaaaa", Duration.ofSeconds(5)), "13 位也不行");

        assertTrue(transport.calls.isEmpty(), "jobId 不对就在本地拦下，一个请求都不发");
    }

    @Test
    void interruptedDuringACallPropagatesToTheCaller() {
        ScriptedTransport transport = new ScriptedTransport().thenInterrupt();

        assertThrows(InterruptedException.class,
            () -> client(transport).ping(Duration.ofSeconds(5)));
    }

    @Test
    void connectionFailureKeepsItsMessageWithoutTheToken() {
        ScriptedTransport transport = new ScriptedTransport()
            .thenThrow(new IOException("Connection refused: no further information"));

        IOException e = assertThrows(IOException.class,
            () -> client(transport).ping(Duration.ofSeconds(5)));

        assertFalse(String.valueOf(e.getMessage()).contains(TOKEN), "消息里不许出现令牌：" + e.getMessage());
    }
}

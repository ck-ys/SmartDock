package com.smartdock.assistant.engine.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * broker 路线的三步体检（运行环境与工具链板 R2-1，2026-12-08）。
 *
 * <p>不连网：broker 的 HTTP 层用脚本化替身（{@link RuntimeBrokerClient.Transport}），
 * 替身在收到 /v1/probe 时真把暗号文件抄成 answer.txt——文件进得去出得来这件事在本地就验到。</p>
 */
@Tag("local")
class BrokerRuntimeProbeTest {

    private static final String BASE = "http://127.0.0.1:8090";
    private static final String TOKEN = "sekret-token-16chars";

    /** 假 broker：ping / ticket / probe 三个口都在，probe 正常路径真抄文件；每一处都可拨成坏情形（个别测试要覆写它） */
    private static class FakeBroker implements RuntimeBrokerClient.Transport {
        final List<String> calls = new ArrayList<>();
        String brokerRoot = null;
        String imageRef = "smartdock-tools:1.0";
        boolean imagePresent = true;
        String dockerVersion = "27.1.1";
        boolean ready = true;
        /** 暗号抄回来时换成什么（null＝照抄） */
        String copyWhat = null;
        /** /v1/ping 这一回直接抛的异常 */
        IOException pingThrow;
        /** /v1/ping 这一回假装被打断（Transport 只能真抛 InterruptedException，不能装进 IOException 字段） */
        boolean interruptPing;
        /** /v1/probe 这一回直接抛的异常（timeout 用） */
        IOException probeThrow;
        /** /v1/probe 这一回假装被打断 */
        boolean interruptProbe;
        /** /v1/probe 这一回改回这个原始 JSON（错误码用）；null＝走正常抄文件路径 */
        String probeReply;
        int ticketCount;
        /** 每次 /v1/ping 的完整地址（带不带 ?quick=1 要分清） */
        final List<String> pingUrls = new ArrayList<>();
        private final ObjectMapper mapper = new ObjectMapper();

        @Override
        public RuntimeBrokerClient.Reply call(String method, String url, String authorization, String bodyJson,
                                              Duration timeout) throws IOException, InterruptedException {
            calls.add(method + " " + url);
            if (url.contains("/v1/ping")) {
                pingUrls.add(url);
                if (interruptPing) {
                    throw new InterruptedException("测试摆的打断");
                }
                if (pingThrow != null) {
                    throw pingThrow;
                }
                return new RuntimeBrokerClient.Reply(200, pingJson());
            }
            if (url.endsWith("/v1/ticket")) {
                ticketCount++;
                return new RuntimeBrokerClient.Reply(200, "{\"ok\":true,\"ticket\":\"ticket-1\",\"expiresInSeconds\":30}");
            }
            if (url.endsWith("/v1/probe")) {
                if (interruptProbe) {
                    throw new InterruptedException("测试摆的打断");
                }
                if (probeThrow != null) {
                    throw probeThrow;
                }
                if (probeReply != null) {
                    return new RuntimeBrokerClient.Reply(200, probeReply);
                }
                JsonNode body = mapper.readTree(bodyJson);
                Path dir = Path.of(body.path("dir").asText());
                String secret = Files.readString(dir.resolve("from-backend.txt"), StandardCharsets.UTF_8);
                Files.writeString(dir.resolve("answer.txt"), copyWhat == null ? secret : copyWhat, StandardCharsets.UTF_8);
                return new RuntimeBrokerClient.Reply(200, "{\"ok\":true,\"mountOk\":true,\"exitCode\":0,"
                    + "\"facts\":{\"uid\":\"65534\",\"net\":[\"lo\"],\"memoryMaxBytes\":805306368,\"pidsMax\":128,"
                    + "\"capEff\":\"0000000000000000\",\"rootReadOnly\":true},"
                    + "\"mappedDir\":\"/host/work\",\"stdout\":\"\",\"stderr\":\"\",\"durationMs\":900}");
            }
            throw new IOException("假 broker 不认识 " + url);
        }

        /** Windows 路径里的反斜杠在 JSON 字符串里要转义，否则回包本身是非法 JSON */
        private static String jsonEscape(String s) {
            return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
        }

        private String pingJson() {
            return "{\"ok\":true,"
                + "\"docker\":{\"serverVersion\":\"" + dockerVersion + "\"},"
                + "\"image\":{\"ref\":\"" + imageRef + "\",\"present\":" + imagePresent + "},"
                + "\"policy\":{\"workspaceRoot\":\"" + jsonEscape(brokerRoot) + "\"},"
                + "\"host\":{\"diskFreeBytes\":13958643712,\"diskTotalBytes\":512110190592,\"buildCacheReclaimable\":\"1.2GB\"},"
                + "\"jobs\":{\"running\":0,\"max\":2},"
                + "\"missing\":[],\"readyTools\":[\"python\"],\"ready\":" + ready + "}";
        }
    }

    private static BrokerRuntimeProbe probe(FakeBroker fake, Path backendRoot) {
        return new BrokerRuntimeProbe(new RuntimeBrokerClient(BASE, TOKEN, fake), backendRoot);
    }

    private static RuntimeBrokerClient.Reply error(int status, String code, String message) {
        return new RuntimeBrokerClient.Reply(status,
            "{\"ok\":false,\"error\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }

    @Test
    void fullCheckIsGreenWhenBrokerDockerAndRoundTripAllWork(@TempDir Path root) throws Exception {
        FakeBroker fake = new FakeBroker();
        fake.brokerRoot = root.toString();
        BrokerRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome outcome = probe.fullCheck();

        assertTrue(outcome.allOk(), "三步全绿：" + outcome);
        assertTrue(outcome.find().detail().contains("运行代理"), outcome.find().detail());
        assertTrue(outcome.daemon().detail().contains("27.1.1"), outcome.daemon().detail());
        assertTrue(outcome.probe().detail().contains("文件进得去出得来"), outcome.probe().detail());
        assertTrue(outcome.probe().detail().contains("768 MB"), "话术里带量到的内存：" + outcome.probe().detail());
        assertEquals(1, fake.ticketCount, "体检只要一张票（ping 不用票）：" + fake.calls);
        // 测试目录用完即删
        try (var left = Files.list(root.resolve("tmp"))) {
            assertEquals(List.of(), left.toList(), "probe 目录用完要删，不能留在会话文件夹里");
        }
        // 量到的现场留给了 service（两栏、加固清单从这里拿）
        assertTrue(probe.lastPing().ready());
        assertEquals("65534", probe.lastProbe().facts().uid());
    }

    /**
     * 用前探活走 ?quick=1（主审对账，2026-12-08）：后端每次跑脚本前只给 3 秒，broker 那一路只敲两条快命令、
     * 其余给缓存。以前和体检共用一条路，自检缓存每 5 分钟过期一次，过期后的第一次探活会被自检容器堵过 3 秒，
     * 后端就把运行环境判成「不可用」并摘掉跑脚本。体检那一路反过来——要新鲜的数，不走快速路径。
     */
    @Test
    void useProbeAsksForTheQuickPathSoSlowCallsCannotBlockIt(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.brokerRoot = root.toString();
        BrokerRuntimeProbe probe = probe(fake, root);

        assertTrue(probe.probeBeforeUse().ok());
        assertEquals(1, fake.pingUrls.size());
        assertTrue(fake.pingUrls.get(0).endsWith("/v1/ping?quick=1"), "用前探活的地址：" + fake.pingUrls.get(0));

        assertTrue(probe.fullCheck().allOk());
        assertEquals(2, fake.pingUrls.size());
        assertTrue(fake.pingUrls.get(1).endsWith("/v1/ping"), "体检要新鲜的数，不走快速路径：" + fake.pingUrls.get(1));
    }

    @Test
    void unreachableBrokerFailsStepOneAndSaysTheUrl(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.pingThrow = new IOException("Connection refused: no further information");
        BrokerRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome outcome = probe.fullCheck();

        assertFalse(outcome.allOk());
        assertFalse(outcome.find().ok());
        assertTrue(outcome.find().detail().contains("叫不到运行代理"), outcome.find().detail());
        assertTrue(outcome.find().detail().contains(BASE), "话术里带地址，管理员才知道看哪：" + outcome.find().detail());
        assertTrue(outcome.find().detail().contains("Connection refused"), outcome.find().detail());
        assertTrue(outcome.daemon().detail().contains("前一步没过"), outcome.daemon().detail());
        assertTrue(outcome.probe().detail().contains("前一步没过"), outcome.probe().detail());
    }

    // ------------------------------------------------------------------
    // 主审对账（2026-12-08）：叫不到 broker 的几种原因翻成人话，括号里留原文
    //（以前直接甩 Java 的原话；DNS 认不出域名时更只剩一个类名 UnresolvedAddressException）
    // ------------------------------------------------------------------

    private static String stepOneDetail(FakeBroker fake, Path root) {
        return probe(fake, root).fullCheck().find().detail();
    }

    /** 端口上没人听：最常见的一种（broker 没起来 / 地址端口写错） */
    @Test
    void aRefusedConnectionIsTranslatedForPeople(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.pingThrow = new ConnectException("Connection refused: no further information");

        String d = stepOneDetail(fake, root);

        assertTrue(d.contains("连接被拒绝"), d);
        assertTrue(d.contains("没有服务在听"), d);
        assertTrue(d.contains("Connection refused"), "原文留在括号里，会看的人还能对：" + d);
        assertTrue(d.contains(BASE), d);
    }

    /** 地址解析不出来：域名写错了，或者这台机器的 DNS 认不出它（真机上抛的 UnresolvedAddressException 连消息都没有） */
    @Test
    void anUnresolvableNameIsTranslatedNotShownAsAnExceptionClassName(@TempDir Path root) {
        FakeBroker fake = new FakeBroker() {
            @Override
            public RuntimeBrokerClient.Reply call(String method, String url, String authorization, String bodyJson,
                                                  Duration timeout) throws IOException, InterruptedException {
                if (url.contains("/v1/ping")) {
                    throw new UnresolvedAddressException();
                }
                return super.call(method, url, authorization, bodyJson, timeout);
            }
        };

        String d = stepOneDetail(fake, root);

        assertTrue(d.contains("地址解析不出来"), "以前这里只剩一个类名：" + d);
        assertFalse(d.contains("UnresolvedAddressException"), d);
    }

    /** 连上了、对方一直不回（体检给 5 秒）；连都连不上（网络不通、防火墙挡着）是另一回事 */
    @Test
    void timeoutsAreToldApart(@TempDir Path root) {
        FakeBroker silent = new FakeBroker();
        silent.pingThrow = new HttpTimeoutException("request timed out");
        String d = stepOneDetail(silent, root);
        assertTrue(d.contains("对方一直没回话"), d);

        FakeBroker walled = new FakeBroker();
        walled.pingThrow = new HttpConnectTimeoutException("HTTP connect timed out");
        String w = stepOneDetail(walled, root);
        assertTrue(w.contains("网络不通"), w);
    }

    /** 别的原因：原文照留，不硬套上面几句 */
    @Test
    void otherFailuresKeepTheirOriginalWords(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.pingThrow = new IOException("管道被关闭");

        String d = stepOneDetail(fake, root);

        assertTrue(d.contains("管道被关闭"), d);
        assertFalse(d.contains("连接被拒绝"), d);
    }

    /**
     * JDK 的 HttpClient 在域名解析不出来时，有的平台外面裹一层 ConnectException：只看最外层会说成「连接被拒绝」，
     * 把管理员支去查 broker 起没起——可它其实好好地在跑，病在名字解析。要顺着 cause 链认出根因
     */
    @Test
    void anUnresolvableNameWrappedInARefusedConnectionIsStillSaidAsUnresolvable(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        ConnectException wrapped = new ConnectException("Connection refused");
        wrapped.initCause(new UnresolvedAddressException());
        fake.pingThrow = wrapped;

        String d = stepOneDetail(fake, root);

        assertTrue(d.contains("地址解析不出来"), d);
        assertFalse(d.contains("连接被拒绝"), "broker 在跑，别支去查它：" + d);
    }

    /**
     * 真 JDK 21 的 HttpClient 实测（2026-12-08，主审取证）：连接被拒绝时抛的是<b>没有消息文本</b>的 ConnectException。
     * 括号里的「原文」这时只剩一个类名，不如不写——人话本身要说全
     */
    @Test
    void aRefusedConnectionWithoutMessageTextGetsTheFullSentenceAndNoBareClassName(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.pingThrow = new ConnectException();

        String d = stepOneDetail(fake, root);

        assertTrue(d.contains("连接被拒绝") && d.contains("没有服务在听"), d);
        assertFalse(d.contains("ConnectException"), "括号里只剩类名就别写：" + d);
    }

    @Test
    void unauthorizedPingMeansBrokerAnsweredButRejectsOurToken(@TempDir Path root) {
        FakeBroker fake = new FakeBroker() {
            @Override
            public RuntimeBrokerClient.Reply call(String method, String url, String authorization, String bodyJson,
                                                  Duration timeout) throws IOException, InterruptedException {
                if (url.contains("/v1/ping")) {
                    return error(401, "UNAUTHORIZED", "密钥不对");
                }
                return super.call(method, url, authorization, bodyJson, timeout);
            }
        };
        BrokerRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome outcome = probe.fullCheck();

        assertFalse(outcome.find().ok());
        // broker 应答了、只是不认这把令牌：不能说成「叫不到」（那会让管理员去启动一个已经在跑的 broker）
        assertTrue(outcome.find().detail().contains("不认我们这把令牌"), outcome.find().detail());
        assertTrue(outcome.find().detail().contains("密钥不对"), "broker 的话要带出来：" + outcome.find().detail());
        assertTrue(outcome.find().detail().contains("SMARTDOCK_BROKER_TOKEN"), "要写明改哪个环境变量：" + outcome.find().detail());
        assertFalse(outcome.find().detail().contains("叫不到运行代理"), outcome.find().detail());
        assertFalse(outcome.find().detail().contains(TOKEN), "话术里不许出现令牌：" + outcome.find().detail());
        assertTrue(outcome.daemon().detail().contains("前一步没过"), outcome.daemon().detail());
    }

    /** 主审对账抓到（2026-12-08）：broker 在、它那边的 Docker 不通时回 502 DOCKER_ERROR——这是第 2 步没过，不是第 1 步 */
    @Test
    void brokerUpButItsDockerIsDownFailsStepTwoNotStepOne(@TempDir Path root) {
        FakeBroker fake = new FakeBroker() {
            @Override
            public RuntimeBrokerClient.Reply call(String method, String url, String authorization, String bodyJson,
                                                  Duration timeout) throws IOException, InterruptedException {
                if (url.contains("/v1/ping")) {
                    return error(502, "DOCKER_ERROR",
                        "broker 这边连不上 Docker（docker version 失败）：Cannot connect to the Docker daemon at unix:///var/run/docker.sock");
                }
                return super.call(method, url, authorization, bodyJson, timeout);
            }
        };
        BrokerRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome outcome = probe.fullCheck();

        assertTrue(outcome.find().ok(), "broker 应答了，第 1 步就是过的——不能让管理员去「启动 broker」：" + outcome.find().detail());
        assertFalse(outcome.daemon().ok());
        assertTrue(outcome.daemon().detail().contains("运行代理在"), outcome.daemon().detail());
        assertTrue(outcome.daemon().detail().contains("连不上 Docker"), outcome.daemon().detail());
        assertTrue(outcome.daemon().detail().contains("Cannot connect to the Docker daemon"), "broker 的话要带出来：" + outcome.daemon().detail());
        assertTrue(outcome.probe().detail().contains("前一步没过"), outcome.probe().detail());
        assertEquals(0, fake.ticketCount, "Docker 都不通就不发体检请求");
    }

    @Test
    void useProbeSaysItsDockerNotUnreachableBrokerWhenBrokerAnswersWithError(@TempDir Path root) {
        FakeBroker fake = new FakeBroker() {
            @Override
            public RuntimeBrokerClient.Reply call(String method, String url, String authorization, String bodyJson,
                                                  Duration timeout) throws IOException, InterruptedException {
                if (url.contains("/v1/ping")) {
                    return error(502, "DOCKER_ERROR", "broker 这边连不上 Docker（docker version 失败）：Cannot connect to the Docker daemon");
                }
                return super.call(method, url, authorization, bodyJson, timeout);
            }
        };

        RuntimeProbe.Step step = probe(fake, root).probeBeforeUse();

        assertFalse(step.ok());
        assertTrue(step.detail().contains("运行代理在") && step.detail().contains("连不上 Docker"), step.detail());
        assertFalse(step.detail().contains("叫不到运行代理"), step.detail());
    }

    /** 那个地址上应答的不是 broker（比如 nginx 的报错页）：回包不是 JSON → 第 1 步没过，话术别说成「叫不到」 */
    @Test
    void nonBrokerAnswerOnThatAddressIsSaidAsNotABroker(@TempDir Path root) {
        FakeBroker fake = new FakeBroker() {
            @Override
            public RuntimeBrokerClient.Reply call(String method, String url, String authorization, String bodyJson,
                                                  Duration timeout) throws IOException, InterruptedException {
                if (url.contains("/v1/ping")) {
                    return new RuntimeBrokerClient.Reply(502, "<html>502 Bad Gateway</html>");
                }
                return super.call(method, url, authorization, bodyJson, timeout);
            }
        };

        RuntimeProbe.Outcome outcome = probe(fake, root).fullCheck();

        assertFalse(outcome.find().ok());
        assertTrue(outcome.find().detail().contains("不是运行代理"), outcome.find().detail());
        assertTrue(outcome.find().detail().contains(BASE), "话术里带地址：" + outcome.find().detail());
    }

    @Test
    void rootMismatchFailsStepThreeWithTheFixSentence(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.brokerRoot = "/other/root";
        BrokerRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome outcome = probe.fullCheck();

        assertTrue(outcome.find().ok() && outcome.daemon().ok(), "前两步是好的");
        assertFalse(outcome.probe().ok(), "根目录对不上第 3 步不过");
        assertTrue(outcome.probe().detail().contains("不是同一个"), outcome.probe().detail());
        assertTrue(outcome.probe().detail().contains("/other/root"), outcome.probe().detail());
        assertTrue(outcome.probe().detail().contains(root.toString()), "要写清后端看到的这个：" + outcome.probe().detail());
        assertTrue(outcome.probe().detail().contains("BROKER_WORKSPACE_ROOT"), outcome.probe().detail());
        assertEquals(0, fake.ticketCount, "根目录都对不上就不发体检请求");
    }

    @Test
    void imageMissingNamesTheImageAndTheCommand(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.brokerRoot = root.toString();
        fake.probeReply = error(409, "IMAGE_MISSING", "镜像不存在").body();
        BrokerRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome outcome = probe.fullCheck();

        assertFalse(outcome.probe().ok());
        assertTrue(outcome.probe().detail().contains("工具镜像还没构建（smartdock-tools:1.0）"), outcome.probe().detail());
        // 给的命令要和页面上「复制这一条」复制的那一条是同一条（IMAGE_BUILD_LINES）——两处各写各的，管理员不知道信哪个
        assertTrue(outcome.probe().detail().contains("docker compose --profile tools build tools"), outcome.probe().detail());
        assertFalse(outcome.probe().detail().contains("up -d --build"), "镜像没构建只要构建，不用把 broker 也重启一遍：" + outcome.probe().detail());
    }

    @Test
    void unmappedPathCarriesBrokersWords(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.brokerRoot = root.toString();
        fake.probeReply = error(409, "PATH_UNMAPPED", "后端容器的 /app/data 不在任何挂载上").body();
        BrokerRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome outcome = probe.fullCheck();

        assertFalse(outcome.probe().ok());
        assertTrue(outcome.probe().detail().contains(BrokerRuntimeProbe.UNMAPPED_MARK), outcome.probe().detail());
        assertTrue(outcome.probe().detail().contains("不在任何挂载上"), "broker 的话要带出来：" + outcome.probe().detail());
        assertFalse(outcome.probe().detail().contains(RuntimeProbe.PATH_MARK),
            "broker 路线自己会换算路径——「宿主机和容器里得是同一个路径」是本地路线的病，两种修法不能混："
                + outcome.probe().detail());
    }

    @Test
    void mountFailureCarriesBrokersWords(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.brokerRoot = root.toString();
        fake.probeReply = "{\"ok\":true,\"mountOk\":false,\"exitCode\":1,\"facts\":null,"
            + "\"mappedDir\":null,\"stdout\":\"\",\"stderr\":\"cat: can't open /work/from-backend.txt: No such file\","
            + "\"durationMs\":400}";
        BrokerRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome outcome = probe.fullCheck();

        assertFalse(outcome.probe().ok());
        assertTrue(outcome.probe().detail().contains("会话目录没映射成功"), outcome.probe().detail());
        assertTrue(outcome.probe().detail().contains("can't open"), "broker 的话要带出来：" + outcome.probe().detail());
    }

    @Test
    void wrongTokenBackIsAMappingProblem(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.brokerRoot = root.toString();
        fake.copyWhat = "probe-someone-else";
        BrokerRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome outcome = probe.fullCheck();

        assertFalse(outcome.probe().ok(), "抄回来的不是自己放进去的暗号就不算过");
        assertTrue(outcome.probe().detail().contains("文件没原样回来"), outcome.probe().detail());
    }

    @Test
    void slowSandboxSaysItTimedOut(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.brokerRoot = root.toString();
        fake.probeThrow = new HttpTimeoutException("request timed out");
        BrokerRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome outcome = probe.fullCheck();

        assertFalse(outcome.probe().ok());
        assertTrue(outcome.probe().detail().contains("30 秒内没跑完"), outcome.probe().detail());
    }

    private static String stepThreeDetail(FakeBroker fake, Path root) {
        return probe(fake, root).fullCheck().probe().detail();
    }

    /**
     * 第 3 步没过的原话，哪些算「映射」的错（两栏里「会话目录由 broker 映射」那一行画 ✗ 还是 –）：
     * 拿真走一遍三步得到的原话来分，不手写字符串——那边改了话术、这边没跟上，这条就红。
     */
    @Test
    void onlyRealMappingProblemsCountAsMappingFaults(@TempDir Path root) {
        // 算：根目录对不上 / broker 换算不出宿主机路径 / 小房间里的目录挂不上 / 抄回来的不是自己放进去的暗号
        FakeBroker otherRoot = new FakeBroker();
        otherRoot.brokerRoot = "/other/root";
        FakeBroker unmapped = new FakeBroker();
        unmapped.brokerRoot = root.toString();
        unmapped.probeReply = error(409, "PATH_UNMAPPED", "后端容器的 /app/data 不在任何挂载上").body();
        FakeBroker notMounted = new FakeBroker();
        notMounted.brokerRoot = root.toString();
        notMounted.probeReply = "{\"ok\":true,\"mountOk\":false,\"exitCode\":1,\"facts\":null,\"mappedDir\":null,"
            + "\"stdout\":\"\",\"stderr\":\"cat: can't open /work/from-backend.txt\",\"durationMs\":400}";
        FakeBroker wrongAnswer = new FakeBroker();
        wrongAnswer.brokerRoot = root.toString();
        wrongAnswer.copyWhat = "probe-someone-else";
        for (FakeBroker fake : List.of(otherRoot, unmapped, notMounted, wrongAnswer)) {
            String d = stepThreeDetail(fake, root);
            assertFalse(d.contains("前一步没过"), "这几种都是真测到第 3 步才没过的：" + d);
            assertTrue(BrokerRuntimeProbe.isMappingFault(d), "映射的错：" + d);
        }

        // 不算：镜像没构建 / 名额满了 / 小房间太慢 / 请求根本没送到——映射压根没验到
        FakeBroker noImage = new FakeBroker();
        noImage.brokerRoot = root.toString();
        noImage.probeReply = error(409, "IMAGE_MISSING", "镜像不存在").body();
        FakeBroker busy = new FakeBroker();
        busy.brokerRoot = root.toString();
        busy.probeReply = error(409, "BUSY", "名额满了").body();
        FakeBroker slow = new FakeBroker();
        slow.brokerRoot = root.toString();
        slow.probeThrow = new HttpTimeoutException("request timed out");
        FakeBroker gone = new FakeBroker();
        gone.brokerRoot = root.toString();
        gone.probeThrow = new ConnectException("Connection refused: no further information");
        for (FakeBroker fake : List.of(noImage, busy, slow, gone)) {
            String d = stepThreeDetail(fake, root);
            assertFalse(d.contains("前一步没过"), "这几种也是测到第 3 步才没过的：" + d);
            assertFalse(BrokerRuntimeProbe.isMappingFault(d), "不是映射的错——映射根本没验到：" + d);
        }
    }

    @Test
    void probeBeforeUseOnlyPassesWhenReady(@TempDir Path root) {
        FakeBroker ok = new FakeBroker();
        ok.brokerRoot = root.toString();
        assertTrue(probe(ok, root).probeBeforeUse().ok(), "ready=true 才算过");

        FakeBroker noImage = new FakeBroker();
        noImage.brokerRoot = root.toString();
        noImage.ready = false;
        noImage.imagePresent = false;
        RuntimeProbe.Step imageStep = probe(noImage, root).probeBeforeUse();
        assertFalse(imageStep.ok());
        assertTrue(imageStep.detail().contains("工具镜像还没构建"), imageStep.detail());

        FakeBroker noDocker = new FakeBroker();
        noDocker.brokerRoot = root.toString();
        noDocker.ready = false;
        noDocker.dockerVersion = "";
        RuntimeProbe.Step dockerStep = probe(noDocker, root).probeBeforeUse();
        assertFalse(dockerStep.ok());
        assertTrue(dockerStep.detail().contains("连不上运行代理"), dockerStep.detail());
    }

    @Test
    void probeBeforeUseTimeoutIsSaidInTheOldTwoSentences(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.pingThrow = new HttpTimeoutException("request timed out");

        RuntimeProbe.Step step = probe(fake, root).probeBeforeUse();

        assertFalse(step.ok());
        assertTrue(step.detail().contains("超时") && step.detail().contains("3 秒"), step.detail());
        assertTrue(step.detail().contains("运行代理"), step.detail());
    }

    @Test
    void interruptedProbeBeforeUseIsStoppedNotABrokerFault(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.interruptPing = true;

        RuntimeProbe.Step step = probe(fake, root).probeBeforeUse();

        assertFalse(step.ok(), "被叫停的这一趟不跑");
        assertTrue(step.interrupted(), "要带「被叫停」的标记：" + step);
        assertTrue(step.detail().contains("没测完"), step.detail());
    }

    @Test
    void interruptedFullCheckIsStopped(@TempDir Path root) {
        FakeBroker fake = new FakeBroker();
        fake.brokerRoot = root.toString();
        fake.interruptProbe = true;

        RuntimeProbe.Outcome outcome = probe(fake, root).fullCheck();

        assertTrue(outcome.interrupted(), "没得出结论：" + outcome);
        assertTrue(outcome.probe().interrupted(), outcome.probe().detail());
    }
}

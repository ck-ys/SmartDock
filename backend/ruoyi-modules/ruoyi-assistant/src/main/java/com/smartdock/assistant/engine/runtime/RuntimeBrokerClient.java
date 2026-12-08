package com.smartdock.assistant.engine.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 运行代理（broker）的 HTTP 客户端（协议见施工计划 3.2 节，2026-12-08）。
 *
 * <p>纪律：</p>
 * <ul>
 *   <li>跑 / 体检 / 杀 之前先领票（{@code POST /v1/ticket}，带长期密钥），再用票发请求——
 *       票 30 秒有效、只能用一次、绑一个任务号（防重放、防串用）。</li>
 *   <li>令牌只出现在 {@code Authorization} 头里；异常消息、日志里永不出现令牌或票。</li>
 *   <li>broker 的错误码（{@code PATH_FORBIDDEN} / {@code IMAGE_MISSING} 之类）原样带到
 *       {@link BrokerException} 上，调用方按码说话。</li>
 *   <li>不引新依赖：传输层用 JDK 自带的 {@link HttpClient}；测试用脚本化 {@link Transport} 替身。</li>
 * </ul>
 */
public class RuntimeBrokerClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** jobId 的形状（broker 写死）：12 位小写十六进制 */
    private static final Pattern JOB_ID_OK = Pattern.compile("[0-9a-f]{12}");

    /** 体检探针文件名（协议写死）：后端放进去、请 broker 抄一份回来比对 */
    private static final String PROBE_FILE_NAME = "from-backend.txt";

    /** 领票这种小事给短超时，别拖住主请求 */
    private static final Duration TICKET_TIMEOUT = Duration.ofSeconds(5);

    public static final String CODE_UNAUTHORIZED = "UNAUTHORIZED";
    public static final String CODE_PATH_UNMAPPED = "PATH_UNMAPPED";
    public static final String CODE_IMAGE_MISSING = "IMAGE_MISSING";
    /** broker 在、但它那边连不上 Docker（HTTP 502）：这是第 2 步没过，不是「叫不到 broker」 */
    public static final String CODE_DOCKER_ERROR = "DOCKER_ERROR";
    /** 回包不是 broker 的格式（那个地址上应答的可能是别的服务） */
    public static final String CODE_BAD_REPLY = "BAD_REPLY";

    /** 传输层（生产＝JDK HttpClient；测试＝脚本化替身）。url 是完整地址（baseUrl ＋ 路径） */
    public interface Transport {
        Reply call(String method, String url, String authorization, String bodyJson, Duration timeout)
            throws IOException, InterruptedException;
    }

    /** 一次 HTTP 往返的原始结果 */
    public record Reply(int status, String body) {
    }

    /** ping 里报的一件缺的东西：key 是稳定标识、label 给人看、impact 说「缺了会怎样」 */
    public record Missing(String key, String label, String impact) {
    }

    /**
     * ping 的汇总（broker 在宿主机上量到的）：docker 版本、工具镜像、宿主机的磁盘内存、
     * 任务名额、缺件清单、以及「现在能不能用」（用前探活只看它）。
     */
    public record Ping(boolean imagePresent, String imageRef, String dockerVersion, Long diskFreeBytes,
                       Long diskTotalBytes, String buildCacheReclaimable, int jobsRunning, int jobsMax,
                       List<Missing> missing, List<String> readyTools, boolean ready, String workspaceRoot) {
    }

    /** 测试小房间里量到的墙：身份、网卡、内存上限、进程数上限、能力位、根目录是否只读 */
    public record Facts(String uid, List<String> net, Long memoryMaxBytes, Integer pidsMax, String capEff,
                        boolean rootReadOnly) {
    }

    /** 体检小房间那一趟的结果：挂目录成没成、退出码、量到的墙、映射后的宿主机路径 */
    public record Probe(boolean mountOk, Integer exitCode, Facts facts, String mappedDir, String stdout,
                        String stderr, long durationMs) {
    }

    /** 跑脚本那一趟的结果 */
    public record Run(boolean ok, Integer exitCode, boolean timedOut, boolean oomSuspected, String stdout,
                      String stderr, long durationMs) {
    }

    /** broker 报错：code 是 broker 的错误码，httpStatus 是 HTTP 状态；消息是给人看的话，永不含令牌 */
    public static final class BrokerException extends IOException {

        private final String code;
        private final int httpStatus;

        public BrokerException(String code, int httpStatus, String message) {
            super(message);
            this.code = code == null || code.isBlank() ? "BROKER_ERROR" : code;
            this.httpStatus = httpStatus;
        }

        public String code() {
            return code;
        }

        public int httpStatus() {
            return httpStatus;
        }
    }

    private final String baseUrl;
    private final String token;
    private final Transport transport;

    /** 生产：真 HttpClient */
    public RuntimeBrokerClient(String baseUrl, String token) {
        this(baseUrl, token, defaultTransport());
    }

    /** 测试：脚本化替身 */
    public RuntimeBrokerClient(String baseUrl, String token, Transport transport) {
        String url = baseUrl == null ? "" : baseUrl.trim();
        if (url.isEmpty()) {
            throw new IllegalArgumentException("broker 地址没配（assistant.runtime.broker-url 为空）");
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        String t = token == null ? "" : token.trim();
        if (t.isEmpty()) {
            throw new IllegalArgumentException("broker 令牌没配（assistant.runtime.broker-token 为空）");
        }
        this.baseUrl = url;
        this.token = t;
        this.transport = transport;
    }

    /** 服务的地址（拼进没开成时的话术里，管理员才知道看哪） */
    public String baseUrl() {
        return baseUrl;
    }

    /** 探活：broker 在宿主机上量一圈，报告 Docker、镜像、缺件与「现在能不能用」（体检用：数是新鲜的） */
    public Ping ping(Duration timeout) throws IOException, InterruptedException {
        return ping(timeout, false);
    }

    /**
     * 快速探活（每次跑脚本之前那一次，只给 3 秒）：走 {@code /v1/ping?quick=1}——broker 只敲两条快命令，
     * 自检和宿主机的数一律给缓存（过期了它后台刷新），不会被自检容器、docker system df 堵过 3 秒。
     * 以前和体检共用一条路：自检缓存每 5 分钟过期一次，过期后的第一次探活就超时，后端把运行环境判成
     * 「不可用」并摘掉跑脚本（主审对账，2026-12-08）。
     */
    public Ping pingQuick(Duration timeout) throws IOException, InterruptedException {
        return ping(timeout, true);
    }

    private Ping ping(Duration timeout, boolean quick) throws IOException, InterruptedException {
        JsonNode n = expectOk(transport.call("GET", baseUrl + "/v1/ping" + (quick ? "?quick=1" : ""), bearer(), null, timeout));
        JsonNode docker = n.path("docker");
        JsonNode image = n.path("image");
        JsonNode policy = n.path("policy");
        JsonNode host = n.path("host");
        JsonNode jobs = n.path("jobs");
        List<Missing> missing = new ArrayList<>();
        for (JsonNode m : n.path("missing")) {
            missing.add(new Missing(m.path("key").asText(""), m.path("label").asText(""), m.path("impact").asText("")));
        }
        List<String> readyTools = new ArrayList<>();
        for (JsonNode t : n.path("readyTools")) {
            readyTools.add(t.asText());
        }
        return new Ping(
            image.path("present").asBoolean(false),
            textOrNull(image.path("ref")),
            textOrNull(docker.path("serverVersion")),
            longOrNull(host, "diskFreeBytes"),
            longOrNull(host, "diskTotalBytes"),
            textOrNull(host.path("buildCacheReclaimable")),
            jobs.path("running").asInt(0),
            jobs.path("max").asInt(0),
            missing,
            readyTools,
            n.path("ready").asBoolean(false),
            textOrNull(policy.path("workspaceRoot")));
    }

    /**
     * 体检小房间：后端已把暗号文件放在 {@code probeDir} 里，请 broker 起一个加固过的小房间把它抄成 answer.txt。
     * 协议里的 dir 必须恰好是 {@code <根>/tmp/probe-<jobId>}，jobId 绑着刚领的票。
     */
    public Probe probe(Path probeDir, String jobId, Duration timeout) throws IOException, InterruptedException {
        requireJobId(jobId);
        String ticket = newTicket(jobId);
        JsonNode n = expectOk(transport.call("POST", baseUrl + "/v1/probe", bearer(ticket),
            MAPPER.writeValueAsString(probeBody(jobId, probeDir)), timeout));
        JsonNode facts = n.path("facts");
        return new Probe(
            n.path("mountOk").asBoolean(false),
            n.hasNonNull("exitCode") ? n.get("exitCode").asInt() : null,
            facts.isMissingNode() || facts.isNull() ? null : new Facts(
                textOrNull(facts.path("uid")),
                stringsOf(facts.path("net")),
                longOrNull(facts, "memoryMaxBytes"),
                facts.hasNonNull("pidsMax") ? facts.get("pidsMax").asInt() : null,
                textOrNull(facts.path("capEff")),
                facts.path("rootReadOnly").asBoolean(false)),
            textOrNull(n.path("mappedDir")),
            n.path("stdout").asText(""),
            n.path("stderr").asText(""),
            n.path("durationMs").asLong(0L));
    }

    /** 跑脚本：在 {@code <根>/tmp/exec-<jobId>} 里起一个加固过的小房间跑 command，最多 timeoutSeconds 秒 */
    public Run run(Path dir, String jobId, String command, int timeoutSeconds, Duration timeout)
        throws IOException, InterruptedException {
        requireJobId(jobId);
        String ticket = newTicket(jobId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jobId", jobId);
        body.put("dir", dirString(dir));
        body.put("command", command);
        body.put("timeoutSeconds", timeoutSeconds);
        JsonNode n = expectOk(transport.call("POST", baseUrl + "/v1/run", bearer(ticket),
            MAPPER.writeValueAsString(body), timeout));
        return new Run(
            true,
            n.hasNonNull("exitCode") ? n.get("exitCode").asInt() : null,
            n.path("timedOut").asBoolean(false),
            n.path("oomSuspected").asBoolean(false),
            n.path("stdout").asText(""),
            n.path("stderr").asText(""),
            n.path("durationMs").asLong(0L));
    }

    /** 杀掉这一趟的小房间（容器可能已经自己退了：killed=false 也是正常回包） */
    public void kill(String jobId, Duration timeout) throws IOException, InterruptedException {
        requireJobId(jobId);
        String ticket = newTicket(jobId);
        expectOk(transport.call("POST", baseUrl + "/v1/kill", bearer(ticket),
            MAPPER.writeValueAsString(Map.of("jobId", jobId)), timeout));
    }

    // ------------------------------------------------------------------
    // 内部：领票、鉴权头、回包校验
    // ------------------------------------------------------------------

    /** 领票：带长期密钥，票绑任务号；没拿到票就不发第二个请求 */
    private String newTicket(String jobId) throws IOException, InterruptedException {
        requireJobId(jobId);
        JsonNode n = expectOk(transport.call("POST", baseUrl + "/v1/ticket", bearer(),
            MAPPER.writeValueAsString(Map.of("jobId", jobId)), TICKET_TIMEOUT));
        String ticket = n.path("ticket").asText("");
        if (ticket.isBlank()) {
            throw new BrokerException("BAD_REPLY", 200, "运行代理没给票");
        }
        return ticket;
    }

    private String bearer() {
        return "Bearer " + token;
    }

    private String bearer(String ticket) {
        return "Bearer " + ticket;
    }

    /** ok=false（不管 HTTP 状态）或回包看不懂 → BrokerException，broker 的错误码原样带上来 */
    private JsonNode expectOk(Reply reply) throws IOException {
        JsonNode n;
        try {
            n = MAPPER.readTree(reply.body() == null ? "" : reply.body());
        } catch (IOException e) {
            throw new BrokerException("BAD_REPLY", reply.status(), "运行代理回了看不懂的内容（HTTP " + reply.status() + "）");
        }
        boolean okFlag = n.path("ok").isBoolean() && n.path("ok").asBoolean();
        if (!okFlag) {
            String code = n.path("error").asText("BROKER_ERROR");
            String message = n.path("message").asText("运行代理拒绝了这次请求（HTTP " + reply.status() + "）");
            throw new BrokerException(code, reply.status(), message);
        }
        return n;
    }

    private static Map<String, Object> probeBody(String jobId, Path probeDir) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jobId", jobId);
        body.put("dir", dirString(probeDir));
        body.put("fileName", PROBE_FILE_NAME);
        return body;
    }

    /** 目录分隔符一律正斜杠：broker 只认它（Windows 上开发时 Path 会给反斜杠） */
    private static String dirString(Path dir) {
        return dir == null ? "" : dir.toString().replace('\\', '/');
    }

    private static void requireJobId(String jobId) {
        if (jobId == null || !JOB_ID_OK.matcher(jobId).matches()) {
            throw new IllegalArgumentException("jobId 必须是 12 位小写十六进制");
        }
    }

    private static String textOrNull(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? null : node.asText();
    }

    private static Long longOrNull(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? null : v.asLong();
    }

    private static List<String> stringsOf(JsonNode array) {
        List<String> values = new ArrayList<>();
        if (array.isArray()) {
            for (JsonNode v : array) {
                values.add(v.asText());
            }
        }
        return values;
    }

    /** 生产传输层：JDK 自带 HttpClient，每条请求单独给超时；令牌只在头里，不进任何日志 */
    private static Transport defaultTransport() {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        return (method, url, authorization, bodyJson, timeout) -> {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("Authorization", authorization)
                .header("Accept", "application/json")
                .method(method, bodyJson == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(bodyJson, StandardCharsets.UTF_8));
            if (bodyJson != null) {
                builder.header("Content-Type", "application/json");
            }
            HttpResponse<String> response = http.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Reply(response.statusCode(), response.body());
        };
    }
}

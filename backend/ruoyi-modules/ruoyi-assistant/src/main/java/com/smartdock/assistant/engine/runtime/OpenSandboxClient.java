package com.smartdock.assistant.engine.runtime;

import com.alibaba.opensandbox.sandbox.Sandbox;
import com.alibaba.opensandbox.sandbox.SandboxManager;
import com.alibaba.opensandbox.sandbox.config.ConnectionConfig;
import com.alibaba.opensandbox.sandbox.domain.exceptions.SandboxApiException;
import com.alibaba.opensandbox.sandbox.domain.models.execd.executions.Execution;
import com.alibaba.opensandbox.sandbox.domain.models.execd.executions.ExecutionHandlers;
import com.alibaba.opensandbox.sandbox.domain.models.execd.executions.OutputMessage;
import com.alibaba.opensandbox.sandbox.domain.models.execd.executions.RunCommandRequest;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.Host;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.NetworkPolicy;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.PagedSandboxInfos;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.SandboxFilter;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.SandboxInfo;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.SandboxMetrics;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.Volume;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import javax.net.ssl.SSLHandshakeException;

/**
 * 用 OpenSandbox 官方 Java SDK 直连 server（运行环境与工具链板 R16-2 / R13，2026-12-09）。
 *
 * <p><b>旧的运行代理删掉之后，六件事在这里落地：</b></p>
 * <ol>
 *   <li><b>固定镜像</b>：{@code assistant.runtime.sandbox-image} 必须是 digest 形状
 *       （{@code sha256:<64hex>} 或 {@code repo@sha256:<64hex>}）；不是就拒绝发请求——
 *       STEP 0 实测过：非 root / 能力清零这两条安全结论靠的是镜像的 {@code USER}，镜像不钉死就落空。</li>
 *   <li><b>路径校验</b>：本地目录必须落在会话文件夹根目录里，换算出的宿主机路径必须落在
 *       {@code assistant.runtime.sandbox-host-workspace} 里；不通过就不发请求。server 侧
 *       {@code allowed_host_paths} 是第二道闸。</li>
 *   <li><b>输出截断</b>：SDK 侧只留开头 {@value #MAX_RETURN_BYTES} 字节；全文由调用方的
 *       {@link StreamingCommandRunner.OutputListener} 落盘（三层时钟的超长输出）。</li>
 *   <li><b>2 个槽位</b>：仍在 {@link com.smartdock.assistant.engine.tools.RuntimeExecTool} 里（没搬）。</li>
 *   <li><b>孤儿清扫</b>：沙箱建房时就带 TTL（server 到点自己删）；{@link #sweepOrphans(Duration)}
 *       再按标签兜一层（后端崩溃后留下的房）。</li>
 *   <li><b>票</b>：随运行代理一起消失——server 用 API Key 鉴权，SDK 每次请求自带。</li>
 * </ol>
 *
 * <p><b>时区</b>：建房时 {@code env} 传 {@code TZ=Asia/Shanghai}；STEP 0 实测不传是 UTC。</p>
 *
 * <p><b>不碰 Docker</b>：这个类只发 HTTP，后端容器里没有 docker 命令、没有 socket。</p>
 */
public final class OpenSandboxClient implements SandboxRunner {

    private static final Logger log = LoggerFactory.getLogger(OpenSandboxClient.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 回包只留开头这么多字节（全文在 OutputCapture 里落盘；模型看到的是 RuntimeExecTool 再截一次的 16 KB） */
    static final int MAX_RETURN_BYTES = 64 * 1024;

    /** Q17：资源参数改读平台级配置 SandboxResourceConfig（默认仍 1 核 / 512MiB） */

    /** 沙箱里的工作目录（卷挂到这里） */
    private static final String WORKDIR = "/work";

    /** 体检沙箱的寿命（秒）：够跑事实脚本 + 文件往返 + 工具自检，server 最小 60 */
    private static final int PROBE_LIFETIME_SECONDS = 300;

    /** 跑脚本沙箱在命令上限之外多留的寿命（秒）：命令被 server 杀掉后，还要留时间取回输出 / 杀房 */
    private static final int RUN_LIFETIME_MARGIN_SECONDS = 300;

    /** server 自己的硬上限（STEP 0 配的 max_sandbox_timeout_seconds=14400） */
    private static final int SERVER_MAX_TIMEOUT_SECONDS = 14_400;

    /** 体检事实脚本（和旧的运行代理同一份口径；六道墙一次量完） */
    static final String FACTS_SCRIPT = """
        import json, os
        def rd(p):
            try:
                with open(p) as f:
                    return f.read().strip()
            except OSError:
                return None
        mem = rd('/sys/fs/cgroup/memory.max')
        if not mem or mem == 'max':
            mem = rd('/sys/fs/cgroup/memory/memory.limit_in_bytes')
        try:
            mem = int(mem)
        except (TypeError, ValueError):
            mem = None
        pids = rd('/sys/fs/cgroup/pids.max')
        if not pids or pids == 'max':
            pids = rd('/sys/fs/cgroup/pids/pids.max')
        try:
            pids = int(pids)
        except (TypeError, ValueError):
            pids = None
        cap = '0'
        try:
            with open('/proc/self/status') as f:
                for line in f:
                    if line.startswith('CapEff:'):
                        cap = line.split(':', 1)[1].strip()
        except OSError:
            pass
        # 根目录是否只读：看挂载选项，不看「写得进写不进」——
        # 沙箱里是非 root（65534），往 / 写本来就会因权限被拒，那样量出来永远是「只读」（假绿）。
        root_opts = None
        try:
            with open('/proc/mounts') as f:
                for line in f:
                    parts = line.split()
                    if len(parts) >= 4 and parts[1] == '/':
                        root_opts = parts[3]
                        break
        except OSError:
            pass
        try:
            net = sorted(os.listdir('/sys/class/net'))
        except OSError:
            net = []
        print(json.dumps({
            'uid': str(os.getuid()),
            'net': net,
            'memoryMaxBytes': mem,
            'pidsMax': pids,
            'capEff': cap,
            'rootMountOpts': root_opts,
        }))
        """;

    /** 工具自检（镜像里自带；输出一行 JSON） */
    private static final String TOOLS_SCRIPT = "/opt/smartdock/check_tools.py";

    private final String baseUrl;
    private final String apiKey;
    private final String image;
    /** 会话文件夹根目录（后端容器里看到的路径） */
    private final Path localWorkspaceRoot;
    /** 同一个根目录在宿主机上的路径（server 挂卷用） */
    private final String hostWorkspace;
    /** Q4-4：默认关闭；打开后才在创建请求上带默认拒绝的 networkPolicy（需要服务端 [egress] 可用） */
    private final boolean networkPolicyEnabled;

    private final Map<String, ActiveSandbox> active = new ConcurrentHashMap<>();
    /** 最近 jobId → sandboxId（有界），供结构化日志等事后查询；只留 id，不留钥匙 / 请求内容 */
    private final Map<String, String> lastSandboxIds = new ConcurrentHashMap<>();

    /** Q17：运行中沙箱连同类型/本地工作区目录/登记时的磁盘上限一起登记，供实时指标采样磁盘用量（上限不随保存变化） */
    record ActiveSandbox(Sandbox sandbox, String kind, Path localDir, int diskLimitMiB) {
        /** 按登记时配置快照（单测便捷构造；生产路径显式传入建房时捕获的上限） */
        ActiveSandbox(Sandbox sandbox, String kind, Path localDir) {
            this(sandbox, kind, localDir, SandboxResourceConfig.diskWatchdogMiB());
        }
    }
    private volatile SandboxManager manager;

    public OpenSandboxClient(String baseUrl, String apiKey, String image,
                             Path localWorkspaceRoot, String hostWorkspace) {
        this(baseUrl, apiKey, image, localWorkspaceRoot, hostWorkspace, false);
    }

    public OpenSandboxClient(String baseUrl, String apiKey, String image,
                             Path localWorkspaceRoot, String hostWorkspace, boolean networkPolicyEnabled) {
        this.baseUrl = normalizeBase(baseUrl);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.image = image == null ? "" : image.trim();
        this.localWorkspaceRoot = localWorkspaceRoot == null ? null : localWorkspaceRoot.toAbsolutePath().normalize();
        this.hostWorkspace = normalizeHost(hostWorkspace);
        this.networkPolicyEnabled = networkPolicyEnabled;
    }

    /**
     * Q4-4：默认拒绝的 networkPolicy（egress 空白名单）；关闭时返回 null，创建请求不带它。
     * 只有服务端配了可用的 [egress] 才允许打开（12 的 3.10 内核实测起不来 sidecar）。
     */
    static NetworkPolicy networkPolicy(boolean enabled) {
        if (!enabled) {
            return null;
        }
        return NetworkPolicy.builder()
            .defaultAction(NetworkPolicy.DefaultAction.DENY)
            .egress(List.of())
            .build();
    }

    /** 给单测看线路有没有把配置传进来 */
    boolean networkPolicyEnabled() {
        return networkPolicyEnabled;
    }

    @Override
    public boolean configured() {
        return !baseUrl.isEmpty() && !apiKey.isEmpty();
    }

    /** 固定镜像的写法（给页面 / 体检话术用；不含钥匙） */
    public String imageRef() {
        return image;
    }

    /** 会话文件夹在宿主机上的位置（给页面「会话目录」那一行用） */
    public String hostWorkspaceRef() {
        return hostWorkspace;
    }

    /** 配了但缺件时给管理员看的第一句话（probe / run 都先过这一关） */
    String missingConfig() {
        if (!configured()) {
            return "没配沙箱服务地址或钥匙（assistant.runtime.sandbox-url / sandbox-api-key）";
        }
        if (image.isEmpty()) {
            return "没配固定镜像（assistant.runtime.sandbox-image）";
        }
        if (!pinned(image)) {
            return "镜像没按 digest 钉死（当前 " + image + "）："
                + "docker image inspect --format '{{.Id}}' smartdock-tools:1.0，把 sha256:… 填进 "
                + "SMARTDOCK_RUNTIME_SANDBOX_IMAGE";
        }
        if (hostWorkspace.isEmpty()) {
            return "没配会话文件夹在宿主机上的位置（assistant.runtime.sandbox-host-workspace）";
        }
        if (localWorkspaceRoot == null) {
            return "后端没拿到会话文件夹根目录";
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 探活
    // ------------------------------------------------------------------

    @Override
    public Ping ping(Duration timeout) {
        if (!configured()) {
            return new Ping(false, "没配沙箱服务地址或钥匙（assistant.runtime.sandbox-url / sandbox-api-key）",
                image, hostWorkspace);
        }
        Duration t = timeout == null ? Duration.ofSeconds(5) : timeout;
        try {
            int status = health(t);
            if (status != 200) {
                return new Ping(false, "沙箱服务 /health 回了 HTTP " + status + "（" + baseUrl + "）", image, hostWorkspace);
            }
            // /health 不验钥匙；列一次沙箱才知道钥匙认不认
            manager().listSandboxInfos(SandboxFilter.builder().pageSize(1).build());
            return new Ping(true, "已连上沙箱服务（OpenSandbox）", image, hostWorkspace);
        } catch (SandboxApiException e) {
            int status = e.getStatusCode() == null ? 0 : e.getStatusCode();
            if (status == 401 || status == 403) {
                return new Ping(false, "沙箱服务不认这把钥匙（HTTP " + status + "）：核对 "
                    + "SMARTDOCK_RUNTIME_SANDBOX_API_KEY 和 server 的 api_key", image, hostWorkspace);
            }
            return new Ping(false, "沙箱服务拒绝了探活（HTTP " + status + "）：" + firstLine(e.getMessage()),
                image, hostWorkspace);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Ping(false, "探活被叫停", image, hostWorkspace);
        } catch (Exception e) {
            log.debug("[sandbox] 连不上 server: {}", e.toString());
            return new Ping(false, "连不上沙箱服务（OpenSandbox，" + baseUrl + "）：" + connectWords(e),
                image, hostWorkspace);
        }
    }

    @Override
    public Ping pingQuick(Duration timeout) {
        return ping(timeout == null ? Duration.ofSeconds(3) : timeout);
    }

    private int health(Duration timeout) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newBuilder().connectTimeout(timeout).build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/health"))
            .timeout(timeout).GET().build();
        HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
        return resp.statusCode();
    }

    // ------------------------------------------------------------------
    // 体检
    // ------------------------------------------------------------------

    @Override
    public Probe probe(Path localDir, String jobId, Duration timeout) throws SandboxRunException {
        String missing = missingConfig();
        if (missing != null) {
            throw new SandboxRunException(codeOfMissing(), 0, missing);
        }
        String secret = "probe-" + UUID.randomUUID();
        Path canary = localDir.resolve("from-backend.txt");
        try {
            Files.createDirectories(localDir);
            Files.writeString(canary, secret, StandardCharsets.UTF_8);
            allowOthersRead(canary);
            allowOthersWrite(localDir);
        } catch (IOException e) {
            throw new SandboxRunException("HOST_PATH", 0, "测试用的临时目录没建出来（" + localDir + "）：" + human(e));
        }
        long started = System.nanoTime();
        Sandbox sandbox = null;
        try {
            sandbox = create(localDir, jobId, "probe", PROBE_LIFETIME_SECONDS,
                timeout == null ? Duration.ofSeconds(60) : timeout.plusSeconds(30));
            ExecResult factsRun = execCapture(sandbox, List.of("python3", "-c", FACTS_SCRIPT), Duration.ofSeconds(30));
            Facts facts = parseFacts(factsRun.stdout());
            if (facts == null) {
                throw new SandboxRunException("PROBE_FAILED", 0,
                    "测试沙箱没跑通（事实脚本的 stdout 不是 JSON）：" + firstNonBlank(factsRun.stderr(), factsRun.stdout()));
            }
            ExecResult mountRun = execCapture(sandbox,
                List.of("sh", "-c", "cat /work/from-backend.txt > /work/answer.txt"), Duration.ofSeconds(15));
            String back = "";
            try {
                Path answer = localDir.resolve("answer.txt");
                back = Files.exists(answer) ? Files.readString(answer, StandardCharsets.UTF_8).trim() : "";
            } catch (IOException ignored) {
                // 读不到就当没回来
            }
            boolean mountOk = mountRun.exitCode() == 0 && secret.equals(back);

            ExecResult toolsRun = execCapture(sandbox, List.of("python3", TOOLS_SCRIPT), Duration.ofSeconds(90));
            List<Missing> missingItems = new ArrayList<>();
            List<String> readyTools = new ArrayList<>();
            parseTools(toolsRun.stdout(), missingItems, readyTools);

            return new Probe(mountOk, mountRun.exitCode(), facts, hostPathOf(localDir).toString(),
                factsRun.stdout(), factsRun.stderr(), millis(started), List.copyOf(missingItems),
                List.copyOf(readyTools));
        } finally {
            destroy(sandbox);
        }
    }

    private String codeOfMissing() {
        if (!configured()) {
            return "NOT_CONFIGURED";
        }
        if (image.isEmpty() || !pinned(image)) {
            return "IMAGE_NOT_PINNED";
        }
        return "HOST_WORKSPACE_UNSET";
    }

    /** 六道墙事实脚本的 JSON → Facts；不是 JSON 就 null */
    static Facts parseFacts(String stdout) {
        JsonNode node = lastJsonLine(stdout);
        if (node == null) {
            return null;
        }
        List<String> net = new ArrayList<>();
        if (node.path("net").isArray()) {
            node.path("net").forEach(n -> net.add(n.asText()));
        }
        Long mem = node.path("memoryMaxBytes").isNumber() ? node.path("memoryMaxBytes").asLong() : null;
        Integer pids = node.path("pidsMax").isNumber() ? node.path("pidsMax").asInt() : null;
        String uid = node.path("uid").isTextual() ? node.path("uid").asText() : null;
        String cap = node.path("capEff").isTextual() ? node.path("capEff").asText() : null;
        Boolean ro = rootReadOnly(node.path("rootMountOpts").isTextual() ? node.path("rootMountOpts").asText() : null);
        return new Facts(uid, List.copyOf(net), mem, pids, cap, ro);
    }

    /**
     * 根目录挂载选项 → 是否只读；读不到挂载表（null）时返回 null＝没量到，不冒充「只读」。
     *
     * <p>只认挂载表里的 {@code ro} 标志：沙箱是按非 root（65534）跑的，用「往 / 写一下试试」来量，
     * 会因为没权限而永远得到「写不进」，把「根目录是 rw」误报成「只读」（2026-12-09 在 12 上实测抓到的假绿）。</p>
     */
    static Boolean rootReadOnly(String mountOpts) {
        if (mountOpts == null || mountOpts.isBlank()) {
            return null;
        }
        for (String opt : mountOpts.split(",")) {
            if ("ro".equals(opt.trim())) {
                return Boolean.TRUE;
            }
        }
        return Boolean.FALSE;
    }

    /** 工具自检 JSON → 缺件 / 已经能用的；解析不出来就两边都空（不冒充结论） */
    static void parseTools(String stdout, List<Missing> missing, List<String> ready) {
        JsonNode node = lastJsonLine(stdout);
        if (node == null || !node.path("items").isArray()) {
            return;
        }
        for (JsonNode item : node.path("items")) {
            String key = item.path("key").asText("");
            String label = item.path("label").asText(key);
            if (item.path("present").asBoolean(false)) {
                ready.add(label);
            } else {
                missing.add(new Missing(key, label, item.path("impact").asText("缺了会怎样：脚本里用到它就失败")));
            }
        }
    }

    // ------------------------------------------------------------------
    // 跑脚本
    // ------------------------------------------------------------------

    @Override
    public Run run(Path localDir, String jobId, String command, int timeoutSeconds,
                   StreamingCommandRunner.OutputListener listener)
            throws SandboxRunException, InterruptedException {
        String missing = missingConfig();
        if (missing != null) {
            throw new SandboxRunException(codeOfMissing(), 0, missing);
        }
        int seconds = Math.max(1, Math.min(timeoutSeconds, SERVER_MAX_TIMEOUT_SECONDS));
        int lifetime = Math.min(SERVER_MAX_TIMEOUT_SECONDS, Math.max(60, seconds + RUN_LIFETIME_MARGIN_SECONDS));
        long started = System.nanoTime();
        // Q17：磁盘上限在建房前捕获——保存新参数只影响之后新建的沙箱，运行中沙箱保持启动时配置
        int diskLimitMiB = SandboxResourceConfig.diskWatchdogMiB();
        Sandbox sandbox = null;
        ActiveSandbox tracked = null;
        try {
            sandbox = create(localDir, jobId, "run", lifetime, Duration.ofSeconds(Math.min(90, seconds + 30L)));
            String sid = safeSandboxId(sandbox);
            if (sid != null) {
                rememberSandboxId(jobId, sid);
            }
            tracked = new ActiveSandbox(sandbox, "run", localDir, diskLimitMiB);
            active.put(jobId, tracked);
            ExecResult r = execStream(sandbox, List.of("sh", "-c", command), seconds, listener);
            boolean timedOut = r.timedOut();
            Integer exitCode = r.exitCode();
            boolean ok = exitCode != null && exitCode == 0 && !timedOut;
            boolean oom = Integer.valueOf(137).equals(exitCode) && !timedOut;
            return new Run(ok, exitCode, timedOut, oom, r.stdout(), r.stderr(), millis(started));
        } finally {
            if (tracked != null) {
                active.remove(jobId, tracked);
            }
            destroy(sandbox);
        }
    }

    @Override
    public SandboxRunner.TrialOutcome trial(Path localDir, String trialId, String script, int timeoutSeconds)
            throws SandboxRunException {
        String missing = missingConfig();
        if (missing != null) {
            throw new SandboxRunException(codeOfMissing(), 0, missing);
        }
        int seconds = Math.max(1, Math.min(timeoutSeconds, SERVER_MAX_TIMEOUT_SECONDS));
        int lifetime = Math.min(SERVER_MAX_TIMEOUT_SECONDS, Math.max(60, seconds + RUN_LIFETIME_MARGIN_SECONDS));
        long started = System.nanoTime();
        // 上限在建房前捕获：和跑脚本同口径，试跑期间保存配置不改变这一趟
        int diskLimitMiB = SandboxResourceConfig.diskWatchdogMiB();
        String command = script == null || script.isBlank() ? "true" : script;
        Sandbox sandbox = null;
        ActiveSandbox tracked = null;
        boolean destroyed = false;
        boolean ok = false;
        Integer exitCode = null;
        boolean timedOut = false;
        Float peakCpu = null;
        Float peakMemory = null;
        String error = null;
        ThreadPoolExecutor pool = null;
        try {
            sandbox = create(localDir, trialId, "trial", lifetime, Duration.ofSeconds(Math.min(90, seconds + 30L)));
            tracked = new ActiveSandbox(sandbox, "trial", localDir, diskLimitMiB);
            active.put(trialId, tracked);
            long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds + 20L);
            // 红线：显式 ThreadPoolExecutor + 命名 ThreadFactory + 有界队列（不用 Executors.new*）
            final ThreadPoolExecutor execPool = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(1), r -> {
                    Thread t = new Thread(r, "sandbox-trial-exec");
                    t.setDaemon(true);
                    return t;
                });
            pool = execPool;
            final Sandbox runSandbox = sandbox;
            Future<ExecResult> future = execPool.submit(
                () -> execStream(runSandbox, List.of("sh", "-c", command), seconds, null));
            ExecResult result = null;
            while (result == null) {
                SandboxMetrics m = sampleTrialMetrics(sandbox);
                if (m != null) {
                    Float cpu = m.getCpuUsedPercentage();
                    if (cpu != null && (peakCpu == null || cpu > peakCpu)) {
                        peakCpu = cpu;
                    }
                    Float mem = m.getMemoryUsedInMiB();
                    if (mem != null && (peakMemory == null || mem > peakMemory)) {
                        peakMemory = mem;
                    }
                }
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0L) {
                    future.cancel(true);
                    throw new SandboxRunException("TIMEOUT", 0, "试跑脚本超时了");
                }
                try {
                    result = future.get(Math.min(TimeUnit.NANOSECONDS.toMillis(remainingNanos), 400L),
                        TimeUnit.MILLISECONDS);
                } catch (TimeoutException te) {
                    // 还在跑：下一轮继续采样
                } catch (ExecutionException ee) {
                    Throwable cause = ee.getCause();
                    if (cause instanceof SandboxRunException sre) {
                        throw sre;
                    }
                    if (cause instanceof Exception ex) {
                        throw mapTransport(ex, "试跑脚本失败");
                    }
                    throw new SandboxRunException("RUN_FAILED", 0, "试跑脚本失败");
                } catch (InterruptedException ie) {
                    future.cancel(true);
                    Thread.currentThread().interrupt();
                    throw new SandboxRunException("INTERRUPTED", 0, "试跑被叫停");
                }
            }
            exitCode = result.exitCode();
            timedOut = result.timedOut();
            ok = exitCode != null && exitCode == 0 && !timedOut;
            if (timedOut) {
                error = "试跑脚本超时，已停止并销毁沙箱";
            } else if (!ok) {
                error = exitCode == null ? "试跑没有给出结束码" : "试跑脚本退出码非 0（" + exitCode + "）";
            }
        } catch (SandboxRunException e) {
            // 失败也走普通结果返回：destroyed 由 finally 如实给出，不让调用方猜
            if ("TIMEOUT".equals(e.code())) {
                timedOut = true;
            }
            error = e.getMessage() == null || e.getMessage().isBlank() ? e.code() : e.getMessage();
        } catch (RuntimeException e) {
            log.warn("[sandbox] 试跑异常 trialId={}: {}", trialId, e.toString());
            error = "试跑时出了系统问题，请稍后重试";
        } finally {
            if (tracked != null) {
                active.remove(trialId, tracked);
            }
            destroyed = destroy(sandbox);
            if (pool != null) {
                pool.shutdownNow();
            }
        }
        Long diskUsedBytes = directorySizeBytes(localDir);
        return new SandboxRunner.TrialOutcome(ok, exitCode, timedOut, millis(started),
            peakCpu, peakMemory, diskUsedBytes, diskLimitMiB, destroyed, error);
    }

    private static SandboxMetrics sampleTrialMetrics(Sandbox sandbox) {
        try {
            return sandbox.getMetrics();
        } catch (Exception e) {
            return null;
        }
    }

    private void rememberSandboxId(String jobId, String sandboxId) {
        if (jobId == null || jobId.isBlank() || sandboxId == null) {
            return;
        }
        if (lastSandboxIds.size() >= 512 && !lastSandboxIds.containsKey(jobId)) {
            Iterator<String> it = lastSandboxIds.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        lastSandboxIds.put(jobId, sandboxId);
    }

    @Override
    public String lastSandboxId(String jobId) {
        return jobId == null ? null : lastSandboxIds.get(jobId);
    }

    private Sandbox create(Path localDir, String jobId, String kind, int lifetimeSeconds, Duration readyTimeout)
            throws SandboxRunException {
        String hostDir = hostPathOf(localDir).toString();
        try {
            Sandbox.Builder builder = Sandbox.builder()
                .image(image)
                .entrypoint("tail", "-f", "/dev/null")
                .resource(SandboxResourceConfig.resources())
                .env(Map.of("TZ", "Asia/Shanghai", "HOME", "/tmp"))
                .metadata(Map.of(
                    "smartdock-runtime", "1",
                    "smartdock-job", jobId,
                    "smartdock-kind", kind))
                .volume(Volume.builder()
                    .name("work")
                    .host(Host.of(hostDir))
                    .mountPath(WORKDIR)
                    .readOnly(false)
                    .build())
                .timeout(Duration.ofSeconds(lifetimeSeconds))
                .readyTimeout(readyTimeout)
                // execd 每 3 秒发一次 ping/pong（2026-12-09 在 12 上实测），SSE 读超时只要比它长就不会
                // 把静默的正常脚本误判成断线；这里给 10 分钟，命令本身的 4 小时上限由 server 强杀。
                .connectionConfig(connectionConfig(Duration.ofMinutes(10)));
            if (networkPolicyEnabled) {
                builder.networkPolicy(networkPolicy(true));
            }
            return builder.build();
        } catch (SandboxApiException e) {
            throw mapApi(e, "沙箱没起来");
        } catch (Exception e) {
            if (Thread.currentThread().isInterrupted()) {
                throw new SandboxRunException("INTERRUPTED", 0, "建沙箱被叫停");
            }
            throw mapTransport(e, "沙箱没起来");
        }
    }

    private ExecResult execCapture(Sandbox sandbox, List<String> argv, Duration timeout) {
        try {
            RunCommandRequest req = RunCommandRequest.builder()
                .argv(argv)
                .workingDirectory(WORKDIR)
                .timeout(timeout)
                .build();
            Execution ex = sandbox.commands().run(req);
            String out = joinLogs(ex);
            String err = joinErrLogs(ex);
            Integer exit = ex.getExitCode();
            boolean timedOut = isTimeout(ex);
            return new ExecResult(exit, clip(out), clip(err), timedOut);
        } catch (Exception e) {
            log.debug("[sandbox] 体检命令失败: {}", e.toString());
            return new ExecResult(null, "", human(e), false);
        }
    }

    private ExecResult execStream(Sandbox sandbox, List<String> argv, int timeoutSeconds,
                                  StreamingCommandRunner.OutputListener listener) throws SandboxRunException {
        StringBuilder out = new StringBuilder();
        StringBuilder err = new StringBuilder();
        ExecutionHandlers handlers = ExecutionHandlers.builder()
            .onStdout((OutputMessage msg) -> {
                String text = msg.getText();
                if (listener != null) {
                    listener.stdout(text);
                }
                appendCapped(out, text);
            })
            .onStderr((OutputMessage msg) -> {
                String text = msg.getText();
                if (listener != null) {
                    listener.stderr(text);
                }
                appendCapped(err, text);
            })
            .skipAccumulation(true)
            .build();
        try {
            RunCommandRequest req = RunCommandRequest.builder()
                .argv(argv)
                .workingDirectory(WORKDIR)
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .handlers(handlers)
                .build();
            Execution ex = sandbox.commands().run(req);
            Integer exit = ex.getExitCode();
            boolean timedOut = isTimeout(ex);
            if (exit == null && !timedOut) {
                throw new SandboxRunException("RUN_FAILED", 0,
                    "沙箱里的命令流没有给出结束事件（可能是连接断了）");
            }
            return new ExecResult(exit, clip(out.toString()), clip(err.toString()), timedOut);
        } catch (SandboxRunException e) {
            throw e;
        } catch (Exception e) {
            if (Thread.currentThread().isInterrupted()) {
                throw new SandboxRunException("INTERRUPTED", 0, "跑脚本被叫停");
            }
            throw mapTransport(e, "沙箱里跑脚本失败");
        }
    }

    /** 命令到点时 server 会发 error 事件（名字或退出码 124）；两种都算「到限时」 */
    static boolean isTimeout(Execution ex) {
        if (ex.getError() != null) {
            String name = ex.getError().getName() == null ? "" : ex.getError().getName();
            String value = ex.getError().getValue() == null ? "" : ex.getError().getValue();
            if (containsIgnoreCase(name, "timeout") || containsIgnoreCase(value, "timeout")
                || Integer.valueOf(124).equals(ex.getError().getExitCode())) {
                return true;
            }
        }
        return Integer.valueOf(124).equals(ex.getExitCode());
    }

    // ------------------------------------------------------------------
    // 杀 / 清场
    // ------------------------------------------------------------------

    @Override
    public boolean kill(String jobId, Duration timeout) {
        ActiveSandbox tracked = active.remove(jobId);
        Sandbox sandbox = tracked == null ? null : tracked.sandbox();
        if (sandbox != null) {
            boolean killed = true;
            try {
                sandbox.kill();
            } catch (Exception e) {
                killed = false;
                log.debug("[sandbox] 杀沙箱失败 job={}: {}", jobId, e.toString());
            } finally {
                try {
                    sandbox.close();
                } catch (Exception ignored) {
                    // 关连接失败没有补救
                }
            }
            return killed;
        }
        // 建房和登记之间被打断：按标签找一遍（server 侧 TTL 也会兜底）
        try {
            PagedSandboxInfos page = manager().listSandboxInfos(SandboxFilter.builder()
                .metadata(Map.of("smartdock-job", jobId)).pageSize(10).build());
            for (SandboxInfo info : page.getSandboxInfos()) {
                manager().killSandbox(info.getId());
            }
            // 没找到＝没有东西可杀，不会留孤儿：也算成功
            return true;
        } catch (Exception e) {
            log.debug("[sandbox] 按任务号找沙箱失败 job={}: {}", jobId, e.toString());
            return false;
        }
    }

    @Override
    public int sweepOrphans(Duration maxAge) {
        if (!configured() || maxAge == null) {
            return 0;
        }
        int killed = 0;
        try {
            PagedSandboxInfos page = manager().listSandboxInfos(SandboxFilter.builder()
                .metadata(Map.of("smartdock-runtime", "1")).pageSize(100).build());
            OffsetDateTime line = OffsetDateTime.now().minus(maxAge);
            for (SandboxInfo info : page.getSandboxInfos()) {
                if (info.getCreatedAt() != null && info.getCreatedAt().isBefore(line)) {
                    try {
                        manager().killSandbox(info.getId());
                        killed++;
                    } catch (Exception e) {
                        log.debug("[sandbox] 清场失败 id={}: {}", info.getId(), e.toString());
                    }
                }
            }
        } catch (Exception e) {
            log.debug("[sandbox] 清场列表失败: {}", e.toString());
        }
        return killed;
    }

    // ------------------------------------------------------------------
    // Q17：实时指标（只读、不落库）
    // ------------------------------------------------------------------

    @Override
    public List<LiveMetric> liveMetrics(Duration timeout) {
        if (active.isEmpty()) {
            return List.of();
        }
        long waitMillis = timeout == null || timeout.isNegative() || timeout.isZero()
            ? 3000L : Math.max(200L, timeout.toMillis());
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMillis);
        List<LiveMetric> out = new ArrayList<>();
        int workers = Math.max(1, active.size());
        // 红线：禁用 Executors 快捷工厂——显式 ThreadPoolExecutor 参数 + 命名 ThreadFactory + 有界队列
        ExecutorService pool = new ThreadPoolExecutor(workers, workers, 0L, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(workers), r -> {
                Thread t = new Thread(r, "sandbox-metrics");
                t.setDaemon(true);
                return t;
            });
        try {
            for (Map.Entry<String, ActiveSandbox> e : active.entrySet()) {
                String jobId = e.getKey();
                ActiveSandbox tracked = e.getValue();
                if (tracked == null || tracked.sandbox() == null) {
                    continue;
                }
                Future<LiveMetric> future = pool.submit(() -> sampleMetric(jobId, tracked));
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0L) {
                    future.cancel(true);
                    out.add(new LiveMetric(jobId, safeSandboxId(tracked.sandbox()), tracked.kind(),
                        null, null, null, null, System.currentTimeMillis(),
                        null, tracked.diskLimitMiB(), "指标采样超时"));
                    continue;
                }
                try {
                    out.add(future.get(remainingNanos, TimeUnit.NANOSECONDS));
                } catch (TimeoutException te) {
                    future.cancel(true);
                    out.add(new LiveMetric(jobId, safeSandboxId(tracked.sandbox()), tracked.kind(),
                        null, null, null, null, System.currentTimeMillis(),
                        null, tracked.diskLimitMiB(), "指标采样超时"));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    out.add(new LiveMetric(jobId, safeSandboxId(tracked.sandbox()), tracked.kind(),
                        null, null, null, null, System.currentTimeMillis(),
                        null, tracked.diskLimitMiB(), "指标采样被中断"));
                    break;
                } catch (Exception ex) {
                    out.add(new LiveMetric(jobId, safeSandboxId(tracked.sandbox()), tracked.kind(),
                        null, null, null, null, System.currentTimeMillis(),
                        null, tracked.diskLimitMiB(), human(ex)));
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return out;
    }

    private static LiveMetric sampleMetric(String jobId, ActiveSandbox tracked) {
        int diskLimit = tracked.diskLimitMiB();
        try {
            SandboxMetrics m = tracked.sandbox().getMetrics();
            if (m == null) {
                return new LiveMetric(jobId, safeSandboxId(tracked.sandbox()), tracked.kind(),
                    null, null, null, null, System.currentTimeMillis(),
                    directorySizeBytes(tracked.localDir()), diskLimit, "沙箱未返回指标");
            }
            return new LiveMetric(jobId, safeSandboxId(tracked.sandbox()), tracked.kind(),
                m.getCpuCount(), m.getCpuUsedPercentage(), m.getMemoryTotalInMiB(),
                m.getMemoryUsedInMiB(), m.getTimestamp(),
                directorySizeBytes(tracked.localDir()), diskLimit, null);
        } catch (Exception e) {
            return new LiveMetric(jobId, safeSandboxId(tracked.sandbox()), tracked.kind(),
                null, null, null, null, System.currentTimeMillis(),
                directorySizeBytes(tracked.localDir()), diskLimit, human(e));
        }
    }

    private static String safeSandboxId(Sandbox sandbox) {
        try {
            return sandbox.getId();
        } catch (Exception e) {
            return null;
        }
    }

    /** 工作区目录占用采样（与 ScriptDiskWatchdog 同口径：只计普通文件大小，读失败跳过）；不可读返回 null */
    static Long directorySizeBytes(Path root) {
        if (root == null || !Files.isDirectory(root)) {
            return null;
        }
        long sum = 0L;
        boolean[] failed = new boolean[]{false};
        try (Stream<Path> walk = Files.walk(root)) {
            Iterator<Path> it = walk.iterator();
            while (it.hasNext()) {
                Path p = it.next();
                try {
                    if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                        sum += Files.size(p);
                    }
                } catch (IOException e) {
                    // 边写边删：跳过这一项，别的照量
                }
            }
        } catch (IOException | UncheckedIOException e) {
            failed[0] = true;
        }
        return failed[0] && sum == 0L ? null : sum;
    }

    private boolean destroy(Sandbox sandbox) {
        if (sandbox == null) {
            return false;
        }
        boolean destroyed = false;
        try {
            sandbox.kill();
            destroyed = true;
        } catch (Exception e) {
            log.debug("[sandbox] 收房失败: {}", e.toString());
        } finally {
            try {
                sandbox.close();
            } catch (Exception ignored) {
                // 关连接失败没有补救
            }
        }
        return destroyed;
    }

    // ------------------------------------------------------------------
    // 配置 / 路径 / 错误翻译
    // ------------------------------------------------------------------

    /** 本地目录 → 宿主机路径：必须落在会话文件夹根目录里；不通过就不发请求（R16-2 的三条防线之一） */
    Path hostPathOf(Path localDir) throws SandboxRunException {
        if (localWorkspaceRoot == null) {
            throw new SandboxRunException("HOST_WORKSPACE_UNSET", 0, "后端没拿到会话文件夹根目录");
        }
        if (hostWorkspace.isEmpty()) {
            throw new SandboxRunException("HOST_WORKSPACE_UNSET", 0,
                "没配会话文件夹在宿主机上的位置（assistant.runtime.sandbox-host-workspace）");
        }
        Path dir = localDir.toAbsolutePath().normalize();
        if (!dir.startsWith(localWorkspaceRoot)) {
            throw new SandboxRunException("HOST_PATH", 0,
                "拒绝把会话文件夹以外的目录挂进沙箱：" + dir + "（根目录 " + localWorkspaceRoot + "）");
        }
        Path rel = localWorkspaceRoot.relativize(dir);
        if (rel.toString().isBlank()) {
            throw new SandboxRunException("HOST_PATH", 0, "拒绝把整个会话文件夹根目录挂进沙箱");
        }
        Path host = Path.of(hostWorkspace).resolve(rel).normalize();
        if (!host.startsWith(Path.of(hostWorkspace).normalize())) {
            throw new SandboxRunException("HOST_PATH", 0, "算出来的宿主机路径跑出了根目录：" + host);
        }
        return host;
    }

    /** 镜像必须是 digest 形状（STEP 0：非 root / 能力清零靠镜像，不钉死就落空） */
    static boolean pinned(String image) {
        if (image == null || image.isBlank()) {
            return false;
        }
        return image.matches("sha256:[0-9a-f]{64}") || image.matches(".+@sha256:[0-9a-f]{64}");
    }

    private SandboxManager manager() {
        SandboxManager m = manager;
        if (m == null) {
            synchronized (this) {
                m = manager;
                if (m == null) {
                    m = SandboxManager.builder()
                        .connectionConfig(connectionConfig(Duration.ofSeconds(30)))
                        .build();
                    manager = m;
                }
            }
        }
        return m;
    }

    private ConnectionConfig connectionConfig(Duration requestTimeout) {
        return ConnectionConfig.builder()
            .apiKey(apiKey)
            .domain(baseUrl)
            .requestTimeout(requestTimeout)
            .build();
    }

    private SandboxRunException mapApi(SandboxApiException e, String what) {
        int status = e.getStatusCode() == null ? 0 : e.getStatusCode();
        String body = e.getResponseBody() == null ? "" : e.getResponseBody();
        String code = e.getError() == null || e.getError().getCode() == null ? "" : e.getError().getCode();
        String detail = firstNonBlank(e.getMessage(), body);
        if (status == 401 || status == 403) {
            return new SandboxRunException("UNAUTHORIZED", status,
                "沙箱服务不认这把钥匙（HTTP " + status + "）：核对 SMARTDOCK_RUNTIME_SANDBOX_API_KEY 和 server 的 api_key");
        }
        if (body.contains("HOST_PATH_NOT_ALLOWED") || code.contains("HOST_PATH")) {
            return new SandboxRunException("HOST_PATH_NOT_ALLOWED", status,
                "沙箱服务不允许挂这个宿主目录：" + detail
                    + "。把它加进 server 的 allowed_host_paths（只放会话文件夹根目录）");
        }
        if (code.contains("IMAGE") || body.toLowerCase().contains("no such image")
            || (body.toLowerCase().contains("image") && body.toLowerCase().contains("not found"))) {
            return new SandboxRunException("IMAGE_MISSING", status,
                "工具镜像不在服务器上（" + image + "）：在服务器的 deploy/ 目录执行 "
                    + "docker compose --profile tools build tools");
        }
        return new SandboxRunException("CREATE_FAILED", status, what + "：" + firstLine(detail));
    }

    private SandboxRunException mapTransport(Exception e, String what) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof UnresolvedAddressException || t instanceof UnknownHostException) {
                return new SandboxRunException("UNREACHABLE", 0,
                    what + "：地址解析不出来——域名写错了，或者这台机器的 DNS 认不出它");
            }
            if (t instanceof HttpConnectTimeoutException || t instanceof HttpTimeoutException) {
                return new SandboxRunException("UNREACHABLE", 0,
                    what + "：沙箱服务一直没回话（" + baseUrl + "）");
            }
            if (t instanceof ConnectException) {
                return new SandboxRunException("UNREACHABLE", 0,
                    what + "：连不上沙箱服务（" + baseUrl + "）——它没起来，或者端口写错了");
            }
            if (t instanceof SSLHandshakeException) {
                return new SandboxRunException("UNREACHABLE", 0,
                    what + "：加密握手失败——地址写成了 https、可那边不是，或者证书不对");
            }
        }
        return new SandboxRunException("CREATE_FAILED", 0, what + "：" + human(e));
    }

    /** 「连不上」的几种常见毛病翻成人话（认不出的原样给；先顺着 cause 链找根因） */
    static String connectWords(Exception e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof UnresolvedAddressException || t instanceof UnknownHostException) {
                return "地址解析不出来——域名写错了，或者这台机器的 DNS 认不出它"
                    + "（后端和沙箱服务都在 docker compose 里的话：看它们是不是在同一个网络）";
            }
        }
        String words;
        if (e instanceof HttpConnectTimeoutException) {
            words = "网络不通——那个地址和端口连不上：域名解析不出来、防火墙挡着，或者地址、端口写错了";
        } else if (e instanceof HttpTimeoutException) {
            words = "对方一直没回话——连是连上了，可它没在规定时间里回";
        } else if (e instanceof ConnectException) {
            words = "连接被拒绝——那个地址和端口上没有服务在听：沙箱服务没起来，或者端口写错了";
        } else if (e instanceof SSLHandshakeException) {
            words = "加密握手失败——地址写成了 https、可那边不是，或者证书不对";
        } else {
            return human(e);
        }
        return e.getMessage() == null || e.getMessage().isBlank() ? words : words + "（" + e.getMessage() + "）";
    }

    // ------------------------------------------------------------------
    // 小工具
    // ------------------------------------------------------------------

    private record ExecResult(Integer exitCode, String stdout, String stderr, boolean timedOut) {
    }

    private static String joinLogs(Execution ex) {
        StringBuilder sb = new StringBuilder();
        if (ex.getLogs() != null && ex.getLogs().getStdout() != null) {
            for (OutputMessage m : ex.getLogs().getStdout()) {
                sb.append(m.getText());
            }
        }
        return sb.toString();
    }

    private static String joinErrLogs(Execution ex) {
        StringBuilder sb = new StringBuilder();
        if (ex.getLogs() != null && ex.getLogs().getStderr() != null) {
            for (OutputMessage m : ex.getLogs().getStderr()) {
                sb.append(m.getText());
            }
        }
        return sb.toString();
    }

    private static void appendCapped(StringBuilder sb, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        int room = MAX_RETURN_BYTES - sb.length();
        if (room <= 0) {
            return;
        }
        sb.append(text, 0, Math.min(text.length(), room));
    }

    private static String clip(String text) {
        if (text == null) {
            return "";
        }
        if (text.length() <= MAX_RETURN_BYTES) {
            return text;
        }
        return text.substring(0, MAX_RETURN_BYTES);
    }

    /** 最后一行能解析成 JSON 的（工具自检 / 事实脚本可能在前面带别的输出） */
    static JsonNode lastJsonLine(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String[] lines = text.split("\\R");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (!line.startsWith("{")) {
                continue;
            }
            try {
                JsonNode node = MAPPER.readTree(line);
                if (node != null && node.isObject()) {
                    return node;
                }
            } catch (Exception ignored) {
                // 不是 JSON，继续往前找
            }
        }
        return null;
    }

    private static boolean containsIgnoreCase(String text, String part) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(part);
    }

    private static String normalizeBase(String url) {
        String t = url == null ? "" : url.trim();
        while (t.endsWith("/")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }

    private static String normalizeHost(String host) {
        String t = host == null ? "" : host.trim();
        while (t.length() > 1 && (t.endsWith("/") || t.endsWith("\\"))) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }

    private static String human(Exception e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }

    private static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        String t = text.trim();
        int i = t.indexOf('\n');
        return (i < 0 ? t : t.substring(0, i)).trim();
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : (b == null ? "" : b);
    }

    private static long millis(long startedNanos) {
        return Math.round((System.nanoTime() - startedNanos) / 1_000_000.0);
    }

    private static void allowOthersRead(Path file) {
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Windows 开发机没有 POSIX 权限
        }
    }

    private static void allowOthersWrite(Path dir) {
        try {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxrwxrwx"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Windows 开发机没有 POSIX 权限
        }
    }

    /** 当前活着的沙箱数（含试跑；给设置页状态与诊断用） */
    @Override
    public int activeCount() {
        return active.size();
    }

    /** 测试用：临时目录清理（只删自己建的那一个） */
    static void deleteTree(Path root) {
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

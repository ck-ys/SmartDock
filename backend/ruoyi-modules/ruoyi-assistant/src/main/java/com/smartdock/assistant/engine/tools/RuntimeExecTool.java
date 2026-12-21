package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.engine.core.AssistantActionLedgerHook;
import com.smartdock.assistant.engine.core.AssistantRuntimeLimits;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeSandboxHolder;
import com.smartdock.assistant.engine.runtime.CommandScreening;
import com.smartdock.assistant.engine.runtime.ProcessCommandRunner;
import com.smartdock.assistant.engine.runtime.RuntimeConfig;
import com.smartdock.assistant.engine.runtime.RuntimeProbe;
import com.smartdock.assistant.engine.runtime.SandboxLogFormat;
import com.smartdock.assistant.engine.runtime.SandboxRunner;
import com.smartdock.assistant.engine.runtime.ScriptDiskWatchdog;
import com.smartdock.assistant.engine.runtime.ScriptJobRegistry;
import com.smartdock.assistant.engine.runtime.StreamingCommandRunner;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionDecision;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Mono;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * 跑脚本 {@code execute}（写文件总板 v1.2 Q2-2 / Q14-1 / STEP 6，2026-12-06）。
 *
 * <p>板上原文：「跑脚本：脚本在一个隔离的小房间里跑——不联网、不用 root、限内存、限时，跑完房间就拆。
 * 跑之前先弹确认卡，脚本原文给你看。做出来的文件交回会话文件夹；没交出来的，随小房间一起消失。」</p>
 *
 * <p><b>为什么自己写而不是直接挂官方的 {@code ShellExecuteTool}</b>：官方那件只在 HarnessAgent 里、
 * 且文件系统是框架沙箱时才自动注册；官方 Docker 沙箱没有「不用 root / 去能力 / 禁提权」这些参数
 * （板上 10 节档③已核过）。直接用它等于放弃 B7「身份不是 root」。所以这里保留官方的名字、参数和
 * 「Exit code」口径，执行层自己按三条门做：</p>
 *
 * <ol>
 *   <li><b>白名单 ＋ 危险名单</b>（{@link CommandScreening}）：在确认卡<b>之前</b>就判断——
 *       {@link #checkPermissions} 命中直接 DENY，用户看不到卡。</li>
 *   <li><b>每次确认</b>：安全的命令返回 ASK，前端出卡（脚本原文、工作目录、读 / 写哪些文件）。</li>
 *   <li><b>容器兜底</b>：{@code docker run --rm --network none --user 65534:65534 --memory 512m
 *       --cpus 1 --pids-limit 128 --cap-drop ALL --security-opt no-new-privileges --read-only
 *       --tmpfs /tmp:size=64m,mode=1777,noexec --env HOME=/tmp}（W3b 裁定 7：本地路线的加固参数），
 *       只挂这一次的临时目录 {@code /work}；带固定标签 {@link RuntimeProbe#SANDBOX_LABEL}——后端被强杀、{@code --rm}
 *       来不及收尾时留下的那几个，由三步体检的收尾按标签回收（{@link RuntimeProbe#sweepOrphans()}）。</li>
 * </ol>
 *
 * <p><b>两条路线（R16-2 / R13，2026-12-09）</b>：每次 {@code run()} 开头取一次沙箱执行者。
 * 配了沙箱服务就走沙箱路线——房间照同一套建好（拷文件、交 65534、700 / 600），跑这一刀交给
 * OpenSandbox 的 server（它握 docker.sock，后端不碰）；没配＝本地路线，自己敲 docker 命令，开发机行为同以前。
 * 交回文件和拼结果 JSON 两条路线共用一份；沙箱路线的结果不带 {@code image} 字段（镜像由后端配置固定）。</p>
 *
 * <p><b>沙箱路线什么时候杀房</b>：线程被打断、写盘超限、到限时（server 已杀命令）、或没拿到回包时尽力杀；
 * server 的 TTL 和 {@link SandboxRunner#sweepOrphans(Duration)} 兜底。</p>
 *
 * <p><b>沙箱路线和本地路线的墙不一样</b>：本地路线是 {@code --network none --read-only}；
 * OpenSandbox Docker 模式实测「断网 / 只读根 / 能力清零」三道没有（STEP 0 证据），
 * 「非 root」靠镜像的 {@code USER}——所以镜像必须按 digest 钉死。页面「加固清单」如实标 ✗，不冒充。</p>
 *
 * <p><b>取 / 还小房间</b>：会话文件夹先拷进临时目录（脚本看到的是副本），跑完把新增 / 改过的文件
 * 按会话文件夹的规则交回——新文件和覆盖都走 {@link WorkspaceStore#writeBytes}（上传口径，会话文件夹支持的类型它都认；
 * {@link WorkspaceStore#createBytes} 只认四种文档，脚本产出的 .csv / .txt 会被它拒掉），上传的原件永远不写回。
 * 一趟最多交回 200 个（{@code MAX_COPY_BACK}），后面的只计数、点名前几个（第三轮多审 B2，2026-12-06）。
 * 临时目录在 {@code <工作区根>/tmp/exec-*}，用完即删；没交回的文件随小房间一起消失。一趟脚本还有一根写盘看门狗
 * （{@link ScriptDiskWatchdog}，裁定 4）：写出来的东西比刚拷进去时多出上限（缺省 1 GB）就强拆、不交回。</p>
 *
 * <p><b>「被叫停」指什么</b>：下面说的「线程被打断」都指 {@link Thread#interrupt()}，不是用户点「停止」——
 * 停止接口调的是框架的协作式标记，正在跑的这一趟脚本会跑到结束或超时（见 {@link RuntimeProbe.CmdResult} 的注释）。</p>
 */
@Slf4j
public class RuntimeExecTool extends ToolBase {

    public static final String NAME = "execute";

    /**
     * 工具说明。命令名单不再手抄：从 {@link CommandScreening#whitelistByGroups()} 按 GROUPS 拼
     * （一处写、两处用——手抄的第二份迟早和真正的白名单对不上）。对账的测试放在同包的
     * {@code RuntimeExecToolTest} 里，这个常量保持包内可见、不为测试放宽。
     */
    static final String DESC =
        "运行一段脚本 / 命令（只在管理员打开「运行环境」后才有这件工具）。脚本跑在一个隔离沙箱里："
            + "不用 root、只挂本会话的文件夹、限时、限内存，跑完就拆。"
            + "（本地开发机路线：不联网、根目录只读，/tmp 是 64 MB 的临时盘；"
            + "OpenSandbox 路线实测断网、根目录只读这两道没有——非 root 与去能力靠工具镜像自带——"
            + "页面「加固清单」会如实标 ✗。）"
            + "能用的命令只有白名单里的那些（按用途分：" + CommandScreening.whitelistByGroups() + "）；"
            + "好几段可以用 && 、;、| 连起来，每一段都要在白名单里。rm -rf、mkfs、dd 写盘、sudo、curl|sh 这类危险命令"
            + "在弹确认卡之前就会被直接拒绝。"
            + "在小房间里删掉、改名、移动文件，只影响这一次的副本：会话文件夹里原来的文件不会被删掉"
            + "（改名或移动后的文件会作为新文件交回）。"
            + "当前目录就是本会话的文件夹（容器里是 /work），脚本新写出来、或改过的文件会自动交回会话文件夹"
            + "（一趟最多交回 200 个，超出的只计数、不搬回）；"
            + "没交回的文件随沙箱一起消失。"
            + "返回 JSON：ok / exitCode / timedOut / stdout / stderr / durationMs / copiedBack（交回的文件）。"
            + "输出太长会截断（每路最多带回约 8 千个字符，截了会注明）；超过 16 KB 时完整输出会另存到会话文件夹，"
            + "返回里给 outputFiles 文件名。默认限时 120 秒，timeout 可以调到 5–14400 秒（4 小时）。"
            + "命令跑超过前台等待时间（缺省 120 秒）还没结束，会自动转到后台继续跑（不杀），返回里给 running:true 和 jobId；"
            + "之后用 job_output 传这个 jobId 查进度和结果（可加 waitSeconds 最多等 120 秒），不要重复提交同一条命令。"
            + "表格 / 文档的固定动作优先用 doc_toolbox，别为改一个格子现写脚本。";

    /** 每个会话同时只跑一个，全局最多 2 个（板上 Q11 第 ⑤ 条「限并发」） */
    private static final Semaphore SLOTS = new Semaphore(2);
    /** 输出每路最多保留多少字 */
    private static final int OUT_LIMIT = 16 * 1024;
    /** 跑脚本的容器账号（nobody）；房间和复制进去的文件都交给它，宿主机别的账号进不来 */
    private static final int SANDBOX_UID = 65534;
    private static final int SANDBOX_GID = 65534;
    private static final Set<PosixFilePermission> DIR_OWNER_ONLY = PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> FILE_OWNER_ONLY = PosixFilePermissions.fromString("rw-------");
    /**
     * 一趟最多交回多少个结果文件（第三轮多审 B2，2026-12-06）。脚本写出成千上万个文件时（循环写岔了），
     * 全搬回会话文件夹、再把整张清单塞给模型都不合适；后面的只计数、点名前几个，随小房间一起消失
     */
    static final int MAX_COPY_BACK = 200;
    /** 「没交回」清单最多列多少项（满了以后只在末尾说一句还有多少没列） */
    static final int MAX_SKIPPED_LISTED = 50;
    /** 超过上限没交回的文件最多点名多少个 */
    static final int MAX_NOT_COPIED_NAMED = 20;
    /**
     * 会话文件夹支持的类型，给模型看的那一串。从白名单里拼，不写死：个数和名单都跟着白名单走
     *（第五轮多审，dspro / dsflash / glm53flash 三席都抓到：这句话以前写死「七种类型」，括号里却列了 8 个名字）。
     * 白名单是 Set、遍历顺序不定：排一下序，每次给模型看的才是同一串
     */
    static final String SUPPORTED_TYPES = String.join(" / ",
        new TreeSet<>(WorkspacePaths.SERVED_EXTENSIONS).stream().map(e -> "." + e).toList());
    /** 容器里挂载目录 */
    private static final String WORKDIR = "/work";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final WorkspaceStore store;
    private final AssistantActionLedgerHook actionLedger;
    private final String threadId;
    private final AssistantRuntimeLimits.Limits limits;
    private final RuntimeProbe.CommandRunner runner;
    private final Supplier<RuntimeProbe.Step> probeBeforeUse;
    private final String dockerBin;
    /** 沙箱执行者从哪拿（默认静态桥，service 启动时绑；单测传替身）。每次 run() 开头取一次：有就走沙箱，没有走本地 */
    private final Supplier<SandboxRunner> sandbox;

    /** 疑似内存超限（退出码 137）时给模型的那一句：两条路线的房都是 512 MB */
    private static final String OOM_NOTE =
        "小房间是被硬杀的（退出码 137），多半是内存超了上限（512 MB）——把数据分批处理，或请管理员调大上限";

    public RuntimeExecTool(WorkspaceStore store, AssistantActionLedgerHook actionLedger, String threadId,
                           AssistantRuntimeLimits.Limits limits, RuntimeProbe.CommandRunner runner,
                           Supplier<RuntimeProbe.Step> probeBeforeUse, String dockerBin) {
        this(store, actionLedger, threadId, limits, runner, probeBeforeUse, dockerBin, AssistantRuntimeSandboxHolder::get);
    }

    /**
     * @param sandbox 沙箱执行者的来源（为了可测）；回 null ＝ 这一趟走本地路线
     */
    public RuntimeExecTool(WorkspaceStore store, AssistantActionLedgerHook actionLedger, String threadId,
                           AssistantRuntimeLimits.Limits limits, RuntimeProbe.CommandRunner runner,
                           Supplier<RuntimeProbe.Step> probeBeforeUse, String dockerBin,
                           Supplier<SandboxRunner> sandbox) {
        super(builder().name(NAME).description(DESC).inputSchema(schema()).readOnly(false).concurrencySafe(false));
        this.store = store;
        this.actionLedger = actionLedger;
        this.threadId = threadId;
        this.limits = limits == null
            ? new AssistantRuntimeLimits.Limits(AssistantRuntimeLimits.DEFAULT_TIMEOUT, AssistantRuntimeLimits.DEFAULT_IMAGE)
            : limits;
        this.runner = runner;
        this.probeBeforeUse = probeBeforeUse;
        this.dockerBin = dockerBin == null || dockerBin.isBlank() ? RuntimeConfig.dockerBin() : dockerBin;
        this.sandbox = sandbox;
    }

    /** 入参 schema。包内可见：同包测试要钉住模型看到的上下限与 clamp 同口径（多审 P2-8） */
    static Map<String, Object> schema() {
        Map<String, Object> command = Map.of(
            "type", "string",
            "description", "要跑的命令（shell 写法；第一段的可执行文件必须在白名单里）");
        Map<String, Object> timeout = Map.of(
            "type", "integer",
            "description", "最多跑多少秒（默认 120，允许 5–14400）",
            "minimum", AssistantRuntimeLimits.LOWER,
            "maximum", AssistantRuntimeLimits.UPPER);
        return Map.of(
            "type", "object",
            "properties", Map.of("command", command, "timeout", timeout),
            "required", List.of("command"));
    }

    /**
     * 权限判断：危险 / 白名单外的命令在这里就 DENY（确认卡不会出现，A30 / A31）；
     * 安全的命令返回 ASK——由用户看脚本原文后点确认（Q14 第三层）。
     */
    @Override
    public Mono<PermissionDecision> checkPermissions(Map<String, Object> input, PermissionContextState context) {
        String command = stringArg(input, "command");
        CommandScreening.Verdict verdict = CommandScreening.screen(command);
        if (!verdict.ok()) {
            recordRejected(command, verdict.reason());
            return Mono.just(PermissionDecision.deny(verdict.reason()));
        }
        return Mono.just(PermissionDecision.ask("要跑脚本：确认脚本原文后，在隔离容器里执行（非 root；断网 / 只读根看部署）"));
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        Map<String, Object> input = param == null || param.getInput() == null ? Map.of() : param.getInput();
        return Mono.fromCallable(() -> ToolResultBlock.text(run(input)));
    }

    /**
     * 真正执行（包内可见：单测直接喂参数，不经过权限引擎）。返回 JSON 字符串，不抛异常给框架。
     *
     * <p><b>三层时钟的前台这一段</b>（板 v2.3 3B 决定①）：命令交给后台线程跑，本线程最多等
     * {@code assistant.runtime.foreground-seconds}（缺省 120 秒）。等到了就把结果原样返回（跟以前一样）；
     * 没等到就返回「已转后台 ＋ 任务号」，<b>任务继续跑、不杀</b>——之后用 {@code job_output} 按任务号查结果。</p>
     */
    String run(Map<String, Object> input) {
        String command = stringArg(input, "command");
        CommandScreening.Verdict verdict = CommandScreening.screen(command);
        if (!verdict.ok()) {
            // 已经由 checkPermissions 记过账（正常路径）；直接调用时也保证拒绝有据
            return failure("DENIED", verdict.reason());
        }
        int timeoutSeconds = timeoutSeconds(input);
        // 路线在开头定一次：客户端是 service 启动时绑的，这中间不会从「有」变「没有」（反过来也一样）
        SandboxRunner sandboxRunner = sandbox == null ? null : sandbox.get();
        RuntimeProbe.Step probe = probeBeforeUse == null
            ? new RuntimeProbe.Step(false, "管理员没有打开运行环境")
            : probeBeforeUse.get();
        if (probe == null || !probe.ok()) {
            // 探活没得出结论（线程被打断）时同样是「没就绪」：这一趟不跑。不能改成「没过且不是被叫停才拒」——
            // 那会带着线程上的打断标记去起小房间（第五轮多审 glm54：这一环以前没有测试钉着）
            String why = probe == null ? "管理员没有打开运行环境" : probe.detail();
            Long row = actionLedger == null ? null : actionLedger.open(NAME, argsJson(command, timeoutSeconds));
            actionLedgerFinish(row, false, why);
            return failure("RUNTIME", why + "——这一趟没跑，文件没改");
        }
        // 任务号先定（前台等不到的时候要把它交给模型），后台线程用它建房、记账
        String jobId = hex12();
        ScriptJobRegistry.Job job = ScriptJobRegistry.create(jobId, store.tenantId(), store.userId(),
            threadId, command, timeoutSeconds);
        if (Thread.currentThread().isInterrupted()) {
            // 这条线程进来时就带着「被打断」的标记（进程关停、或调用方本来就处于中断态）：
            // 不走后台——旧行为是同一个线程跑、执行器看见标记立刻收手并拆房，这里照旧，把标记还回去
            Thread.interrupted();
            try {
                String json = executeJob(command, timeoutSeconds, sandboxRunner, job, jobId);
                job.finish(json);
                return json;
            } finally {
                Thread.currentThread().interrupt();
            }
        }
        Future<String> future;
        try {
            future = ScriptJobRegistry.executor().submit(() -> {
                String json = executeJob(command, timeoutSeconds, sandboxRunner, job, jobId);
                // 先记结果、再放行等待者：job_output 一拿到 finished 就一定能读到结果
                job.finish(json);
                return json;
            });
        } catch (RejectedExecutionException e) {
            String json = failure("BUSY", "后台任务排队满了（最多同时记 128 个），这一趟没跑；过一会儿再来");
            job.finish(json);
            logStructured(jobId, sandboxRunner, json);
            return json;
        }
        try {
            // 前台最多等 120 秒：等到了就是老样子（同步结果）；等不到就转后台，绝不杀
            return future.get(RuntimeConfig.foregroundSeconds(), TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            return runningAnswer(job, command, timeoutSeconds);
        } catch (InterruptedException e) {
            // 等结果的线程被打断（进程关停这类外部情况）：取消后台任务——它会把小房间拆掉再收尾
            future.cancel(true);
            Thread.currentThread().interrupt();
            String json = interruptedAnswer(command, timeoutSeconds, null, System.nanoTime(), true);
            logStructured(jobId, sandboxRunner, json);
            return json;
        } catch (ExecutionException e) {
            // 后台任务自己逃出来的异常（正常情况下 executeJob 已经全收口，走到这里说明收口本身出错）
            Throwable cause = e.getCause() == null ? e : e.getCause();
            String what = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
            String json = failure("SYSTEM", "跑脚本时出了系统问题：" + what);
            job.finish(json);
            logStructured(jobId, sandboxRunner, json);
            return json;
        }
    }

    /**
     * 后台线程里的完整一趟：抢名额 → 开账本 → 建房执行（两层异常收口照旧）。名额在这里拿、
     * 在这里还——前台等 120 秒转后台后，这个名额要跟着任务一直占到结束（同时最多 2 个的旧口径不变）。
     */
    private String executeJob(String command, int timeoutSeconds, SandboxRunner sandboxRunner,
                              ScriptJobRegistry.Job job, String jobId) {
        if (!SLOTS.tryAcquire()) {
            String json = failure("BUSY", "现在已经有别的脚本在跑（最多同时 2 个），这一趟没跑；过一会儿再来");
            logStructured(jobId, sandboxRunner, json);
            return json;
        }
        Long row = null;
        long started = System.nanoTime();
        String json;
        try {
            // 开账本放进 try 里（沙箱欠账清点板 Q1-1·22，2026-12-10）：open 内部已经连 Error 一起收口，
            // 但万一它还是逃出来（JVM 级错误），名额也必须由 finally 还——原来这行在 try 外面，
            // 2 个并发名额会少一个，直到重启才恢复。
            row = actionLedger == null ? null : actionLedger.open(NAME, argsJson(command, timeoutSeconds));
            json = executeInSandbox(command, timeoutSeconds, row, started, sandboxRunner, job, jobId);
        } catch (Throwable t) {
            // 连 Error 一起收口（第二轮多审 glm54 P2-1）：内存溢出这类错误不是 Exception，原来直接从这里逃出去，
            // 账本那一行永远停在「执行中」，模型和用户都拿不到一句人话。这里记完账、回一句话，名额在 finally 里还
            if (t instanceof Error) {
                log.error("[RuntimeExec] 跑脚本时出了严重错误 thread={}", threadId, t);
            } else {
                log.warn("[RuntimeExec] 跑脚本失败 thread={}: {}", threadId, t.toString());
            }
            String what = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            actionLedgerFinish(row, false, "系统异常：" + what);
            json = failure("SYSTEM", "跑脚本时出了系统问题：" + what);
        } finally {
            SLOTS.release();
        }
        logStructured(jobId, sandboxRunner, json);
        return json;
    }

    /** 前台等到点、命令还在跑：返任务号（不是错误、不交回文件——文件在任务结束时才交回） */
    private String runningAnswer(ScriptJobRegistry.Job job, String command, int timeoutSeconds) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("ok", true);
        out.put("running", true);
        out.put("jobId", job.jobId());
        out.put("command", command);
        out.put("timeoutSeconds", timeoutSeconds);
        out.put("elapsedSeconds", job.elapsedSeconds(System.currentTimeMillis()));
        out.put("status", ScriptJobRegistry.STATUS_RUNNING);
        out.put("message", "命令已经跑了 " + RuntimeConfig.foregroundSeconds()
            + " 秒还没结束，已转到后台继续跑（没有杀）。任务号 " + job.jobId()
            + "：用 job_output 传这个任务号可以查进度和结果（可加 waitSeconds 最多等 120 秒）；"
            + "结果出来前不要重复提交同一条命令。");
        return out.toString();
    }

    private String executeInSandbox(String command, int timeoutSeconds, Long row, long started,
                                    SandboxRunner sandboxRunner, ScriptJobRegistry.Job job,
                                    String jobId) throws IOException {
        Path base = store.workspaceBase();
        // 房间名和任务号是同一个：<根>/tmp/exec-<jobId>（沙箱服务按这个目录挂 /work）
        Path sandbox = base.resolve("tmp").resolve("exec-" + jobId);
        // 全文输出的暂存（三层时钟：超长输出落会话夹）：在房间外面、tmp 下面，收尾一起删；
        // 不是 exec- 开头，避免被脚本当工作目录里的文件交回
        Path outputDir = base.resolve("tmp").resolve("output-" + jobId);
        String name = "sd-exec-" + jobId;
        try {
            Files.createDirectories(sandbox);
            lockDownDir(sandbox);
            Map<String, Boolean> originals = copyIn(sandbox);
            makeSandboxPrivate(sandbox);
            // 写盘看门狗（裁定 4）：两条路线都有一根；超了上限各自强拆——本地拆本机的容器，沙箱请 server 杀。
            // 强拆成败留给收场文案用（Q1-1·24）：看门狗线程调它，结果记在这里
            AtomicBoolean watchdogKilled = new AtomicBoolean(false);
            Runnable forceKill = sandboxRunner == null
                ? () -> watchdogKilled.set(killContainer(name))
                : () -> watchdogKilled.set(killViaSandbox(sandboxRunner, jobId));
            try (ScriptDiskWatchdog watchdog =
                     new ScriptDiskWatchdog(sandbox, RuntimeConfig.scriptDiskLimitBytes(), forceKill);
                 OutputCapture capture = new OutputCapture(outputDir, job)) {
                if (sandboxRunner != null) {
                    return runViaSandbox(sandboxRunner, sandbox, jobId, command, timeoutSeconds, row, started,
                        originals, watchdog, watchdogKilled, job, capture);
                }
                return runLocally(sandbox, name, command, timeoutSeconds, row, started, originals, watchdog,
                    watchdogKilled, job, capture);
            }
        } finally {
            deleteTree(sandbox);
            deleteTree(outputDir);
        }
    }

    /** 本地路线：自己敲 docker 命令起小房间（没配沙箱服务时走这条，开发机行为同以前） */
    private String runLocally(Path sandbox, String name, String command, int timeoutSeconds, Long row, long started,
                              Map<String, Boolean> originals, ScriptDiskWatchdog watchdog,
                              AtomicBoolean watchdogKilled,
                              ScriptJobRegistry.Job job, OutputCapture capture) throws IOException {
        List<String> argv = new ArrayList<>(List.of(
            dockerBin, "run", "--rm", "--name", name,
            "--label", RuntimeProbe.SANDBOX_LABEL,
            "--network", "none",
            "--user", "65534:65534",
            "--memory", "512m",
            // 内存是硬上限：--memory-swap 与 --memory 相等 = 一点交换分区都不给。只写 --memory 时 Docker 默认还允许
            // 等量的交换分区（512 MB 的房间实际能用 1024 MB，还把宿主机往交换分区里挤）。沙箱那边同一个坑，
            // 主审 2026-12-08 在 12 上实测后两处一起补
            "--memory-swap", "512m",
            "--cpus", "1",
            "--pids-limit", "128",
            "--cap-drop", "ALL",
            "--security-opt", "no-new-privileges",
            // 裁定 7：本地路线的加固参数——根目录只读、/tmp 是 64 MB 临时盘（noexec、1777）、家目录指到 /tmp
            "--read-only",
            "--tmpfs", "/tmp:size=64m,mode=1777,noexec",
            "--env", "HOME=/tmp",
            // 板 v2.3（2026-12-09）：容器默认 UTC，后端固定 GMT+8——脚本里 print 的时间会差 8 小时。
            // 显式设时区，跟后端对齐（六道墙不变，只多一个无害的环境变量）
            "--env", "TZ=Asia/Shanghai",
            // 用 --mount 不用 -v：后端在容器里、会话文件夹目录没在宿主机上映成同一个路径时，-v 会让 Docker
            // 在宿主机上悄悄建一个空目录——脚本看到的是空目录，写出来的文件落在宿主机上，后端永远读不到，
            // 整趟静默失效（2026-12-06 自抓，12 机器实测）。--mount 遇到这种情况直接报错
            "--mount", "type=bind,src=" + sandbox.toAbsolutePath() + ",dst=" + WORKDIR,
            "--workdir", WORKDIR,
            limits.image(), "sh", "-c", command));
        RuntimeProbe.CmdResult r = runner instanceof StreamingCommandRunner streaming
            // 三层时钟：边跑边回流（最后活动时间、末尾几行、全文暂存）——空闲 300 秒「有没有输出」靠它
            ? streaming.runStreaming(argv, Duration.ofSeconds(timeoutSeconds + 10L), capture)
            : runner.run(argv, Duration.ofSeconds(timeoutSeconds + 10L));
        if (r.interrupted()) {
            // 等小房间跑完的线程被打断了（Thread.interrupt()，比如进程正在关停；用户点「停止」不会走到这里，见类注释）。
            // 容器还可能在跑：先强拆，这一趟的结果文件不交回——脚本跑到一半的文件不是结果（第三轮多审 B3）。
            // 执行器那边已经把 docker 客户端进程杀了；强拆成败交给收场文案（Q1-1·24）
            boolean killed = killContainer(name);
            return interruptedAnswer(command, timeoutSeconds, row, started, true, killed);
        }
        if (diskBudgetBlown(watchdog)) {
            return diskAnswer(command, timeoutSeconds, row, started, true, watchdog, watchdogKilled.get());
        }
        if (r.timedOut()) {
            boolean killed = killContainer(name);
            return timeoutAnswer(command, timeoutSeconds, row, started, r.stdout(), r.stderr(), true, killed);
        }
        if (!r.ok() && RuntimeProbe.looksLikeBindSourceMissing(r.stderr())) {
            // 第二道防线：体检第 3 步已经拦着不让开；万一开着开着目录挂载被拆了，这里明说，不静默
            long ms = millis(started);
            actionLedgerFinish(row, false, "小房间没起来：会话文件夹目录在宿主机上不是同一个位置");
            ObjectNode out = baseJson(false, 1, false, ms, command, timeoutSeconds, false, true);
            out.put("errorType", "MOUNT");
            out.put("message", "小房间没起来：后端的会话文件夹目录"
                + RuntimeProbe.PATH_MARK + "，这一趟没跑、文件没改。请管理员到「管理 → 运行与存储 → 运行环境」"
                + "点「重新检测」，按页面提示补上目录挂载");
            out.put("stderr", truncate(r.stderr()));
            return out.toString();
        }
        Integer exitCode = r.exitCode() != null ? r.exitCode() : (r.ok() ? 0 : 1);
        // 疑似内存超限（W3b 附录 A.2 ②）：没超时且退出码 137。看门狗强拆也是 137，但那条路回 DISK，到不了这里
        boolean oom = !r.timedOut() && Integer.valueOf(137).equals(r.exitCode()) && !watchdog.exceeded();
        return deliver(command, timeoutSeconds, row, started, sandbox, originals, r.ok(), exitCode, oom,
            r.stdout(), r.stderr(), true, OOM_NOTE, job, capture);
    }

    /**
     * 沙箱路线（R16-2 / R13，2026-12-09）：房间照本地路线同一套建好（拷文件、交 65534、700 / 600），
     * 跑这一刀交给 OpenSandbox 的 server——它在宿主机上起沙箱，把后端看到的路径按配置换算成宿主机路径挂进去。
     * 命令的到点强杀由 server 做（{@code timeout} 随建房 / 执行请求下发）。
     */
    private String runViaSandbox(SandboxRunner client, Path sandbox, String jobId, String command,
                                 int timeoutSeconds, Long row, long started, Map<String, Boolean> originals,
                                 ScriptDiskWatchdog watchdog, AtomicBoolean watchdogKilled,
                                 ScriptJobRegistry.Job job,
                                 OutputCapture capture) throws IOException {
        SandboxRunner.Run r;
        try {
            r = client.run(sandbox, jobId, command, timeoutSeconds, capture);
        } catch (InterruptedException e) {
            // 线程被打断：先清掉身上的标记再请 server 杀沙箱，杀完把标记还回去
            boolean wasInterrupted = Thread.interrupted();
            boolean killed;
            try {
                killed = killViaSandbox(client, jobId);
            } finally {
                if (wasInterrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            return interruptedAnswer(command, timeoutSeconds, row, started, false, killed);
        } catch (SandboxRunner.SandboxRunException e) {
            // 说不准房起没起：先尽力杀一刀（server 的 TTL 也会兜底），再按码说话
            killViaSandbox(client, jobId);
            return sandboxErrorAnswer(e, command, timeoutSeconds, row, started);
        }
        if (diskBudgetBlown(watchdog)) {
            return diskAnswer(command, timeoutSeconds, row, started, false, watchdog, watchdogKilled.get());
        }
        if (r.timedOut()) {
            // 和本地路线超时同一个样子（不交回）；server 在它那边到点已经强杀，不用再杀
            return timeoutAnswer(command, timeoutSeconds, row, started, r.stdout(), r.stderr(), false, true);
        }
        Integer exitCode = r.exitCode();
        boolean ok = exitCode != null && exitCode == 0;
        // 服务端说 oom 才透出 oom；看门狗强拆也会得到 137，那条路回 DISK，不能说成内存超限
        boolean oom = r.oomSuspected() && !watchdog.exceeded();
        return deliver(command, timeoutSeconds, row, started, sandbox, originals, ok, exitCode, oom,
            r.stdout(), r.stderr(), false, OOM_NOTE, job, capture);
    }

    /**
     * 沙箱路线报错：按码说话。一律不交回、账本记没成功。
     * HOST_PATH / HOST_WORKSPACE 不许带 {@link RuntimeProbe#PATH_MARK}——「宿主机和容器里得是同一个路径」
     * 是本地路线的病；沙箱路线是「后端要把宿主目录告诉 server」，修法不是补同路径挂载。
     */
    private String sandboxErrorAnswer(SandboxRunner.SandboxRunException e, String command, int timeoutSeconds,
                                      Long row, long started) {
        String words = e.getMessage() == null ? "" : e.getMessage();
        String errorType;
        String message;
        switch (e.code()) {
            case "IMAGE_MISSING", "IMAGE_NOT_PINNED", "NOT_CONFIGURED" -> {
                errorType = "RUNTIME";
                message = words + "——这一趟没跑，文件没改";
            }
            case "HOST_WORKSPACE_UNSET", "HOST_PATH", "HOST_PATH_NOT_ALLOWED" -> {
                errorType = "MOUNT";
                message = "这一趟的文件夹没挂进沙箱：" + words
                    + "。请管理员到「管理 → 运行与存储 → 运行环境」点「重新检测」，按页面提示处理——这一趟没跑，文件没改";
            }
            case "UNAUTHORIZED" -> {
                errorType = "RUNTIME";
                message = "沙箱服务不认这把钥匙：" + words
                    + "。请管理员核对后端的 SMARTDOCK_RUNTIME_SANDBOX_API_KEY 和 server 的 api_key"
                    + "是不是同一把——这一趟没跑，文件没改";
            }
            case "UNREACHABLE" -> {
                errorType = "RUNTIME";
                message = words + "——这一趟的结果没有交回、文件没改";
            }
            case "INTERRUPTED" -> {
                return interruptedAnswer(command, timeoutSeconds, row, started, false);
            }
            default -> {
                errorType = "SYSTEM";
                // 说不准房起没起（上面已经先尽力杀过），所以不说「没跑」，只说事实：结果没交回、文件没改
                message = "沙箱没跑成（" + e.code() + "）：" + words + "——这一趟的结果没有交回、文件没改";
            }
        }
        long ms = millis(started);
        actionLedgerFinish(row, false, message);
        ObjectNode out = baseJson(false, null, false, ms, command, timeoutSeconds, false, false);
        out.put("errorType", errorType);
        out.put("message", message);
        return out.toString();
    }

    /** 「线程被打断」的收场（两条路线同一形状同一句话）：不交回 */
    /**
     * 收场时还没拿到强拆结论的那一路（前台等结果的线程被打断，后台任务还在收尾）：
     * 不写「已强拆」，也不写「拆失败」——只说已请求停止、容器由后台收尾。
     */
    private String interruptedAnswer(String command, int timeoutSeconds, Long row, long started, boolean withImage) {
        long ms = millis(started);
        actionLedgerFinish(row, false, "这一趟被中断（线程被打断），容器由后台收尾，结果文件没有交回");
        ObjectNode out = baseJson(false, null, false, ms, command, timeoutSeconds, false, withImage);
        out.put("errorType", "INTERRUPTED");
        out.put("message", "这一趟被中断了：已请求停止，容器由后台收尾；结果文件没有交回，文件没改");
        return out.toString();
    }

    private String interruptedAnswer(String command, int timeoutSeconds, Long row, long started, boolean withImage,
                                     boolean killed) {
        long ms = millis(started);
        String killWord = killed ? "容器已强拆" : "强拆没成功（server 的 TTL / 体检清场会兜底）";
        actionLedgerFinish(row, false, "这一趟被中断（线程被打断），" + killWord + "，结果文件没有交回");
        ObjectNode out = baseJson(false, null, false, ms, command, timeoutSeconds, false, withImage);
        out.put("errorType", "INTERRUPTED");
        out.put("message", "这一趟被中断了：" + (killed ? "小房间已强拆" : "强拆没成功") + "，结果文件没有交回，文件没改");
        return out.toString();
    }

    /** 「到限时」的收场（两条路线同一个形状）：不交回；本地这边补一刀强拆，沙箱那边到点由 server 拆 */
    private String timeoutAnswer(String command, int timeoutSeconds, Long row, long started, String stdout,
                                 String stderr, boolean withImage, boolean killed) {
        long ms = millis(started);
        actionLedgerFinish(row, false, "到限时 " + timeoutSeconds + " 秒被停下");
        ObjectNode out = baseJson(false, null, true, ms, command, timeoutSeconds, false, withImage);
        out.put("stderr", truncate(stderr));
        out.put("stdout", truncate(stdout));
        out.put("note", "到限时（" + timeoutSeconds + " 秒）停下了，"
            + (killed ? "容器已强拆" : "强拆没成功（server 的 TTL / 体检清场会兜底）")
            + "；这一趟的结果文件没有交回");
        return out.toString();
    }

    /**
     * 交回文件 ＋ 拼结果 JSON——两条路线共用的一份（W3b 附录 A.2 ③）。
     * 跑到这一步的前提是拿到了「脚本跑完了」的回包：超时、被打断、写盘超限的收场都在各自的路线里处理。
     * 沙箱路线不带 {@code image} 字段（镜像由后端配置固定，模型看到不该有的字段会当成它自己能挑）。
     */
    private String deliver(String command, int timeoutSeconds, Long row, long started, Path sandbox,
                           Map<String, Boolean> originals, boolean ok, Integer exitCode, boolean oomSuspected,
                           String stdout, String stderr, boolean withImage, String oomNote,
                           ScriptJobRegistry.Job job, OutputCapture capture) throws IOException {
        Map<String, String> copied = new LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();
        List<String> originalsKept = new ArrayList<>();
        List<String> notCopiedNamed = new ArrayList<>();
        int notCopied = copyBack(sandbox, originals, copied, skipped, originalsKept, notCopiedNamed);
        long ms = millis(started);
        actionLedgerFinish(row, ok, (ok ? "跑完" : "退出码非 0")
            + "，交回 " + copied.size() + " 个文件"
            + (notCopied > 0 ? "（另有 " + notCopied + " 个超过上限没交回）" : ""));
        ObjectNode out = baseJson(ok, exitCode, false, ms, command, timeoutSeconds, oomSuspected, withImage);
        if (job != null) {
            // 同步拿到结果的也带任务号：同一个号在登记簿里还能查到（断线 / 刷新后不用重跑）
            out.put("jobId", job.jobId());
        }
        out.put("stdout", truncate(stdout));
        out.put("stderr", truncate(stderr));
        // 三层时钟：超过 16 KB 的输出全文落会话文件夹（返回里只带开头一段）
        List<String> outputFiles = persistOutput(job, capture, stdout, stderr);
        if (!outputFiles.isEmpty()) {
            putArray(out, "outputFiles", outputFiles);
            out.put("outputFilesNote", "输出太长，完整内容已存到会话文件夹："
                + String.join("、", outputFiles) + "（返回里的 stdout / stderr 只是开头一段；"
                + "要接着处理请用 read_file 或 grep_files 读这个文件）");
        }
        putArray(out, "copiedBack", copied.keySet().stream().toList());
        putArray(out, "skipped", skipped);
        putArray(out, "originalsKept", originalsKept);
        if (!originalsKept.isEmpty()) {
            out.put("originalsNote", "上传的原件永远不动：脚本改的是副本，原件没有被写回");
        }
        if (notCopied > 0) {
            out.put("copiedBackNote", "小房间里的结果文件超过 " + MAX_COPY_BACK + " 个，后面的 " + notCopied + " 个没交回"
                + (notCopiedNamed.isEmpty() ? "" : "（" + String.join("、", notCopiedNamed)
                + (notCopied > notCopiedNamed.size() ? " 等" : "") + "）")
                + "。它们随小房间一起消失了；把结果合成少量文件再跑一次，或者分几次取。");
        }
        if (!skipped.isEmpty()) {
            out.put("skippedNote", "skipped 里每一项括号里写的是没交回的原因；没带括号的是：不是会话文件夹支持的 "
                + WorkspacePaths.SERVED_EXTENSIONS.size() + " 种类型（" + SUPPORTED_TYPES + "）。这些文件随小房间一起消失了");
        }
        if (oomSuspected && oomNote != null) {
            out.put("note", oomNote);
        }
        return out.toString();
    }

    /**
     * 超长输出落会话夹（三层时钟）：把这一趟的全文从暂存文件搬进会话文件夹，返回写进去的文件名。
     * 二进制输出跳过（落成 txt 只会是一堆乱码）；搬不进去也不改交付——返回里仍有开头一段。
     */
    private List<String> persistOutput(ScriptJobRegistry.Job job, OutputCapture capture,
                                       String stdout, String stderr) {
        List<String> files = new ArrayList<>();
        if (job == null) {
            return files;
        }
        String outName = "exec-" + job.jobId() + "-stdout.txt";
        String errName = "exec-" + job.jobId() + "-stderr.txt";
        try {
            // 优先用边跑边写的暂存文件（完整）；拿不到流（替身执行器）就退回回包里的文本
            if (!looksBinary(stdout)) {
                if (capture != null && capture.outBytes() > OUT_LIMIT) {
                    store.writeBytes(outName, capture.outBytesArray(), false);
                    files.add(outName);
                } else if (stdout != null && stdout.length() > OUT_LIMIT) {
                    store.writeBytes(outName, stdout.getBytes(StandardCharsets.UTF_8), false);
                    files.add(outName);
                }
            }
            if (!looksBinary(stderr)) {
                if (capture != null && capture.errBytes() > OUT_LIMIT) {
                    store.writeBytes(errName, capture.errBytesArray(), false);
                    files.add(errName);
                } else if (stderr != null && stderr.length() > OUT_LIMIT) {
                    store.writeBytes(errName, stderr.getBytes(StandardCharsets.UTF_8), false);
                    files.add(errName);
                }
            }
        } catch (IOException | RuntimeException e) {
            log.warn("[RuntimeExec] 全文输出落会话文件夹失败 thread={} job={}: {}",
                threadId, job.jobId(), e.toString());
            return List.of();
        }
        if (!files.isEmpty()) {
            job.markOutputFileWritten();
        }
        return files;
    }

    /** 这一路是不是二进制（执行器会把非 UTF-8 / 含 NUL 的输出换成一句说明，识别它就是看这句） */
    private static boolean looksBinary(String text) {
        return text != null && text.startsWith(ProcessCommandRunner.BINARY_MARK);
    }

    /**
     * 全文输出暂存（三层时钟）：流到的每一片都写进去（顺带刷新任务的最后活动时间），
     * 收尾按需搬进会话文件夹；暂存目录随房间一起删。
     */
    static final class OutputCapture implements StreamingCommandRunner.OutputListener, AutoCloseable {

        private final ScriptJobRegistry.Job job;
        private final Path outFile;
        private final Path errFile;
        private final Writer out;
        private final Writer err;

        OutputCapture(Path dir, ScriptJobRegistry.Job job) throws IOException {
            this.job = job;
            Files.createDirectories(dir);
            this.outFile = dir.resolve("stdout.log");
            this.errFile = dir.resolve("stderr.log");
            this.out = Files.newBufferedWriter(outFile, StandardCharsets.UTF_8);
            this.err = Files.newBufferedWriter(errFile, StandardCharsets.UTF_8);
        }

        @Override
        public void stdout(String chunk) {
            job.onStdout(chunk);
            write(out, chunk);
        }

        @Override
        public void stderr(String chunk) {
            job.onStderr(chunk);
            write(err, chunk);
        }

        long outBytes() {
            return size(outFile);
        }

        long errBytes() {
            return size(errFile);
        }

        byte[] outBytesArray() throws IOException {
            return Files.readAllBytes(outFile);
        }

        byte[] errBytesArray() throws IOException {
            return Files.readAllBytes(errFile);
        }

        @Override
        public void close() {
            closeQuietly(out);
            closeQuietly(err);
        }

        /** 每片写完就 flush：读大小 / 搬文件发生在收尾，不能等 close 才落盘 */
        private static void write(Writer writer, String chunk) {
            try {
                synchronized (writer) {
                    writer.write(chunk);
                    writer.flush();
                }
            } catch (IOException ignored) {
                // 暂存盘写不进去：任务照跑，只是没有全文文件（返回里的开头一段不受影响）
            }
        }

        private static long size(Path file) {
            try {
                return Files.exists(file) ? Files.size(file) : 0L;
            } catch (IOException e) {
                return 0L;
            }
        }

        private static void closeQuietly(Writer writer) {
            try {
                writer.close();
            } catch (IOException ignored) {
                // 关闭失败没有补救动作
            }
        }
    }

    /** 写盘超限了没有：先看采样线程抓没抓到，再收尾量一次（脚本在两次采样之间写爆又自己退出的，这里兜住） */
    private static boolean diskBudgetBlown(ScriptDiskWatchdog watchdog) {
        if (watchdog.exceeded()) {
            return true;
        }
        watchdog.measureFinal();
        return watchdog.exceeded();
    }

    /** 写盘超限的收场（裁定 4）：不交回、账本记没成功 */
    private String diskAnswer(String command, int timeoutSeconds, Long row, long started, boolean withImage,
                              ScriptDiskWatchdog watchdog, boolean killed) {
        long excessMb = Math.max(1, Math.round(watchdog.peakBytes() / 1048576.0));
        long limitMb = Math.max(1, Math.round((double) watchdog.limitBytes() / 1048576.0));
        String killWord = killed ? "小房间已被强拆" : "强拆没成功（server 的 TTL / 体检清场会兜底）";
        String message = "脚本写出来的东西超过了上限（" + limitMb + " MB，这一趟一共写了约 " + excessMb
            + " MB），" + killWord + "；这一趟的结果文件没有交回，文件没改。把输出拆小、分几次写";
        long ms = millis(started);
        actionLedgerFinish(row, false, "写盘超过上限（约 " + excessMb + " MB），"
            + (killed ? "小房间已强拆" : "强拆没成功") + "，结果文件没有交回");
        ObjectNode out = baseJson(false, null, false, ms, command, timeoutSeconds, false, withImage);
        out.put("errorType", "DISK");
        out.put("message", message);
        return out.toString();
    }

    /** 请 server 杀掉这一趟的沙箱；返回成没成功（TTL / 清场仍是兜底，但收场文案不再冒充已拆掉） */
    private static boolean killViaSandbox(SandboxRunner client, String jobId) {
        try {
            return client.kill(jobId, Duration.ofSeconds(10));
        } catch (Exception e) {
            // 杀不掉就交给 server 的 TTL 清场；这里说什么都是多余的
            return false;
        }
    }

    /** 房间 / 任务号：12 位小写十六进制。UUID 去横线取前 12 位 */
    private static String hex12() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    /** 会话文件夹 → 临时目录（脚本看到的是副本）；返回「哪些相对路径是上传的原件」 */
    private Map<String, Boolean> copyIn(Path sandbox) throws IOException {
        Map<String, Boolean> originals = new LinkedHashMap<>();
        try {
            for (var f : store.list()) {
                originals.put(f.path(), Boolean.TRUE.equals(f.original()));
            }
        } catch (RuntimeException e) {
            log.debug("[RuntimeExec] 读原件标记失败（按非原件处理）: {}", e.getMessage());
        }
        Path session = store.sessionDir();
        if (!Files.isDirectory(session)) {
            return originals;
        }
        // 父会话 / 项目共享工作区的 store 不许把子智能体目录（subagents/）带进沙箱：
        // 那是兄弟子体的隔离工作区（P1-3）；子体自身 store（subagentScope=true）不跳自己的相对路径
        boolean skipSubagents = !store.subagentScope();
        try (Stream<Path> walk = Files.walk(session)) {
            for (Path p : walk.filter(Files::isRegularFile).toList()) {
                String rel = session.relativize(p).toString().replace('\\', '/');
                if (rel.startsWith(WorkspacePaths.RESERVED_DIR + "/") || rel.startsWith(".")
                    || (skipSubagents && underSubagentDir(rel))) {
                    continue;
                }
                Path target = sandbox.resolve(rel).normalize();
                if (!target.startsWith(sandbox)) {
                    continue;
                }
                Files.createDirectories(target.getParent());
                Files.copy(p, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
        return originals;
    }

    /**
     * 临时目录 → 会话文件夹：新文件 / 旧文件（非原件）都走 writeBytes；原件跳过。
     *
     * <p><b>符号链接一律不交回</b>（第二轮多审 glm54 P0-1，2026-12-06）：小房间里的软链指向的是<b>后端这台机器</b>上的
     * 路径——脚本写得出来（{@code os.symlink('/proc/1/environ', 'env.txt')}，白名单放行 python3）。原来的
     * {@code isRegularFile} 和 {@code readAllBytes} 都默认跟着链接走，交回这一步就把后端读得到的文件（环境变量里的
     * 钥匙、别的会话的文件夹）搬进了本会话文件夹。所以这里看类型、看大小都不跟链接走（{@code NOFOLLOW_LINKS}）。</p>
     *
     * <p><b>先看大小再读</b>：超过单文件上限的，交回去也会被存储层拒——没道理先把整个文件读进后端内存
     * （脚本留一个几百 MB 的结果文件，堆小一点就直接内存溢出）。读的时候容器已经退出，没有谁会在这中间改它。</p>
     *
     * <p><b>有上限、走一个看一个</b>（第三轮多审 B2，2026-12-06）：一趟最多交回 {@value #MAX_COPY_BACK} 个，超出的部分只计数、
     * 点名前 {@value #MAX_NOT_COPIED_NAMED} 个；「没交回」清单最多列 {@value #MAX_SKIPPED_LISTED} 项，末尾一句说还有多少没列。
     * 遍历目录也不先收成一张大表（原来是整棵树读完再逐个处理）：脚本写出几万个文件时，这张表本身就占内存。</p>
     *
     * @param notCopiedNamed 超过上限没交回的里面，点名的前几个（输出时告诉模型）
     * @return 超过上限没交回的个数
     */
    private int copyBack(Path sandbox, Map<String, Boolean> originals, Map<String, String> copied,
                         List<String> skipped, List<String> originalsKept, List<String> notCopiedNamed) throws IOException {
        return copyBack(sandbox, originals, copied, skipped, originalsKept, notCopiedNamed,
            p -> readNoFollow(p, store.fileLimit()));
    }

    /**
     * 读回字节时不跟符号链接：属性检查（NOFOLLOW）与读取之间若被换成软链，跟随读取会把后端宿主机
     * 上的文件当结果搬进会话文件夹（TOCTOU，TEST 席 2026-12-18 申请条）。用 NOFOLLOW 打开通道读，
     * 读到超过单文件上限也按失败处理（不无限读进内存）。
     */
    static byte[] readNoFollow(Path path, long maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (SeekableByteChannel ch = Files.newByteChannel(path,
                Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
            ByteBuffer buf = ByteBuffer.allocate(8192);
            while (true) {
                int n = ch.read(buf);
                if (n < 0) {
                    break;
                }
                if (n > 0) {
                    if (out.size() + n > maxBytes) {
                        throw new IOException("文件超过单文件上限，没读进内存");
                    }
                    out.write(buf.array(), 0, n);
                }
                buf.clear();
            }
        }
        return out.toByteArray();
    }

    /** 单个文件读字节的缝（单测注入「读这个就失败」的替身；生产=Files.readAllBytes） */
    @FunctionalInterface
    interface CopyReader {
        byte[] read(Path path) throws IOException;
    }

    /**
     * 同 {@link #copyBack(Path, Map, Map, List, List, List)}，读字节走注入的 {@code reader}。
     * package-private：{@code RuntimeExecToolTest} 用它验证「一个文件读失败，其余照常交回，失败项进清单」。
     */
    int copyBack(Path sandbox, Map<String, Boolean> originals, Map<String, String> copied,
                 List<String> skipped, List<String> originalsKept, List<String> notCopiedNamed,
                 CopyReader reader) throws IOException {
        Path session = store.sessionDir();
        // 父会话 / 项目共享 store 交回时跳过 subagents/ 前缀（防脚本把文件写进子体隔离目录，P1-3）；
        // 子体自身 store 的相对路径从自己的根算，不误跳自己的文件
        boolean skipSubagents = !store.subagentScope();
        int notCopied = 0;
        int skippedLeftOut = 0;
        try (Stream<Path> walk = Files.walk(sandbox)) {
            for (Iterator<Path> it = walk.iterator(); it.hasNext(); ) {
                Path p = it.next();
                String rel = sandbox.relativize(p).toString().replace('\\', '/');
                if (skipSubagents && underSubagentDir(rel)) {
                    continue;
                }
                BasicFileAttributes attrs;
                try {
                    attrs = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                } catch (IOException e) {
                    // 连属性都读不出来（权限 / 文件刚被删）：这一项进清单，不拖垮整趟
                    skippedLeftOut += note(skipped, rel + "（读不了这个文件的属性，没交回：" + e.getMessage() + "）");
                    continue;
                }
                if (attrs.isSymbolicLink()) {
                    skippedLeftOut += note(skipped, rel + "（符号链接，不交回）");
                    continue;
                }
                if (!attrs.isRegularFile()) {
                    continue;
                }
                String ext = extOf(rel);
                if (!WorkspacePaths.SERVED_EXTENSIONS.contains(ext)) {
                    skippedLeftOut += note(skipped, rel);
                    continue;
                }
                if (attrs.size() > store.fileLimit()) {
                    skippedLeftOut += note(skipped, rel + "（超过单文件上限 " + (store.fileLimit() >> 20) + " MB，没读进内存，没有交回）");
                    continue;
                }
                if (copied.size() >= MAX_COPY_BACK) {
                    // 上限只管「交回去多少」：内容不读，点个名就走
                    notCopied++;
                    if (notCopiedNamed.size() < MAX_NOT_COPIED_NAMED) {
                        notCopiedNamed.add(rel);
                    }
                    continue;
                }
                byte[] bytes;
                try {
                    bytes = reader.read(p);
                } catch (IOException e) {
                    // 沙箱欠账清点板 Q1-1·23（2026-12-10）：原来这一行没接住，一个文件读不出来就把整趟抛出，
                    // 结果里连「哪些没交回」的清单都没有。改成逐文件收：这一项进清单，其余照常交回。
                    skippedLeftOut += note(skipped, rel + "（读不出来，没交回：" + e.getMessage() + "）");
                    continue;
                }
                Path target = session.resolve(rel).normalize();
                boolean exists = target.startsWith(session) && Files.isRegularFile(target);
                if (exists) {
                    if (sameBytes(target, bytes)) {
                        continue;
                    }
                    if (Boolean.TRUE.equals(originals.get(rel))) {
                        originalsKept.add(rel);
                        continue;
                    }
                    try {
                        store.writeBytes(rel, bytes, false);
                        copied.put(rel, "覆盖");
                    } catch (WorkspaceFileException e) {
                        skippedLeftOut += note(skipped, rel + "（" + e.getMessage() + "）");
                    }
                } else {
                    try {
                        // 新文件也走 writeBytes（上传口径）：会话文件夹支持的类型它都认；createBytes 只认四种文档，
                        // 脚本产出的 .csv / .txt 会被它拒掉
                        store.writeBytes(rel, bytes, false);
                        copied.put(rel, "新文件");
                    } catch (WorkspaceFileException e) {
                        skippedLeftOut += note(skipped, rel + "（" + e.getMessage() + "）");
                    }
                }
            }
        }
        if (skippedLeftOut > 0) {
            skipped.add("…（后面还有 " + skippedLeftOut + " 项没列出来）");
        }
        return notCopied;
    }

    /** 路径首段是不是 subagents（大小写不敏感：Windows/macOS 盘上与子体目录同名） */
    private static boolean underSubagentDir(String rel) {
        int slash = rel.indexOf('/');
        return slash > 0 && rel.substring(0, slash).equalsIgnoreCase(WorkspacePaths.SUBAGENT_DIR);
    }

    /** 往「没交回」清单里记一项；清单满了就不记，回 1 让调用方数着（末尾统一说一句） */
    private static int note(List<String> skipped, String item) {
        if (skipped.size() >= MAX_SKIPPED_LISTED) {
            return 1;
        }
        skipped.add(item);
        return 0;
    }

    /** 结果 JSON 的公共底座。oomSuspected 两条路线恒有（W3b 附录 A.2 ②）；image 只有本地路线带（W3b ③） */
    private ObjectNode baseJson(boolean ok, Integer exitCode, boolean timedOut, long durationMs, String command,
                                int timeoutSeconds, boolean oomSuspected, boolean withImage) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("ok", ok);
        if (exitCode != null) {
            out.put("exitCode", exitCode);
        }
        out.put("timedOut", timedOut);
        out.put("oomSuspected", oomSuspected);
        out.put("durationMs", durationMs);
        out.put("command", command);
        out.put("workdir", WORKDIR);
        if (withImage) {
            out.put("image", limits.image());
        }
        out.put("timeoutSeconds", timeoutSeconds);
        return out;
    }

    private int timeoutSeconds(Map<String, Object> input) {
        Object raw = input.get("timeout");
        int fallback = (int) limits.timeout().toSeconds();
        int v = fallback;
        if (raw instanceof Number n) {
            v = n.intValue();
        } else if (raw != null && raw.toString().matches("\\d{1,9}")) {
            // 数字再大也先解析、再 clamp（14400 上限；9 位以内不会 int 溢出）——字符串分支不许静默落回默认值
            v = Integer.parseInt(raw.toString());
        }
        v = Math.max(AssistantRuntimeLimits.LOWER, Math.min(AssistantRuntimeLimits.UPPER, v));
        return v;
    }

    private String failure(String errorType, String message) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("ok", false);
        out.put("errorType", errorType);
        out.put("message", message);
        return out.toString();
    }

    /**
     * C4-1：从结果 JSON 提取并拼结构化日志行（纯函数，便于单测）。
     * outputFiles 字段＝带回会话文件夹的文件数（copiedBack 数组长度），不是正文里超长输出另存的文件名。
     * 日志只带 id / 路线 / 数字 / 稳定错误类别，不把 message、stdout/stderr、命令或路径写进去。
     */
    static String structuredLogLine(String jobId, String sandboxId, String route, String json) {
        boolean ok = false;
        Integer exitCode = null;
        boolean timedOut = false;
        long durationMs = 0L;
        int outputFiles = 0;
        String error = "UNKNOWN";
        try {
            JsonNode node = json == null || json.isBlank() ? null : MAPPER.readTree(json);
            if (node != null && node.isObject()) {
                ok = node.path("ok").asBoolean(false);
                if (node.path("exitCode").isNumber()) {
                    exitCode = node.path("exitCode").asInt();
                }
                timedOut = node.path("timedOut").asBoolean(false);
                durationMs = node.path("durationMs").asLong(0L);
                JsonNode copied = node.path("copiedBack");
                outputFiles = copied.isArray() ? copied.size() : 0;
                String errorType = node.path("errorType").isTextual() ? node.path("errorType").asText() : null;
                if (timedOut) {
                    error = "TIMEOUT";
                } else if (errorType != null && !errorType.isBlank()) {
                    error = errorType;
                } else if (!ok) {
                    if (node.path("oomSuspected").asBoolean(false)) {
                        error = "OOM";
                    } else if (exitCode != null) {
                        error = "EXIT_NONZERO";
                    } else {
                        error = "FAILED";
                    }
                } else {
                    error = "NONE";
                }
            }
        } catch (Exception e) {
            error = "UNKNOWN";
        }
        return SandboxLogFormat.execLine("sandbox_exec", sandboxId, jobId, route, ok, exitCode,
            timedOut, durationMs, outputFiles, error);
    }

    /** 实际落日志：沙箱路线按 jobId 补 sandboxId；本地路线没有 sandboxId（用 - 占位） */
    private void logStructured(String jobId, SandboxRunner sandboxRunner, String json) {
        String route = sandboxRunner == null ? "local" : "sandbox";
        String sandboxId = sandboxRunner == null ? null : sandboxRunner.lastSandboxId(jobId);
        log.info(structuredLogLine(jobId, sandboxId, route, json));
    }

    private void recordRejected(String command, String reason) {
        if (actionLedger == null) {
            return;
        }
        Long row = actionLedger.open(NAME, argsJson(command, null));
        actionLedgerFinish(row, false, reason);
    }

    private void actionLedgerFinish(Long row, boolean ok, String summary) {
        if (actionLedger == null || row == null) {
            return;
        }
        actionLedger.finish(row, ok, summary, null);
    }

    private static String argsJson(String command, Integer timeout) {
        ObjectNode n = MAPPER.createObjectNode();
        String c = command == null ? "" : command;
        n.put("command", c.length() <= 500 ? c : c.substring(0, 500) + "…");
        n.put("commandLength", c.length());
        if (timeout != null) {
            n.put("timeout", timeout);
        }
        return n.toString();
    }

    /**
     * 强拆本机容器：真实执行 {@code docker rm -f}。返回成没成功——收场文案按它写（Q1-1·24），
     * 不再「失败了也写容器已强拆」。--rm 与体检清场仍是兜底，但不拿兜底冒充已经拆掉。
     */
    private boolean killContainer(String name) {
          // 调用它的线程可能正带着「被打断」的标记（这一趟刚被打断）。不清掉就起 docker rm 的话，
        // rm 自己会被立刻打断、来不及把小房间拆掉（第三轮多审 B3）。拆完把标记还回去
        boolean interrupted = Thread.interrupted();
        try {
            // 用注入的执行器（生产=ProcessCommandRunner，单测=脚本化替身）——超时强拆也走同一条路
            RuntimeProbe.CmdResult r = runner.run(List.of(dockerBin, "rm", "-f", name), Duration.ofSeconds(10));
            return r != null && r.ok();
        } catch (Exception e) {
            // 强拆失败也把结果交回去（--rm 会在命令结束时再兜一层；再不行由体检收尾按标签回收）
            log.warn("[RuntimeExec] 强拆容器失败 name={}: {}", name, e.toString());
            return false;
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * 房间只给跑脚本的那个容器账号（nobody，65534）用：房间和里面复制的文件都改成它所有，
     * 权限收到 700 / 600。原来这里是 rwxrwxrwx——多人共用的服务器上，脚本运行期间本机别的账号
     * 能把会话文件的副本读走（写文件总板 v1.6 09C 第 30 件）。Windows 开发机没有 POSIX 权限
     * （也不跑 Docker 这条路），忽略；POSIX 上改失败要抛出去，不许悄悄退回「谁都能读」。
     */
    static void makeSandboxPrivate(Path dir) throws IOException {
        handOverToSandboxUser(dir);
        applyOwnerOnlyPermissions(dir);
    }

    /** 房间交给容器账号（65534）：后端容器是 root，带 CHOWN 能力；非 root 跑测试时这一步会失败，测试会跳过 */
    private static void handOverToSandboxUser(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.forEach(p -> {
                try {
                    Files.setAttribute(p, "unix:uid", SANDBOX_UID, LinkOption.NOFOLLOW_LINKS);
                    Files.setAttribute(p, "unix:gid", SANDBOX_GID, LinkOption.NOFOLLOW_LINKS);
                } catch (UnsupportedOperationException e) {
                    // Windows 开发机没有 POSIX 权限模型
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    /** 目录 700、文件 600：除了房间主人（和带 DAC_OVERRIDE 的后端），谁都进不来、读不到 */
    static void applyOwnerOnlyPermissions(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.forEach(p -> {
                try {
                    Files.setPosixFilePermissions(p,
                        Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS) ? DIR_OWNER_ONLY : FILE_OWNER_ONLY);
                } catch (UnsupportedOperationException e) {
                    // Windows 开发机没有 POSIX 权限模型
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    /** 建好房间先收到 700（root 自己所有）：复制文件的那一小会儿也不让别的账号进来 */
    private static void lockDownDir(Path dir) throws IOException {
        try {
            Files.setPosixFilePermissions(dir, DIR_OWNER_ONLY);
        } catch (UnsupportedOperationException ignored) {
            // Windows
        }
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 用完即删；删不掉的（后端被强杀时连 finally 都没走到的那种也一样）不炸工具，
                    // 由每日清理兜底：tmp/exec-* 五小时没人动过就整间清掉（WorkspaceJanitor#sweepStaleScriptRooms）
                }
            });
        } catch (IOException ignored) {
            // 同上
        }
    }

    private static boolean sameBytes(Path path, byte[] bytes) throws IOException {
        if (Files.size(path) != bytes.length) {
            return false;
        }
        return Arrays.equals(Files.readAllBytes(path), bytes);
    }

    private static String extOf(String rel) {
        int i = rel.lastIndexOf('.');
        return i < 0 ? "" : rel.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        if (s.length() <= OUT_LIMIT) {
            return s;
        }
        return s.substring(0, OUT_LIMIT) + "\n…（输出太长，已截断；完整输出在容器里，已随小房间消失）";
    }

    private static long millis(long startedNanos) {
        return Math.max(0, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos));
    }

    private static String stringArg(Map<String, Object> input, String key) {
        Object v = input == null ? null : input.get(key);
        return v == null ? "" : v.toString();
    }

    private static void putArray(ObjectNode out, String field, List<String> values) {
        ArrayNode array = out.putArray(field);
        for (String v : values) {
            array.add(v);
        }
    }
}

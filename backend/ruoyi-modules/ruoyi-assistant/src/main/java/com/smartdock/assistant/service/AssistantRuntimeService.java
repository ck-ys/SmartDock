package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdock.assistant.domain.model.AssistantRuntimeSetting;
import com.smartdock.assistant.engine.core.AssistantDocWorkLimits;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeBrokerHolder;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeGate;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeProbeHolder;
import com.smartdock.assistant.engine.runtime.BrokerRuntimeProbe;
import com.smartdock.assistant.engine.runtime.ProcessCommandRunner;
import com.smartdock.assistant.engine.runtime.RuntimeBrokerClient;
import com.smartdock.assistant.engine.runtime.RuntimeChecker;
import com.smartdock.assistant.engine.runtime.RuntimeConfig;
import com.smartdock.assistant.engine.runtime.RuntimeIdentity;
import com.smartdock.assistant.engine.runtime.RuntimeProbe;
import com.smartdock.assistant.engine.runtime.RuntimeProbeFactory;
import com.smartdock.assistant.mapper.AssistantRuntimeSettingMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.service.ConfigService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 运行环境（第二道门）的开关与体检（写文件总板 v1.2 Q4-1 / Q5-1 / Q15-1，2026-12-06；
 * 运行环境与工具链板 R1-1 / R2-1 / R9-1，2026-12-08）。
 *
 * <p>口径：</p>
 * <ul>
 *   <li>默认关；只有超级管理员能动（接口权限 {@code smartdock:assistant:runtime}，只授超管）。</li>
 *   <li>两条路线（R2-1）：配了 broker（地址与令牌都非空）→ 体检和跑脚本都请运行代理（broker）代跑；
 *       否则 → 本地路线（后端自己敲 docker 命令，行为同以前）。页面走哪套布局由下发的 {@code route} 决定。</li>
 *   <li>打开时三步逐项检测，<b>三步全绿才算开</b>；没通过就把哪一步、怎么修写清楚，开关保持关。</li>
 *   <li>之后每天凌晨复检；不通过标成「不可用」并摘掉「运行脚本」（{@link AssistantRuntimeGate}）。</li>
 *   <li>每次使用前再探一下（{@link #probeForUse()}）：没响应就这一趟不跑，文件什么都不改。</li>
 *   <li>闸自愈（裁定 5）：探活失败只让这一趟不跑；开关开着而状态不是「可用」时，每 60 秒自动复检一次
 *       （{@link #recoverIfNotReady()}），三步又全绿就自动恢复，不用管理员来点。</li>
 *   <li>环境没装只提醒：给安装命令和文档位置，<b>没有「安装」按钮</b>（Q15-1）。</li>
 * </ul>
 *
 * <p>全局一行（tenant_id=000000）：一份装给所有租户，不随登录租户变化。
 * 「这台机器」一栏的实时数（broker 报的版本 / 磁盘 / 缺件 / 小房间里量到的墙）只放内存
 * （{@link #scene}，最近一次体检顺手拿到的），后端重启就没了、页面回到「还没检测」——不加表不加列。</p>
 */
@Service
@RequiredArgsConstructor
public class AssistantRuntimeService {

    static final String GLOBAL_TENANT = "000000";
    static final String STATUS_UNKNOWN = "UNKNOWN";
    static final String STATUS_READY = "READY";
    static final String STATUS_UNAVAILABLE = "UNAVAILABLE";
    /** 提示的种类（页面按它写标题和按钮）：没有控制通道（要加两行）/ 会话文件夹目录在宿主机上不是同一个位置（要加一行） */
    static final String HINT_SOCKET = "socket";
    static final String HINT_PATH = "path";
    /** 提示的种类：叫不到运行代理（broker）（R2-1） */
    static final String HINT_BROKER = "broker";
    /** 提示的种类：工具镜像没构建（R7-1） */
    static final String HINT_IMAGE = "image";
    /** 提示的种类：后端容器的会话文件夹目录没挂在卷上，运行代理换算不出宿主机路径（broker 路线；要挂一个卷） */
    static final String HINT_VOLUME = "volume";

    /** 路线（R2-1）：走运行代理（broker） */
    static final String ROUTE_BROKER = "broker";
    /** 路线（R2-1）：本机直连 docker（今天的行为） */
    static final String ROUTE_LOCAL = "local";

    /** 叫不到 broker 时「复制这一条」的内容 */
    static final String BROKER_UP_LINES = "docker compose --profile tools up -d --build";
    /** 工具镜像没构建时「复制这一条」的内容 */
    static final String IMAGE_BUILD_LINES = "docker compose --profile tools build tools";
    /** 缺件卡的可复制命令与下面那句（R9） */
    static final String MISSING_COMMAND = "docker compose --profile tools build tools";
    static final String MISSING_COMMAND_NOTE = "管理员在宿主机上跑这一行，再点「重新检测」。";
    static final String MISSING_NOTE = "都是装进「工具镜像」，不动宿主机。";

    private final AssistantRuntimeSettingMapper mapper;
    private final RuntimeProbeFactory probes;
    private final ConfigService config;

    /** 页面一步的数据：detail=外面那句人话；reason=Java / Docker 的原始报错（页面收进「查看原因」，波 A 第 12 件；通过时 null） */
    public record StepVo(String key, String label, boolean ok, String detail, String reason) {
    }

    /** 只提醒、不安装：一条可复制的命令（Q15-1） */
    public record InstallVo(String os, String command) {
    }

    /**
     * 加固清单一行（实测化，2026-12-08）：哪条生效、为什么、量没量。
     * 四参构造保留：给「随时能量、一量就有」的行（身份 / 文档动作的数）用，默认 measured=true。
     */
    public record HardeningVo(String key, String label, boolean ok, String detail, boolean measured) {

        public HardeningVo(String key, String label, boolean ok, String detail) {
            this(key, label, ok, detail, true);
        }
    }

    /** 两栏里的一行「标签—值」：state 取 pass / fail / skip / plain（skip＝没测，plain＝说明性文字） */
    public record RowVo(String key, String label, String value, String state) {
    }

    /**
     * 两栏之一（R1-1，broker 路线才下发）：host＝「这台机器」（broker 在宿主机上报告的），
     * process＝「这个服务进程」（后端自己的事实）。tone 取 ok / warn / bad / muted。
     */
    public record LayerVo(String key, String title, String badge, String tone, String note, List<RowVo> rows) {
    }

    /** 缺件卡（R9）：只在缺 ≥1 样时出现；没有或缺不了＝null */
    public record MissingVo(int count, String note, List<RowVo> missing, List<String> readyTools,
                            String command, String commandNote) {
    }

    /**
     * 页面数据（三步的标签按路线给；结果来自最近一次体检）。
     *
     * @param runId     这一趟体检的编号（波 A 第 36 件）：本进程每记下一次结论就换一个；null＝页面上的结果来自上一个进程
     *                  （后端重启后还没测过），页面要标「上次检测于 …」，不能把旧结论当成刚测的
     * @param hint      没开成时的整段说明（原因、要加什么、代价）
     * @param hintKind  提示的种类，页面按它写话（socket / path 之外新增 broker / image）
     * @param hintLines 「复制这两行 / 复制这一行」复制的内容：只有要加的那几行，不带说明（和 hint 同出同没）。
     *                  页面上的方框也只显示它——以前方框里是整段 hint，按钮也复制它，管理员粘进编排文件的是 5 行说明文字
     * @param route     走哪条路线（broker / local）；页面据此选布局，前端不在本地猜
     * @param layers    broker 路线的两栏（这台机器 / 这个服务进程）；本地路线 null
     * @param missing   缺件卡（R9）；没有或缺不了 null
     */
    public record RuntimeVo(boolean enabled, boolean ready, String status, String statusText,
                            Long lastCheckAt, String runId, List<StepVo> steps, String hint, String hintKind, String hintLines,
                            List<InstallVo> installs, String docsHint,
                            List<HardeningVo> hardening, String route, List<LayerVo> layers, MissingVo missing) {
    }

    /** 「换专用账号启动」的命令（A27：页面要给出怎么换，不只说「没有」） */
    static final String ACCOUNT_SWITCH_CMD =
        "useradd -r -s /sbin/nologin smartdock && sudo -u smartdock java -jar ruoyi-admin.jar";

    /**
     * 同一把锁（手动打开 / 重新检测 / 每天复检 / 自愈共用）。换成了可 tryLock 的
     * {@link ReentrantLock}：自愈那一口「上一轮还没跑完就跳过这一轮」，monitor 的 synchronized 做不到。
     */
    static final ReentrantLock LOCK = new ReentrantLock();

    /**
     * 本进程最近一次体检的编号（波 A 第 36 件）：不落库——后端重启后还是 null，
     * 页面据此知道「三步全过」是上一个进程测的，只能标「上次检测于 …」。
     */
    private String currentRunId;

    /**
     * 只在内存里的「现场情况」（最近一次体检顺手拿到的：本进程能不能连上 Docker、broker 的 ping、
     * 小房间里量到的墙与映射后的路径、检测时间）。重启清空；broker 路线的两栏与加固清单从这里拿。
     */
    private record Scene(Boolean backendDockerReachable, String backendDockerNote,
                         RuntimeBrokerClient.Ping ping, RuntimeBrokerClient.Probe probe,
                         boolean brokerAnswered, Date checkedAt) {
    }

    private Scene scene;

    /** 「这台机器」一栏「最近检测」的格式（3.3 节：yyyy-MM-dd HH:mm） */
    private static final DateTimeFormatter CHECKED_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 启动：只读库里的开关与最近结果，不主动起进程（不拖慢启动）；「用前探活」负责发现坏了 */
    @PostConstruct
    void init() {
        LOCK.lock();
        try {
            AssistantRuntimeSetting row = load();
            AssistantRuntimeGate.set(readyOf(row));
            // 工具执行前「再探一下」走这里（engine 层不反向依赖 service）
            AssistantRuntimeProbeHolder.bind(this::probeForUse);
            // broker 客户端绑给静态桥（「跑脚本」工具在 engine 层要用；没配＝null＝没绑）
            AssistantRuntimeBrokerHolder.bind(probes.brokerClient());
        } finally {
            LOCK.unlock();
        }
    }

    /** 页面：开关 ＋ 最近一次体检结果（不重跑三步，点「重新检测」才跑） */
    public RuntimeVo view() {
        LOCK.lock();
        try {
            AssistantRuntimeSetting row = loadOrBlank();
            // 多实例：别的实例改了开关或复检了，这边打开页面时先把闸按库里的这行对齐一次
            AssistantRuntimeGate.set(readyOf(row));
            return voOf(row);
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * 打开 / 关闭开关。打开＝先跑三步，全绿才落库为开；任何一步没过就保持关，并把原因写回去。
     * 关闭＝落库为关，状态回到「还没检测」。
     */
    public RuntimeVo setEnabled(boolean enable, Long operator) {
        LOCK.lock();
        try {
            AssistantRuntimeSetting row = prepare();
            if (!enable) {
                row.setEnabled("0");
                row.setStatus(STATUS_UNKNOWN);
                row.setUpdateBy(operator);
                row.setUpdateTime(new Date());
                save(row);
                AssistantRuntimeGate.set(false);
                return voOf(row);
            }
            RuntimeChecker checker = probe();
            RuntimeProbe.Outcome outcome = checker.fullCheck();
            if (outcome.interrupted()) {
                // 体检被叫停了（没得出结论）：开关不动、不落库——不能记成「不可用」
                return voOf(row);
            }
            captureScene(checker);
            applyOutcome(row, outcome);
            row.setEnabled(outcome.allOk() ? "1" : "0");
            row.setStatus(outcome.allOk() ? STATUS_READY : STATUS_UNAVAILABLE);
            row.setUpdateBy(operator);
            row.setUpdateTime(new Date());
            save(row);
            AssistantRuntimeGate.set(readyOf(row));
            return voOf(row);
        } finally {
            LOCK.unlock();
        }
    }

    /** 「重新检测」：不管开关开没开都跑一遍三步；开着且没过→降为不可用（摘掉运行脚本） */
    public RuntimeVo checkNow(Long operator) {
        LOCK.lock();
        try {
            AssistantRuntimeSetting row = prepare();
            RuntimeChecker checker = probe();
            RuntimeProbe.Outcome outcome = checker.fullCheck();
            if (outcome.interrupted()) {
                // 被叫停的复检不算数：库里还是上一次的结论
                return voOf(row);
            }
            captureScene(checker);
            applyOutcome(row, outcome);
            row.setStatus(outcome.allOk() ? STATUS_READY : STATUS_UNAVAILABLE);
            row.setUpdateBy(operator);
            row.setUpdateTime(new Date());
            save(row);
            AssistantRuntimeGate.set(readyOf(row));
            return voOf(row);
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * 用前探活：只探第 2 步（3 秒）。不通就把状态降为不可用并落库——
     * 这一趟不跑（调用方按失败处理），文件什么都不改；闸放下，最多 60 秒后由
     * {@link #recoverIfNotReady()} 自动复检（裁定 5）。
     *
     * <p>没测完就被打断的那一趟（线程被 {@link Thread#interrupt()} 打断，恰好停在探活这几秒里；用户点「停止」不会打断它，
     * 见 {@link RuntimeProbe.CmdResult} 的注释）不算「不通」：没得出结论，不落库、不关闸——
     * 否则运行环境就一直关着（第四轮多审 dspro DS-1）。另外几个口（打开开关 / 重新检测 / 每天复检 / 自愈）
     * 同理：没测完就不动库、不动闸。</p>
     */
    public RuntimeProbe.Step probeForUse() {
        LOCK.lock();
        try {
            AssistantRuntimeSetting row = prepare();
            // 多实例：别的实例改了开关，这边用到时先跟库里的这行对齐一次闸
            AssistantRuntimeGate.set(readyOf(row));
            if (!"1".equals(row.getEnabled())) {
                return new RuntimeProbe.Step(false, "管理员没有打开运行环境");
            }
            RuntimeProbe.Step step = probe().probeBeforeUse();
            if (!step.ok() && !step.interrupted()) {
                row.setStepDaemon("0");
                row.setStatus(STATUS_UNAVAILABLE);
                row.setDetail(step.detail());
                row.setLastCheckAt(new Date());
                row.setUpdateTime(new Date());
                save(row);
                currentRunId = UUID.randomUUID().toString();
                AssistantRuntimeGate.set(false);
            }
            return step;
        } finally {
            LOCK.unlock();
        }
    }

    /** 每天凌晨 3 点复检（Q5-1）：只复检「打开过」的（默认关的用户不该看到一片红） */
    @Scheduled(cron = "0 0 3 * * ?")
    public void dailyRecheck() {
        LOCK.lock();
        try {
            AssistantRuntimeSetting row = prepare();
            if (!"1".equals(row.getEnabled())) {
                return;
            }
            RuntimeChecker checker = probe();
            RuntimeProbe.Outcome outcome = checker.fullCheck();
            if (outcome.interrupted()) {
                // 被叫停的复检不算数：状态、闸都不动
                return;
            }
            captureScene(checker);
            applyOutcome(row, outcome);
            row.setStatus(outcome.allOk() ? STATUS_READY : STATUS_UNAVAILABLE);
            row.setUpdateTime(new Date());
            save(row);
            AssistantRuntimeGate.set(readyOf(row));
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * 闸自愈（裁定 5）：broker 抖 3 秒不能把全站脚本能力关到凌晨复检。
     *
     * <p>开关是开的、状态不是「可用」→ 每 60 秒跑一遍三步；全绿就回「可用」、闸抬起；
     * 没全绿保持不可用。开关没开的不跑（不制造红）。和手动「重新检测」走同一把锁，
     * 上一轮还没跑完就<b>跳过</b>这一轮（tryLock，不排队堆检测）。</p>
     *
     * <p>还有一种是「可用」也要跑：broker 路线、后端刚重启过（{@link #factsLost}）——库里是「可用」，量到的数却只在内存里，
     * 重启就没了。以前「可用」直接跳过：重启后加固清单和两栏的数一直空着，要等管理员手点「重新检测」
     *（主审对账，2026-12-08）。</p>
     */
    @Scheduled(fixedDelay = 60000)
    public void recoverIfNotReady() {
        if (!LOCK.tryLock()) {
            return;
        }
        try {
            AssistantRuntimeSetting row = prepare();
            if (!"1".equals(row.getEnabled())
                || (STATUS_READY.equals(row.getStatus()) && !factsLost(row))) {
                return;
            }
            RuntimeChecker checker = probe();
            RuntimeProbe.Outcome outcome = checker.fullCheck();
            if (outcome.interrupted()) {
                // 没得出结论：状态、闸都不动
                return;
            }
            captureScene(checker);
            applyOutcome(row, outcome);
            row.setStatus(outcome.allOk() ? STATUS_READY : STATUS_UNAVAILABLE);
            row.setUpdateTime(new Date());
            save(row);
            AssistantRuntimeGate.set(readyOf(row));
        } finally {
            LOCK.unlock();
        }
    }

    /** 包内可见：单测把体检器换成脚本化替身（不真起 Docker / 不连 broker） */
    RuntimeChecker probe() {
        return probes.create();
    }

    /**
     * 体检时从本进程试一次 docker info（5 秒），能连上就是能（这是加固清单第 1 行「broker 路线」的「量」，
     * 也是两栏里「这个服务进程」的事实）。包内可见：单测换掉它，不真起进程。
     */
    RuntimeProbe.CmdResult dockerReach() {
        return new ProcessCommandRunner().run(
            List.of(RuntimeConfig.dockerBin(), "info", "--format", "{{.ServerVersion}}"), Duration.ofSeconds(5));
    }

    /** 体检顺手把「现场情况」留在内存里（只在 broker 路线；两栏与加固清单从这里拿，重启清空） */
    private void captureScene(RuntimeChecker checker) {
        if (!RuntimeConfig.brokerConfigured()) {
            return;
        }
        Boolean reachable = null;
        String note = null;
        RuntimeProbe.CmdResult r = dockerReach();
        if (!r.interrupted()) {
            reachable = r.ok();
            note = reachable ? "已连上 Docker（" + firstNonBlank(r.stdout(), r.stderr()) + "）"
                : "连不上（" + firstNonBlank(r.stderr(), r.stdout()) + "）";
        }
        RuntimeBrokerClient.Ping ping = checker instanceof BrokerRuntimeProbe broker ? broker.lastPing() : null;
        RuntimeBrokerClient.Probe probe = checker instanceof BrokerRuntimeProbe broker ? broker.lastProbe() : null;
        boolean answered = checker instanceof BrokerRuntimeProbe broker && broker.brokerAnswered();
        scene = new Scene(reachable, note, ping, probe, answered, new Date());
    }

    /**
     * 「后端刚重启过」：broker 路线、开关开着、库里有过检测结论，可这个进程还没量过（内存里的现场是空的）。
     * 量到的数只在内存里，重启就没了——页面上如实说「数丢了、会自动重量」，自愈也要重量一遍。
     * 本地路线没有「内存里的现场」这回事，一律 false（否则本地路线每分钟白跑一遍三步）（主审对账，2026-12-08）
     */
    private boolean factsLost(AssistantRuntimeSetting row) {
        return RuntimeConfig.brokerConfigured() && scene == null
            && "1".equals(row.getEnabled()) && row.getStepFind() != null;
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        return b == null ? "" : b;
    }

    private void applyOutcome(AssistantRuntimeSetting row, RuntimeProbe.Outcome o) {
        row.setStepFind(o.find().ok() ? "1" : "0");
        row.setStepDaemon(o.daemon().ok() ? "1" : "0");
        row.setStepProbe(o.probe().ok() ? "1" : "0");
        row.setDetail(!o.find().ok() ? o.find().detail()
            : !o.daemon().ok() ? o.daemon().detail()
            : !o.probe().ok() ? o.probe().detail()
            : null);
        row.setLastCheckAt(new Date());
        currentRunId = UUID.randomUUID().toString();
    }

    private static boolean readyOf(AssistantRuntimeSetting row) {
        return row != null && "1".equals(row.getEnabled()) && STATUS_READY.equals(row.getStatus());
    }

    private AssistantRuntimeSetting load() {
        return mapper.selectOne(new LambdaQueryWrapper<AssistantRuntimeSetting>()
            .eq(AssistantRuntimeSetting::getTenantId, GLOBAL_TENANT)
            .last("limit 1"));
    }

    /** 读一行；没有就给一个「默认关」的内存行（不落库，第一次写的时候才插） */
    private AssistantRuntimeSetting loadOrBlank() {
        AssistantRuntimeSetting row = load();
        if (row != null) {
            return row;
        }
        AssistantRuntimeSetting blank = new AssistantRuntimeSetting();
        blank.setTenantId(GLOBAL_TENANT);
        blank.setEnabled("0");
        blank.setStatus(STATUS_UNKNOWN);
        return blank;
    }

    private AssistantRuntimeSetting prepare() {
        return loadOrBlank();
    }

    private void save(AssistantRuntimeSetting row) {
        if (row.getId() == null) {
            mapper.insert(row);
        } else {
            mapper.updateById(row);
        }
    }

    /** 页面文案：状态 → 人话 */
    static String statusText(String status) {
        if (STATUS_READY.equals(status)) {
            return "可用";
        }
        if (STATUS_UNAVAILABLE.equals(status)) {
            return "不可用";
        }
        return "还没检测";
    }

    /** 一步的页面数据：人话留在外面，原始报错收进「查看原因」（波 A 第 12 件） */
    private static StepVo stepVo(String key, String label, RuntimeProbe.Step step) {
        String[] split = splitRaw(step.detail());
        return new StepVo(key, label, step.ok(), split[0], split[1]);
    }

    /**
     * 原始报错是从哪一句开始的：这些是 Java / Docker 的原文，页面外面不显示。
     * 只认已知的几种——不要按「冒号」硬拆，人话里也可能有冒号。
     */
    private static final String[] RAW_MARKERS = {
        "Cannot run program", "Cannot connect to the Docker daemon",
        "permission denied while trying to connect", "CreateProcess error=", "error="
    };

    /**
     * 把「人话：原始报错」拆成两段（波 A 第 12 件）：{人话, 原文}；没有原文的（「通过」「还没检测」「超时…」）原文为 null。
     *
     * <p>例：{@code 没找到可用的 docker 命令（docker）：Cannot run program "docker": error=2, No such file or directory}
     * → 人话「没找到可用的 docker 命令（docker）」＋ 原文整句。原文外面常包一层括号（「…控制通道（Cannot connect…）」），
     * 拆的时候把紧挨着的那半个括号/冒号去掉，人话读起来是完整的。</p>
     */
    static String[] splitRaw(String detail) {
        if (detail == null || detail.isBlank()) {
            return new String[] { detail, null };
        }
        int at = -1;
        for (String marker : RAW_MARKERS) {
            int i = detail.indexOf(marker);
            if (i >= 0 && (at < 0 || i < at)) {
                at = i;
            }
        }
        if (at <= 0) {
            return new String[] { detail, null };
        }
        String plain = detail.substring(0, at).stripTrailing();
        while (plain.endsWith("：") || plain.endsWith(":") || plain.endsWith("（") || plain.endsWith("(")) {
            plain = plain.substring(0, plain.length() - 1).stripTrailing();
        }
        if (plain.isEmpty()) {
            return new String[] { detail, null };
        }
        String reason = detail.substring(at).strip();
        while (reason.endsWith("）") || reason.endsWith(")")) {
            reason = reason.substring(0, reason.length() - 1).stripTrailing();
        }
        return new String[] { plain, reason.isEmpty() ? null : reason };
    }

    /** 行 8 的数从运行时真正用的来源读（AssistantDocWorkLimits，全局 000000 行）；null＝读不到生效值 */
    private Duration docTimeout() {
        return AssistantDocWorkLimits.read(config, GLOBAL_TENANT);
    }

    /** 页面数据按路线拼（route / steps 标签 / installs / hint / hardening / 两栏 / 缺件卡） */
    private RuntimeVo voOf(AssistantRuntimeSetting row) {
        boolean broker = RuntimeConfig.brokerConfigured();
        RuntimeProbe.Outcome outcome = new RuntimeProbe.Outcome(
            new RuntimeProbe.Step("1".equals(row.getStepFind()), stepDetail(row, 1)),
            new RuntimeProbe.Step("1".equals(row.getStepDaemon()), stepDetail(row, 2)),
            new RuntimeProbe.Step("1".equals(row.getStepProbe()), stepDetail(row, 3)),
            null);
        String hint = null;
        String hintKind = null;
        String hintLines = null;
        List<StepVo> steps;
        List<InstallVo> installs;
        List<HardeningVo> hardening;
        List<LayerVo> layers = null;
        MissingVo missing = null;
        Duration docTimeout = docTimeout();
        RuntimeIdentity identity = RuntimeIdentity.detect();
        if (broker) {
            steps = List.of(
                stepVo("find", "能叫到 broker 吗？", outcome.find()),
                stepVo("daemon", "broker 那边连得上 Docker 吗？", outcome.daemon()),
                stepVo("probe", "broker 能跑起加固过的测试小房间吗（文件进得去出得来）？", outcome.probe()));
            // broker 路线不装 docker：四个系统的安装命令一张都不给
            installs = List.of();
            // 没开成时把「怎么修」给出去。叫不到 broker → 一条 up 命令；工具镜像没构建 → 一条 build 命令；
            // 后端容器的会话文件夹目录没挂在卷上 → 「挂一个卷」那套（volume：左边放哪都行，broker 自己换算——
            // 不是本地路线 path 那套「两边同一个路径」，主审对账 2026-12-08）。
            // broker 在、只是不认令牌 / 那个地址上不是 broker：不给「启动 broker」那套（它已经在跑了），原因写在两栏里
            boolean brokerDown = "0".equals(row.getStepFind()) && row.getDetail() != null
                && !row.getDetail().contains(BrokerRuntimeProbe.TOKEN_MARK)
                && !row.getDetail().contains(BrokerRuntimeProbe.NOT_A_BROKER_MARK);
            boolean imageMissing = "0".equals(row.getStepProbe()) && row.getDetail() != null
                && row.getDetail().contains(BrokerRuntimeProbe.IMAGE_MISSING_MARK);
            boolean unmapped = "0".equals(row.getStepProbe()) && row.getDetail() != null
                && row.getDetail().contains(BrokerRuntimeProbe.UNMAPPED_MARK);
            hint = brokerDown ? row.getDetail()
                : imageMissing ? row.getDetail()
                : unmapped ? RuntimeProbe.volumeHint(probes.workspaceDir()) : null;
            hintKind = brokerDown ? HINT_BROKER : imageMissing ? HINT_IMAGE : unmapped ? HINT_VOLUME : null;
            hintLines = brokerDown ? BROKER_UP_LINES : imageMissing ? IMAGE_BUILD_LINES
                : unmapped ? RuntimeProbe.volumeLines(probes.workspaceDir()) : null;
            // 第 1–7 行的数只在内存里：这个进程还没量过、可开关开着（后端刚重启过）→ 写「数丢了、会自动重量」
            hardening = RuntimeHardening.brokerRows(identity,
                scene == null ? null : scene.backendDockerReachable(),
                scene == null ? null : scene.probe(), docTimeout, factsLost(row));
            layers = layersOf(row, hint != null);
            missing = missingOf();
        } else {
            steps = List.of(
                stepVo("find", "找得到 docker 命令吗？", outcome.find()),
                stepVo("daemon", "连得上 Docker 服务吗？", outcome.daemon()),
                stepVo("probe", "能跑起加固过的测试小房间吗？", outcome.probe()));
            installs = List.of(
                new InstallVo("Debian / Ubuntu", "sudo apt-get update && sudo apt-get install -y docker.io"),
                new InstallVo("RHEL / CentOS", "sudo dnf install -y docker-ce || sudo yum install -y docker"),
                new InstallVo("Windows", "winget install --id Docker.DockerDesktop -e"),
                new InstallVo("离线", "内网离线包：把 docker 安装包拷到服务器手动安装，步骤见 docs/deploy.md"));
            // 没开成时把「怎么修」一并给出去：第 2 步没过且原因是「没有控制通道」→ 要加的那两行；
            // 第 3 步没过且原因是「会话文件夹目录在宿主机上不是同一个位置」→ 要加的那一行（冒号右边写清后端这边的目录）
            boolean noSocket = !outcome.daemon().ok() && row.getStepDaemon() != null
                && row.getDetail() != null && row.getDetail().contains("控制通道");
            boolean pathMismatch = !outcome.probe().ok() && row.getStepProbe() != null
                && row.getDetail() != null && row.getDetail().contains(RuntimeProbe.PATH_MARK);
            hint = noSocket ? RuntimeProbe.SOCKET_HINT
                : pathMismatch ? RuntimeProbe.pathHint(probes.workspaceDir()) : null;
            hintKind = noSocket ? HINT_SOCKET : pathMismatch ? HINT_PATH : null;
            hintLines = noSocket ? RuntimeProbe.SOCKET_LINES
                : pathMismatch ? RuntimeProbe.pathLines(probes.workspaceDir()) : null;
            hardening = RuntimeHardening.localRows(identity, docTimeout);
        }
        return new RuntimeVo(
            "1".equals(row.getEnabled()),
            readyOf(row),
            row.getStatus() == null ? STATUS_UNKNOWN : row.getStatus(),
            statusText(row.getStatus()),
            row.getLastCheckAt() == null ? null : row.getLastCheckAt().getTime(),
            currentRunId,
            steps,
            hint,
            hintKind,
            hintLines,
            installs,
            "docs/deploy.md（仓库根目录）",
            hardening,
            broker ? ROUTE_BROKER : ROUTE_LOCAL,
            layers,
            missing);
    }

    /**
     * 两栏（文案见施工计划 3.3 节；事实来自内存里最近一次体检，后端重启就没了）。
     *
     * <p>broker 布局不画「三步」那一列，所以哪一步没过、为什么必须写进这两栏（主审对账，2026-12-08）：
     * 第 1 步没过写在栏二「能叫到 broker」那一行，第 2 步没过写在栏一「docker」那一行，第 3 步没过写在「运行小房间」那一行；
     * 没过那一步的原始报错另起一行放在栏一末尾（相当于本地路线的「查看原因」）。「没测」也分清是哪种没测：
     * 还没检测过 / 后端刚重启过这个进程还没量 / 叫过但 broker 没应答 / broker 应答了但前一步没过、没往下测。</p>
     *
     * @param row     库里存的三步结论（哪一步没过、原话）
     * @param hasHint 没过的那一步下面已经有「怎么接上」了：行里就不重复整段怎么修，指一下
     */
    private List<LayerVo> layersOf(AssistantRuntimeSetting row, boolean hasHint) {
        Scene s = scene;
        RuntimeBrokerClient.Ping p = s == null ? null : s.ping();
        RuntimeBrokerClient.Probe pr = s == null ? null : s.probe();
        boolean checked = s != null;
        boolean never = row.getStepFind() == null;
        boolean dockerSeen = p != null && p.dockerVersion() != null && !p.dockerVersion().isBlank();
        boolean roomOk = pr != null && pr.mountOk() && pr.exitCode() != null && pr.exitCode() == 0;

        String idle = never ? "还没检测（点「重新检测」）" : "还没检测（后端刚重启过，点「重新检测」）";
        // 这个进程量过了：broker 没应答，或者应答了但前一步没过、没往下测
        String hostIdle = !checked ? idle
            : s.brokerAnswered() ? "没测（前一步没过，没往下测）" : "没测（broker 没应答）";
        String procIdle = !checked ? idle
            : s.brokerAnswered() ? "没测（前一步没过，没往下测）" : "还没量：broker 没应答";

        RowVo dockerRow;
        if (dockerSeen) {
            dockerRow = new RowVo("docker", "docker", "在跑（socket 正常，Docker " + p.dockerVersion() + "）", "pass");
        } else if (testedAndFailed(row, 2)) {
            dockerRow = new RowVo("docker", "docker", "连不上：" + plain(stepDetail(row, 2)), "fail");
        } else {
            dockerRow = new RowVo("docker", "docker", hostIdle, "skip");
        }
        RowVo roomRow;
        if (testedAndFailed(row, 3)) {
            roomRow = new RowVo("sandbox", "运行小房间",
                hasHint ? "没跑成——怎么修见下面「怎么接上」" : "没跑成：" + plain(stepDetail(row, 3)), "fail");
        } else if (roomOk) {
            roomRow = new RowVo("sandbox", "运行小房间", "上次检测真跑通一趟（退出码 0）", "pass");
        } else {
            roomRow = new RowVo("sandbox", "运行小房间", hostIdle, "skip");
        }
        RowVo diskRow;
        if (p != null && p.diskFreeBytes() != null) {
            long gb = Math.round(p.diskFreeBytes() / 1073741824.0);
            String cache = p.buildCacheReclaimable() == null || p.buildCacheReclaimable().isBlank()
                ? "0" : p.buildCacheReclaimable();
            diskRow = new RowVo("disk", "磁盘余量", gb + " GB（镜像构建缓存另有 " + cache + " 可回收）", "plain");
        } else {
            diskRow = new RowVo("disk", "磁盘余量", hostIdle, "skip");
        }
        RowVo checkedRow = s != null && s.checkedAt() != null
            ? new RowVo("checked-at", "最近检测", CHECKED_AT.format(s.checkedAt().toInstant().atZone(ZoneId.systemDefault())), "plain")
            : new RowVo("checked-at", "最近检测", idle, "skip");
        List<RowVo> hostRows = new ArrayList<>(List.of(dockerRow, roomRow, diskRow, checkedRow));
        String raw = firstRaw(row);
        if (raw != null) {
            hostRows.add(new RowVo("reason", "原始报错", raw, "plain"));
        }
        LayerVo machine = new LayerVo("host", "这台机器",
            dockerSeen ? "docker 在跑" : testedAndFailed(row, 2) ? "docker 连不上" : "看不到",
            dockerSeen ? "ok" : checked ? "bad" : "muted",
            "由运行代理（broker）在宿主机上报告；它住在同一台机器上，看得到 daemon。",
            List.copyOf(hostRows));

        // 栏二的徽章与说明按量到的写（3.3 节括号）；没量到就照原句
        String processBadge = "自己没有 docker";
        String processTone = "muted";
        String processNote = "后端跑在容器里，这个镜像里没有 docker 命令，也没接控制通道——这不影响跑脚本，因为活交给 broker。";
        if (s != null && Boolean.TRUE.equals(s.backendDockerReachable())) {
            processBadge = "自己就能连上 Docker";
            processTone = "bad";
            processNote = "量过：这个进程自己就能连上 Docker——等于这台机器的最高权限，建议拆掉控制通道、统一走 broker。";
        }
        Path ws = probes.workspaceDir();
        String rootSeen = ws == null ? "还没配会话文件夹根目录" : ws.toString();
        RowVo reachableRow;
        if ("1".equals(row.getStepFind())) {
            reachableRow = new RowVo("broker-reachable", "能叫到 broker",
                "地址与令牌都配好了；跑脚本本来就走它，不直接碰宿主机的 socket。", "pass");
        } else if (testedAndFailed(row, 1)) {
            reachableRow = new RowVo("broker-reachable", "能叫到 broker", plain(stepDetail(row, 1)), "fail");
        } else {
            reachableRow = new RowVo("broker-reachable", "能叫到 broker", procIdle, "skip");
        }
        RowVo mappingRow;
        // 第 3 步没过才看是不是映射的错：是（目录没挂在卷上、根目录对不上、文件没原样回来）→ ✗；
        // 不是（镜像没构建、小房间压根没起来、超时）→ 映射根本没验到，画 –，不许把别的原因记在映射头上（主审对账 2026-12-08）
        boolean mappingFault = testedAndFailed(row, 3) && BrokerRuntimeProbe.isMappingFault(stepDetail(row, 3));
        if (mappingFault) {
            mappingRow = new RowVo("workspace-mapping", "会话目录由 broker 映射",
                hasHint ? "没映射成——怎么修见下面「怎么接上」" : "没映射成：" + plain(stepDetail(row, 3)), "fail");
        } else if (roomOk && pr.mappedDir() != null) {
            mappingRow = new RowVo("workspace-mapping", "会话目录由 broker 映射",
                "我们看到的 " + rootSeen + "，它挂进小房间时自动换成宿主机的同一份（" + pr.mappedDir() + "）。", "pass");
        } else if (testedAndFailed(row, 3)) {
            mappingRow = new RowVo("workspace-mapping", "会话目录由 broker 映射", "没测（小房间没跑通，没验到映射）", "skip");
        } else {
            mappingRow = new RowVo("workspace-mapping", "会话目录由 broker 映射", procIdle, "skip");
        }
        LayerVo process = new LayerVo("process", "这个服务进程", processBadge, processTone, processNote, List.of(
            reachableRow,
            mappingRow,
            new RowVo("no-direct-docker", "本进程直接用 docker",
                "不做，也不需要；这一栏只用于说明「为什么这里显示没有」。", "skip")));
        return List.of(machine, process);
    }

    /** 这一步是真测过（不是「还没检测」，也不是「前一步没过、压根没往下测」）而且没过 */
    private static boolean testedAndFailed(AssistantRuntimeSetting row, int index) {
        String flag = index == 1 ? row.getStepFind() : index == 2 ? row.getStepDaemon() : row.getStepProbe();
        if (!"0".equals(flag)) {
            return false;
        }
        boolean prevFailed = (index == 2 && "0".equals(row.getStepFind()))
            || (index == 3 && "0".equals(row.getStepDaemon()));
        return !prevFailed;
    }

    /** 没过的那一步的人话部分（原始报错那半截不进两栏，另起「原始报错」一行） */
    private static String plain(String detail) {
        return splitRaw(detail)[0];
    }

    /** 第一个真测过且没过的那一步的原始报错；没有＝null */
    private static String firstRaw(AssistantRuntimeSetting row) {
        for (int i = 1; i <= 3; i++) {
            if (testedAndFailed(row, i)) {
                return splitRaw(stepDetail(row, i))[1];
            }
        }
        return null;
    }

    /** 缺件卡（R9）：只在 broker 报了缺件且 ≥1 样时出现；「已经能用的」一并列出来 */
    private MissingVo missingOf() {
        Scene s = scene;
        if (s == null || s.ping() == null || s.ping().missing() == null || s.ping().missing().isEmpty()) {
            return null;
        }
        List<RowVo> rows = new ArrayList<>();
        for (RuntimeBrokerClient.Missing m : s.ping().missing()) {
            rows.add(new RowVo(m.key(), m.label(), m.impact(), "fail"));
        }
        List<String> ready = s.ping().readyTools() == null ? List.of() : s.ping().readyTools();
        return new MissingVo(rows.size(), MISSING_NOTE, rows, ready, MISSING_COMMAND, MISSING_COMMAND_NOTE);
    }

    /** 没测过的那一步不冒充「通过了」也不冒充「失败了」：说「还没检测」；
     *  前一步没过导致这一步压根没跑：说「前一步没过，没测」，不把前一步的原因挂到这一步上 */
    private static String stepDetail(AssistantRuntimeSetting row, int index) {
        String flag = index == 1 ? row.getStepFind() : index == 2 ? row.getStepDaemon() : row.getStepProbe();
        if (flag == null) {
            return "还没检测";
        }
        if ("1".equals(flag)) {
            return "通过";
        }
        boolean prevFailed = (index == 2 && "0".equals(row.getStepFind()))
            || (index == 3 && "0".equals(row.getStepDaemon()));
        return prevFailed ? "前一步没过，没测" : (row.getDetail() == null ? "没通过" : row.getDetail());
    }
}

package com.smartdock.assistant.service;

import com.smartdock.assistant.engine.core.AssistantDocWorkLimits;
import com.smartdock.assistant.engine.doc.DocumentEngine;
import com.smartdock.assistant.engine.runtime.RuntimeIdentity;
import com.smartdock.assistant.engine.runtime.SandboxRunner;
import com.smartdock.assistant.engine.tools.AssistantDocSlots;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 加固清单（实测化，运行环境与工具链施工计划 20261208-runenv 第 2 节裁定 1 ＋ 第 3.4 节，2026-12-08）。
 *
 * <p>每一行三个状态：<b>量过且过 ✓ / 量过没过 ✗ / 没量 –</b>（{@code measured=false}，写明为什么没量）。
 * 不许再出现「没量就打勾」的写死的绿：</p>
 * <ul>
 *   <li>第 1 行：沙箱路线量的是「后端进程够不够得着 Docker 的控制通道」（够不着才算过）；
 *       本地路线看身份——是 root 就不过，<b>在容器里也不算墙</b>（容器里 ＋ root 照样是 root）。</li>
 *   <li>第 2–7 行（小房间的六道墙）：沙箱路线用测试沙箱里量到的事实；
 *       本地路线量不到，统一如实写「没量」并指向沙箱服务。</li>
 *   <li>第 8–10 行（文档动作的限时 / 上限 / 并发数）：数字从运行时真正用的来源读
 *       （{@link AssistantDocWorkLimits} 调用方解析、{@link WorkspaceStore} 的单文件上限、
 *       {@link DocumentEngine} 的单元格上限、{@link AssistantDocSlots} 的并发数），不再抄一遍常量。</li>
 * </ul>
 *
 * <p>纯函数、参数显式——测试不用起 Docker 就能把各情形摆出来。</p>
 */
public final class RuntimeHardening {

    /** 第 2–7 行没量到小房间事实时（沙箱路线、三步没全过，小房间还没起来过） */
    static final String SANDBOX_NOT_MEASURED = "没量：运行环境没打开（三步没全过），小房间还没起来过";

    /**
     * 沙箱路线、这个进程还没量过时（第 1–7 行）：开关明明开着、库里是「可用」，量到的数却只在内存里——后端一重启就没了。
     * 这时不许说「运行环境没打开（三步没全过）」，那是另一回事；如实说「数丢了、会自动重量」
     *（主审对账，2026-12-08）
     */
    static final String FACTS_LOST = "没量：后端刚重启过，上次量到的数丢了；一分钟内会自动重量（也可以点「重新检测」）";

    /** 第 2–7 行本地路线的统一话术（3.4 节第 7 行括号：本地路线统一写） */
    static final String LOCAL_NOT_MEASURED =
        "没量：这条直连路线的体检只验「小房间跑得起来」，没有逐项量墙；要逐项量请改走沙箱服务（OpenSandbox）";

    /** 行 8 读不到生效值（measured=false） */
    static final String NOT_READABLE = "读不到生效值";

    private static final long MB = 1024L * 1024;

    /** 小房间身份的及格线：65534（nobody） */
    private static final String SANDBOX_UID = "65534";

    private RuntimeHardening() {
    }

    /** 本地路线的十行（第 1 行看身份；第 2–7 行如实「没量」；第 8–10 行读真来源） */
    public static List<AssistantRuntimeService.HardeningVo> localRows(RuntimeIdentity id, Duration docTimeout) {
        List<AssistantRuntimeService.HardeningVo> rows = new ArrayList<>();
        rows.add(accountRowLocal(id));
        rows.add(notMeasured("sandbox-user", "跑脚本的容器不用 root", LOCAL_NOT_MEASURED));
        rows.add(notMeasured("sandbox-net", "小房间不联网", LOCAL_NOT_MEASURED));
        rows.add(notMeasured("sandbox-memory", "内存有上限", LOCAL_NOT_MEASURED));
        rows.add(notMeasured("sandbox-pids", "进程数有上限", LOCAL_NOT_MEASURED));
        rows.add(notMeasured("sandbox-caps", "系统权限已去掉", LOCAL_NOT_MEASURED));
        rows.add(notMeasured("sandbox-readonly", "根目录只读，只有工作目录可写", LOCAL_NOT_MEASURED));
        rows.addAll(operationalRows(docTimeout));
        return List.copyOf(rows);
    }

    /**
     * 沙箱路线的十行。
     *
     * @param id                      后端此刻的身份（root 与否要写进第 1 行的补充）
     * @param backendDockerReachable  体检时从本进程试连 Docker 的结果；null＝这次没量到
     * @param probe                   最近一次体检小房间量到的事实；null＝小房间还没起来过
     * @param docTimeout              行 8 的生效限时；null＝读不到生效值
     */
    public static List<AssistantRuntimeService.HardeningVo> sandboxRows(RuntimeIdentity id,
                                                                        Boolean backendDockerReachable,
                                                                        SandboxRunner.Probe probe,
                                                                        Duration docTimeout) {
        return sandboxRows(id, backendDockerReachable, probe, docTimeout, false);
    }

    /**
     * 同上；{@code factsLost}＝这个进程还没量过、可开关开着（后端刚重启过）：没量到的那几行写 {@link #FACTS_LOST}，
     * 不写「运行环境没打开」。
     */
    public static List<AssistantRuntimeService.HardeningVo> sandboxRows(RuntimeIdentity id,
                                                                        Boolean backendDockerReachable,
                                                                        SandboxRunner.Probe probe,
                                                                        Duration docTimeout, boolean factsLost) {
        List<AssistantRuntimeService.HardeningVo> rows = new ArrayList<>();
        rows.add(accountRowSandbox(id, backendDockerReachable, factsLost));
        rows.addAll(sandboxWallRows(probe, factsLost));
        rows.addAll(operationalRows(docTimeout));
        return List.copyOf(rows);
    }

    // ------------------------------------------------------------------
    // 第 1 行：账号这道墙
    // ------------------------------------------------------------------

    /** 本地路线：是 root 就不过，在容器里也不算墙（裁定 1） */
    private static AssistantRuntimeService.HardeningVo accountRowLocal(RuntimeIdentity id) {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows");
        String detail;
        if (id.root()) {
            detail = "后端以 root 运行（在容器里也不算墙）：改文件 / 跑脚本都按管理员身份来。"
                + "换专用账号那条路目前跑脚本会失败（把房间交给小房间账号那一步需要 root），建议改走沙箱服务（OpenSandbox）。"
                + "换账号启动：" + AssistantRuntimeService.ACCOUNT_SWITCH_CMD;
        } else {
            detail = "后端用普通账号运行（" + id.user() + "）"
                + (windows ? "；Windows 上「是不是管理员」的判断没验证，按用户名判断" : "");
        }
        return new AssistantRuntimeService.HardeningVo("account", "后端没用 root 运行", !id.root(), detail);
    }

    /** 沙箱路线：量的是「本进程够不够得着 Docker 的控制通道」，够不着才算过 */
    private static AssistantRuntimeService.HardeningVo accountRowSandbox(RuntimeIdentity id, Boolean reachable,
                                                                         boolean factsLost) {
        String label = "后端进程碰不到 Docker 的控制通道";
        if (reachable == null) {
            return new AssistantRuntimeService.HardeningVo("account", label, false,
                factsLost ? FACTS_LOST : "没量：这次体检没测「本进程能不能连上 Docker」", false);
        }
        if (!reachable) {
            String detail = "量过：从后端进程里连 Docker 连不上，它只能请沙箱服务（OpenSandbox）代跑。";
            if (id.root()) {
                detail += "后端以 root 运行：跑脚本的房间要交给小房间账号，靠的就是这个权限；它够不着 Docker。";
            }
            return new AssistantRuntimeService.HardeningVo("account", label, true, detail);
        }
        return new AssistantRuntimeService.HardeningVo("account", label, false,
            "量过：后端进程自己就能连上 Docker——等于这台机器的最高权限，建议拆掉控制通道、统一走沙箱服务。");
    }

    // ------------------------------------------------------------------
    // 第 2–7 行：小房间的六道墙（在真实测试沙箱里量出来的）
    // ------------------------------------------------------------------

    private static List<AssistantRuntimeService.HardeningVo> sandboxWallRows(SandboxRunner.Probe probe,
                                                                             boolean factsLost) {
        SandboxRunner.Facts f = probe == null ? null : probe.facts();
        if (f == null) {
            String why = factsLost ? FACTS_LOST : SANDBOX_NOT_MEASURED;
            return List.of(
                notMeasured("sandbox-user", "跑脚本的容器不用 root", why),
                notMeasured("sandbox-net", "小房间不联网", why),
                notMeasured("sandbox-memory", "内存有上限", why),
                notMeasured("sandbox-pids", "进程数有上限", why),
                notMeasured("sandbox-caps", "系统权限已去掉", why),
                notMeasured("sandbox-readonly", "根目录只读，只有工作目录可写", why));
        }
        List<AssistantRuntimeService.HardeningVo> rows = new ArrayList<>();
        // 2 跑脚本的容器不用 root（事实脚本没报上身份 → 没量，不画 ✗）
        boolean uidReported = f.uid() != null;
        boolean uidOk = SANDBOX_UID.equals(f.uid());
        rows.add(new AssistantRuntimeService.HardeningVo("sandbox-user", "跑脚本的容器不用 root", uidOk,
            !uidReported ? "在小房间里量的：它没报上身份"
                : uidOk ? "在小房间里量的：身份 65534（nobody）" : "在小房间里量的：身份 " + f.uid(),
            uidReported));
        // 3 小房间不联网（没报上网卡清单 → 没量）
        List<String> extraIfaces = new ArrayList<>();
        boolean netReported = f.net() != null;
        if (netReported) {
            for (String iface : f.net()) {
                if (!"lo".equals(iface)) {
                    extraIfaces.add(iface);
                }
            }
        }
        boolean netOk = netReported && !f.net().isEmpty() && extraIfaces.isEmpty();
        rows.add(new AssistantRuntimeService.HardeningVo("sandbox-net", "小房间不联网", netOk,
            netOk ? "在小房间里量的：只有回环网卡 lo"
                : !netReported ? "在小房间里量的：它没报上网卡清单"
                : extraIfaces.isEmpty() ? "在小房间里量的：它报的网卡清单是空的"
                : "在小房间里量的：多出 " + String.join("、", extraIfaces),
            netReported));
        // 4 内存有上限
        if (f.memoryMaxBytes() == null) {
            rows.add(new AssistantRuntimeService.HardeningVo("sandbox-memory", "内存有上限", false,
                "在小房间里量的：它没报上内存上限", false));
        } else if (f.memoryMaxBytes() <= 0) {
            rows.add(new AssistantRuntimeService.HardeningVo("sandbox-memory", "内存有上限", false,
                "在小房间里量的：" + f.memoryMaxBytes() + " 字节，跟策略不一致"));
        } else {
            rows.add(new AssistantRuntimeService.HardeningVo("sandbox-memory", "内存有上限", true,
                "在小房间里量的：" + Math.round(f.memoryMaxBytes() / (double) MB) + " MB"));
        }
        // 5 进程数有上限
        if (f.pidsMax() == null) {
            rows.add(new AssistantRuntimeService.HardeningVo("sandbox-pids", "进程数有上限", false,
                "在小房间里量的：它没报上进程数上限", false));
        } else if (f.pidsMax() <= 0) {
            rows.add(new AssistantRuntimeService.HardeningVo("sandbox-pids", "进程数有上限", false,
                "在小房间里量的：" + f.pidsMax() + "，跟策略不一致"));
        } else {
            rows.add(new AssistantRuntimeService.HardeningVo("sandbox-pids", "进程数有上限", true,
                "在小房间里量的：" + f.pidsMax()));
        }
        // 6 系统权限已去掉（没报上 CapEff → 没量）
        boolean capsReported = f.capEff() != null && !f.capEff().isBlank();
        boolean capsAllZero = capsReported && f.capEff().chars().allMatch(c -> c == '0');
        rows.add(new AssistantRuntimeService.HardeningVo("sandbox-caps", "系统权限已去掉", capsAllZero,
            capsAllZero ? "在小房间里量的：CapEff 全 0"
                : capsReported ? "在小房间里量的：CapEff 不是全 0（" + f.capEff() + "）"
                : "在小房间里量的：它没报上 CapEff",
            capsReported));
        // 7 根目录只读，只有工作目录可写（「只读」只认挂载表里的 ro 标志；读不到就如实说没量到）
        Boolean rootReadOnly = f.rootReadOnly();
        if (rootReadOnly == null) {
            rows.add(new AssistantRuntimeService.HardeningVo("sandbox-readonly", "根目录只读，只有工作目录可写",
                false, "在小房间里量的：它没报上根目录的挂载方式", false));
        } else {
            boolean readonlyOk = rootReadOnly && probe.mountOk();
            rows.add(new AssistantRuntimeService.HardeningVo("sandbox-readonly", "根目录只读，只有工作目录可写",
                readonlyOk,
                readonlyOk ? "在小房间里量的：根目录挂的是只读（ro），/work 写得进"
                    : rootReadOnly ? "在小房间里量的：工作目录写不进"
                    : "在小房间里量的：根目录挂的是可写（rw），不是只读"));
        }
        return List.copyOf(rows);
    }

    // ------------------------------------------------------------------
    // 第 8–10 行：文档动作的限时 / 上限 / 并发数（读运行时真正用的来源）
    // ------------------------------------------------------------------

    private static List<AssistantRuntimeService.HardeningVo> operationalRows(Duration docTimeout) {
        long fileMb = WorkspaceStore.DEFAULT_FILE_LIMIT / MB;
        long cells = DocumentEngine.Limits.defaults().maxCells();
        int slots = AssistantDocSlots.shared().max();
        AssistantRuntimeService.HardeningVo timeout = docTimeout == null
            ? new AssistantRuntimeService.HardeningVo("doc-timeout", "文档动作限时", false, NOT_READABLE, false)
            : new AssistantRuntimeService.HardeningVo("doc-timeout", "文档动作限时", true,
                "当前生效：" + docTimeout.toSeconds() + " 秒");
        return List.of(
            timeout,
            new AssistantRuntimeService.HardeningVo("doc-limits", "文件大小 ＋ 单元格上限", true,
                "当前生效：单文件 " + fileMb + " MB；表格最多 " + cells + " 个单元格"),
            new AssistantRuntimeService.HardeningVo("doc-slots", "同时最多 " + slots + " 个文档任务", true,
                "当前生效：" + slots + " 个"));
    }

    /** 没量的一行：不打勾、如实说为什么没量 */
    private static AssistantRuntimeService.HardeningVo notMeasured(String key, String label, String why) {
        return new AssistantRuntimeService.HardeningVo(key, label, false, why, false);
    }
}

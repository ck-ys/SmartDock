package com.smartdock.shared.module.web;

import com.smartdock.shared.module.domain.ModuleKeys;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 后台入口登记守卫（B1 产物）：没有请求线程的入口（定时任务 / 事件监听 / 异步 / 启动钩子）
 * 必须恰好属于三类之一——已接闸（{@code @ModuleEntry} + 方法体真调 {@code ModuleGate}）、
 * 核心白名单、待接闸名单；漏一个就红。
 *
 * <p>扫描范围写死为生产代码里包前缀 {@code com.smartdock.} 与 {@code org.dromara.web.} 下的类
 * （只扫 {@code src/main/java}，测试代码天然不在内；{@code org.dromara.test.*} 永远不会被扫到）。
 * <b>明确不扫</b>：{@code ruoyi-common-*} 的底座监听/启动器、{@code ruoyi-job} 的演示执行器
 * （包 {@code org.dromara.job}）、{@code org.dromara.system.*} 的系统日志监听——它们是底座，
 * 不随业务模块开关变化。不在扫描范围的入口不要写进 {@link #CORE_ENTRIES}：扫不到的死条目同样会红。</p>
 *
 * <p>三类互斥且并集 = 全部扫到的入口；{@code PENDING_ENTRIES} 里不许带 {@code @ModuleEntry}
 * （接了闸就必须从待接闸名单删掉，这是「只减不增」的机械保证）。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleEntryGuardTest {

    /** 扫描范围：这两个包前缀下的生产类是业务入口的候选。 */
    private static final List<String> SCAN_PACKAGE_PREFIXES = List.of("com.smartdock.", "org.dromara.web.");

    /** 入口注解：方法级。{@code TransactionalEventListener} 也算（事务提交后才触发的监听同样是后台入口；
     *  主审 2026-12-14 补——原正则只认前缀完全相等的名字，这类监听以前扫不到）。 */
    private static final Pattern ENTRY_ANNOTATION = Pattern.compile(
        "@(Scheduled|TransactionalEventListener|EventListener|Async|PostConstruct|JobExecutor)\\b");

    /** {@code @ModuleEntry} 的两种写法：ModuleKeys 常量或字符串字面量。 */
    private static final Pattern MODULE_ENTRY = Pattern.compile(
        "@ModuleEntry\\s*\\(\\s*(?:ModuleKeys\\.([A-Z_]+)|\"([a-z_]+)\")\\s*\\)");

    private static final Pattern PACKAGE_DECLARATION = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);

    private static final Pattern CLASS_DECLARATION = Pattern.compile("\\bclass\\s+(\\w+)([^{]*)\\{");

    /** 三层闸在源码里的可识别写法；{@code ModuleGate} 类型名也算（注入后调用任意方法）。 */
    private static final List<String> GATE_TOKENS = List.of("moduleGate", "ModuleGate", "openTenantIds");

    /** 五个业务模块——{@code @ModuleEntry} 只准标这些。 */
    private static final Set<String> BUSINESS_KEYS = Set.of(
        ModuleKeys.PROFILE, ModuleKeys.BILLING, ModuleKeys.RISK, ModuleKeys.MISSION, ModuleKeys.FILE_SECURITY);

    // ---------------------------------------------------------------- 三类名单

    /** 已接闸：16 条（@ModuleEntry(key) + 方法体真调 ModuleGate）——B1 接的 10 条画像 / 分析 /
     *  风控事件入口，加 B3 接的 6 条计费入口（主审合并时从待接闸名单挪过来）。
     *  Q5（2026-12-27）：每日摘要改平台通用后移出本名单、进核心白名单。 */
    private static final Set<String> GATED_ENTRIES = Set.of(
        "com.smartdock.analytics.config.AnalyticsDailyBackfillJob#backfillRecentDays",
        "com.smartdock.analytics.engine.AnalyticsRollupTrigger#onEvent",
        "com.smartdock.analytics.engine.AnalyticsReplayRunner#execute",
        "com.smartdock.profile.config.ProfileOpsJob#refreshSegments",
        "com.smartdock.profile.config.ProfileOpsJob#scanReviewSla",
        "com.smartdock.profile.config.ProfileOpsJob#scanHealth",
        "com.smartdock.profile.config.ProfileRetentionJob#cleanup",
        "com.smartdock.profile.engine.ProfileRecalcTrigger#onEvent",
        "com.smartdock.profile.monitor.ProfileSelfMonitorListener#onLogin",
        "com.smartdock.risk.service.RiskEventCollector#record",
        "com.smartdock.service.support.CreditAlertScheduler#scanCreditState",
        "com.smartdock.service.support.CreditAlertScheduler#catchUpOnStartup",
        "com.smartdock.service.support.WalletAlertScheduler#scanLowBalance",
        "com.smartdock.service.support.WalletAlertScheduler#catchUpOnStartup",
        "com.smartdock.service.support.WalletReconcileJob#reconcile",
        "org.dromara.web.adapter.WalletAlertNoticeAdapter#onWalletAlert");

    /**
     * 待接闸：只剩文件安全 1 条，由 B4 接。
     * 这里的入口不许带 {@code @ModuleEntry}——接了闸必须从本名单删掉（只减不增）。
     */
    private static final Set<String> PENDING_ENTRIES = Set.of(
        "org.dromara.web.adapter.FileReviewNoticeAdapter#onFileReviewRejected");

    /**
     * 核心入口：不随业务模块开关。键 = {@code 类全名#方法名}；实现 Runner 接口的类写
     * {@code 类全名#<runner>}（一个类只登记一条，方法名无关）。
     */
    private static final Set<String> CORE_ENTRIES = Set.of(
        // 演示账号每日 04:00 数据复原：平台演示开关自身的运维调度，不属于任何业务模块（找不到演示账号时不执行）
        "com.smartdock.shared.demo.service.DemoDataResetJob#resetDaily",
        // 钥匙余额刷新：计费关着也要跑，否则模型调用直接断供
        "com.smartdock.service.impl.AiProviderAccessServiceImpl#scheduledBalanceRefresh",
        // 模型健康巡检：平台能力，不随业务模块开关
        "com.smartdock.service.support.ModelHealthScheduler#patrol",
        // 加密钥匙迁移：启动期安全基础设施，必须在所有业务模块之前跑
        "org.dromara.web.runner.EncryptKeyMigrationRunner#<runner>",
        // 时区铁律自检：启动即校验 GMT+8，与业务模块无关
        "org.dromara.web.runner.TimezoneStartupRunner#<runner>",
        // 加密钥匙自检：缺钥匙拒绝启动，核心中的核心
        "org.dromara.web.runner.EncryptKeyStartupRunner#check",
        // 知识库凭据密钥自检（二期之二）：有已启用知识库连接时缺密钥拒绝启动，属启动期安全基础设施
        "org.dromara.web.runner.KbCredentialKeyStartupRunner#<runner>",
        // 模块表结构守卫：模块开关本身的基础设施
        "com.smartdock.shared.module.support.ModuleSchemaGuard#<runner>",
        // 接口归属注册表：模块闸自己的启动自检
        "com.smartdock.shared.module.web.ModuleEndpointRegistry#<runner>",
        // 文件安全正向例外：模块关闭也要继续消费并写 file_review，否则强制进审的文件失去审查记录
        "com.smartdock.listener.OssUploadedEventListener#onUploaded",
        // 助手自治共享态装配：助手不是业务模块，不参与开关
        "com.smartdock.assistant.engine.core.AssistantAutonomySharedState#bind",
        // 助手实例上下文启动：助手主链装配
        "com.smartdock.assistant.engine.core.AssistantInstanceContext#start",
        // 粘性头配置告警：助手多实例部署自检
        "com.smartdock.assistant.engine.core.AssistantStickyHeaderFilter#warnOnUnsafeCombination",
        // 技能缓存广播订阅：助手跨实例缓存一致性
        "com.smartdock.assistant.engine.core.SkillCacheBroadcaster#subscribe",
        // 卡死 ASKING 恢复：助手运行恢复，不属于任何业务模块
        "com.smartdock.assistant.engine.persist.AssistantStaleAskingRecovery#<runner>",
        // 运行记录刷盘调度：助手账本持久化
        "com.smartdock.assistant.engine.persist.AssistantRunRecorder#startFlushScheduler",
        // 助手保留期：回收陈旧 ASKING
        "com.smartdock.assistant.engine.persist.AssistantRetentionJob#recoverStaleAsking",
        // 助手保留期：清理失败的补偿重试
        "com.smartdock.assistant.engine.persist.AssistantRetentionJob#retryPurgeCompensation",
        // 助手保留期：常规清扫
        "com.smartdock.assistant.engine.persist.AssistantRetentionJob#sweep",
        // 助手保留期：清理陈旧待中断
        "com.smartdock.assistant.engine.persist.AssistantRetentionJob#sweepStalePendingInterrupts",
        // 助手保留期：清理卡死 run
        "com.smartdock.assistant.engine.persist.AssistantRetentionJob#sweepStuckRuns",
        // 助手工作区保留期：与业务模块无关
        "com.smartdock.assistant.engine.persist.WorkspaceRetentionJob#sweep",
        // 助手运行配置发布：运行时配置事件
        "com.smartdock.assistant.engine.runtime.RuntimeConfig#publish",
        // 附件解析看门狗：助手附件链路
        "com.smartdock.assistant.service.AssistantAttachmentService#parseWatchdog",
        // 附件启动补偿：助手附件链路
        "com.smartdock.assistant.service.AssistantAttachmentService#recoverPendingOnStartup",
        // 附件陈旧清理：助手附件链路
        "com.smartdock.assistant.service.AssistantAttachmentService#recoverStaleAttachments",
        // 工具桥绑定：助手转换链路
        "com.smartdock.assistant.service.AssistantConversionService#bindToolBridge",
        // 转换租约清理：助手转换链路
        "com.smartdock.assistant.service.AssistantConversionService#sweepExpiredLeases",
        // 记忆归档：助手记忆域
        "com.smartdock.assistant.service.AssistantMemoryArchiveJob#archiveStaleMemories",
        // 记忆回合结束后自动记的补扫/执行：助手记忆域
        "com.smartdock.assistant.service.AssistantMemoryAutoSweepJob#scan",
        // 记忆自动整理扫描：助手记忆域
        "com.smartdock.assistant.service.AssistantMemoryConsolidationJob#scan",
        // 记忆自动整理启动首扫：助手记忆域
        "com.smartdock.assistant.service.AssistantMemoryConsolidationJob#scanOnStartup",
        // 助手运行时日检：平台能力
        "com.smartdock.assistant.service.AssistantRuntimeService#dailyRecheck",
        // 助手运行时初始化：平台能力
        "com.smartdock.assistant.service.AssistantRuntimeService#init",
        // 助手运行时未就绪恢复：平台能力
        "com.smartdock.assistant.service.AssistantRuntimeService#recoverIfNotReady",
        // 沙箱孤儿清理：助手执行环境
        "com.smartdock.assistant.service.AssistantRuntimeService#sweepSandboxOrphans",
        // 脚本任务持久化装配：助手自动化
        "com.smartdock.assistant.service.AssistantScriptJobPersister#install",
        // 脚本任务过期清理：助手自动化
        "com.smartdock.assistant.service.AssistantScriptJobPersister#pruneFinished",
        // 自动化扫描：助手自动化
        "com.smartdock.assistant.service.AutomationScanJob#scan",
        // MCP 调用日志保留期：助手 MCP 链路
        "com.smartdock.assistant.service.McpCallLogRetentionJob#sweepExpiredCallLogs",
        // 知识库检索日志保留期：助手知识库链路（20261228 专家/知识库正式化）
        "com.smartdock.assistant.service.KbCallLogRetentionJob#sweepExpiredCallLogs",
        // MCP 客户端孤儿清理：助手 MCP 链路
        "com.smartdock.assistant.service.McpPilotService#sweepOrphanMcpClients",
        // 记忆栅栏启动自检：助手记忆域
        "com.smartdock.assistant.support.AssistantMemoryFenceStartupCheck#check",
        // 部署级熔断启动播报：核心自检，不随业务模块开关
        "com.smartdock.risk.config.RolloutBreakerStartupListener#logClosedBreakers",
        // 扩展市场官方清单灌种：启动期把 classpath 的官方目录幂等写库；市场是核心页，不属于五个业务模块
        "com.smartdock.market.support.ExtensionCatalogSeeder#<runner>",
        // 邀请记录清理：租户成员管理是系统核心能力，不属于五个业务模块
        "com.smartdock.shared.invite.service.UserInviteCleanupJob#cleanup",
        // 沙箱资源参数启动加载：平台级全局配置（Q17），不属于五个业务模块
        "com.smartdock.assistant.service.AssistantSandboxConfigService#loadOnStartup",
        // 子智能体运行器启动恢复：助手主链装配，不属于任何业务模块
        "com.smartdock.assistant.engine.subagent.SubagentRunnerService#start",
        // 预置专家启动补种（专家模式一期）：助手专家域的幂等种子，不属于五个业务模块
        "com.smartdock.assistant.config.AssistantExpertSeedRunner#<runner>",
        // 专家团终态收割与汇总（专家团第三期）：助手主链装配，不属于五个业务模块
        "com.smartdock.assistant.service.ExpertTeamRunWatcher#start",
        // 每日工作摘要（Q5 · 2026-12-27）：助手平台能力（助手使用 + 自动化运行），不依赖任务 demo 模块
        "com.smartdock.assistant.service.AssistantDailyDigestJob#push",
        // 定价中心预约生效调度：平台级定价（平台管理员维护，与租户业务模块开关无关）
        "com.smartdock.aibilling.service.PricingCenterScheduler#applyPendingJob",
        // 新模型自动追加开放范围（2026-12-31 Q1-1）：助手模型设置能力，不属于五个业务模块
        "com.smartdock.assistant.service.AssistantModelScopeAutoAppendListener#onAiConfigEnabled");

    // ---------------------------------------------------------------- 断言

    @Test
    void 所有后台入口都已登记且三类数量与工单一致() throws IOException {
        List<Entry> entries = scanEntries(backendRoot());
        Map<String, Integer> counts = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        for (Entry entry : entries) {
            Verdict verdict = classify(entry);
            counts.merge(verdict.name(), 1, Integer::sum);
            switch (verdict) {
                case GATED, CORE, PENDING -> {
                    // 合法
                }
                default -> problems.add(describe(entry, verdict));
            }
        }
        assertTrue(problems.isEmpty(),
            "这些后台入口没有登记（或登记方式不对）——要么补 @ModuleEntry + ModuleGate，要么进核心白名单，"
                + "要么进待接闸名单：\n  " + String.join("\n  ", problems));
        assertEquals(16, counts.getOrDefault(Verdict.GATED.name(), 0), "已接闸入口数变了");
        assertEquals(1, counts.getOrDefault(Verdict.PENDING.name(), 0), "待接闸入口数变了");
        assertEquals(53, counts.getOrDefault(Verdict.CORE.name(), 0),
            "核心入口数变了");
        assertEquals(16 + 1 + 53, entries.size(), "扫描范围内的后台入口总数变了");
    }

    @Test
    void 三类两两不相交() throws IOException {
        Set<String> gated = new TreeSet<>();
        Set<String> core = new TreeSet<>();
        Set<String> pending = new TreeSet<>();
        for (Entry entry : scanEntries(backendRoot())) {
            switch (classify(entry)) {
                case GATED -> gated.add(entry.key());
                case CORE -> core.add(entry.key());
                case PENDING -> pending.add(entry.key());
                default -> {
                    // 由主断言负责报错
                }
            }
        }
        assertTrue(disjoint(gated, CORE_ENTRIES), "已接闸与核心白名单重叠：" + overlap(gated, CORE_ENTRIES));
        assertTrue(disjoint(gated, PENDING_ENTRIES), "已接闸与待接闸重叠：" + overlap(gated, PENDING_ENTRIES));
        assertTrue(disjoint(CORE_ENTRIES, PENDING_ENTRIES), "核心白名单与待接闸重叠：" + overlap(CORE_ENTRIES, PENDING_ENTRIES));
        assertEquals(GATED_ENTRIES, gated, "扫描出的已接闸入口与本单登记的 16 条不一致");
        assertEquals(CORE_ENTRIES, core, "扫描出的核心入口与白名单不一致");
        assertEquals(PENDING_ENTRIES, pending, "扫描出的待接闸入口与名单不一致");
    }

    @Test
    void 白名单里不能有扫不到的死条目() throws IOException {
        Set<String> scanned = new LinkedHashSet<>();
        for (Entry entry : scanEntries(backendRoot())) {
            scanned.add(entry.key());
        }
        Set<String> deadCore = new TreeSet<>(CORE_ENTRIES);
        deadCore.removeAll(scanned);
        Set<String> deadPending = new TreeSet<>(PENDING_ENTRIES);
        deadPending.removeAll(scanned);
        assertTrue(deadCore.isEmpty(), "核心白名单里有扫描范围外的死条目（底座不用登记）：" + deadCore);
        assertTrue(deadPending.isEmpty(), "待接闸名单里有扫描范围外的死条目：" + deadPending);
    }

    @Test
    void 阳性对照_没登记的入口判定为未登记() {
        assertEquals(Verdict.UNREGISTERED, classify(false, null, "void run() {}", "com.smartdock.demo.Job#run"));
    }

    @Test
    void 阳性对照_登记成核心却带ModuleEntry判定为冲突() {
        String coreKey = CORE_ENTRIES.iterator().next();
        assertEquals(Verdict.CORE_WITH_ANNOTATION, classify(true, ModuleKeys.PROFILE, "moduleGate.isEnabled", coreKey));
    }

    @Test
    void 阳性对照_带ModuleEntry但方法体不碰闸判定为没接闸() {
        assertEquals(Verdict.GATED_WITHOUT_GATE_CALL, classify(true, ModuleKeys.PROFILE,
            "void run() { log.info(\"只打了注解\"); }", "com.smartdock.demo.Gated#run"));
    }

    @Test
    void 阳性对照_待接闸名单里的入口带了ModuleEntry判定为冲突() {
        String pendingKey = PENDING_ENTRIES.iterator().next();
        assertEquals(Verdict.PENDING_WITH_ANNOTATION, classify(true, ModuleKeys.BILLING, "moduleGate.isEnabled", pendingKey));
    }

    @Test
    void 接闸判据认三种写法_moduleGate_ModuleGate_openTenantIds() {
        String key = "com.smartdock.demo.Gated#run";
        assertEquals(Verdict.GATED, classify(true, ModuleKeys.PROFILE, "moduleGate.isEnabled(t, k)", key));
        assertEquals(Verdict.GATED, classify(true, ModuleKeys.PROFILE, "ModuleGate gate;", key));
        assertEquals(Verdict.GATED, classify(true, ModuleKeys.PROFILE, "openTenantIds(k)", key));
        assertEquals(Verdict.GATED_WITHOUT_GATE_CALL, classify(true, ModuleKeys.PROFILE, "nothing()", key));
    }

    // ---------------------------------------------------------------- 判定（纯函数）

    enum Verdict {
        /** 已接闸：@ModuleEntry(业务 key) + 方法体出现闸调用 */
        GATED,
        /** 核心白名单 */
        CORE,
        /** 待接闸名单 */
        PENDING,
        /** 没登记 */
        UNREGISTERED,
        /** 核心白名单里的入口却标了 @ModuleEntry */
        CORE_WITH_ANNOTATION,
        /** 待接闸名单里的入口却标了 @ModuleEntry */
        PENDING_WITH_ANNOTATION,
        /** 标了 @ModuleEntry 但方法体不碰闸（只打注解不接闸） */
        GATED_WITHOUT_GATE_CALL,
        /** @ModuleEntry 的值不在五个业务模块里 */
        UNKNOWN_MODULE_KEY
    }

    private static Verdict classify(Entry entry) {
        return classify(entry.hasModuleEntry(), entry.moduleKey(), entry.sourceText(), entry.key());
    }

    static Verdict classify(boolean hasModuleEntry, String moduleKey, String sourceText, String key) {
        if (hasModuleEntry) {
            if (moduleKey == null || !BUSINESS_KEYS.contains(moduleKey)) {
                return Verdict.UNKNOWN_MODULE_KEY;
            }
            if (CORE_ENTRIES.contains(key)) {
                return Verdict.CORE_WITH_ANNOTATION;
            }
            if (PENDING_ENTRIES.contains(key)) {
                return Verdict.PENDING_WITH_ANNOTATION;
            }
            return touchesGate(sourceText) ? Verdict.GATED : Verdict.GATED_WITHOUT_GATE_CALL;
        }
        if (CORE_ENTRIES.contains(key)) {
            return Verdict.CORE;
        }
        if (PENDING_ENTRIES.contains(key)) {
            return Verdict.PENDING;
        }
        return Verdict.UNREGISTERED;
    }

    private static boolean touchesGate(String sourceText) {
        if (sourceText == null) {
            return false;
        }
        for (String token : GATE_TOKENS) {
            if (sourceText.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static String describe(Entry entry, Verdict verdict) {
        String where = entry.key() + "（" + entry.kind() + "）";
        return switch (verdict) {
            case CORE_WITH_ANNOTATION -> where + " 在核心白名单里，却标了 @ModuleEntry —— 要么从白名单删掉，要么去掉注解";
            case PENDING_WITH_ANNOTATION -> where + " 在待接闸名单里，却标了 @ModuleEntry —— 接了闸就该从待接闸名单删掉";
            case GATED_WITHOUT_GATE_CALL -> where + " 标了 @ModuleEntry，但方法体没出现 moduleGate / ModuleGate / openTenantIds";
            case UNKNOWN_MODULE_KEY -> where + " 的 @ModuleEntry 值不在五个业务模块里";
            default -> where + " 没有任何登记";
        };
    }

    private static boolean disjoint(Collection<String> left, Collection<String> right) {
        return overlap(left, right).isEmpty();
    }

    private static Set<String> overlap(Collection<String> left, Collection<String> right) {
        Set<String> result = new TreeSet<>(left);
        result.retainAll(new TreeSet<>(right));
        return result;
    }

    // ---------------------------------------------------------------- 扫描

    /** 一条后台入口。方法入口的 sourceText = 方法体；Runner 类入口的 sourceText = 整个类体。 */
    record Entry(String key, String kind, boolean hasModuleEntry, String moduleKey, String sourceText) {
    }

    static List<Entry> scanEntries(Path backend) throws IOException {
        Map<String, Entry> found = new LinkedHashMap<>();
        for (Path file : productionSources(backend)) {
            String text = stripComments(Files.readString(file, StandardCharsets.UTF_8));
            String pkg = packageOf(text);
            if (pkg == null || SCAN_PACKAGE_PREFIXES.stream().noneMatch(pkg::startsWith)) {
                continue;
            }
            String simpleName = file.getFileName().toString().replace(".java", "");
            String className = pkg + "." + simpleName;
            collectMethodEntries(text, className, found);
            collectRunnerEntry(text, className, simpleName, found);
        }
        return new ArrayList<>(found.values());
    }

    private static void collectMethodEntries(String text, String className, Map<String, Entry> found) {
        Matcher matcher = ENTRY_ANNOTATION.matcher(text);
        while (matcher.find()) {
            int afterAnnotation = afterAnnotation(text, matcher.start());
            if (afterAnnotation < 0) {
                continue;
            }
            int paren = methodParenAfter(text, afterAnnotation);
            if (paren < 0) {
                continue;
            }
            int signatureStart = Math.max(0, paren - 200);
            Matcher nameMatcher = Pattern.compile("(\\w+)\\s*$").matcher(text.substring(signatureStart, paren));
            if (!nameMatcher.find()) {
                continue;
            }
            String methodName = nameMatcher.group(1);
            int nameStart = signatureStart + nameMatcher.start(1);
            int blockStart = annotationBlockStart(text, nameStart);
            Matcher entryMatcher = MODULE_ENTRY.matcher(text.substring(blockStart, nameStart));
            String moduleKey = null;
            boolean hasModuleEntry = false;
            if (entryMatcher.find()) {
                hasModuleEntry = true;
                moduleKey = entryMatcher.group(1) != null
                    ? entryMatcher.group(1).toLowerCase(Locale.ROOT)
                    : entryMatcher.group(2);
            }
            String key = className + "#" + methodName;
            found.putIfAbsent(key, new Entry(key, matcher.group(1), hasModuleEntry, moduleKey, methodBody(text, paren)));
        }
    }

    private static void collectRunnerEntry(String text, String className, String simpleName, Map<String, Entry> found) {
        Matcher matcher = CLASS_DECLARATION.matcher(text);
        while (matcher.find()) {
            if (!matcher.group(1).equals(simpleName)) {
                continue;
            }
            String header = matcher.group(2);
            boolean runner = header.contains("ApplicationRunner")
                || header.contains("SmartInitializingSingleton")
                || header.contains("ApplicationListener");
            if (runner) {
                String key = className + "#<runner>";
                found.putIfAbsent(key, new Entry(key, "Runner", false, null, text));
            }
            return;
        }
    }

    /** 从注解名末尾往后找方法参数左括号；中间只允许空白、其它注解与修饰符/返回类型。 */
    private static int methodParenAfter(String text, int from) {
        int cursor = from;
        while (cursor < text.length()) {
            char c = text.charAt(cursor);
            if (Character.isWhitespace(c)) {
                cursor++;
                continue;
            }
            if (c == '@') {
                cursor = afterAnnotation(text, cursor);
                if (cursor < 0) {
                    return -1;
                }
                continue;
            }
            if (c == '(') {
                return cursor;
            }
            if (c == '{' || c == '}' || c == ';' || c == '=') {
                return -1;
            }
            cursor++;
        }
        return -1;
    }

    /** 跳过 {@code @Name} / {@code @Name(args)}，返回注解结束后的位置。 */
    private static int afterAnnotation(String text, int at) {
        int cursor = at + 1;
        while (cursor < text.length()
            && (Character.isJavaIdentifierPart(text.charAt(cursor)) || text.charAt(cursor) == '.')) {
            cursor++;
        }
        int probe = cursor;
        while (probe < text.length() && Character.isWhitespace(text.charAt(probe))) {
            probe++;
        }
        if (probe < text.length() && text.charAt(probe) == '(') {
            int close = closeParen(text, probe);
            return close < 0 ? -1 : close + 1;
        }
        return cursor;
    }

    private static int closeParen(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** 方法名前面的连续注解块起点：向前跳过注解与其参数（含数组初始化的花括号），碰到上一段代码为止。 */
    private static int annotationBlockStart(String text, int nameStart) {
        int cursor = nameStart;
        while (cursor > 0) {
            int i = cursor - 1;
            while (i >= 0 && Character.isWhitespace(text.charAt(i))) {
                i--;
            }
            if (i < 0) {
                return 0;
            }
            char c = text.charAt(i);
            if (c == ';' || c == '}' || c == '{') {
                return i + 1;
            }
            if (c == ')') {
                int open = matchOpenParen(text, i);
                if (open < 0) {
                    return i + 1;
                }
                int k = open - 1;
                while (k >= 0 && Character.isJavaIdentifierPart(text.charAt(k))) {
                    k--;
                }
                if (k >= 0 && text.charAt(k) == '@') {
                    cursor = k;
                    continue;
                }
                return i + 1;
            }
            if (Character.isJavaIdentifierPart(c)) {
                int k = i;
                while (k >= 0 && Character.isJavaIdentifierPart(text.charAt(k))) {
                    k--;
                }
                if (k >= 0 && text.charAt(k) == '@') {
                    cursor = k;
                    continue;
                }
                // 修饰符 / 返回类型词：继续往前，直到注解或块边界
                cursor = k + 1;
                continue;
            }
            // '>' / ']' / ',' 等泛型或数组返回类型符号：继续往前
            cursor = i;
        }
        return 0;
    }

    /** 从右括号往回找匹配的左括号。 */
    private static int matchOpenParen(String text, int close) {
        int depth = 0;
        for (int i = close; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == ')') {
                depth++;
            } else if (c == '(') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** 方法体：参数右括号之后的第一个 {@code {} 到匹配的 {@code }}；没有方法体返回空串。 */
    private static String methodBody(String text, int paren) {
        int close = closeParen(text, paren);
        if (close < 0) {
            return "";
        }
        int bodyStart = text.indexOf('{', close);
        if (bodyStart < 0) {
            return "";
        }
        int depth = 0;
        for (int i = bodyStart; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return text.substring(bodyStart, i + 1);
                }
            }
        }
        return text.substring(bodyStart);
    }

    private static String packageOf(String text) {
        Matcher matcher = PACKAGE_DECLARATION.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    /** 去掉块注释与行注释；字符串里的 // 会一起被切掉，但只影响正文判断，不影响入口识别。 */
    private static String stripComments(String text) {
        return text.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("(?m)//.*$", " ");
    }

    private static List<Path> productionSources(Path backend) throws IOException {
        List<Path> out = new ArrayList<>();
        List<Path> roots = new ArrayList<>();
        roots.add(backend.resolve("ruoyi-admin"));
        collectModuleRoots(backend.resolve("ruoyi-modules"), roots);
        collectModuleRoots(backend.resolve("ruoyi-common"), roots);
        for (Path root : roots) {
            Path sources = root.resolve("src/main/java");
            if (!Files.isDirectory(sources)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(sources)) {
                walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .forEach(out::add);
            }
        }
        return out;
    }

    private static void collectModuleRoots(Path aggregator, List<Path> roots) throws IOException {
        if (!Files.isDirectory(aggregator)) {
            return;
        }
        try (Stream<Path> children = Files.list(aggregator)) {
            children.filter(Files::isDirectory)
                .filter(dir -> Files.isRegularFile(dir.resolve("pom.xml")))
                .forEach(roots::add);
        }
    }

    private static Path backendRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ruoyi-modules")) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根目录（从 " + Paths.get("").toAbsolutePath()
            + " 向上没看到 ruoyi-modules/pom.xml）");
    }
}

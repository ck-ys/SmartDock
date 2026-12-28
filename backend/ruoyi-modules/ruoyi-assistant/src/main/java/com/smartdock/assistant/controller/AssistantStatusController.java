package com.smartdock.assistant.controller;

import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.aibilling.service.BillingGate;

import io.swagger.v3.oas.annotations.tags.Tag;
import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.smartdock.assistant.domain.model.AssistantConfig;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.query.AssistantStatusContextService;
import com.smartdock.assistant.service.AssistantSkillVisibilityService;
import com.smartdock.assistant.support.PlatformAdminResolver;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.vo.WorkspaceAdminInfoVo;
import com.smartdock.assistant.engine.workspace.WorkspaceJanitor;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.engine.workspace.WorkspaceUsage;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import com.smartdock.assistant.engine.tools.WebSearchTools;
import com.smartdock.assistant.engine.core.DocumentSkillCatalog;
import com.smartdock.assistant.engine.core.ToolRegistry;
import com.smartdock.assistant.engine.core.ToolScenePolicy;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeGate;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.shared.deployment.domain.OwnerOnly;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 助手租户状态/配置端点（批G G1，spec §18）。
 *
 * <p>GET /assistant/status：悬浮球条件加载的数据源（enabled+modelConfigured+degraded
 * 三态 + 限额/剩余回合——原型 §10.1 统计面板与欢迎引导今日概况的后端数据源之一）。</p>
 */
@Tag(name = "助手租户配置", description = "租户三态感知 + 租户配置读/写")
@RestController
@RequestMapping("/assistant")
@RequiredArgsConstructor
@Slf4j
public class AssistantStatusController extends BaseController {

    private final AssistantConfigService configService;
    private final AssistantDailyQuota dailyQuota;
    /** 平台转向 §3.4.5：计费模块闸——关着时状态页给缺省值（额度不生效）并下发 billingEnabled=false */
    private final BillingGate billingGate;
    /** 7C-1：会话与消息只读（按 thread 取会话 / 最新上下文 tokens / 压缩账单 7C-2 并入） */
    private final ConversationQueryService conversationQueryService;
    private final AssistantUserQuotaService quotaService;
    /** 批3.5·题5：技能使用统计（最近用过端点数据源） */
    private final com.smartdock.assistant.service.AssistantSkillUsageService skillUsageService;
    /** 批 4 题 2 案 1：技能可见性判定统一入口（原 4 处手写复写收成一处） */
    private final AssistantSkillVisibilityService skillVisibility;
    /** 业务批3-④：联网已用次数真值源（此前占位 0） */
    private final com.smartdock.assistant.infrastructure.AssistantWebSearchQuota webSearchQuota;
    /** 业务批7 Q7：今日缓存命中率聚合 */
    private final com.smartdock.service.support.AiBillingService aiBillingService;
    /** 业务反馈批1015b Q14：搜索 key 掩码读（写走参数设置/system config 自带缓存刷新，此处零写） */
    private final org.dromara.common.core.service.ConfigService sysConfigService;
    /** 稳流② Q8②：run 终态分布（进程内累计） */
    private final com.smartdock.assistant.engine.persist.AssistantRunRecorder runRecorder;
    /** 稳流② Q8②：追问失败分类分布（进程内累计） */
    private final com.smartdock.assistant.service.AssistantFollowupService followupService;
    /** 批A-1：/config 下发压缩策略派生值（按当前默认模型窗口算，只读展示） */
    private final com.smartdock.assistant.infrastructure.AssistantModelFactory modelFactory;
    /** 批 7 · 7A（2026-11-20）：/status/context 主体（168 行搬到新根 query 包，本类只留门卫） */
    private final AssistantStatusContextService statusContextService;
    /** 写文件 Q8（2026-12-04）：/admin/workspace 的存储位置与占用（会话文件夹根） */
    private final io.agentscope.harness.agent.workspace.WorkspaceManager assistantWorkspaceManager;
    /** 平台管理员判据（账号 1 或部署 owner，与权限/菜单下发同源） */
    private final PlatformAdminResolver platformAdminResolver;

    /**
     * 批3.5·题5（2026-11-03 拍板）：当前登录人最近用过的技能（真值来自 assistant_skill_usage
     * 按人维度，倒序前 N）——工作台「能做什么」两路取数之一；无记录返回空数组，前端走技能库精选兜底。
     * 与 /skills 同权限（smartdock:assistant:use）、同租户口径；统计读侧 fail-open。
     *
     * <p>租户取「动态优先」：超管切到某租户时看的是那个租户的统计，而不是登录租户快照。</p>
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/skills/recent")
    public R<java.util.List<Map<String, Object>>> recentSkills() {
        com.smartdock.assistant.engine.tools.ToolIdentity identity = com.smartdock.assistant.engine.tools.ToolIdentity.from(
            org.dromara.common.satoken.utils.LoginHelper.getLoginUser());
        String dynamicTenantId = TenantHelper.getTenantId();
        String tenantId = dynamicTenantId != null && !dynamicTenantId.isBlank()
            ? dynamicTenantId : identity.getTenantId();
        java.util.List<Map<String, Object>> rows = skillUsageService.recentOf(
            tenantId, org.dromara.common.satoken.utils.LoginHelper.getUserId(), 8);
        java.util.List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("skillId", r.get("skillid"));
            row.put("useCount", r.get("usecount"));
            row.put("lastUsedAt", r.get("lastusedat"));
            out.add(row);
        }
        return R.ok(out);
    }

    /**
     * 能力① Q4 轻量（2026-10-20）：用户视角技能目录（perm=use——panorama 是管理端点，
     * 普通用户拉不到）。前端 SKILL_CATALOG 编译期兜底之上动态化：后端加/改技能无需发版。
     * 5b 批题7 甲（2026-10-28）：触发词透出已随自动挂载拆除——什么时候用技能由
     * 技能 description（一句话说明）喂模型判断，前端不再做关键词匹配。
     * B 批题4（2026-10-27）：目录同过工具开关矩阵（skill:<name> 行）——off/提档技能
     * 用户目录不可见，与模型侧可见集（AssistantSkillGateMiddleware）同口径同刻快照。
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/skills")
    public R<java.util.List<Map<String, Object>>> skillCatalog() {
        com.smartdock.assistant.engine.tools.ToolIdentity identity = com.smartdock.assistant.engine.tools.ToolIdentity.from(
            org.dromara.common.satoken.utils.LoginHelper.getLoginUser());
        int level = identity.getRoleLevel();
        java.util.Map<String, String> gate = configService.effective(identity.getTenantId()).toolGate();
        java.util.List<Map<String, Object>> out = new java.util.ArrayList<>();
        // Q8（2026-12-17）：文档技能带脚本、必须靠运行环境执行——运行环境未就绪一律标灰
        // 「需要运行环境」，就绪后按逐类冒烟结果（当前 4/4 通过）决定是否可用。
        boolean runtimeReady = AssistantRuntimeGate.ready();
        for (com.smartdock.assistant.engine.core.SkillAssets.CatalogSkill s : com.smartdock.assistant.engine.core.SkillAssets.catalogSkills()) {
            // 批 4 题 2 案 1：判定统一走 AssistantSkillVisibilityService（此处原为手写复写第 2 份）
            if (!skillVisibility.visible(s.id(), s.minRole(), level, gate)) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", s.id());
            row.put("generalBuiltin", BuiltinSkillCatalog.GENERAL_SKILL_IDS.contains(s.id()));
            row.put("name", s.name());
            row.put("desc", s.description());
            row.put("summary", DocumentSkillCatalog.resolveSummary(s.id(), s.summary()));
            row.put("version", resolveVersion(s.id(), s.version()));
            // 三审回修 P2（dsflash）：admin 档如实透出（旧二元映射会把 admin 压成 publisher）
            row.put("minRole", s.minRole() == 0 ? "member" : s.minRole() == 2 ? "admin" : "publisher");
            // 平台转向 Q6-1（2026-12-15）：模块未开不再隐藏，标灰并写明依赖；核心技能恒 available=true
            // Q14（2026-12-16）/ Q8（2026-12-17）：文档技能标记 + 运行环境/冒烟可用性
            boolean docSkill = DocumentSkillCatalog.isDocSkill(s.id());
            DocumentSkillCatalog.Availability docAvail =
                docSkill ? DocumentSkillCatalog.availability(s.id(), runtimeReady) : null;
            boolean available = s.available() && (docAvail == null || docAvail.available());
            String disabledReason = available ? ""
                : (s.disabledReason() != null && !s.disabledReason().isBlank()
                    ? s.disabledReason()
                    : (docAvail == null ? "" : docAvail.disabledReason()));
            row.put("available", available);
            row.put("disabledReason", disabledReason);
            row.put("moduleKey", s.moduleKey());
            row.put("docSkill", docSkill);
            row.put("hasScripts", docSkill);
            row.put("requiresRuntime", docAvail != null && docAvail.requiresRuntime());
            row.put("smokeStatus", docAvail == null ? "" : docAvail.smokeStatus());
            row.put("enabled", available);
            out.add(row);
        }
        return R.ok(out);
    }

    /** 补充工单 C1：在线行版本非空优先，否则 classpath 内置版本，都没有给 null（不编造）。 */
    private static String resolveVersion(String skillId, String onlineVersion) {
        if (onlineVersion != null && !onlineVersion.isBlank()) {
            return onlineVersion.trim();
        }
        return BuiltinSkillCatalog.readClasspathSkill(
                AssistantStatusController.class.getClassLoader(), skillId)
            .map(BuiltinSkillCatalog.BuiltinSkillMeta::version)
            .orElse(null);
    }

    /**
     * 技能加载失败条数（2026-11-10 Q3=乙）：技能库读到了，但其中有 N 条数据坏掉被跳过。
     *
     * <p>为什么不塞进 {@code /skills} 的返回体：那个端点的契约是「技能数组」，改成对象会让
     * 所有消费方跟着改。这里单开一个端点，前端并行拉，列表结构零改动。</p>
     *
     * <p>权限与目录同（{@code smartdock:assistant:use}）：目录看不见的人也不需要知道有几条坏数据。</p>
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/skills/failures")
    public R<Map<String, Object>> skillFailures() {
        com.smartdock.assistant.engine.tools.ToolIdentity identity = com.smartdock.assistant.engine.tools.ToolIdentity.from(
            org.dromara.common.satoken.utils.LoginHelper.getLoginUser());
        String dynamicTenantId = TenantHelper.getTenantId();
        String tenantId = dynamicTenantId != null && !dynamicTenantId.isBlank()
            ? dynamicTenantId : identity.getTenantId();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("failed", com.smartdock.assistant.engine.core.DatabaseSkillRepository.failedCount(tenantId));
        return R.ok(out);
    }

    /**
     * 稳流② Q8②（2026-10-20）：助手运行健康（管理页「运行健康」卡数据源）。
     * 两张分布表=进程内累计（重启归零，since=本次启动时刻）——追问哑火/看门狗误判
     * 高危样本（心跳=0 且静默大的 run）从这先看出趋势，需要持久化再落表（观察期后决定）。
     */
    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/admin/health")
    public R<Map<String, Object>> assistantHealth() {
        String tenantId = LoginHelper.getTenantId();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("since", java.time.LocalDateTime.ofInstant(
            java.time.Instant.ofEpochMilli(java.lang.management.ManagementFactory.getRuntimeMXBean().getStartTime()),
            java.time.ZoneId.of("Asia/Shanghai")).toString());
        // glm53 审查 P2-2：两张分布按登录租户过滤（池满丢弃类全局桶随 followup 侧合并下发）
        out.put("runOutcomes", runRecorder.terminalOutcomeSnapshot(tenantId));
        out.put("followupOutcomes", followupService.followupOutcomeSnapshot(tenantId));
        return R.ok(out);
    }

    /** 租户三态感知（perm=smartdock:assistant:use；批B B2：带 threadId 时附 contextTokens=
     *  该会话最新 assistant 消息的 total_tokens（末次模型调用 input+cached+output），
     *  前端合并环的上下文占用分子；无会话/未落库/估算缺真值=null=环空态）。
     *  业务批7：billingMode=credits 时附积分三本账快照 + 今日缓存命中率（Q7）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/status")
    public R<Map<String, Object>> status(@RequestParam(required = false) String threadId) {
        String tenantId = LoginHelper.getTenantId();
        Long userId = LoginHelper.getUserId();
        // 计费模块关着 = 限额明确旁路（plan §3.4.4）：状态页必须让前端能显示
        // 「计费已关闭：用量照记，不扣费，限额不生效」，而不是继续报一套不生效的额度
        boolean billingOpen = billingGate.isOpen(tenantId);
        AssistantConfigService.EffectiveConfig cfg = configService.effective(tenantId);
        // 业务批7 Q1：计费感知限额——订阅租户回合=UNLIMITED_ROUNDS、联网=套餐档位
        AssistantUserQuotaService.BillingAwareLimits limits =
            quotaService.billingAwareLimits(tenantId, userId);
        Map<String, Object> out = new LinkedHashMap<>();
        // 快刀批 Q6：助手称呼（租户可改，读侧两级默认合并后必有值）——前端 nameState 全局态数据源
        out.put("name", cfg.assistantName());
        out.put("enabled", cfg.enabled());
        // F2 多审回修：探测三态透传——助手整体关着=false；开着时 true/false/null（null=查询失败，前端归 unknown）
        Boolean modelConfigured = cfg.enabled() ? configService.modelConfigured(tenantId) : Boolean.FALSE;
        out.put("modelConfigured", modelConfigured);
        out.put("degraded", configService.degraded());
        out.put("billingEnabled", billingOpen);
        out.put("billingMode", limits.creditsMode() ? "credits" : "wallet");
        // glm53 P2-3 回修：积分三本账快照字段全删——前端实际数据源=my-summary（有完整
        // windowCap/Used/tankBalance），此处字段零消费纯属死数据；billingMode 保留（前端消费）。
        // 计费关 → 额度不生效：回合上限按「不限」下发，日预算缺省 0
        int roundLimit = billingOpen ? limits.roundLimit() : AssistantUserQuotaService.UNLIMITED_ROUNDS;
        out.put("dailyRoundLimitPerUser", roundLimit);
        out.put("dailyBudgetAmount", billingOpen ? cfg.dailyBudgetAmount() : BigDecimal.ZERO);
        // 二站④ AU-53：记忆页按此判断空态（开=拉真数据，关=引导文案）
        out.put("memoryEnabled", "1".equals(cfg.memoryEnabled()));
        long used = dailyQuota.turnsUsed(tenantId, userId);
        out.put("turnsUsedToday", used);
        out.put("remainingTurnsToday", Math.max(0, roundLimit - used));
        // 业务批3-③(#16)：禁用用户前端显示横幅/提示
        // 业务批3-④(#17)：联网已用/上限真值（Redis 计数 + 三层合成上限），前端状态弹窗联网行
        out.put("quotaDisabled", limits.disabled());
        out.put("websearchUsedToday", webSearchQuota.searchesUsed(tenantId, userId));
        out.put("websearchLimit", limits.websearchLimit());
        // 2026-12-19 搜索增强（WP-C）：每回合 8 / 每会话 40 / 10 分钟缓存复用常量 + 本会话已用
        // （按 threadId 取会话键；键含 userId 天然只读到本人自己的计数；其他旧字段保持不变）
        out.put("websearchTurnLimit", AssistantWebSearchQuota.TURN_LIMIT);
        out.put("websearchSessionLimit", AssistantWebSearchQuota.SESSION_LIMIT);
        out.put("websearchCacheMinutes", AssistantWebSearchQuota.CACHE_TTL_SECONDS / 60);
        out.put("websearchSessionUsed", threadId == null || threadId.isBlank()
            ? 0L : webSearchQuota.sessionUsed(tenantId, userId, threadId));
        // 额度三级管控批（2026-11-26 / Q8=3）：个人今日积分额度 + 上限是哪来的。
        // 只在积分模式下发（钱包模式没这个概念，下发会让状态卡凭空多一行）；
        // creditLimitSource 供前端写「个人设置 / 企业默认 / 套餐建议值 / 平台兜底」
        if (billingOpen && limits.creditsMode()) {
            AssistantUserQuotaService.CreditLimit cl =
                quotaService.creditLimit(tenantId, userId);
            out.put("creditLimit", cl.value());
            out.put("creditLimitSource", cl.source());
            long creditUsed = dailyQuota.creditsUsedToday(tenantId, userId);
            // 读不到账本（-1）就下发 null——前端显示「--」，不能把「查不到」说成「花了 0」
            out.put("creditsUsedToday", creditUsed < 0 ? null : creditUsed);
            if (cl.value() > 0 && creditUsed >= 0) {
                out.put("creditsRemainingToday", Math.max(0, cl.value() - creditUsed));
            }
        }
        out.put("contextTokens", contextTokensOf(tenantId, userId, threadId));
        // 批A 二审回修：本会话生效模型（用户 pin > 助手默认）的自动压缩触发线——
        // 前端水位三值以后端真值为准（自选关/默认行被裁出白名单时本地复算会偏差）
        try {
            com.smartdock.domain.AiConfig eff = modelFactory.resolveConfigWithUserChoice(tenantId, threadId);
            out.put("compactionTriggerTokens", com.smartdock.assistant.engine.core.AssistantCompactionPolicy
                .deriveTriggerTokens(eff.getContextWindow(), eff.getMaxTokens()));
        } catch (Exception e) {
            // 模型未配置/解析失败：不下发，前端按 20 万兜底本地复算
        }
        // Q9（2026-10-15 拍板A·ZCode 同构）：本会话缓存命中（运行时逐回合累计，只含主链
        // 真实回传；换会话即重置、重启重新累计）。前端状态卡显示口径=本会话；
        // cacheHitRateToday 保留为管理/排错参考（含 Q1 脏数据护栏）。
        // 归属校验（三席审查 P2）：与 contextTokensOf 同款先查会话行，threadId 属本人
        // 才返回聚合——防拿他人/他租户 threadId 读走会话指标；非本人时前端显示「刚开了头」
        if (threadId != null && !threadId.isBlank()) {
            try {
                AssistantConversation conv =
                    conversationQueryService.conversationByThread(tenantId, threadId);
                if (conv != null && userId.equals(conv.getUserId())) {
                    com.smartdock.assistant.engine.core.AssistantCacheHitHolder.Aggregate agg =
                        com.smartdock.assistant.engine.core.AssistantCacheHitHolder.aggregate(threadId);
                    out.put("sessionCacheHitRate", agg.ratePct());
                    out.put("sessionCacheHitRequests", agg.requests());
                    // 题2 案1（2026-11-12）：压缩账单——最近一次成功压缩前后 token/时刻＋累计
                    // 次数；前端状态卡按 atMs 是否落在当前回合内决定「本轮压缩」高亮行。
                    // 三审回修：按 conversation_id 查（已索引；thread_id 无索引前缀扫）
                    ConversationQueryService.CompactionBill bill =
                        conversationQueryService.compactionBill(tenantId, conv.getId());
                    if (bill.count() > 0) {
                        out.put("compactionBeforeTokens", bill.beforeTokens());
                        out.put("compactionAfterTokens", bill.afterTokens());
                        out.put("compactionAtMs", bill.atMs());
                        out.put("compactionCount", bill.count());
                    }
                }
            } catch (Exception e) {
                // 会话行查询失败按无数据处理，不影响状态接口其余字段
            }
        }
        // 业务批7 Q7：今日缓存命中率（LiteLLM 口径；估算行/侧车调用排除，样本<3 为 null）
        Map<String, Object> cacheHit = aiBillingService.assistantCacheHitToday(tenantId, userId);
        out.put("cacheHitRateToday", cacheHit.get("rate"));
        out.put("cacheHitSamples", cacheHit.get("samples"));
        return R.ok(out);
    }

    /**
     * 批 A Q6（2026-11-14）：本会话上下文构成——七段字符占比（估算，0 段不下发；MCP 段本版不下发）+ 总量/窗口（真值）。
     * 权限与归属校验同 /status（threadId 属本人才聚合）。MCP 段首版不下发：
     * 工具 schema 需活连接 listTools，状态接口不做网络调用（板上「0 桶不出现」口径天然允许）。
     * 2026-11-15 Q6 框架板（Q2=七段+记忆单列 / Q3=只报字符）：拆出「记忆」段、口径改为字符数，
     * pct = 该段字符 ÷ 全部段字符之和；method 名随 VO 下发供脚注展示。
     *
     * <p><b>批 7 · 7A（2026-11-20）</b>：主体搬到 {@link com.smartdock.assistant.query.AssistantStatusContextService}
     * （168 行 → 门卫 10 行）；本端点只做参数校验与转发，归属降级（0 桶 200）在 service 内，
     * 出参结构与 URL 一个字段不改。legacy 目录/会话依赖经 domain gateway 收口（规则 8）。</p>
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/status/context")
    public R<com.smartdock.assistant.domain.vo.ContextBreakdownVo> statusContext(@RequestParam String threadId) {
        // 2026-11-15 三审席1 P2-6：与隔壁 /status、会话列表同源取「动态优先」租户——
        // 超管切租户后对话建在动态租户下，用登录快照会恒 0 行（叠加「0 桶」空返回=永远看不到构成）
        String tenantId = TenantHelper.getTenantId();
        Long userId = LoginHelper.getUserId();
        if (threadId == null || threadId.isBlank()) {
            throw new ServiceException("threadId 不能为空");
        }
        return R.ok(statusContextService.build(tenantId, userId, threadId));
    }

    /** 批B B2：threadId → 本会话最新 assistant 消息末次调用 tokens（无会话/无值返回 null）。
     *  B1 修：取「最新 tokens 非空行」——truncated/中断行恒空，取最新行会被空值遮蔽 */
    private Long contextTokensOf(String tenantId, Long userId, String threadId) {
        if (threadId == null || threadId.isBlank()) {
            return null;
        }
        try {
            AssistantConversation conv =
                conversationQueryService.conversationByThread(tenantId, threadId);
            if (conv == null) {
                return null;
            }
            return conversationQueryService.latestContextTokens(tenantId, userId, conv.getId());
        } catch (Exception e) {
            return null;
        }
    }

    /** 管理页统计头（ZCode 对齐 Q4 批C）：全租户会话/消息/动作/反馈计数 + 本月费用（perm=config 同源） */
    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/admin/stats")
    public R<com.smartdock.assistant.domain.vo.AssistantAdminStatsVo> adminStats() {
        return R.ok(configService.adminStats(LoginHelper.getTenantId()));
    }

    /**
     * 管理页「会话文件」页签（写文件 Q8，2026-12-04）：存储位置 / 保留期限 / 容量上限 / 留底份数 /
     * 当前占用。数字全部现算（占用来自 WorkspaceJanitor 真扫盘，不写死）。
     *
     * <p>租户管理员只看得到本租户的占用、拿不到服务器路径；超级管理员才看全量与路径。
     * 租户口径和同页 {@code /admin/stats}、{@code /config} <b>不是</b>同一个：那两个按登录租户算
     * （{@code LoginHelper.getTenantId()}），这里按动态租户算（{@link #tenantId()}，跟会话文件的读 / 写 / 清理走）。
     * 非超管两种读法是同一个租户，页面上对得上；要不要统一成一种，待定（第二轮多审 glm54 记录项，只记账不改）。</p>
     */
    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/admin/workspace")
    public R<WorkspaceAdminInfoVo> workspaceInfo() {
        Path base = assistantWorkspaceManager.getWorkspace().toAbsolutePath().normalize();
        boolean all = superAdmin();
        WorkspaceUsage usage = new WorkspaceJanitor(base).usage(all ? null : tenantId());
        WorkspaceAdminInfoVo out = new WorkspaceAdminInfoVo();
        out.setBasePath(all ? base.toString() : null);
        out.setRetentionDays(WorkspaceJanitor.RETENTION_MILLIS / (24L * 60 * 60 * 1000));
        out.setSessionQuotaMb(WorkspaceStore.DEFAULT_SESSION_LIMIT / (1024 * 1024));
        out.setUserQuotaMb(WorkspaceStore.DEFAULT_USER_LIMIT / (1024 * 1024));
        out.setBackupVersions(WorkspaceStore.MAX_BACKUPS);
        out.setUsedBytes(usage.totalBytes());
        out.setSessionDirs(usage.sessionDirs());
        out.setOldestAccessedAt(usage.oldestMillis());
        return R.ok(out);
    }

    /** 是不是超级管理员（测试覆写） */
    protected boolean superAdmin() {
        return platformAdminResolver.isPlatformAdmin(LoginHelper.getUserId());
    }

    // ---------------------------------------------------------------- 工具面按场景裁剪（R4-1）

    /** tool-scene 一行的展示形状：名字、中文名、给不给、不给的一句 why（给的不带 why，前端只渲染不自己编） */
    public record ToolSceneRow(String name, String displayName, String category,
                               boolean given, String why) {
    }

    /** tool-scene 回包：该场景的 given / hidden / why ＋ 现成的行（given ∪ hidden = 全量 23 项，不掉工具） */
    public record ToolSceneVo(String scene, String title, List<String> given, List<String> hidden,
                              List<String> why, List<ToolSceneRow> rows) {
    }

    /**
     * 工具面按场景裁剪的静态视图（运行环境与文档工具链板 R4-1，2026-12-08）：
     * 管理页「工具面（按场景裁剪）」卡的数据源。判定本体在 {@link ToolScenePolicy}（纯函数），
     * 这里只按档位喂「满配事实」（全部工具都在册的口径：runtimeReady=true、租户三开关全开），
     * given 由全量名册减 hidden 得出。chat=纯聊天 / files=手头有文件 / script=要跑脚本。
     */
    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/admin/tool-scene")
    public R<ToolSceneVo> toolScene(@RequestParam("scene") String scene) {
        ToolScenePolicy.SceneFacts facts = switch (scene == null ? "" : scene) {
            case ToolScenePolicy.SCENE_FILES ->
                new ToolScenePolicy.SceneFacts(true, 2, true, true, true, true, false, false);
            case ToolScenePolicy.SCENE_SCRIPT ->
                new ToolScenePolicy.SceneFacts(true, 2, true, true, true, true, true, false);
            // 未知值按纯聊天处理（页面默认档），不报错
            default -> new ToolScenePolicy.SceneFacts(false, 0, true, true, true, true, false, false);
        };
        String key = switch (scene == null ? "" : scene) {
            case ToolScenePolicy.SCENE_FILES -> ToolScenePolicy.SCENE_FILES;
            case ToolScenePolicy.SCENE_SCRIPT -> ToolScenePolicy.SCENE_SCRIPT;
            default -> ToolScenePolicy.SCENE_CHAT;
        };
        ToolScenePolicy.Scene decided = ToolScenePolicy.decide(facts);
        Set<String> all = ToolRegistry.allToolNames();
        List<String> given = new ArrayList<>();
        for (String name : all) {
            if (!decided.hidden().contains(name)) {
                given.add(name);
            }
        }
        // why 按工具名配对（why 行以「name：」开头）；租户未开的补充说明不占行
        Map<String, String> whyByName = new LinkedHashMap<>();
        for (String line : decided.why()) {
            int at = line.indexOf('：');
            if (at > 0) {
                whyByName.put(line.substring(0, at), line);
            }
        }
        List<ToolSceneRow> rows = new ArrayList<>();
        for (String name : all) {
            ToolRegistry.ToolMeta meta = ToolRegistry.TOOL_META.get(name);
            boolean isGiven = !decided.hidden().contains(name);
            rows.add(new ToolSceneRow(name,
                meta == null ? name : meta.displayName(),
                meta == null ? "" : meta.category(),
                isGiven,
                isGiven ? "" : whyByName.getOrDefault(name, "")));
        }
        return R.ok(new ToolSceneVo(key, decided.title(), given, List.copyOf(decided.hidden()),
            decided.why(), rows));
    }

    /**
     * 会话文件夹按哪个租户算占用（测试覆写）。用动态租户，与会话文件的读 / 写 / 清理同一个口径：
     * 超管切到某个租户后，这里看到的占用就是那个租户的（design-decisions #19）。
     */
    protected String tenantId() {
        return TenantHelper.getTenantId();
    }

    /** 租户配置读（perm=smartdock:assistant:config；effective=两级默认合并结果，row=覆盖行原文；
     *  compaction=批A-1 压缩策略派生值——触发线按当前默认模型窗口自动算，管理页只读展示） */
    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/config")
    public R<Map<String, Object>> config() {
        String tenantId = LoginHelper.getTenantId();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("effective", configService.effective(tenantId));
        out.put("row", configService.raw(tenantId));
        Map<String, Object> compaction = new LinkedHashMap<>();
        Integer window = null;
        Integer maxOutput = null;
        try {
            com.smartdock.domain.AiConfig def = modelFactory.resolveConfig(tenantId);
            window = def.getContextWindow();
            maxOutput = def.getMaxTokens();
        } catch (Exception e) {
            // 未配置模型/解析失败：派生值按兜底窗口给出，derived=false 供前端提示
            org.slf4j.LoggerFactory.getLogger(AssistantStatusController.class)
                .debug("[Compaction] 默认模型解析失败, 压缩策略按兜底窗口展示 tenant={}: {}", tenantId, e.getMessage());
        }
        // 二审 P2：derived=true 必须意味着「按模型表实算」——窗口缺失时走了 20 万兜底，
        // 前端按 false 提示「未解析到模型」，不能谎报实算
        boolean derived = window != null && window > 0;
        compaction.put("derived", derived);
        compaction.put("contextWindow",
            com.smartdock.assistant.engine.core.AssistantCompactionPolicy.effectiveContextWindow(window));
        compaction.put("triggerTokens",
            com.smartdock.assistant.engine.core.AssistantCompactionPolicy.deriveTriggerTokens(window, maxOutput));
        compaction.put("keepMessages", com.smartdock.assistant.engine.core.AssistantCompactionPolicy.KEEP_MESSAGES);
        out.put("compaction", compaction);
        return R.ok(out);
    }

    /** 租户配置写（upsert；超管写任意租户须走跨租户端点=P2 登记项）；铁律#21：PUT→POST /config/edit（2026-10-16 批17 Q4，前端已同步） */
    @OwnerOnly
    @SaCheckPermission("smartdock:assistant:config")
    @Log(title = "AI助手-租户配置", businessType = BusinessType.UPDATE)
    @PostMapping("/config/edit")
    public R<Void> updateConfig(@RequestBody AssistantConfig body) {
        body.setTenantId(LoginHelper.getTenantId());
        configService.update(body);
        return R.ok();
    }

    /**
     * 联网搜索配置读（perm=config，管理页卡片数据源）。
     *
     * <p>N3 拍板（2026-10-23）：只认本租户自己的 key，平台兜底已删。安全口径不变：密钥只出
     * 掩码（前 6 后 4），明文永不出后端。</p>
     */
    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/admin/websearch")
    public R<Map<String, Object>> websearchInfo() {
        // 超管切租户后读面也要看被切换到的租户（TenantHelper 动态优先）
        String tenantId = TenantHelper.getTenantId();
        String key = callInTenant(tenantId, () -> sysConfigService.getConfigValue(WebSearchTools.CONFIG_KEY));
        String trim = key == null ? "" : key.trim();
        boolean usable = WebSearchTools.isUsableKey(trim);
        // 短 key 前后段会重叠导致掩码形同虚设：不足 16 位只回 ****
        String mask = usable
            ? (trim.length() < 16 ? "****" : trim.substring(0, 6) + "****" + trim.substring(trim.length() - 4))
            : "";
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("configured", usable);
        out.put("maskedKey", mask);
        out.put("placeholderHint", trim.isEmpty() ? "本租户未配置" : usable ? "" : "已配置但为占位/停用值（off/disabled 或非 sk- 前缀）");
        out.put("configKey", WebSearchTools.CONFIG_KEY);
        return R.ok(out);
    }

    /**
     * 搜索连通测试（perm=config）。body.key 可选——带值=先验新钥匙再替换（推荐流程），
     * 不带=用本租户当前生效 key（与真实调用同一解析，平台兜底已删）。
     * 打一次 count=1 的真请求量延迟；任何异常返回 ok=false + 人话原因，不抛 500。
     */
    @SaCheckPermission("smartdock:assistant:config")
    @PostMapping("/admin/websearch/test")
    public R<Map<String, Object>> websearchTest(@RequestBody(required = false) Map<String, String> body) {
        String tenantId = TenantHelper.getTenantId();
        String candidate = body == null ? null : body.get("key");
        String key = candidate != null && !candidate.isBlank() ? candidate.trim() : null;
        if (key == null) {
            String saved = callInTenant(tenantId,
                () -> sysConfigService.getConfigValue(WebSearchTools.CONFIG_KEY));
            key = saved == null ? "" : saved.trim();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (!WebSearchTools.isUsableKey(key)) {
            out.put("ok", false);
            out.put("message", "本租户还没有可用的搜索密钥，请先配置");
            return R.ok(out);
        }
        long start = System.currentTimeMillis();
        try {
            java.net.http.HttpClient client = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(5)).build();
            String reqBody = "{\"query\":\"connectivity test\",\"count\":1}";
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create("https://api.bocha.cn/v1/web-search"))
                .timeout(java.time.Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(reqBody)).build();
            java.net.http.HttpResponse<String> resp = client.send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
            long latency = System.currentTimeMillis() - start;
            if (resp.statusCode() == 200) {
                out.put("ok", true);
                out.put("latencyMs", latency);
                out.put("message", "连通正常（" + latency + " ms）");
            } else {
                out.put("ok", false);
                out.put("message", switch (resp.statusCode()) {
                    case 401 -> "密钥无效（401）：请核对博查后台的 key";
                    case 403 -> "无权限（403）：key 可能已停用或套餐到期";
                    case 429 -> "触发限流（429）：稍后再试";
                    default -> "上游返回 " + resp.statusCode();
                });
            }
        } catch (Exception e) {
            out.put("ok", false);
            out.put("message", "请求失败：" + e.getMessage());
        }
        return R.ok(out);
    }

    /**
     * 在指定租户上下文内执行并恢复原动态租户。
     *
     * <p>不能直接套 {@link TenantHelper#dynamic}：其 finally 的 clearDynamic 在登录线程上会
     * 连超管「切换单位」的持久态一起删（仓内 TenantScopes 同款口径）。</p>
     */
    private <T> T callInTenant(String tenantId, java.util.function.Supplier<T> body) {
        if (org.dromara.common.core.utils.StringUtils.isBlank(tenantId)) {
            return body.get();
        }
        String prevDynamic = TenantHelper.getDynamic();
        try {
            return TenantHelper.dynamic(tenantId, body);
        } finally {
            if (org.dromara.common.core.utils.StringUtils.isNotBlank(prevDynamic)) {
                TenantHelper.setDynamic(prevDynamic, true);
            }
        }
    }
}
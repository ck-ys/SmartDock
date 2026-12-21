package com.smartdock.assistant.service;

import com.baomidou.lock.annotation.Lock4j;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.domain.model.AssistantMemoryConsolidationBatch;
import com.smartdock.assistant.domain.vo.AssistantMemoryConsolidationVo;
import com.smartdock.assistant.engine.core.AssistantMemoryAutoLimits;
import com.smartdock.assistant.engine.security.AssistantPiiModelDecorator;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.infrastructure.AssistantMemoryAutoQuota;
import com.smartdock.assistant.infrastructure.AssistantModelFactory;
import com.smartdock.assistant.infrastructure.BillingModelDecorator;
import com.smartdock.assistant.mapper.AssistantMemoryConsolidationBatchMapper;
import com.smartdock.assistant.support.AssistantMemoryCards;
import com.smartdock.assistant.support.AssistantMemoryConsolidationPrompt;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules.AbsorbedItem;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules.ArchivedItem;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules.Changes;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules.GoneItem;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules.MergeChange;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules.Plan;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules.RuleDedupGroup;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules.TextFields;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules.ValidatedMerge;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules.ValidatedPlan;
import com.smartdock.assistant.support.AssistantMemoryFacts;
import com.smartdock.assistant.support.AssistantPiiFilter;
import com.smartdock.domain.AiConfig;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.AiBillingService;
import com.smartdock.service.support.TenantWalletService;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.ConfigService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 记忆自动整理服务（P3-2，2026-12-20）：整理执行 / 应用 / 丢弃 / 还原 / 列表。
 *
 * <p><b>整理执行链路</b>（{@link #consolidate}，同一人同一时刻只许一个在跑：{@code @Lock4j} 用户级锁 +
 * 部分唯一索引 {@code uk_asst_mem_consol_planned}）：读生效快照 → 免费规则去重（纯函数，不改库）→
 * 剩余 &lt; 2 条 / 今日额度到量 / 租户日预算闸拦下 → 不建行不调模型，只打结构化日志 →
 * 建 PLANNED 行 → 占一次模型额度（失败 → DISCARDED）→ 一次结构化模型调用给出计划（解析失败重试一次，
 * 每次真实调用如实记 model_calls）→ 纯函数校验（逐条丢弃非法项）→ 按租户模式落结果：
 * PREVIEW 只存「改了什么」、记忆表一行不改；AUTO 在一个事务里执行并收口 APPLIED。
 * 任何异常都把未收口的 PLANNED 行标 FAILED（{@code finally} 兜底），绝不留 PLANNED 行。</p>
 *
 * <p><b>应用 / 还原</b>：只许本人的批次（SQL 显式 tenant_id + user_id + id）；应用前按当前行重新校验
 * （快照后被改过的、撞同主题唯一索引的组跳过并写进结果）；还原把保留条文字写回整理前 + 重算主题键、
 * 被并入 / 被归档 / 去重被替代的恢复为 ACTIVE，撞同主题的那一条留作 ARCHIVED 并把批次标 PARTIAL。</p>
 *
 * <p><b>不变量</b>：preview 模式对 assistant_memory 表零写入；模型调用前先过租户日预算闸（不扣额度）；
 * 每次真实模型调用才计一次额度（先占后调，占不到就不调）；长事务绝不包模型调用
 * （auto 模式的事务只包落库那一段）。</p>
 */
@Slf4j
@Service
public class AssistantMemoryConsolidationService {

    /** 模型输出上限（token，不强制关思考） */
    static final int MAX_OUTPUT_TOKENS = 1500;
    /** 模型调用超时 */
    static final Duration MODEL_TIMEOUT = Duration.ofSeconds(60);
    /** 列表最近批次数 */
    static final int LIST_LIMIT = 20;
    /** 解析失败重试提示（只追加一次） */
    static final String PARSE_RETRY_REMINDER =
        "\n\n上一次输出不是合法的 JSON。请只输出 JSON 对象，不要任何解释文字或代码围栏。";

    /** 一次整理 / 应用 / 丢弃 / 还原的结果：ok=false 时 message 是人类可读失败原因 */
    public record ActionResult(boolean ok, String message) {
        public static ActionResult ok(String message) {
            return new ActionResult(true, message);
        }

        public static ActionResult fail(String message) {
            return new ActionResult(false, message);
        }
    }

    /** 模型调用口（生产 = 带 PII 脱敏与计费链的侧车模型；纯单测注入假执行器） */
    @FunctionalInterface
    interface ModelCaller {
        String call(String tenantId, Long userId, String systemPrompt, String userPrompt) throws Exception;
    }

    /** 一次落库执行的结果（应用 / 自动应用共用）：实际生效改动 + 跳过原因 */
    private record Outcome(int mergedGroups, int archivedCount, int ruleDedupCount, Changes changes,
                           List<String> skipped) {
    }

    private final AssistantMemoryConsolidationBatchMapper batchMapper;
    private final AssistantMemoryService memoryService;
    private final AssistantConfigService configService;
    private final AssistantModelFactory modelFactory;
    private final AssistantPiiFilter piiFilter;
    private final AiBillingService aiBillingService;
    private final TenantWalletService tenantWalletService;
    private final IAiModelPriceService modelPriceService;
    private final AssistantCostLedger costLedger;
    private final IAiCreditService creditService;
    private final AssistantMemoryAutoQuota quota;
    private final ConfigService sysConfigService;
    private final AssistantDailyQuota dailyQuota;
    private final AssistantUserQuotaService quotaService;
    private final PlatformTransactionManager transactionManager;
    private final TransactionTemplate transactionTemplate;
    private final int dailyLimit;
    private ModelCaller modelCaller;

    public AssistantMemoryConsolidationService(AssistantMemoryConsolidationBatchMapper batchMapper,
                                               AssistantMemoryService memoryService,
                                               AssistantConfigService configService,
                                               AssistantModelFactory modelFactory,
                                               AssistantPiiFilter piiFilter,
                                               AiBillingService aiBillingService,
                                               TenantWalletService tenantWalletService,
                                               IAiModelPriceService modelPriceService,
                                               AssistantCostLedger costLedger,
                                               IAiCreditService creditService,
                                               AssistantMemoryAutoQuota quota,
                                               ConfigService sysConfigService,
                                               AssistantDailyQuota dailyQuota,
                                               AssistantUserQuotaService quotaService,
                                               PlatformTransactionManager transactionManager,
                                               @Value("${assistant.memory.auto.daily-limit:60}") int dailyLimit) {
        this.batchMapper = batchMapper;
        this.memoryService = memoryService;
        this.configService = configService;
        this.modelFactory = modelFactory;
        this.piiFilter = piiFilter;
        this.aiBillingService = aiBillingService;
        this.tenantWalletService = tenantWalletService;
        this.modelPriceService = modelPriceService;
        this.costLedger = costLedger;
        this.creditService = creditService;
        this.quota = quota;
        this.sysConfigService = sysConfigService;
        this.dailyQuota = dailyQuota;
        this.quotaService = quotaService;
        this.transactionManager = transactionManager;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.dailyLimit = dailyLimit;
        this.modelCaller = this::callModel;
    }

    /** 纯单测注入假执行器 */
    void setModelCallerForTest(ModelCaller caller) {
        this.modelCaller = caller;
    }

    // ---------------------------------------------------------------- 整理执行

    /**
     * 整理本人的生效记忆（{@code reason} = COUNT_40 / DAILY_5）。同一人同一时刻只许一个在跑：
     * 拿不到用户级锁直接抛 {@code LockFailureException}（job 只跳过该人，不阻塞其它人）。
     */
    @Lock4j(name = "assistant-memory-consolidate-user", keys = {"#tenantId + ':' + #userId"}, acquireTimeout = 0)
    public void consolidate(String tenantId, Long userId, String reason) {
        if (tenantId == null || tenantId.isBlank() || userId == null) {
            return;
        }
        Date now = new Date();
        List<AssistantMemory> active = memoryService.listForUser(tenantId, userId);
        List<AssistantMemory> snapshot = new ArrayList<>();
        if (active != null) {
            for (AssistantMemory m : active) {
                if (m != null && m.getId() != null) {
                    snapshot.add(m);
                }
            }
        }
        int snapshotCount = snapshot.size();

        // 免费规则去重（纯函数：不改数据库，等应用/自动应用时和合并一起在一个事务里做）
        List<RuleDedupGroup> dedupGroups = AssistantMemoryConsolidationRules.dedupByContent(snapshot);
        Set<Long> goneIds = new HashSet<>();
        for (RuleDedupGroup g : dedupGroups) {
            for (GoneItem item : safe(g.gone())) {
                goneIds.add(item.id());
            }
        }
        List<AssistantMemory> remaining = new ArrayList<>();
        for (AssistantMemory m : snapshot) {
            if (!goneIds.contains(m.getId())) {
                remaining.add(m);
            }
        }
        int ruleDedupTotal = goneIds.size();
        if (remaining.size() < 2) {
            log.info("[MemoryConsolidate] skip reason=NOT_ENOUGH tenant={} user={} active={} remaining={} trigger={}",
                tenantId, userId, snapshotCount, remaining.size(), reason);
            return;
        }

        AssistantConfigService.EffectiveConfig cfg = configService.effective(tenantId);
        String mode = cfg != null && AssistantConfigService.MEMORY_CONSOLIDATE_AUTO.equals(cfg.memoryConsolidateMode())
            ? AssistantMemoryConsolidationRules.MODE_AUTO : AssistantMemoryConsolidationRules.MODE_PREVIEW;

        if (quota == null) {
            log.warn("[MemoryConsolidate] skip reason=QUOTA_UNAVAILABLE tenant={} user={}", tenantId, userId);
            return;
        }
        int limit = AssistantMemoryAutoLimits.read(sysConfigService, tenantId, dailyLimit);
        if (quota.usedToday(tenantId, userId) >= limit) {
            log.info("[MemoryConsolidate] skip reason=QUOTA tenant={} user={} limit={}", tenantId, userId, limit);
            return;
        }
        if (!budgetAllows(tenantId, userId)) {
            log.info("[MemoryConsolidate] skip reason=BUDGET_GATE tenant={} user={}", tenantId, userId);
            return;
        }

        AssistantMemoryConsolidationBatch batch = new AssistantMemoryConsolidationBatch();
        batch.setId(IdWorker.getId());
        batch.setTenantId(tenantId);
        batch.setUserId(userId);
        batch.setTriggerReason(reason);
        batch.setMode(mode);
        batch.setStatus(AssistantMemoryConsolidationRules.ST_PLANNED);
        batch.setSnapshotCount(snapshotCount);
        batch.setMergedGroups(0);
        batch.setArchivedCount(0);
        batch.setRuleDedupCount(0);
        batch.setModelCalls(0);
        batch.setCreateBy(userId);
        batch.setCreateTime(now);
        batch.setUpdateBy(userId);
        batch.setUpdateTime(now);
        batch.setDelFlag("0");
        if (batchMapper.insertPlanned(batch) == 0) {
            log.info("[MemoryConsolidate] skip reason=PLANNED_EXISTS tenant={} user={}", tenantId, userId);
            return;
        }
        if (!quota.tryAcquire(tenantId, userId, limit)) {
            batchMapper.abortPlanned(batch.getId(), tenantId, userId, AssistantMemoryConsolidationRules.ST_DISCARDED,
                null, 0, new Date());
            log.info("[MemoryConsolidate] skip reason=QUOTA_RACE tenant={} user={} limit={}", tenantId, userId, limit);
            return;
        }

        int modelCalls = 0;
        try {
            String userPrompt = buildUserPrompt(tenantId, remaining);
            Plan plan = null;
            String raw = null;
            for (int attempt = 0; attempt < 2; attempt++) {
                modelCalls++;
                String promptToSend = attempt == 0 ? userPrompt : userPrompt + PARSE_RETRY_REMINDER;
                raw = modelCaller.call(tenantId, userId, AssistantMemoryConsolidationPrompt.text(), promptToSend);
                plan = AssistantMemoryConsolidationRules.parsePlan(raw);
                if (plan.parsed()) {
                    break;
                }
                log.warn("[MemoryConsolidate] 解析失败 attempt={} tenant={} user={} rawLen={}",
                    attempt + 1, tenantId, userId, raw == null ? 0 : raw.length());
            }
            if (plan == null || !plan.parsed()) {
                batchMapper.abortPlanned(batch.getId(), tenantId, userId, AssistantMemoryConsolidationRules.ST_FAILED,
                    null, modelCalls, new Date());
                log.warn("[MemoryConsolidate] FAILED reason=PARSE_FAILED tenant={} user={} modelCalls={}",
                    tenantId, userId, modelCalls);
                return;
            }
            ValidatedPlan vp = AssistantMemoryConsolidationRules.validatePlan(plan, remaining, piiFilter, tenantId);
            Map<Long, AssistantMemory> byId = new HashMap<>();
            for (AssistantMemory m : remaining) {
                byId.put(m.getId(), m);
            }
            Changes planned = buildPlannedChanges(vp, dedupGroups, byId, ruleDedupTotal);
            String planJson = raw;
            String changesJson = AssistantMemoryConsolidationRules.toChangesJson(planned);
            if (AssistantMemoryConsolidationRules.MODE_PREVIEW.equals(mode)) {
                int updated = batchMapper.finishPlanning(batch.getId(), tenantId, userId,
                    AssistantMemoryConsolidationRules.ST_PREVIEW, planJson, changesJson,
                    vp.merges().size(), vp.archivedIds().size(), ruleDedupTotal, modelCalls, null, new Date());
                if (updated == 0) {
                    throw new IllegalStateException("整理批次已不是计划中状态");
                }
                log.info("[MemoryConsolidate] PREVIEW tenant={} user={} merges={} archived={} dedup={} dropped={} modelCalls={}",
                    tenantId, userId, vp.merges().size(), vp.archivedIds().size(), ruleDedupTotal,
                    vp.dropped().size(), modelCalls);
                return;
            }
            final int calls = modelCalls;
            Outcome outcome = transactionTemplate.execute(status -> {
                Outcome out = executeChanges(tenantId, userId, planned, now);
                int updated = batchMapper.finishPlanning(batch.getId(), tenantId, userId,
                    AssistantMemoryConsolidationRules.ST_APPLIED, planJson,
                    AssistantMemoryConsolidationRules.toChangesJson(out.changes()),
                    out.mergedGroups(), out.archivedCount(), out.ruleDedupCount(), calls, now, new Date());
                if (updated == 0) {
                    throw new IllegalStateException("整理批次已不是计划中状态");
                }
                return out;
            });
            if (outcome == null) {
                throw new IllegalStateException("整理事务未返回结果");
            }
            memoryService.invalidateDigestCache(tenantId, userId);
            log.info("[MemoryConsolidate] APPLIED tenant={} user={} merged={} archived={} dedup={} skipped={} modelCalls={}",
                tenantId, userId, outcome.mergedGroups(), outcome.archivedCount(), outcome.ruleDedupCount(),
                outcome.skipped().size(), modelCalls);
        } catch (Exception e) {
            log.warn("[MemoryConsolidate] FAILED tenant={} user={} reason=EXCEPTION modelCalls={}: {}",
                tenantId, userId, modelCalls, safeMsg(e));
            try {
                batchMapper.abortPlanned(batch.getId(), tenantId, userId, AssistantMemoryConsolidationRules.ST_FAILED,
                    null, modelCalls, new Date());
            } catch (Exception ex) {
                log.warn("[MemoryConsolidate] 收口 FAILED 异常 tenant={} user={}: {}", tenantId, userId, safeMsg(ex));
            }
        } finally {
            try {
                AssistantMemoryConsolidationBatch cur = batchMapper.selectOwn(tenantId, userId, batch.getId());
                if (cur != null && AssistantMemoryConsolidationRules.ST_PLANNED.equals(cur.getStatus())) {
                    batchMapper.abortPlanned(batch.getId(), tenantId, userId,
                        AssistantMemoryConsolidationRules.ST_FAILED, null, modelCalls, new Date());
                }
            } catch (Exception ex) {
                log.warn("[MemoryConsolidate] 兜底清 PLANNED 异常 tenant={} user={}: {}", tenantId, userId, safeMsg(ex));
            }
        }
    }

    /**
     * 租户日预算闸（照 {@code AssistantMemoryAutoService#budgetAllows}）：抛 ServiceException = 拦下
     * （不调模型、不扣额度）；读取本身异常 = 放行并告警；未注入依赖（纯单测）= 放行。
     */
    private boolean budgetAllows(String tenantId, Long userId) {
        if (dailyQuota == null || quotaService == null || configService == null) {
            return true;
        }
        try {
            AssistantUserQuotaService.BillingAwareLimits limits =
                quotaService.billingAwareLimits(tenantId, userId);
            if (AssistantUserQuotaService.dailyBudgetApplies(limits)) {
                dailyQuota.checkBudget(tenantId, configService.effective(tenantId).dailyBudgetAmount());
            }
            return true;
        } catch (ServiceException be) {
            log.info("[MemoryConsolidate] 预算闸拦下(不调用模型) tenant={} user={}: {}", tenantId, userId, be.getMessage());
            return false;
        } catch (Exception e) {
            log.warn("[MemoryConsolidate] 预算闸读取异常, 本次放行 tenant={} user={}: {}", tenantId, userId, e.getMessage());
            return true;
        }
    }

    // ---------------------------------------------------------------- 应用 / 丢弃 / 还原

    /** 应用本人 PREVIEW 批次：一个事务里执行规则去重 / 合并 / 归档，成功收口 APPLIED */
    @Transactional(rollbackFor = Exception.class)
    public ActionResult apply(String tenantId, Long userId, Long batchId) {
        AssistantMemoryConsolidationBatch batch = batchMapper.selectOwn(tenantId, userId, batchId);
        if (batch == null) {
            return ActionResult.fail("该整理批次不存在或不属于你");
        }
        String status = batch.getStatus();
        if (!AssistantMemoryConsolidationRules.ST_PREVIEW.equals(status)) {
            if (AssistantMemoryConsolidationRules.ST_APPLIED.equals(status)
                || AssistantMemoryConsolidationRules.ST_PARTIAL.equals(status)) {
                return ActionResult.fail("该整理批次已经应用过了");
            }
            if (AssistantMemoryConsolidationRules.ST_RESTORED.equals(status)) {
                return ActionResult.fail("该整理批次已经还原过了");
            }
            if (AssistantMemoryConsolidationRules.ST_DISCARDED.equals(status)) {
                return ActionResult.fail("该整理批次已经丢弃过了");
            }
            return ActionResult.fail("该整理批次还没有可应用的结果");
        }
        Changes planned = AssistantMemoryConsolidationRules.parseChanges(batch.getChangesJson());
        if (planned == null) {
            return ActionResult.fail("该整理批次没有可应用的改动");
        }
        Date now = new Date();
        Outcome outcome = executeChanges(tenantId, userId, planned, now);
        int updated = batchMapper.markApplied(batchId, tenantId, userId,
            AssistantMemoryConsolidationRules.toChangesJson(outcome.changes()),
            outcome.mergedGroups(), outcome.archivedCount(), outcome.ruleDedupCount(),
            batch.getModelCalls() == null ? 0 : batch.getModelCalls(), now, now);
        if (updated == 0) {
            throw new IllegalStateException("整理批次状态已变化，请刷新后重试");
        }
        memoryService.invalidateDigestCache(tenantId, userId);
        String message = "已应用：" + AssistantMemoryConsolidationRules.summaryText(
            outcome.mergedGroups(), outcome.archivedCount(), outcome.ruleDedupCount());
        if (!outcome.skipped().isEmpty()) {
            message = message + "；跳过：" + String.join("；", outcome.skipped());
        }
        log.info("[MemoryConsolidate] 应用 tenant={} user={} batch={} merged={} archived={} dedup={} skipped={}",
            tenantId, userId, batchId, outcome.mergedGroups(), outcome.archivedCount(), outcome.ruleDedupCount(),
            outcome.skipped().size());
        return ActionResult.ok(message);
    }

    /** 丢弃本人 PREVIEW 批次：只改批次状态，记忆表一行不改 */
    @Transactional(rollbackFor = Exception.class)
    public ActionResult discard(String tenantId, Long userId, Long batchId) {
        AssistantMemoryConsolidationBatch batch = batchMapper.selectOwn(tenantId, userId, batchId);
        if (batch == null) {
            return ActionResult.fail("该整理批次不存在或不属于你");
        }
        String status = batch.getStatus();
        if (!AssistantMemoryConsolidationRules.ST_PREVIEW.equals(status)) {
            if (AssistantMemoryConsolidationRules.ST_APPLIED.equals(status)
                || AssistantMemoryConsolidationRules.ST_PARTIAL.equals(status)) {
                return ActionResult.fail("该整理批次已经应用过了，不能丢弃");
            }
            if (AssistantMemoryConsolidationRules.ST_RESTORED.equals(status)) {
                return ActionResult.fail("该整理批次已经还原过了，不能丢弃");
            }
            if (AssistantMemoryConsolidationRules.ST_DISCARDED.equals(status)) {
                return ActionResult.fail("该整理批次已经丢弃过了");
            }
            return ActionResult.fail("该整理批次还没有可丢弃的结果");
        }
        int updated = batchMapper.markDiscarded(batchId, tenantId, userId, new Date());
        if (updated == 0) {
            throw new IllegalStateException("整理批次状态已变化，请刷新后重试");
        }
        log.info("[MemoryConsolidate] 丢弃 tenant={} user={} batch={}", tenantId, userId, batchId);
        return ActionResult.ok("已丢弃本次整理，没有改动任何记忆");
    }

    /** 还原本人 APPLIED / PARTIAL 批次：保留条写回整理前，被并/归档/去重替代的恢复 ACTIVE；撞主题的留归档标 PARTIAL */
    @Transactional(rollbackFor = Exception.class)
    public ActionResult restore(String tenantId, Long userId, Long batchId) {
        AssistantMemoryConsolidationBatch batch = batchMapper.selectOwn(tenantId, userId, batchId);
        if (batch == null) {
            return ActionResult.fail("该整理批次不存在或不属于你");
        }
        String status = batch.getStatus();
        if (AssistantMemoryConsolidationRules.ST_RESTORED.equals(status)) {
            return ActionResult.fail("已经还原过了，无法再次还原");
        }
        if (!AssistantMemoryConsolidationRules.ST_APPLIED.equals(status)
            && !AssistantMemoryConsolidationRules.ST_PARTIAL.equals(status)) {
            return ActionResult.fail("该整理批次还没有应用，无法还原");
        }
        Changes changes = AssistantMemoryConsolidationRules.parseChanges(batch.getChangesJson());
        if (changes == null) {
            changes = new Changes(List.of(), List.of(), List.of(), "");
        }
        Date now = new Date();
        Map<Long, AssistantMemory> current = loadMemories(tenantId, userId);
        int conflicts = 0;
        int topicConflicts = 0;
        List<String> notes = new ArrayList<>();

        // 1) 保留条文字还原（三态：当前=before 幂等跳过；当前=after 执行还原；其他记冲突保留编辑）
        for (MergeChange g : safe(changes.merges())) {
            if (g == null) {
                continue;
            }
            TextFields before = g.before();
            TextFields after = g.after();
            if (before == null || after == null) {
                conflicts++;
                notes.add("保留条 #" + g.keeperId() + " 快照缺少完整字段，未还原");
                continue;
            }
            AssistantMemory keeper = current.get(g.keeperId());
            if (keeper == null || !AssistantMemoryFacts.ST_ACTIVE.equals(keeper.getStatus())) {
                conflicts++;
                notes.add("保留条 #" + g.keeperId() + " 已不在生效列表，未能还原");
                continue;
            }
            TextFields cur = AssistantMemoryConsolidationRules.fieldsOf(keeper);
            if (cur.equals(before)) {
                continue;
            }
            if (!cur.equals(after)) {
                conflicts++;
                notes.add("保留条 #" + g.keeperId() + " 整理后被修改，未覆盖还原");
                continue;
            }
            String beforeContent = before.content() == null ? "" : before.content();
            int updated = batchMapper.restoreKeeperText(g.keeperId(), tenantId, userId, beforeContent,
                before.title(), before.summary(), before.why(), before.appliesWhen(),
                AssistantMemoryFacts.detectType(beforeContent), AssistantMemoryFacts.topicKeyOf(beforeContent),
                after.content(), after.title(), after.summary(), after.why(), after.appliesWhen(), now);
            if (updated == 0) {
                conflicts++;
                notes.add("保留条 #" + g.keeperId() + " 未能还原（内容在整理后又变过或同主题冲突）");
            }
        }

        // 2) 被并入 / 被归档 / 去重被替代的恢复为 ACTIVE；撞同主题的留作 ARCHIVED
        Map<Long, TextFields> targets = new LinkedHashMap<>();
        for (MergeChange g : safe(changes.merges())) {
            if (g == null) {
                continue;
            }
            for (AbsorbedItem a : safe(g.absorbed())) {
                if (a != null && a.id() != null) {
                    targets.putIfAbsent(a.id(), a.before());
                }
            }
        }
        for (ArchivedItem a : safe(changes.archived())) {
            if (a != null && a.id() != null) {
                targets.putIfAbsent(a.id(), a.before());
            }
        }
        for (RuleDedupGroup dg : safe(changes.ruleDedup())) {
            if (dg == null) {
                continue;
            }
            for (GoneItem item : safe(dg.gone())) {
                if (item != null && item.id() != null) {
                    targets.putIfAbsent(item.id(), item.before());
                }
            }
        }
        for (Map.Entry<Long, TextFields> entry : targets.entrySet()) {
            Long id = entry.getKey();
            AssistantMemory row = current.get(id);
            if (row == null) {
                continue;
            }
            String rowStatus = row.getStatus();
            if (AssistantMemoryFacts.ST_ACTIVE.equals(rowStatus)) {
                continue; // 已还原过，幂等跳过
            }
            if (!AssistantMemoryFacts.ST_SUPERSEDED.equals(rowStatus)
                && !AssistantMemoryFacts.ST_ARCHIVED.equals(rowStatus)) {
                continue;
            }
            TextFields expected = entry.getValue();
            if (expected == null) {
                conflicts++;
                notes.add("条 #" + id + " 快照缺少完整字段，未还原");
                continue;
            }
            if (!AssistantMemoryConsolidationRules.fieldsOf(row).equals(expected)) {
                conflicts++;
                notes.add("条 #" + id + " 整理后被修改，未覆盖还原");
                continue;
            }
            String topic = row.getTopicKey();
            if (topic != null && batchMapper.countActiveByTopic(tenantId, userId, topic, id) > 0) {
                int archived = batchMapper.archiveConflictOnRestore(id, tenantId, userId,
                    expected.content(), expected.title(), expected.summary(), expected.why(),
                    expected.appliesWhen(), now);
                conflicts++;
                topicConflicts++;
                notes.add("条 #" + id + " 因同主题冲突仍保留归档"
                    + (archived > 0 ? "" : "（写入未命中）"));
                continue;
            }
            int reactivated = batchMapper.reactivateMemory(id, tenantId, userId,
                expected.content(), expected.title(), expected.summary(), expected.why(),
                expected.appliesWhen(), now);
            if (reactivated == 0) {
                int archived = batchMapper.archiveConflictOnRestore(id, tenantId, userId,
                    expected.content(), expected.title(), expected.summary(), expected.why(),
                    expected.appliesWhen(), now);
                if (archived > 0) {
                    conflicts++;
                    topicConflicts++;
                    notes.add("条 #" + id + " 因同主题冲突仍保留归档");
                } else {
                    conflicts++;
                    notes.add("条 #" + id + " 未能还原（已变化）");
                }
            }
        }

        String newStatus = conflicts > 0 ? AssistantMemoryConsolidationRules.ST_PARTIAL
            : AssistantMemoryConsolidationRules.ST_RESTORED;
        int updated = batchMapper.markRestored(batchId, tenantId, userId, newStatus, now, now);
        if (updated == 0) {
            throw new IllegalStateException("整理批次状态已变化，请刷新后重试");
        }
        memoryService.invalidateDigestCache(tenantId, userId);
        log.info("[MemoryConsolidate] 还原 tenant={} user={} batch={} status={} conflicts={} notes={}",
            tenantId, userId, batchId, newStatus, conflicts, notes);
        if (conflicts == 0) {
            return ActionResult.ok("已还原本次整理");
        }
        if (conflicts == topicConflicts) {
            return ActionResult.ok("部分还原：" + conflicts + " 条因同主题冲突仍归档");
        }
        return ActionResult.ok("部分还原：" + conflicts + " 条未能完整还原：" + String.join("；", notes));
    }

    // ---------------------------------------------------------------- 列表

    /** 本人最近 20 批整理记录（新→旧；changes_json 为空的批次三组给空数组、summaryText 给空串） */
    public List<AssistantMemoryConsolidationVo> list(String tenantId, Long userId) {
        List<AssistantMemoryConsolidationVo> out = new ArrayList<>();
        List<AssistantMemoryConsolidationBatch> rows = batchMapper.listRecent(tenantId, userId, LIST_LIMIT);
        if (rows == null) {
            return out;
        }
        for (AssistantMemoryConsolidationBatch row : rows) {
            if (row != null) {
                out.add(toVo(row));
            }
        }
        return out;
    }

    private static AssistantMemoryConsolidationVo toVo(AssistantMemoryConsolidationBatch b) {
        AssistantMemoryConsolidationVo vo = new AssistantMemoryConsolidationVo();
        vo.setId(b.getId());
        vo.setTriggerReason(b.getTriggerReason());
        vo.setMode(b.getMode());
        vo.setStatus(b.getStatus());
        vo.setCreatedAt(b.getCreateTime());
        vo.setAppliedAt(b.getAppliedAt());
        vo.setRestoredAt(b.getRestoredAt());
        Changes c = AssistantMemoryConsolidationRules.parseChanges(b.getChangesJson());
        if (c == null) {
            vo.setSummaryText("");
            return vo;
        }
        vo.setSummaryText(c.summaryText() == null ? "" : c.summaryText());
        for (MergeChange m : safe(c.merges())) {
            if (m == null) {
                continue;
            }
            AssistantMemoryConsolidationVo.MergeVo mv = new AssistantMemoryConsolidationVo.MergeVo();
            mv.setKeeperId(m.keeperId());
            mv.setKeeperTitle(m.keeperTitle());
            mv.setBefore(toBeforeAfter(m.before()));
            mv.setAfter(toBeforeAfter(m.after()));
            List<AssistantMemoryConsolidationVo.AbsorbedVo> absorbed = new ArrayList<>();
            for (AbsorbedItem a : safe(m.absorbed())) {
                if (a == null) {
                    continue;
                }
                AssistantMemoryConsolidationVo.AbsorbedVo av = new AssistantMemoryConsolidationVo.AbsorbedVo();
                av.setId(a.id());
                av.setTitle(a.title());
                av.setContent(a.content());
                absorbed.add(av);
            }
            mv.setAbsorbed(absorbed);
            vo.getMerges().add(mv);
        }
        for (ArchivedItem a : safe(c.archived())) {
            if (a == null) {
                continue;
            }
            AssistantMemoryConsolidationVo.ArchivedVo av = new AssistantMemoryConsolidationVo.ArchivedVo();
            av.setId(a.id());
            av.setTitle(a.title());
            vo.getArchived().add(av);
        }
        for (RuleDedupGroup dg : safe(c.ruleDedup())) {
            if (dg == null) {
                continue;
            }
            AssistantMemoryConsolidationVo.RuleDedupVo rv = new AssistantMemoryConsolidationVo.RuleDedupVo();
            rv.setKeeperId(dg.keeperId());
            rv.setKeeperTitle(dg.keeperTitle());
            List<AssistantMemoryConsolidationVo.GoneVo> gone = new ArrayList<>();
            for (GoneItem item : safe(dg.gone())) {
                if (item == null) {
                    continue;
                }
                AssistantMemoryConsolidationVo.GoneVo gv = new AssistantMemoryConsolidationVo.GoneVo();
                gv.setId(item.id());
                gv.setContent(item.content());
                gone.add(gv);
            }
            rv.setGone(gone);
            vo.getRuleDedup().add(rv);
        }
        return vo;
    }

    private static AssistantMemoryConsolidationVo.BeforeAfter toBeforeAfter(TextFields tf) {
        AssistantMemoryConsolidationVo.BeforeAfter ba = new AssistantMemoryConsolidationVo.BeforeAfter();
        if (tf == null) {
            return ba;
        }
        ba.setTitle(tf.title());
        ba.setSummary(tf.summary());
        ba.setContent(tf.content());
        ba.setWhy(tf.why());
        ba.setAppliesWhen(tf.appliesWhen());
        return ba;
    }

    // ---------------------------------------------------------------- 落库执行

    /**
     * 按 planned 改动对当前行执行：规则去重 / 合并 / 归档。每条都带 ACTIVE + 内容 CAS 语义
     * （mapper 的 WHERE 条件）；快照之后被改过的、不在生效列表的、撞同主题的组跳过并写进
     * {@link Outcome#skipped()}。返回的 changes 只含真正生效的改动（还原按它来，不会误还原没生效的）。
     */
    private Outcome executeChanges(String tenantId, Long userId, Changes planned, Date now) {
        Map<Long, AssistantMemory> current = loadMemories(tenantId, userId);
        List<String> skipped = new ArrayList<>();
        int mergedGroups = 0;
        int archivedCount = 0;
        int ruleDedupCount = 0;
        List<MergeChange> appliedMerges = new ArrayList<>();
        List<ArchivedItem> appliedArchived = new ArrayList<>();
        List<RuleDedupGroup> appliedDedup = new ArrayList<>();

        // 1) 规则去重：被替代条 → SUPERSEDED（superseded_by = 保留条）
        for (RuleDedupGroup dg : safe(planned.ruleDedup())) {
            if (dg == null) {
                continue;
            }
            AssistantMemory keeper = current.get(dg.keeperId());
            if (keeper == null || !AssistantMemoryFacts.ST_ACTIVE.equals(keeper.getStatus())) {
                skipped.add("去重组保留条 #" + dg.keeperId() + " 已不在生效列表，整组跳过");
                continue;
            }
            if (dg.keeperBefore() == null
                || !AssistantMemoryConsolidationRules.fieldsOf(keeper).equals(dg.keeperBefore())) {
                skipped.add("去重组保留条 #" + dg.keeperId() + " 内容在整理后已变化，整组跳过");
                continue;
            }
            boolean stale = false;
            for (GoneItem item : safe(dg.gone())) {
                if (item == null) {
                    continue;
                }
                AssistantMemory row = current.get(item.id());
                if (row == null || !AssistantMemoryFacts.ST_ACTIVE.equals(row.getStatus())) {
                    skipped.add("去重条 #" + item.id() + " 已变化或不在生效列表，整组跳过");
                    stale = true;
                    break;
                }
                if (item.before() == null
                    || !AssistantMemoryConsolidationRules.fieldsOf(row).equals(item.before())) {
                    skipped.add("去重条 #" + item.id() + " 快照缺少完整字段或已变化，整组跳过");
                    stale = true;
                    break;
                }
            }
            if (stale) {
                continue;
            }
            List<GoneItem> appliedGone = new ArrayList<>();
            for (GoneItem item : safe(dg.gone())) {
                if (item == null) {
                    continue;
                }
                int n = batchMapper.supersedeMemory(item.id(), tenantId, userId, dg.keeperId(),
                    item.before().content(), item.before().title(), item.before().summary(),
                    item.before().why(), item.before().appliesWhen(), now);
                if (n == 0) {
                    throw new IllegalStateException("去重条 #" + item.id() + " 写入未命中（已变化）");
                }
                ruleDedupCount++;
                appliedGone.add(item);
            }
            if (!appliedGone.isEmpty()) {
                appliedDedup.add(new RuleDedupGroup(dg.keeperId(), dg.keeperTitle(), appliedGone,
                    dg.keeperBefore()));
            }
        }

        // 2) 合并：保留条写入合并后文字 + 被并入条 → SUPERSEDED（整组原子：任一 CAS 未命中抛异常回滚整批）
        for (MergeChange g : safe(planned.merges())) {
            if (g == null) {
                continue;
            }
            long keeperId = g.keeperId();
            TextFields keeperBefore = g.before();
            AssistantMemory keeper = current.get(keeperId);
            if (keeper == null || !AssistantMemoryFacts.ST_ACTIVE.equals(keeper.getStatus())) {
                skipped.add("合并组 " + keeperId + "：保留条 " + keeperId + " 不在生效列表");
                continue;
            }
            if (keeperBefore == null) {
                skipped.add("合并组 " + keeperId + "：保留条 " + keeperId + " 快照缺少完整字段");
                continue;
            }
            if (!AssistantMemoryConsolidationRules.fieldsOf(keeper).equals(keeperBefore)) {
                skipped.add("合并组 " + keeperId + "：保留条内容在整理后已变化");
                continue;
            }
            boolean stale = false;
            for (AbsorbedItem a : safe(g.absorbed())) {
                if (a == null) {
                    continue;
                }
                AssistantMemory row = current.get(a.id());
                if (row == null || !AssistantMemoryFacts.ST_ACTIVE.equals(row.getStatus())) {
                    skipped.add("合并组 " + keeperId + "：被并入条 " + a.id() + " 已变化或不在生效列表");
                    stale = true;
                    break;
                }
                if (a.before() == null) {
                    skipped.add("合并组 " + keeperId + "：被并入条 " + a.id() + " 快照缺少完整字段");
                    stale = true;
                    break;
                }
                if (!AssistantMemoryConsolidationRules.fieldsOf(row).equals(a.before())) {
                    skipped.add("合并组 " + keeperId + "：被并入条 " + a.id() + " 已变化或不在生效列表");
                    stale = true;
                    break;
                }
            }
            if (stale) {
                continue;
            }
            TextFields after = g.after() == null ? new TextFields(null, null, null, null, null) : g.after();
            if (after.content() == null || after.content().isBlank()) {
                skipped.add("合并组 " + keeperId + "：合并后正文为空");
                continue;
            }
            String topicKey = AssistantMemoryFacts.topicKeyOf(after.content());
            if (topicKey != null && batchMapper.countActiveByTopic(tenantId, userId, topicKey, keeperId) > 0) {
                skipped.add("合并组 " + keeperId + "：合并后的主题与另一条生效记忆同主题，跳过");
                continue;
            }
            int n = batchMapper.mergeKeeperText(keeperId, tenantId, userId, after.content(), after.title(),
                after.summary(), after.why(), after.appliesWhen(),
                AssistantMemoryFacts.detectType(after.content()), topicKey,
                keeperBefore.content(), keeperBefore.title(), keeperBefore.summary(),
                keeperBefore.why(), keeperBefore.appliesWhen(), now);
            if (n == 0) {
                throw new IllegalStateException("合并组 " + keeperId + "：保留条写入未命中（内容已变化或同主题冲突）");
            }
            List<AbsorbedItem> absorbedApplied = new ArrayList<>();
            for (AbsorbedItem a : safe(g.absorbed())) {
                if (a == null) {
                    continue;
                }
                int s = batchMapper.supersedeMemory(a.id(), tenantId, userId, keeperId,
                    a.before().content(), a.before().title(), a.before().summary(),
                    a.before().why(), a.before().appliesWhen(), now);
                if (s == 0) {
                    throw new IllegalStateException("合并组 " + keeperId + "：被并入条 " + a.id() + " 写入未命中（已变化）");
                }
                absorbedApplied.add(a);
            }
            mergedGroups++;
            appliedMerges.add(new MergeChange(keeperId, g.keeperTitle(), g.before(), after, absorbedApplied));
        }

        // 3) 归档：ACTIVE → ARCHIVED（完整 5 字段 = 快照 + SQL 完整 CAS）
        for (ArchivedItem a : safe(planned.archived())) {
            if (a == null) {
                continue;
            }
            AssistantMemory row = current.get(a.id());
            if (row == null || !AssistantMemoryFacts.ST_ACTIVE.equals(row.getStatus())) {
                skipped.add("归档条 #" + a.id() + " 已变化或不在生效列表");
                continue;
            }
            if (a.before() == null) {
                skipped.add("归档条 #" + a.id() + " 快照缺少完整字段");
                continue;
            }
            if (!AssistantMemoryConsolidationRules.fieldsOf(row).equals(a.before())) {
                skipped.add("归档条 #" + a.id() + " 已变化或不在生效列表");
                continue;
            }
            int n = batchMapper.archiveMemory(a.id(), tenantId, userId,
                a.before().content(), a.before().title(), a.before().summary(),
                a.before().why(), a.before().appliesWhen(), now);
            if (n > 0) {
                archivedCount++;
                appliedArchived.add(a);
            } else {
                skipped.add("归档条 #" + a.id() + " 写入未命中（已变化）");
            }
        }

        Changes applied = new Changes(appliedMerges, appliedArchived, appliedDedup,
            AssistantMemoryConsolidationRules.summaryText(mergedGroups, archivedCount, ruleDedupCount));
        return new Outcome(mergedGroups, archivedCount, ruleDedupCount, applied, skipped);
    }

    private Map<Long, AssistantMemory> loadMemories(String tenantId, Long userId) {
        Map<Long, AssistantMemory> current = new LinkedHashMap<>();
        List<AssistantMemory> rows = batchMapper.listMemoriesOwn(tenantId, userId);
        if (rows != null) {
            for (AssistantMemory m : rows) {
                if (m != null && m.getId() != null) {
                    current.put(m.getId(), m);
                }
            }
        }
        return current;
    }

    private static Changes buildPlannedChanges(ValidatedPlan vp, List<RuleDedupGroup> dedupGroups,
                                               Map<Long, AssistantMemory> byId, int ruleDedupTotal) {
        List<MergeChange> merges = new ArrayList<>();
        for (ValidatedMerge vm : safe(vp.merges())) {
            AssistantMemory keeper = byId.get(vm.keeperId());
            if (keeper == null) {
                continue;
            }
            List<AbsorbedItem> absorbed = new ArrayList<>();
            for (Long id : vm.absorbedIds()) {
                AssistantMemory m = byId.get(id);
                if (m != null) {
                    absorbed.add(new AbsorbedItem(id, AssistantMemoryConsolidationRules.displayTitle(m),
                        m.getContent(), AssistantMemoryConsolidationRules.fieldsOf(m)));
                }
            }
            merges.add(new MergeChange(vm.keeperId(), AssistantMemoryConsolidationRules.displayTitle(keeper),
                AssistantMemoryConsolidationRules.fieldsOf(keeper),
                new TextFields(vm.title(), vm.summary(), vm.content(), vm.why(), vm.appliesWhen()), absorbed));
        }
        List<ArchivedItem> archived = new ArrayList<>();
        for (Long id : safe(vp.archivedIds())) {
            AssistantMemory m = byId.get(id);
            if (m != null) {
                archived.add(new ArchivedItem(id, AssistantMemoryConsolidationRules.displayTitle(m),
                    AssistantMemoryConsolidationRules.fieldsOf(m)));
            }
        }
        List<RuleDedupGroup> dedup = dedupGroups == null ? List.of() : dedupGroups;
        return new Changes(merges, archived, dedup,
            AssistantMemoryConsolidationRules.summaryText(merges.size(), archived.size(), ruleDedupTotal));
    }

    // ---------------------------------------------------------------- 模型与提示词

    /** 整理用提示词：每条一行 {@code #编号 标题｜摘要｜正文}；标题/摘要/正文先过 PII 脱敏，正文截 500 字 */
    private String buildUserPrompt(String tenantId, List<AssistantMemory> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("以下是当前生效的长期记忆清单（每条一行：#编号 标题｜摘要｜正文）：\n");
        for (AssistantMemory m : rows) {
            String title = AssistantMemoryCards.cleanOptional(
                AssistantMemoryConsolidationRules.displayTitle(m), AssistantMemoryCards.TITLE_MAX,
                piiFilter, tenantId);
            String summary = AssistantMemoryCards.cleanOptional(m.getSummary(),
                AssistantMemoryCards.SUMMARY_MAX, piiFilter, tenantId);
            String content = AssistantMemoryCards.cleanOptional(m.getContent(),
                AssistantMemoryConsolidationRules.PROMPT_CONTENT_MAX, piiFilter, tenantId);
            sb.append('#').append(m.getId()).append(' ')
                .append(title == null ? "" : title).append('｜')
                .append(summary == null ? "" : summary).append('｜')
                .append(content == null ? "" : content).append('\n');
        }
        return sb.toString();
    }

    /**
     * 侧车模型调用（照 {@code AssistantFollowupService} 的包法）：租户默认模型链 + PII 脱敏装饰器 +
     * 计费装饰器（sceneTag {@code |sidecar:memory-consolidate}）+ 积分模式；maxTokens 1500、
     * 超时 60 秒、不强制关思考；只收正文 TextBlock。
     */
    private String callModel(String tenantId, Long userId, String systemPrompt, String userPrompt) {
        AiConfig cfg = modelFactory.resolveConfig(tenantId);
        if (cfg == null) {
            throw new IllegalStateException("租户未配置可用模型");
        }
        Model sidecar = new BillingModelDecorator(
            new AssistantPiiModelDecorator(modelFactory.buildModel(cfg, null), piiFilter, tenantId),
            cfg, userId, aiBillingService, tenantWalletService, modelPriceService, costLedger)
            .sceneTag("|sidecar:memory-consolidate")
            .creditService(creditService);
        Msg sys = Msg.builder().role(MsgRole.SYSTEM).textContent(systemPrompt).build();
        Msg user = Msg.builder().role(MsgRole.USER).textContent(userPrompt).build();
        StringBuilder buf = new StringBuilder();
        sidecar.stream(List.of(sys, user), List.<io.agentscope.core.model.ToolSchema>of(),
                GenerateOptions.builder().maxTokens(MAX_OUTPUT_TOKENS).build())
            .doOnNext(resp -> {
                if (resp.getContent() != null) {
                    resp.getContent().forEach(block -> {
                        if (block instanceof TextBlock text && text.getText() != null) {
                            buf.append(text.getText());
                        }
                    });
                }
            })
            .blockLast(MODEL_TIMEOUT);
        return buf.toString();
    }

    private static <T> List<T> safe(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static String safeMsg(Throwable e) {
        if (e == null) {
            return "未知错误";
        }
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }
}

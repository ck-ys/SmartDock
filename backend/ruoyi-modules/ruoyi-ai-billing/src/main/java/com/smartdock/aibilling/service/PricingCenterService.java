package com.smartdock.aibilling.service;

import com.baomidou.lock.annotation.Lock4j;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.aibilling.domain.bo.PricingChangeBo;
import com.smartdock.aibilling.domain.bo.PricingPendingCancelBo;
import com.smartdock.aibilling.domain.bo.PricingPlanStatusBo;
import com.smartdock.aibilling.domain.bo.PricingPublishBo;
import com.smartdock.aibilling.domain.vo.ChangeLogVo;
import com.smartdock.aibilling.domain.vo.PlanProfitVo;
import com.smartdock.aibilling.domain.vo.PriceNoteVo;
import com.smartdock.aibilling.domain.vo.PricingCenterOverviewVo;
import com.smartdock.aibilling.domain.vo.PricingChangePreviewVo;
import com.smartdock.aibilling.domain.vo.PricingChangeSaveVo;
import com.smartdock.aibilling.domain.vo.PricingPublishDiffVo;
import com.smartdock.aibilling.domain.vo.ProviderPricingVo;
import com.smartdock.aibilling.domain.vo.RecomputeResultVo;
import com.smartdock.aibilling.domain.vo.TenantPriceDiffVo;
import com.smartdock.aibilling.support.AiCreditPricing;
import com.smartdock.aibilling.support.PricingCenterMath;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiCreditPlan;
import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.domain.bo.AiCreditPlanBo;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.service.IAiCreditService;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.GlobalConstants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.SysConfig;
import org.dromara.system.domain.SysNotice;
import org.dromara.system.domain.SysOperLog;
import org.dromara.system.mapper.SysNoticeMapper;
import org.dromara.system.mapper.SysOperLogMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 定价中心服务（2026-12-30 定价中心计划 §3.2 / §4.3 / §4.5）。
 *
 * <p>编排：总览 / 预览 / 立即或预约保存 / 当前租户发布 / 取消预约 / 预约到点应用 /
 * 变更记录 / 租户价格说明 / 套餐保存与上下架包装。所有写操作先过平台管理员硬闸；
 * 配置读写与计算委托 {@link PricingConfigStore}。</p>
 *
 * <p>保存倍率/成本后逐租户重算 {@code ai_config.credit_*}：每租户独立事务
 * （PROPAGATION_REQUIRES_NEW），每条 UPDATE 显式带 {@code tenant_id = ?}，绝不跨租户公告更新；
 * 缺成本跳过并 warning，不静默清零。</p>
 *
 * @author smartdock
 */
@Service
@Slf4j
public class PricingCenterService {

    /** 指定 name 去掉 Lock4j 的类名和方法名前缀，用全局键避免 Redisson 再按租户拆锁。 */
    public static final String WRITE_LOCK = GlobalConstants.GLOBAL_REDIS_KEY + "pricing-center-write";
    public static final String OPER_TITLE = "定价中心";
    public static final String OPER_URL_PREFIX = "/pricing-center/";
    public static final String NOTICE_TITLE = "AI 模型积分价格调整";
    private static final BigDecimal YELLOW_FLOOR = new BigDecimal("0.20");
    private static final String SERVICE_METHOD = "com.smartdock.aibilling.service.PricingCenterService";

    private static final ObjectMapper MAPPER = new ObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private final PricingConfigStore store;
    private final IAiCreditService creditService;
    private final PermissionService permissionService;
    private final AiConfigMapper aiConfigMapper;
    private final SysOperLogMapper operLogMapper;
    private final SysNoticeMapper noticeMapper;
    /** 事务在锁内开始并提交。预约领取期间，基础键和各租户价格仍按原语义独立提交。 */
    private final TransactionTemplate writeTx;
    /** 调度每分钟扫一次，同一版本的预约、同一阻断状态只记一次。 */
    private final Set<String> pendingBlockedTraced = ConcurrentHashMap.newKeySet();

    public PricingCenterService(PricingConfigStore store,
                                IAiCreditService creditService,
                                PermissionService permissionService,
                                AiConfigMapper aiConfigMapper,
                                SysOperLogMapper operLogMapper,
                                SysNoticeMapper noticeMapper,
                                PlatformTransactionManager transactionManager) {
        this.store = store;
        this.creditService = creditService;
        this.permissionService = permissionService;
        this.aiConfigMapper = aiConfigMapper;
        this.operLogMapper = operLogMapper;
        this.noticeMapper = noticeMapper;
        this.writeTx = new TransactionTemplate(transactionManager);
        this.writeTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 在同一事务内执行写动作（配置键 / 套餐 / 操作日志）；异常回滚并向上抛 */
    private void inWriteTx(Runnable action) {
        writeTx.executeWithoutResult(status -> action.run());
    }

    private <T> T inWriteTx(Supplier<T> action) {
        return writeTx.execute(status -> action.get());
    }

    /* ================= 读接口 ================= */

    /** 总览（平台管理员硬闸：非平台管理员 403） */
    public PricingCenterOverviewVo overview() {
        requirePlatformAdmin();
        String tenantId = currentTenantId();
        PricingCenterOverviewVo vo = store.overview(tenantId, true);
        vo.setPlatformAdmin(true);
        List<ChangeLogVo> logs = queryChangeLogs(1);
        vo.setLastChange(logs.isEmpty() ? null : logs.get(0));
        return vo;
    }

    /** 影响预览（平台管理员硬闸） */
    public PricingChangePreviewVo preview(PricingChangeBo bo) {
        requirePlatformAdmin();
        return previewQuietly(bo, currentTenantId());
    }

    /** D10：预览计算阶段若因存量/极端数值溢出（IllegalArgumentException）转可读 400，不冒 500 */
    private PricingChangePreviewVo previewQuietly(PricingChangeBo bo, String tenantId) {
        try {
            return store.preview(bo, tenantId);
        } catch (IllegalArgumentException ex) {
            throw new ServiceException(ex.getMessage() == null ? "定价计算失败" : ex.getMessage(), 400);
        }
    }

    /** 变更记录（平台管理员硬闸；按 title/url 过滤，不混入其他操作日志） */
    public List<ChangeLogVo> changeLogs(int limit) {
        requirePlatformAdmin();
        return queryChangeLogs(limit);
    }

    /**
     * 租户侧价格说明：只返回默认 K、最低/最高生效倍率、最近调整时间/原因、倍率表与规则文案；
     * 绝不返回任何成本价、利润、订阅人数。不做平台管理员硬闸（租户管理员可见）。
     */
    public PriceNoteVo priceNote() {
        PricingConfigStore.Snapshot snap = store.snapshot();
        String tenantId = currentTenantId();
        List<AiConfig> tenantConfigs = store.listTenantConfigs(tenantId);
        List<ProviderPricingVo> providers = store.buildProviders(snap, tenantConfigs);
        PricingConfigStore.MinResult min = store.computeMin(providers, snap.defaultMultiplier());
        PriceNoteVo vo = new PriceNoteVo();
        vo.setDefaultMultiplier(snap.defaultMultiplier());
        vo.setMinEffectiveMultiplier(min.minMultiplier());
        vo.setMaxEffectiveMultiplier(min.maxMultiplier());
        List<ChangeLogVo> applied = queryAppliedLogs(5);
        if (!applied.isEmpty()) {
            ChangeLogVo latest = applied.get(0);
            vo.setLastAdjustedAt(latest.getOperTime());
            for (ChangeLogVo item : applied) {
                PriceNoteVo.Change change = new PriceNoteVo.Change();
                change.setTime(item.getOperTime());
                change.setSummary(safeSummary(item));
                vo.getRecentChanges().add(change);
            }
        }
        vo.setProviderMultipliers(store.explicitProviderMultipliers(snap));
        vo.setModelOverrides(store.explicitModelOverrides(snap));
        vo.setRules(defaultRules());
        return vo;
    }

    /* ================= 保存 / 取消 / 预约应用 ================= */

    /**
     * 保存定价变更：先校验（倍率 ≥1、成本 ≥0、原因必填、生效时间合法），再预览；
     * 在售套餐新保底 &lt; 0 → 409 列套餐；0–20% 未确认 → 409。
     * 立即：写配置键 + 清同范围 pending + 逐租户重算 + 留痕 + 站内通知；
     * 预约：写 pending 键 + 留痕（不立即重算）。
     */
    @Lock4j(name = WRITE_LOCK)
    public PricingChangeSaveVo save(PricingChangeBo bo) {
        requirePlatformAdmin();
        PricingConfigStore.ValidationResult vr = store.validate(bo, true);
        if (!vr.valid()) {
            throw new ServiceException(String.join("；", vr.errors()), 400);
        }
        PricingConfigStore.ValidatedChange vc = vr.change();
        String tenantId = currentTenantId();
        PricingChangePreviewVo preview = previewQuietly(bo, tenantId);
        if (Boolean.TRUE.equals(preview.getBlocked())) {
            throw new ServiceException(String.join("；", preview.getBlockedReasons()), 409);
        }
        if (Boolean.TRUE.equals(preview.getRequiresLowMarginConfirm())
            && !Boolean.TRUE.equals(bo.getConfirmLowMargin())) {
            throw new ServiceException("有在售套餐调整后保底利润低于 20%，请确认后再保存", 409);
        }
        String baseKey = PricingConfigStore.keyFor(vc.scope(), vc.provider(), vc.modelName());
        if (baseKey == null) {
            throw new ServiceException("无法定位变更范围对应的配置键", 400);
        }
        String pendingKey = baseKey + PricingConfigStore.PENDING_SUFFIX;
        String newValue = newValueText(vc);
        String logValue = vc.clear() ? "恢复继承" : newValue;
        PricingChangeSaveVo out = new PricingChangeSaveVo();
        out.setPreview(preview);
        if (vc.effectiveAtIso() != null) {
            String pendingRaw = PricingConfigStore.SCOPE_COST.equals(vc.scope())
                ? PricingCenterMath.formatCostPending(vc.newCost(), vc.effectiveAtIso(), vc.reason())
                : PricingCenterMath.formatPending(newValue, vc.effectiveAtIso(), vc.reason());
            // 同事务替换预约并留痕。行锁等待结束后再读基础键，日志才是实际生效值。
            inWriteTx(() -> {
                boolean overwritten = store.upsertConfig(pendingKey, pendingRaw, pendingConfigName(vc), "预约生效：" + vc.reason());
                String oldValue = currentValueForLog(store.snapshot(), vc);
                writeOperLogOrThrow(vc.scope(), vc.provider(), vc.modelName(), oldValue, logValue, vc.reason(),
                    vc.effectiveAtIso(), "SCHEDULED",
                    overwritten ? "已预约生效（覆盖原预约）" : "已预约生效",
                    "/pricing-center/save", "POST", SERVICE_METHOD + ".save", currentOperName(), null);
            });
            out.setApplied(false);
            out.setScheduled(true);
            out.setEffectiveAt(vc.effectiveAtIso());
            return out;
        }
        // D08：先删 pending 再写基础键，杜绝旧预约在保存失败/崩溃后复活覆盖新值；
        // 删 pending 与写基础键同事务，避免「pending 已删而基础键没写成」
        PricingConfigStore.Snapshot before = inWriteTx(() -> {
            SysConfig pending = store.getConfig(pendingKey);
            if (pending != null && !store.deletePending(pending)) {
                throw new ServiceException("预约已变更，请刷新后重试", 409);
            }
            return writeBase(baseKey, vc);
        });
        String oldValue = currentValueForLog(before, vc);
        RecomputeResultVo recompute = recomputeAllTenants();
        boolean recomputeFailed = recompute.getFailed() != null && recompute.getFailed() > 0;
        if (!recomputeFailed) {
            notifyTenants(noticeText(vc, before));
        }
        // D09：有租户重算失败时 applied 不得为 true，日志状态与 failed 租户如实记录；
        // 重算在配置事务之后，日志失败时配置已生效，文案必须如实说明（不能一边 500 一边说未生效）
        writeOperLogOrThrowAfterApplied(vc.scope(), vc.provider(), vc.modelName(), oldValue, logValue, vc.reason(),
            null, recomputeFailed ? "PARTIAL" : "APPLIED",
            applyResultText(recomputeFailed ? "配置已保存，部分租户未生效" : "立即生效", recompute, recomputeFailed),
            "/pricing-center/save", "POST", SERVICE_METHOD + ".save", currentOperName(), null);
        out.setApplied(!recomputeFailed);
        out.setScheduled(false);
        out.setRecompute(recompute);
        return out;
    }

    private PricingConfigStore.Snapshot writeBase(String key, PricingConfigStore.ValidatedChange change) {
        PricingConfigStore.Snapshot before = store.snapshot();
        if (change.clear()) {
            store.deleteConfig(key);
        } else {
            store.upsertConfig(key, newValueText(change), configName(change), "定价中心维护（三层倍率只取一层不相乘）");
        }
        return before;
    }

    /** 取消预约变更（删除 pending 键并留痕） */
    @Lock4j(name = WRITE_LOCK)
    public void cancelPending(PricingPendingCancelBo bo) {
        requirePlatformAdmin();
        if (bo == null) {
            throw new ServiceException("参数不能为空", 400);
        }
        String scope = PricingConfigStore.normalizeScope(bo.getScope());
        if (scope == null) {
            throw new ServiceException("不支持的变更范围", 400);
        }
        String provider = PricingConfigStore.normalizeProvider(bo.getProvider());
        String model = PricingConfigStore.trimToNull(bo.getModelName());
        String pendingKey = PricingConfigStore.pendingKeyFor(scope, provider, model);
        if (pendingKey == null) {
            throw new ServiceException("缺少厂商或模型名称", 400);
        }
        SysConfig pending = store.getConfig(pendingKey);
        String raw = pending == null ? null : PricingConfigStore.trimToNull(pending.getConfigValue());
        if (raw == null) {
            throw new ServiceException("没有待生效的预约变更", 404);
        }
        String pendingValue = raw;
        String pendingReason = null;
        try {
            if (PricingConfigStore.SCOPE_COST.equals(scope)) {
                PricingCenterMath.CostPending cp = PricingCenterMath.parseCostPending(raw);
                pendingValue = PricingCenterMath.formatCost(cp.cost());
                pendingReason = cp.reason();
            } else {
                PricingCenterMath.PendingValue pv = PricingCenterMath.parsePending(raw);
                pendingValue = PricingConfigStore.CLEAR_VALUE.equals(PricingConfigStore.trimToNull(pv.newValue()))
                    ? "恢复继承" : pv.newValue();
                pendingReason = pv.reason();
            }
        } catch (IllegalArgumentException ignored) {
            // 预约串损坏也允许取消
        }
        // 删预约键与取消留痕同事务：日志失败时预约键保留，可重试取消
        final String logPendingValue = pendingValue;
        final String logPendingReason = pendingReason;
        inWriteTx(() -> {
            if (!store.deletePending(pending)) {
                throw new ServiceException("预约已变更，请刷新后重试", 409);
            }
            writeOperLogOrThrow(scope, provider, model, logPendingValue, null, logPendingReason, null, "CANCELED",
                "已取消预约",
                "/pricing-center/pending/cancel", "POST", SERVICE_METHOD + ".cancelPending", currentOperName(), null);
        });
    }

    /**
     * 发布当前登录租户的显式积分价：confirm=false 只返回差异表；confirm=true 覆盖并留痕。
     * 只处理当前租户（不跨租户）。
     */
    @Lock4j(name = WRITE_LOCK)
    public PricingPublishDiffVo publish(PricingPublishBo bo) {
        requirePlatformAdmin();
        boolean confirm = bo != null && Boolean.TRUE.equals(bo.getConfirm());
        String tenantId = currentTenantId();
        if (tenantId.isBlank()) {
            throw new ServiceException("无法确定当前租户", 400);
        }
        return inWriteTx(() -> publishInTransaction(tenantId, confirm));
    }

    private PricingPublishDiffVo publishInTransaction(String tenantId, boolean confirm) {
        List<AiConfig> configs = store.listTenantConfigs(tenantId);
        PricingConfigStore.Snapshot snap = store.snapshot();
        List<TenantPriceDiffVo> diffs = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<AiConfig> toUpdate = new ArrayList<>();
        Map<String, PricingPublishDiffVo.MissingCostVo> missingMap = new LinkedHashMap<>();
        for (AiConfig config : configs) {
            String p = PricingConfigStore.normalizeProvider(config.getProvider());
            String m = PricingConfigStore.trimToNull(config.getModelName());
            if (p == null || m == null) {
                continue;
            }
            if (PricingConfigStore.isManualPricingOverride(config, snap, p, m)) {
                continue;
            }
            PricingConfigStore.NewPrice np;
            try {
                np = store.computeNewPrice(snap, p, m);
            } catch (IllegalArgumentException ex) {
                throw new ServiceException(ex.getMessage() == null ? "积分价计算失败" : ex.getMessage(), 400);
            }
            if (np.missing()) {
                warnings.add("模型 " + p + "/" + m + " 缺少成本价，保留原显式积分价");
                // Q3-1：缺成本且未显式标免费 → 收集清单阻断发布（同模型多行去重）
                missingMap.putIfAbsent(p + "\u0000" + m,
                    new PricingPublishDiffVo.MissingCostVo(p, m));
                continue;
            }
            TenantPriceDiffVo d = new TenantPriceDiffVo();
            d.setConfigId(config.getConfigId());
            d.setProvider(p);
            d.setModelName(m);
            d.setOldMode(AiCreditPricing.normalizeMode(config.getCreditPricingMode()));
            d.setOldInput(config.getCreditInputPerMillion());
            d.setOldCachedInput(config.getCreditCachedInputPerMillion());
            d.setOldOutput(config.getCreditOutputPerMillion());
            d.setNewMode(np.mode());
            d.setNewInput(np.input());
            d.setNewCachedInput(np.cachedInput());
            d.setNewOutput(np.output());
            boolean changed = PricingConfigStore.priceChanged(d);
            d.setChanged(changed);
            diffs.add(d);
            if (changed) {
                toUpdate.add(config);
            }
        }
        List<PricingPublishDiffVo.MissingCostVo> missingCosts = new ArrayList<>(missingMap.values());
        List<String> blockedReasons = new ArrayList<>();
        for (PricingPublishDiffVo.MissingCostVo mc : missingCosts) {
            blockedReasons.add("模型 " + mc.getProvider() + "/" + mc.getModelName()
                + " 缺少成本价且未显式标记免费");
        }
        boolean blocked = !missingCosts.isEmpty();
        PricingPublishDiffVo out = new PricingPublishDiffVo();
        out.setTenantId(tenantId);
        out.setDiffs(diffs);
        out.setWarnings(warnings);
        out.setBlocked(blocked);
        out.setBlockedReasons(blockedReasons);
        out.setMissingCosts(missingCosts);
        if (blocked && confirm) {
            // Q3-1：confirm=true 且存在缺成本未标免费模型 → 拒绝发布并列清单摘要
            throw new ServiceException(publishBlockedMessage(missingCosts), 409);
        }
        if (!confirm) {
            out.setApplied(false);
            out.setUpdated(0);
            return out;
        }
        int updated = 0;
        for (AiConfig config : toUpdate) {
            String p = PricingConfigStore.normalizeProvider(config.getProvider());
            String m = PricingConfigStore.trimToNull(config.getModelName());
            PricingConfigStore.NewPrice np = store.computeNewPrice(snap, p, m);
            int written = writeAutomaticPrice(tenantId, config, np);
            if (written == 0) {
                warnings.add(priceConflict(tenantId, config));
            }
            updated += written;
        }
        boolean complete = updated == toUpdate.size();
        out.setApplied(complete);
        out.setUpdated(updated);
        String result = "发布当前租户显式积分价，更新 " + updated + " 行";
        if (!complete) {
            result += "，冲突 " + (toUpdate.size() - updated) + " 行，请刷新后重试";
        }
        // DB-01 回修（2026-12-30 数据面审查）：publish 在事务内，日志 insert 失败若被吞会留下
        // PostgreSQL aborted 事务，COMMIT 静默回滚但接口仍报成功——这里必须让异常打断事务。
        try {
            writeOperLogStrict("PUBLISH", null, null, null, "更新 " + updated + " 个模型显式积分价",
                "手动发布当前租户显式积分价", null, complete ? "APPLIED" : "PARTIAL", result,
                "/pricing-center/publish", "POST", SERVICE_METHOD + ".publish", currentOperName(), tenantId);
        } catch (Exception ex) {
            log.error("[PricingCenter] 发布留痕失败，整笔发布回滚 err={}", ex.getMessage(), ex);
            throw new ServiceException("发布失败：写入操作日志异常，本次发布已回滚，请稍后重试", 500);
        }
        return out;
    }

    /** 预约套用结果（applied=成功应用条数，failed=保留 pending / 失败条数） */
    public record ApplyPendingResult(int applied, int failed) {
    }

    /**
     * 应用到点的 pending 键（供 scheduler 调用，@Lock4j 只挂在入口；返回成功应用条数）。
     * 失败/待确认条数见 {@link #applyPendingResult()}，不得抛 500 打断整轮。
     *
     * @return 本次成功应用的条数
     */
    @Lock4j(name = WRITE_LOCK)
    public int applyPending() {
        return applyPendingResult().applied();
    }

    /**
     * 应用到点的 pending 键并返回成功/失败计数。
     *
     * <p>D07：预览命中 blocked 或黄档（0–20% 保底利润）时保留 pending + 写一条可核对的拦截留痕
     * （status=BLOCKED / PENDING_CONFIRM，不静默生效）、计入 failed，不打断本轮其他预约；
     * 写入顺序为「写基础键（事务）→ 重算 → 删 pending 与写 APPLIED 日志（同事务）」：
     * 任一步失败 pending 都保留，下一轮调度自动重试，不会出现「预约被删、重算或留痕缺失」；
     * 重算有失败租户时不计 applied、pending 保留待重试、本轮只写 PARTIAL 日志。</p>
     */
    ApplyPendingResult applyPendingResult() {
        List<SysConfig> configs = store.listPricingConfigs();
        int applied = 0;
        int failed = 0;
        for (SysConfig row : configs) {
            String key = row == null ? null : row.getConfigKey();
            if (key == null || !key.endsWith(PricingConfigStore.PENDING_SUFFIX)
                || !PricingConfigStore.isPricingKey(key)) {
                continue;
            }
            String baseKey = key.substring(0, key.length() - PricingConfigStore.PENDING_SUFFIX.length());
            PricingConfigStore.KeyTarget target = PricingConfigStore.resolveBaseKey(baseKey);
            if (target == null) {
                continue;
            }
            String raw = PricingConfigStore.trimToNull(row.getConfigValue());
            if (raw == null) {
                continue;
            }
            try {
                PendingPayload payload = parsePendingPayload(target, raw);
                Instant at = PricingConfigStore.parseEffectiveInstant(payload.effectiveAt());
                if (at == null) {
                    throw new IllegalArgumentException("预约生效时间非法: " + payload.effectiveAt());
                }
                if (at.isAfter(Instant.now())) {
                    continue;
                }
                PricingChangeBo boForValidate = payload.toBo(target);
                PricingConfigStore.ValidationResult vr = store.validate(boForValidate, false);
                if (!vr.valid()) {
                    throw new IllegalArgumentException(String.join("；", vr.errors()));
                }
                PricingChangeBo boForPreview = payload.toBo(target);
                boForPreview.setEffectiveAt(null);
                PricingChangePreviewVo preview = store.preview(boForPreview, currentTenantId());
                if (Boolean.TRUE.equals(preview.getBlocked())) {
                    writePendingBlockedLog(target, payload, row, "BLOCKED",
                        "预约到点被阻断，已保留预约等待人工处理：" + String.join("；", preview.getBlockedReasons()));
                    failed++;
                    continue;
                }
                if (Boolean.TRUE.equals(preview.getRequiresLowMarginConfirm())) {
                    writePendingBlockedLog(target, payload, row, "PENDING_CONFIRM",
                        "预约到点命中黄档（保底利润 0–20%），已保留预约等待人工确认");
                    failed++;
                    continue;
                }
                String notice = inWriteTx(() -> applyDue(row, baseKey, vr.change()));
                if (notice == null) {
                    failed++;
                } else {
                    applied++;
                    notifyTenants(notice);
                }
            } catch (Exception ex) {
                log.error("[PricingCenter] 应用预约失败 key={} err={}", key, ex.getMessage(), ex);
                failed++;
            }
        }
        return new ApplyPendingResult(applied, failed);
    }

    /**
     * 外层事务锁住本次扫描的预约直至清理与留痕提交，分布式锁意外失效时，
     * 同范围的覆盖、取消、立即保存也必须先写这条预约，无法越过行锁抢写基础键。
     * 基础键和各租户继续独立提交，任一步失败，未清理的预约下一轮仍能重试。
     */
    private String applyDue(SysConfig pending, String baseKey, PricingConfigStore.ValidatedChange change) {
        if (!store.lockPending(pending)) {
            log.warn("[PricingCenter] 预约已取消或被替换，跳过旧版本 key={}", pending.getConfigKey());
            return null;
        }
        PricingConfigStore.Snapshot before = inWriteTx(() -> writeBase(baseKey, change));
        RecomputeResultVo recompute = recomputeAllTenants();
        boolean failed = recompute.getFailed() > 0;
        String prefix = failed ? "预约到点重算失败，预约保留待重试" : "预约到点生效";
        if (!failed && !store.deletePending(pending)) {
            // 只允许确认“旧值确已生效且已有另一份预约”，不能把未清理的旧预约记成成功。
            SysConfig current = store.getConfig(pending.getConfigKey());
            String expected = change.clear() ? null : newValueText(change);
            if (current == null || pending.getConfigId().equals(current.getConfigId())
                || !Objects.equals(expected, store.getConfigValue(baseKey))) {
                throw new ServiceException("预约清理冲突，请复核当前价格和预约", 409);
            }
            prefix += "，保留新预约";
        }
        writeOperLogOrThrow(change.scope(), change.provider(), change.modelName(), currentValueForLog(before, change),
            change.clear() ? "恢复继承" : newValueText(change), change.reason(), change.effectiveAtIso(),
            failed ? "PARTIAL" : "APPLIED", applyResultText(prefix, recompute, failed),
            "/pricing-center/apply-pending", "SCHEDULED", SERVICE_METHOD + ".applyPending", "system", null);
        return failed ? null : noticeText(change, before);
    }

    /** 预约到点被阻断/黄档时写一条可核对的留痕（同一预约同一状态只写一次，避免每分钟调度刷屏；失败只记日志） */
    private void writePendingBlockedLog(PricingConfigStore.KeyTarget target, PendingPayload payload,
                                        SysConfig pending, String status, String result) {
        String traceKey = pending.getConfigId() + "|" + status;
        if (pendingBlockedTraced.contains(traceKey)) {
            return;
        }
        boolean written = inWriteTx(() -> {
            if (!store.lockPending(pending)) {
                return false;
            }
            writeOperLogOrThrow(target.scope(), target.provider(), target.modelName(), null, pending.getConfigKey(),
                payload.reason(), payload.effectiveAt(), status, result,
                "/pricing-center/apply-pending", "SCHEDULED", SERVICE_METHOD + ".applyPending", "system", null);
            return true;
        });
        if (written) {
            pendingBlockedTraced.add(traceKey);
            log.warn("[PricingCenter] 预约保留等待人工处理 key={} result={}", pending.getConfigKey(), result);
        }
    }

    /* ================= 逐租户重算 ================= */

    /**
     * 逐租户重算 {@code ai_config.credit_*}：忽略租户拦截查所有未删除配置，按 tenant_id 分组；
     * 每租户独立 REQUIRES_NEW 事务，每条更新显式带 tenant_id；
     * 成本缺失跳过并 warning，保留原值；成本三项全 0 → FREE；正常 → TOKEN 整数积分率。
     */
    public RecomputeResultVo recomputeAllTenants() {
        // 先取待写行的版本，避免把旧成本套在并发改价后的新版本上。
        List<AiConfig> all = store.listAllConfigs();
        PricingConfigStore.Snapshot snap = store.snapshot();
        Map<String, List<AiConfig>> byTenant = new LinkedHashMap<>();
        for (AiConfig row : all) {
            if (row == null) {
                continue;
            }
            String tid = PricingConfigStore.trimToNull(row.getTenantId());
            if (tid == null) {
                continue;
            }
            byTenant.computeIfAbsent(tid, k -> new ArrayList<>()).add(row);
        }
        List<String> warnings = new ArrayList<>();
        List<String> failedTenants = new ArrayList<>();
        int updated = 0;
        int skipped = 0;
        int failed = 0;
        for (Map.Entry<String, List<AiConfig>> entry : byTenant.entrySet()) {
            String tenantId = entry.getKey();
            List<AiConfig> rows = entry.getValue();
            try {
                int[] counts = inWriteTx(() -> recomputeTenant(tenantId, rows, snap, warnings));
                if (counts != null) {
                    updated += counts[0];
                    skipped += counts[1];
                }
            } catch (Exception ex) {
                log.error("[PricingCenter] 租户 {} 积分价重算失败", tenantId, ex);
                warnings.add("租户 " + tenantId + " 重算失败：" + ex.getMessage());
                failedTenants.add(tenantId);
                skipped += rows.size();
                failed++;
            }
        }
        RecomputeResultVo result = new RecomputeResultVo();
        result.setTenants(byTenant.size());
        result.setUpdated(updated);
        result.setSkipped(skipped);
        result.setFailed(failed);
        result.setFailedTenants(failedTenants);
        result.setWarnings(warnings);
        return result;
    }

    private int[] recomputeTenant(String tenantId, List<AiConfig> rows, PricingConfigStore.Snapshot snap,
                                  List<String> warnings) {
        int updated = 0;
        int skipped = 0;
        for (AiConfig row : rows) {
            String p = PricingConfigStore.normalizeProvider(row.getProvider());
            String m = PricingConfigStore.trimToNull(row.getModelName());
            if (p == null || m == null) {
                skipped++;
                continue;
            }
            if (PricingConfigStore.isManualPricingOverride(row, snap, p, m)) {
                skipped++;
                continue;
            }
            PricingConfigStore.NewPrice np = store.computeNewPrice(snap, p, m);
            if (np.missing()) {
                warnings.add("租户 " + tenantId + " 模型 " + p + "/" + m + " 缺少成本价，已跳过（保留原积分价）");
                skipped++;
                continue;
            }
            int written = writeAutomaticPrice(tenantId, row, np);
            if (written == 0) {
                // 本租户整笔回滚，外层仅累计已提交租户的行数，预约下轮可重试。
                throw new ServiceException(priceConflict(tenantId, row), 409);
            }
            updated += written;
        }
        return new int[]{updated, skipped};
    }

    private int writeAutomaticPrice(String tenantId, AiConfig row, PricingConfigStore.NewPrice price) {
        LambdaUpdateWrapper<AiConfig> write = PricingConfigStore.priceWrite(tenantId, row,
                AiCreditPricing.MODE_FREE.equals(price.mode()))
            .eq(AiConfig::getProvider, row.getProvider())
            .eq(AiConfig::getModelName, row.getModelName())
            .eq(row.getCreditPricingMode() != null, AiConfig::getCreditPricingMode, row.getCreditPricingMode())
            .isNull(row.getCreditPricingMode() == null, AiConfig::getCreditPricingMode)
            .eq(AiCreditPricing.isExplicitFree(row.getCreditPricingMode()), AiConfig::getCreditAutoFreeVersion,
                row.getCreditPriceVersion())
            .set(AiConfig::getCreditPricingMode, price.mode())
            .set(AiConfig::getCreditInputPerMillion, price.input())
            .set(AiConfig::getCreditCachedInputPerMillion, price.cachedInput())
            .set(AiConfig::getCreditOutputPerMillion, price.output())
            .set(AiConfig::getCreditPerCall, null);
        return TenantHelper.ignore(() -> aiConfigMapper.update(null, write));
    }

    private String priceConflict(String tenantId, AiConfig row) {
        AiConfig current = TenantHelper.ignore(() -> aiConfigMapper.selectOne(new LambdaQueryWrapper<AiConfig>()
            .select(AiConfig::getConfigId)
            .eq(AiConfig::getTenantId, tenantId)
            .eq(AiConfig::getConfigId, row.getConfigId())));
        return "模型 " + row.getProvider() + "/" + row.getModelName() + " 价格写入冲突，"
            + (current == null ? "配置不存在" : "配置已变化") + "，请刷新后重试";
    }

    /* ================= 站内通知 ================= */

    /** 给每个有 ai_config 或生效订阅的租户插入一条 sys_notice（显式 tenant_id） */
    public void notifyTenants(String content) {
        Set<String> tenants = new LinkedHashSet<>();
        for (AiConfig c : store.listAllConfigs()) {
            String tid = PricingConfigStore.trimToNull(c.getTenantId());
            if (tid != null) {
                tenants.add(tid);
            }
        }
        for (AiCreditSubscription sub : store.listActiveSubscriptions()) {
            String tid = PricingConfigStore.trimToNull(sub.getTenantId());
            if (tid != null) {
                tenants.add(tid);
            }
        }
        for (String tid : tenants) {
            try {
                SysNotice notice = new SysNotice();
                notice.setNoticeId(IdWorker.getId());
                notice.setTenantId(tid);
                notice.setNoticeTitle(NOTICE_TITLE);
                notice.setNoticeType("1");
                notice.setNoticeContent(content);
                notice.setIsTop("0");
                notice.setPublishTime(new Date());
                notice.setStatus("0");
                TenantHelper.ignore(() -> noticeMapper.insert(notice));
            } catch (Exception ex) {
                log.error("[PricingCenter] 站内通知写入失败 tenant={}", tid, ex);
            }
        }
    }

    /* ================= 套餐包装 ================= */

    /** 套餐保存：先平台管理员硬闸，委托 IAiCreditService；返回后补算双利润 */
    @Lock4j(name = WRITE_LOCK)
    public PlanProfitVo savePlan(AiCreditPlanBo bo) {
        requirePlatformAdmin();
        if (bo == null) {
            throw new ServiceException("套餐参数不能为空", 400);
        }
        Long operatorId = LoginHelper.getUserId();
        // 套餐写与操作日志同事务：creditService 的 @Transactional 参与外层事务，日志失败一起回滚
        AiCreditPlan plan = inWriteTx(() -> {
            AiCreditPlan saved = creditService.savePlan(bo, operatorId);
            if (saved == null) {
                throw new ServiceException("套餐保存失败", 500);
            }
            writeOperLogOrThrow("PLAN", null, saved.getPlanCode(), null, saved.getPlanName(),
                "套餐保存：" + saved.getPlanName(), null, "APPLIED",
                "保存套餐 " + saved.getPlanCode(), "/pricing-center/plan/save", "POST",
                SERVICE_METHOD + ".savePlan", currentOperName(), null);
            return saved;
        });
        return store.evaluatePlan(plan, null, currentTenantId(), true);
    }

    /** 套餐上下架：先平台管理员硬闸；上架时校验保底利润（&lt;0 拦截，0–20% 需确认） */
    @Lock4j(name = WRITE_LOCK)
    public PlanProfitVo changePlanStatus(PricingPlanStatusBo bo) {
        requirePlatformAdmin();
        if (bo == null || bo.getId() == null) {
            throw new ServiceException("套餐编号不能为空", 400);
        }
        if (bo.getEnabled() == null) {
            throw new ServiceException("上架状态不能为空", 400);
        }
        String enabled = bo.getEnabled() ? "1" : "0";
        AiCreditPlan plan = store.findPlan(bo.getId());
        if (plan == null) {
            throw new ServiceException("套餐不存在: " + bo.getId(), 404);
        }
        if ("1".equals(enabled) && "SUBSCRIBE".equals(plan.getKind())) {
            PlanProfitVo candidate = store.evaluatePlan(plan, "1", currentTenantId(), false);
            if ("RED".equals(candidate.getProfitLevel())) {
                throw new ServiceException("套餐「" + plan.getPlanName() + "」保底利润 "
                    + percent(candidate.getFloorProfit()) + "，低于 0，不能上架", 409);
            }
            if (candidate.getFloorProfit() != null && candidate.getFloorProfit().signum() >= 0
                && candidate.getFloorProfit().compareTo(YELLOW_FLOOR) < 0
                && !Boolean.TRUE.equals(bo.getConfirmLowMargin())) {
                throw new ServiceException("套餐「" + plan.getPlanName() + "」保底利润低于 20%，请确认后再上架", 409);
            }
        }
        Long operatorId = LoginHelper.getUserId();
        inWriteTx(() -> {
            creditService.changePlanStatus(bo.getId(), enabled, operatorId, bo.getConfirmLowMargin());
            writeOperLogOrThrow("PLAN", null, plan.getPlanCode(), null, bo.getEnabled() ? "上架" : "下架",
                "套餐上下架", null, "APPLIED",
                "套餐 " + plan.getPlanCode() + (bo.getEnabled() ? " 上架" : " 下架"),
                "/pricing-center/plan/change-status", "POST",
                SERVICE_METHOD + ".changePlanStatus", currentOperName(), null);
        });
        AiCreditPlan refreshed = store.findPlan(bo.getId());
        return store.evaluatePlan(refreshed == null ? plan : refreshed, enabled, currentTenantId(), true);
    }

    /* ================= 内部：日志 / 解析 ================= */

    private List<ChangeLogVo> queryChangeLogs(int limit) {
        int n = limit <= 0 ? 20 : Math.min(limit, 100);
        List<SysOperLog> rows = TenantHelper.ignore(() -> operLogMapper.selectList(
            new QueryWrapper<SysOperLog>()
                .eq("title", OPER_TITLE)
                .likeRight("oper_url", OPER_URL_PREFIX)
                .orderByDesc("oper_time")
                .orderByDesc("oper_id")
                .last("limit " + n)));
        List<ChangeLogVo> out = new ArrayList<>();
        if (rows == null) {
            return out;
        }
        for (SysOperLog row : rows) {
            if (row != null) {
                out.add(toChangeLogVo(row));
            }
        }
        return out;
    }

    private List<ChangeLogVo> queryAppliedLogs(int limit) {
        int fetch = Math.max(limit * 4, 20);
        List<ChangeLogVo> all = queryChangeLogs(fetch);
        List<ChangeLogVo> out = new ArrayList<>();
        for (ChangeLogVo item : all) {
            // 2026-12-30 深审 P2-4 / 一致性 F-04：价格说明只认四类定价调整，套餐保存/上下架与手工发布不算调价
            if ((item.getStatus() == null || "APPLIED".equals(item.getStatus()))
                && isPricingScope(item.getScope())) {
                out.add(item);
            }
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    private static boolean isPricingScope(String scope) {
        return PricingConfigStore.SCOPE_DEFAULT.equals(scope)
            || PricingConfigStore.SCOPE_PROVIDER.equals(scope)
            || PricingConfigStore.SCOPE_MODEL.equals(scope)
            || PricingConfigStore.SCOPE_COST.equals(scope);
    }

    private ChangeLogVo toChangeLogVo(SysOperLog row) {
        ChangeLogVo vo = new ChangeLogVo();
        vo.setOperId(row.getOperId());
        vo.setOperName(row.getOperName());
        vo.setOperTime(row.getOperTime());
        String param = row.getOperParam();
        if (param != null && !param.isBlank()) {
            try {
                JsonNode node = MAPPER.readTree(param);
                vo.setScope(textOf(node, "scope"));
                vo.setProvider(textOf(node, "provider"));
                vo.setModelName(textOf(node, "modelName"));
                vo.setOldValue(textOf(node, "oldValue"));
                vo.setNewValue(textOf(node, "newValue"));
                vo.setReason(textOf(node, "reason"));
                vo.setEffectiveAt(textOf(node, "effectiveAt"));
                vo.setStatus(textOf(node, "status"));
                vo.setResult(textOf(node, "result"));
            } catch (Exception ex) {
                log.warn("[PricingCenter] 操作日志参数解析失败 operId={}: {}", row.getOperId(), ex.getMessage());
            }
        }
        vo.setSummary(summaryOf(vo));
        return vo;
    }

    private static String textOf(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    /** 人话摘要（COST 绝不带数值，可安全给租户价格说明复用） */
    private static String summaryOf(ChangeLogVo vo) {
        String scope = vo.getScope() == null ? "" : vo.getScope();
        if ("PARTIAL".equals(vo.getStatus())) {
            return display(vo.getResult());
        }
        if ("CANCELED".equals(vo.getStatus())) {
            String target = switch (scope) {
                case PricingConfigStore.SCOPE_DEFAULT -> "默认倍率";
                case PricingConfigStore.SCOPE_PROVIDER -> "厂商 " + display(vo.getProvider()) + " 倍率";
                case PricingConfigStore.SCOPE_MODEL ->
                    "模型 " + display(vo.getProvider()) + "/" + display(vo.getModelName()) + " 倍率";
                case PricingConfigStore.SCOPE_COST ->
                    "模型 " + display(vo.getProvider()) + "/" + display(vo.getModelName()) + " 成本价";
                default -> "定价变更";
            };
            return "已取消预约：" + target;
        }
        return switch (scope) {
            case PricingConfigStore.SCOPE_DEFAULT ->
                "默认倍率 " + display(vo.getOldValue()) + " → " + display(vo.getNewValue());
            case PricingConfigStore.SCOPE_PROVIDER ->
                "厂商 " + display(vo.getProvider()) + " 倍率 " + display(vo.getOldValue())
                    + " → " + display(vo.getNewValue());
            case PricingConfigStore.SCOPE_MODEL ->
                "模型 " + display(vo.getProvider()) + "/" + display(vo.getModelName())
                    + " 倍率 " + display(vo.getOldValue()) + " → " + display(vo.getNewValue());
            case PricingConfigStore.SCOPE_COST ->
                "模型 " + display(vo.getProvider()) + "/" + display(vo.getModelName()) + " 成本价更新";
            // DB-03 回修：PUBLISH 的 result 原文可能带租户 ID，客户侧只给固定摘要
            case "PUBLISH" -> "发布当前租户显式积分价";
            default -> display(vo.getResult());
        };
    }

    private static String safeSummary(ChangeLogVo vo) {
        if (PricingConfigStore.SCOPE_COST.equals(vo.getScope())) {
            return "模型 " + display(vo.getProvider()) + "/" + display(vo.getModelName()) + " 价格调整";
        }
        if ("PUBLISH".equals(vo.getScope())) {
            return "发布当前租户显式积分价";
        }
        return summaryOf(vo);
    }

    private static String display(String value) {
        if (value == null || value.isBlank()) {
            return "继承";
        }
        return value;
    }

    /**
     * 事务内写路径（预约保存 / 取消预约 / 套餐保存与上下架 / 预约套用删 pending）的操作日志严格写：
     * 失败向上抛可读 500，外层写事务整体回滚——调用方看到失败时变更没有落库。
     */
    private void writeOperLogOrThrow(String scope, String provider, String modelName, String oldValue,
                                     String newValue, String reason, String effectiveAt, String status,
                                     String result, String operUrl, String requestMethod, String method,
                                     String operatorName, String targetTenantId) {
        try {
            writeOperLogStrict(scope, provider, modelName, oldValue, newValue, reason, effectiveAt, status,
                result, operUrl, requestMethod, method, operatorName, targetTenantId);
        } catch (Exception ex) {
            log.error("[PricingCenter] 写操作日志失败，写事务将回滚 scope={} url={} err={}", scope, operUrl,
                ex.getMessage(), ex);
            throw new ServiceException("操作日志写入失败，本次操作已回滚未生效，请稍后重试", 500);
        }
    }

    /**
     * 立即保存用（配置写入事务已提交、重算也已完成，日志无法与配置同事务回滚）：
     * 失败必须如实告知「配置已保存并生效」，不能让用户以为未生效而重复提交。
     */
    private void writeOperLogOrThrowAfterApplied(String scope, String provider, String modelName, String oldValue,
                                                 String newValue, String reason, String effectiveAt, String status,
                                                 String result, String operUrl, String requestMethod, String method,
                                                 String operatorName, String targetTenantId) {
        try {
            writeOperLogStrict(scope, provider, modelName, oldValue, newValue, reason, effectiveAt, status,
                result, operUrl, requestMethod, method, operatorName, targetTenantId);
        } catch (Exception ex) {
            log.error("[PricingCenter] 立即保存后写操作日志失败 scope={} status={} url={} err={}", scope, status,
                operUrl, ex.getMessage(), ex);
            String outcome = "PARTIAL".equals(status) ? "已保存，部分租户重算失败" : "已保存并生效";
            throw new ServiceException("定价配置" + outcome + "，但操作日志写入失败、审计留痕缺失；请勿重复提交，请核对变更记录", 500);
        }
    }

    /** 与 writeOperLogOrThrow 同体，但失败向上抛；publish 事务路径必须用这个，避免吞异常导致 aborted 事务静默回滚 */
    private void writeOperLogStrict(String scope, String provider, String modelName, String oldValue, String newValue,
                                    String reason, String effectiveAt, String status, String result,
                                    String operUrl, String requestMethod, String method,
                                    String operatorName, String targetTenantId) throws Exception {
        Map<String, Object> param = new LinkedHashMap<>();
        param.put("scope", scope);
        param.put("provider", provider);
        param.put("modelName", modelName);
        param.put("oldValue", oldValue);
        param.put("newValue", newValue);
        param.put("reason", reason);
        param.put("effectiveAt", effectiveAt);
        param.put("status", status);
        param.put("result", result);
        String json = MAPPER.writeValueAsString(param);
        if (json.length() > 4000) {
            json = json.substring(0, 4000);
        }
        SysOperLog log = new SysOperLog();
        log.setOperId(IdWorker.getId());
        log.setTenantId(PricingConfigStore.PLATFORM_TENANT_ID);
        log.setTitle(OPER_TITLE);
        log.setBusinessType(2);
        log.setMethod(method);
        log.setRequestMethod(requestMethod);
        log.setOperatorType(1);
        String name = operatorName == null || operatorName.isBlank() ? "system" : operatorName;
        log.setOperName(name);
        log.setRealOperName(name);
        log.setOperUrl(operUrl);
        log.setOperParam(json);
        log.setStatus("PARTIAL".equals(status) ? 1 : 0);
        log.setOperTime(new Date());
        log.setLoginTenantId(safeLoginTenantId());
        log.setTargetTenantId(targetTenantId);
        int written = TenantHelper.ignore(() -> operLogMapper.insert(log));
        if (written != 1) {
            throw new IllegalStateException("定价操作日志未写入");
        }
    }

    /* ================= 内部：权限 / 上下文 / 值转换 ================= */

    private void requirePlatformAdmin() {
        Long userId = null;
        try {
            userId = LoginHelper.getUserId();
        } catch (Exception ignored) {
            // 无登录上下文时按非管理员处理
        }
        if (userId == null || !permissionService.isPlatformAdmin(userId)) {
            throw new ServiceException("仅平台管理员可操作定价中心", 403);
        }
    }

    private static String currentTenantId() {
        String tenantId = null;
        try {
            tenantId = TenantHelper.getTenantId();
        } catch (Exception ignored) {
            // ignore
        }
        if (tenantId == null || tenantId.isBlank()) {
            try {
                tenantId = LoginHelper.getTenantId();
            } catch (Exception ignored) {
                // ignore
            }
        }
        return tenantId == null ? "" : tenantId.trim();
    }

    private static String currentOperName() {
        try {
            String username = LoginHelper.getUsername();
            return username == null || username.isBlank() ? "system" : username;
        } catch (Exception e) {
            return "system";
        }
    }

    private static String safeLoginTenantId() {
        try {
            String t = LoginHelper.getTenantId();
            if (t != null && !t.isBlank()) {
                return t.trim();
            }
        } catch (Exception ignored) {
            // ignore
        }
        try {
            return TenantHelper.getTenantId();
        } catch (Exception e) {
            return null;
        }
    }

    private static String currentValueForLog(PricingConfigStore.Snapshot before,
                                             PricingConfigStore.ValidatedChange vc) {
        return switch (vc.scope()) {
            case PricingConfigStore.SCOPE_DEFAULT ->
                PricingConfigStore.formatMultiplierValue(before.defaultMultiplier());
            case PricingConfigStore.SCOPE_PROVIDER -> {
                BigDecimal v = before.providerMultiplier(vc.provider());
                yield v == null ? null : PricingConfigStore.formatMultiplierValue(v);
            }
            case PricingConfigStore.SCOPE_MODEL -> {
                BigDecimal v = before.modelMultiplier(vc.provider(), vc.modelName());
                yield v == null ? null : PricingConfigStore.formatMultiplierValue(v);
            }
            case PricingConfigStore.SCOPE_COST -> {
                PricingCenterMath.CostValue c = before.cost(vc.provider(), vc.modelName());
                yield c == null ? null : PricingCenterMath.formatCost(c);
            }
            default -> null;
        };
    }

    private static String newValueText(PricingConfigStore.ValidatedChange vc) {
        if (PricingConfigStore.SCOPE_COST.equals(vc.scope())) {
            return PricingCenterMath.formatCost(vc.newCost());
        }
        if (vc.clear()) {
            return PricingConfigStore.CLEAR_VALUE;
        }
        return PricingConfigStore.formatMultiplierValue(vc.newMultiplier());
    }

    private static String configName(PricingConfigStore.ValidatedChange vc) {
        return switch (vc.scope()) {
            case PricingConfigStore.SCOPE_DEFAULT -> "定价中心-默认倍率";
            case PricingConfigStore.SCOPE_PROVIDER -> "定价中心-厂商倍率-" + vc.provider();
            case PricingConfigStore.SCOPE_MODEL -> "定价中心-模型倍率-" + vc.provider() + "/" + vc.modelName();
            case PricingConfigStore.SCOPE_COST -> "定价中心-模型成本-" + vc.provider() + "/" + vc.modelName();
            default -> "定价中心";
        };
    }

    private static String pendingConfigName(PricingConfigStore.ValidatedChange vc) {
        return "定价中心-预约-" + configName(vc);
    }

    private static String percent(BigDecimal ratio) {
        if (ratio == null) {
            return "—";
        }
        return ratio.multiply(new BigDecimal("100")).setScale(1, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    /** 发布阻断摘要（含缺失清单，最多列 10 个） */
    private static String publishBlockedMessage(List<PricingPublishDiffVo.MissingCostVo> missing) {
        StringBuilder sb = new StringBuilder("发布被阻断：以下在用模型缺少成本价且未显式标记免费（共 ")
            .append(missing.size()).append(" 个）：");
        int shown = Math.min(missing.size(), 10);
        for (int i = 0; i < shown; i++) {
            if (i > 0) {
                sb.append("；");
            }
            PricingPublishDiffVo.MissingCostVo mc = missing.get(i);
            sb.append(mc.getProvider()).append("/").append(mc.getModelName());
        }
        if (missing.size() > shown) {
            sb.append(" 等");
        }
        sb.append("。请先补齐成本价或显式标记免费（成本 0）后再发布");
        return sb.toString();
    }

    /** 重算结果人话文本（D09：失败时补 failed 数量与失败租户清单） */
    private static String applyResultText(String prefix, RecomputeResultVo recompute, boolean recomputeFailed) {
        StringBuilder sb = new StringBuilder(prefix)
            .append("，重算租户 ").append(recompute.getTenants()).append(" 个，更新 ")
            .append(recompute.getUpdated()).append(" 行，跳过 ").append(recompute.getSkipped()).append(" 行");
        if (recomputeFailed) {
            List<String> tenants = recompute.getFailedTenants();
            sb.append("，失败 ").append(recompute.getFailed()).append(" 个租户");
            if (tenants != null && !tenants.isEmpty()) {
                sb.append("（").append(String.join("、", tenants)).append("）");
            }
            if (recompute.getWarnings().stream().anyMatch(warning -> warning.contains("价格写入冲突"))) {
                sb.append("，存在模型价格写入冲突");
            }
        }
        return sb.toString();
    }

    /** P2-5 回修：通知里的「当前生效倍率」按变更范围取实际生效值，不再一律用默认 K */
    private static BigDecimal noticeMultiplier(PricingConfigStore.ValidatedChange vc,
                                               PricingConfigStore.Snapshot before) {
        return switch (vc.scope()) {
            case PricingConfigStore.SCOPE_DEFAULT ->
                vc.newMultiplier() == null ? before.defaultMultiplier() : vc.newMultiplier();
            case PricingConfigStore.SCOPE_PROVIDER ->
                vc.clear() || vc.newMultiplier() == null ? before.defaultMultiplier() : vc.newMultiplier();
            case PricingConfigStore.SCOPE_MODEL -> {
                if (!vc.clear() && vc.newMultiplier() != null) {
                    yield vc.newMultiplier();
                }
                BigDecimal p = before.providerMultiplier(vc.provider());
                yield p != null ? p : before.defaultMultiplier();
            }
            default -> before.defaultMultiplier();
        };
    }

    /** 2026-12-30 深审 P2-4：COST 调价不改倍率，通知用中性文案；其余范围带实际生效倍率 */
    private static String noticeText(PricingConfigStore.ValidatedChange vc,
                                     PricingConfigStore.Snapshot before) {
        if (PricingConfigStore.SCOPE_COST.equals(vc.scope())) {
            return "平台已调整 AI 模型积分价格，详情见「套餐与加油包 → 价格说明」。";
        }
        BigDecimal defaultK = noticeMultiplier(vc, before);
        String kText = defaultK == null ? ""
            : defaultK.setScale(2, RoundingMode.HALF_UP).toPlainString();
        return "平台已调整 AI 模型积分价格，当前生效倍率 " + kText
            + "，详情见「套餐与加油包 → 价格说明」。";
    }

    private static List<String> defaultRules() {
        return List.of(
            "1 积分 = 1 分钱；积分价按平台公布倍率折算，四舍五入取整。",
            "生效倍率只取一层：模型倍率（有值）> 厂商倍率（有值）> 默认倍率，绝不相乘；留空即继承上一层。",
            "套餐折扣与倍率无关；按消费时的生效倍率扣减积分，不锁定购买时的倍率。",
            "套餐到期即停止发放套餐积分，续费后恢复；同档续费顺延。加油包自购买起 12 个月有效，"
                + "过期未用失效；没有生效套餐时冻结，续费后恢复未过期部分。"
        );
    }

    private record PendingPayload(String scope, String provider, String modelName,
                                  BigDecimal newMultiplier, PricingCenterMath.CostValue newCost,
                                  String effectiveAt, String reason) {

        PricingChangeBo toBo(PricingConfigStore.KeyTarget target) {
            PricingChangeBo bo = new PricingChangeBo();
            bo.setScope(scope);
            bo.setProvider(target.provider());
            bo.setModelName(target.modelName());
            bo.setNewMultiplier(newMultiplier);
            bo.setNewCost(PricingConfigStore.toCostVo(newCost));
            bo.setEffectiveAt(effectiveAt);
            bo.setReason(reason);
            return bo;
        }
    }

    private static PendingPayload parsePendingPayload(PricingConfigStore.KeyTarget target, String raw) {
        if (PricingConfigStore.SCOPE_COST.equals(target.scope())) {
            PricingCenterMath.CostPending cp = PricingCenterMath.parseCostPending(raw);
            return new PendingPayload(PricingConfigStore.SCOPE_COST, target.provider(), target.modelName(),
                null, cp.cost(), cp.effectiveAt(), cp.reason());
        }
        PricingCenterMath.PendingValue pv = PricingCenterMath.parsePending(raw);
        BigDecimal mult = null;
        if (!PricingConfigStore.CLEAR_VALUE.equals(PricingConfigStore.trimToNull(pv.newValue()))) {
            try {
                mult = PricingCenterMath.normalizeMultiplier(new BigDecimal(pv.newValue().trim()));
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("预约倍率非法: " + pv.newValue());
            }
        }
        return new PendingPayload(target.scope(), target.provider(), target.modelName(),
            mult, null, pv.effectiveAt(), pv.reason());
    }
}

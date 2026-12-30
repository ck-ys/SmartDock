package com.smartdock.aibilling.service;

import com.baomidou.lock.annotation.Lock4j;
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
import org.springframework.transaction.annotation.Transactional;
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
import java.util.Set;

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
    private final TransactionTemplate recomputeTx;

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
        this.recomputeTx = new TransactionTemplate(transactionManager);
        this.recomputeTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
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
        return store.preview(bo, currentTenantId());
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
    @Lock4j(keys = {"'pricing-center-write'"})
    public PricingChangeSaveVo save(PricingChangeBo bo) {
        requirePlatformAdmin();
        PricingConfigStore.ValidationResult vr = store.validate(bo, true);
        if (!vr.valid()) {
            throw new ServiceException(String.join("；", vr.errors()), 400);
        }
        PricingConfigStore.ValidatedChange vc = vr.change();
        String tenantId = currentTenantId();
        PricingChangePreviewVo preview = store.preview(bo, tenantId);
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
        PricingConfigStore.Snapshot before = store.snapshot();
        String oldValue = currentValueForLog(before, vc);
        String newValue = newValueText(vc);
        String logValue = vc.clear() ? "恢复继承" : newValue;
        PricingChangeSaveVo out = new PricingChangeSaveVo();
        out.setPreview(preview);
        if (vc.effectiveAtIso() != null) {
            String pendingRaw = PricingConfigStore.SCOPE_COST.equals(vc.scope())
                ? PricingCenterMath.formatCostPending(vc.newCost(), vc.effectiveAtIso(), vc.reason())
                : PricingCenterMath.formatPending(newValue, vc.effectiveAtIso(), vc.reason());
            boolean overwritten = PricingConfigStore.trimToNull(before.rawValue(pendingKey)) != null;
            store.upsertConfig(pendingKey, pendingRaw, pendingConfigName(vc), "预约生效：" + vc.reason());
            writeOperLog(vc.scope(), vc.provider(), vc.modelName(), oldValue, logValue, vc.reason(),
                vc.effectiveAtIso(), "SCHEDULED",
                overwritten ? "已预约生效（覆盖原预约）" : "已预约生效",
                "/pricing-center/save", "POST", SERVICE_METHOD + ".save", currentOperName(), null);
            out.setApplied(false);
            out.setScheduled(true);
            out.setEffectiveAt(vc.effectiveAtIso());
            return out;
        }
        if (vc.clear()) {
            store.deleteConfig(baseKey);
        } else {
            store.upsertConfig(baseKey, newValue, configName(vc), "定价中心维护（三层倍率只取一层不相乘）");
        }
        store.deleteConfig(pendingKey);
        RecomputeResultVo recompute = recomputeAllTenants();
        notifyTenants(noticeText(vc, before));
        writeOperLog(vc.scope(), vc.provider(), vc.modelName(), oldValue, logValue, vc.reason(), null,
            "APPLIED", "立即生效，重算租户 " + recompute.getTenants() + " 个，更新 "
                + recompute.getUpdated() + " 行，跳过 " + recompute.getSkipped() + " 行",
            "/pricing-center/save", "POST", SERVICE_METHOD + ".save", currentOperName(), null);
        out.setApplied(true);
        out.setScheduled(false);
        out.setRecompute(recompute);
        return out;
    }

    /** 取消预约变更（删除 pending 键并留痕） */
    @Lock4j(keys = {"'pricing-center-write'"})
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
        PricingConfigStore.Snapshot snap = store.snapshot();
        String raw = PricingConfigStore.trimToNull(snap.rawValue(pendingKey));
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
        store.deleteConfig(pendingKey);
        writeOperLog(scope, provider, model, pendingValue, null, pendingReason, null, "CANCELED", "已取消预约",
            "/pricing-center/pending/cancel", "POST", SERVICE_METHOD + ".cancelPending", currentOperName(), null);
    }

    /**
     * 发布当前登录租户的显式积分价：confirm=false 只返回差异表；confirm=true 覆盖并留痕。
     * 只处理当前租户（不跨租户）。
     */
    @Lock4j(keys = {"'pricing-center-write'"})
    @Transactional(rollbackFor = Exception.class)
    public PricingPublishDiffVo publish(PricingPublishBo bo) {
        requirePlatformAdmin();
        boolean confirm = bo != null && Boolean.TRUE.equals(bo.getConfirm());
        String tenantId = currentTenantId();
        if (tenantId.isBlank()) {
            throw new ServiceException("无法确定当前租户", 400);
        }
        PricingConfigStore.Snapshot snap = store.snapshot();
        List<AiConfig> configs = store.listTenantConfigs(tenantId);
        List<TenantPriceDiffVo> diffs = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<AiConfig> toUpdate = new ArrayList<>();
        for (AiConfig config : configs) {
            String p = PricingConfigStore.normalizeProvider(config.getProvider());
            String m = PricingConfigStore.trimToNull(config.getModelName());
            if (p == null || m == null) {
                continue;
            }
            // 2026-12-30 深审 P1-2：按次计费与正成本显式 FREE 是租户手工选择，重算/发布不得覆盖
            if (isManualPricingOverride(config, snap, p, m)) {
                continue;
            }
            PricingConfigStore.NewPrice np = store.computeNewPrice(snap, p, m);
            if (np.missing()) {
                warnings.add("模型 " + p + "/" + m + " 缺少成本价，保留原显式积分价");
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
        PricingPublishDiffVo out = new PricingPublishDiffVo();
        out.setTenantId(tenantId);
        out.setDiffs(diffs);
        out.setWarnings(warnings);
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
            LambdaUpdateWrapper<AiConfig> uw = new LambdaUpdateWrapper<AiConfig>()
                .eq(AiConfig::getTenantId, tenantId)
                .eq(AiConfig::getConfigId, config.getConfigId());
            applyPriceUpdate(uw, np);
            TenantHelper.ignore(() -> aiConfigMapper.update(null, uw));
            updated++;
        }
        out.setApplied(true);
        out.setUpdated(updated);
        // DB-01 回修（2026-12-30 数据面审查）：publish 在事务内，日志 insert 失败若被吞会留下
        // PostgreSQL aborted 事务，COMMIT 静默回滚但接口仍报成功——这里必须让异常打断事务。
        try {
            writeOperLogStrict("PUBLISH", null, null, null, "更新 " + updated + " 个模型显式积分价",
                "手动发布当前租户显式积分价", null, "APPLIED",
                "发布当前租户显式积分价，更新 " + updated + " 行",
                "/pricing-center/publish", "POST", SERVICE_METHOD + ".publish", currentOperName(), tenantId);
        } catch (Exception ex) {
            log.error("[PricingCenter] 发布留痕失败，整笔发布回滚 err={}", ex.getMessage(), ex);
            throw new ServiceException("发布失败：写入操作日志异常，本次发布已回滚，请稍后重试", 500);
        }
        return out;
    }

    /**
     * 应用到点的 pending 键（供 scheduler 调用；失败保留 pending 并记 error 日志，下轮重试）。
     *
     * @return 本次成功应用的条数
     */
    @Lock4j(keys = {"'pricing-center-write'"})
    public int applyPending() {
        List<SysConfig> configs = store.listPricingConfigs();
        int applied = 0;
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
                    throw new IllegalStateException(String.join("；", preview.getBlockedReasons()));
                }
                PricingConfigStore.ValidatedChange vc = vr.change();
                String newValue = newValueText(vc);
                String logValue = vc.clear() ? "恢复继承" : newValue;
                PricingConfigStore.Snapshot before = store.snapshot();
                String oldValue = currentValueForLog(before, vc);
                if (vc.clear()) {
                    store.deleteConfig(baseKey);
                } else {
                    store.upsertConfig(baseKey, newValue, configName(vc), "定价中心维护（三层倍率只取一层不相乘）");
                }
                RecomputeResultVo recompute = recomputeAllTenants();
                // P1-4 回修（2026-12-30 预审）：有租户重算失败时保留 pending，下轮重试；不能记 APPLIED
                if (recompute.getFailed() != null && recompute.getFailed() > 0) {
                    throw new IllegalStateException("存在重算失败租户，保留 pending 下轮重试："
                        + recompute.getWarnings());
                }
                // P1-7 回修：删除前确认 pending 仍是本轮读到的那份，避免误删并发新预约
                if (!raw.equals(PricingConfigStore.trimToNull(store.getConfigValue(key)))) {
                    throw new IllegalStateException("pending 已被并发修改，跳过删除");
                }
                store.deleteConfig(key);
                notifyTenants(noticeText(vc, before));
                writeOperLog(vc.scope(), vc.provider(), vc.modelName(), oldValue, logValue, vc.reason(),
                    payload.effectiveAt(), "APPLIED",
                    "预约到点生效，重算租户 " + recompute.getTenants() + " 个，更新 " + recompute.getUpdated() + " 行",
                    "/pricing-center/apply-pending", "SCHEDULED", SERVICE_METHOD + ".applyPending", "system", null);
                applied++;
            } catch (Exception ex) {
                log.error("[PricingCenter] 应用预约失败，保留 pending 下轮重试 key={} err={}",
                    key, ex.getMessage(), ex);
            }
        }
        return applied;
    }

    /* ================= 逐租户重算 ================= */

    /**
     * 逐租户重算 {@code ai_config.credit_*}：忽略租户拦截查所有未删除配置，按 tenant_id 分组；
     * 每租户独立 REQUIRES_NEW 事务，每条更新显式带 tenant_id；
     * 成本缺失跳过并 warning，保留原值；成本三项全 0 → FREE；正常 → TOKEN 整数积分率。
     */
    public RecomputeResultVo recomputeAllTenants() {
        PricingConfigStore.Snapshot snap = store.snapshot();
        List<AiConfig> all = store.listAllConfigs();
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
        int updated = 0;
        int skipped = 0;
        int failed = 0;
        for (Map.Entry<String, List<AiConfig>> entry : byTenant.entrySet()) {
            String tenantId = entry.getKey();
            List<AiConfig> rows = entry.getValue();
            try {
                int[] counts = recomputeTx.execute(status -> recomputeTenant(tenantId, rows, snap, warnings));
                if (counts != null) {
                    updated += counts[0];
                    skipped += counts[1];
                }
            } catch (Exception ex) {
                log.error("[PricingCenter] 租户 {} 积分价重算失败", tenantId, ex);
                warnings.add("租户 " + tenantId + " 重算失败：" + ex.getMessage());
                skipped += rows.size();
                failed++;
            }
        }
        RecomputeResultVo result = new RecomputeResultVo();
        result.setTenants(byTenant.size());
        result.setUpdated(updated);
        result.setSkipped(skipped);
        result.setFailed(failed);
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
            if (isManualPricingOverride(row, snap, p, m)) {
                skipped++;
                continue;
            }
            PricingConfigStore.NewPrice np = store.computeNewPrice(snap, p, m);
            if (np.missing()) {
                warnings.add("租户 " + tenantId + " 模型 " + p + "/" + m + " 缺少成本价，已跳过（保留原积分价）");
                skipped++;
                continue;
            }
            LambdaUpdateWrapper<AiConfig> uw = new LambdaUpdateWrapper<AiConfig>()
                .eq(AiConfig::getTenantId, tenantId)
                .eq(AiConfig::getConfigId, row.getConfigId());
            applyPriceUpdate(uw, np);
            TenantHelper.ignore(() -> aiConfigMapper.update(null, uw));
            updated++;
        }
        return new int[]{updated, skipped};
    }

    /**
     * 2026-12-30 深审 P1-2：定价中心自动重算只改「按量积分价」与由成本推导的免费行；
     * 按次计费（PER_CALL）与正成本模型上的显式免费（FREE）属于租户手工选择，保留原值与 credit_per_call。
     */
    private static boolean isManualPricingOverride(AiConfig row, PricingConfigStore.Snapshot snap,
                                                   String provider, String modelName) {
        String mode = AiCreditPricing.normalizeMode(row.getCreditPricingMode());
        if (AiCreditPricing.MODE_PER_CALL.equals(mode)) {
            return true;
        }
        if (AiCreditPricing.MODE_FREE.equals(mode)) {
            PricingCenterMath.CostValue cost = snap.cost(provider, modelName);
            return cost != null && !PricingConfigStore.isZeroCost(cost);
        }
        return false;
    }

    private static void applyPriceUpdate(LambdaUpdateWrapper<AiConfig> uw, PricingConfigStore.NewPrice np) {
        if (AiCreditPricing.MODE_FREE.equals(np.mode())) {
            uw.set(AiConfig::getCreditPricingMode, AiCreditPricing.MODE_FREE)
                .set(AiConfig::getCreditInputPerMillion, BigDecimal.ZERO)
                .set(AiConfig::getCreditCachedInputPerMillion, BigDecimal.ZERO)
                .set(AiConfig::getCreditOutputPerMillion, BigDecimal.ZERO)
                .set(AiConfig::getCreditPerCall, null);
        } else {
            uw.set(AiConfig::getCreditPricingMode, AiCreditPricing.MODE_TOKEN)
                .set(AiConfig::getCreditInputPerMillion, np.input())
                .set(AiConfig::getCreditCachedInputPerMillion, np.cachedInput())
                .set(AiConfig::getCreditOutputPerMillion, np.output())
                .set(AiConfig::getCreditPerCall, null);
        }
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
    @Lock4j(keys = {"'pricing-center-write'"})
    public PlanProfitVo savePlan(AiCreditPlanBo bo) {
        requirePlatformAdmin();
        if (bo == null) {
            throw new ServiceException("套餐参数不能为空", 400);
        }
        Long operatorId = LoginHelper.getUserId();
        AiCreditPlan plan = creditService.savePlan(bo, operatorId);
        if (plan == null) {
            throw new ServiceException("套餐保存失败", 500);
        }
        writeOperLog("PLAN", null, plan.getPlanCode(), null, plan.getPlanName(),
            "套餐保存：" + plan.getPlanName(), null, "APPLIED",
            "保存套餐 " + plan.getPlanCode(), "/pricing-center/plan/save", "POST",
            SERVICE_METHOD + ".savePlan", currentOperName(), null);
        return store.evaluatePlan(plan, null, currentTenantId(), true);
    }

    /** 套餐上下架：先平台管理员硬闸；上架时校验保底利润（&lt;0 拦截，0–20% 需确认） */
    @Lock4j(keys = {"'pricing-center-write'"})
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
        creditService.changePlanStatus(bo.getId(), enabled, operatorId, bo.getConfirmLowMargin());
        writeOperLog("PLAN", null, plan.getPlanCode(), null, bo.getEnabled() ? "上架" : "下架",
            "套餐上下架", null, "APPLIED",
            "套餐 " + plan.getPlanCode() + (bo.getEnabled() ? " 上架" : " 下架"),
            "/pricing-center/plan/change-status", "POST",
            SERVICE_METHOD + ".changePlanStatus", currentOperName(), null);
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

    private void writeOperLog(String scope, String provider, String modelName, String oldValue, String newValue,
                              String reason, String effectiveAt, String status, String result,
                              String operUrl, String requestMethod, String method,
                              String operatorName, String targetTenantId) {
        try {
            writeOperLogStrict(scope, provider, modelName, oldValue, newValue, reason, effectiveAt, status,
                result, operUrl, requestMethod, method, operatorName, targetTenantId);
        } catch (Exception ex) {
            log.error("[PricingCenter] 写操作日志失败 scope={} err={}", scope, ex.getMessage(), ex);
        }
    }

    /** 与 writeOperLog 同体，但失败向上抛；事务路径（publish）必须用这个，避免吞异常导致 aborted 事务静默回滚 */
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
        log.setStatus(0);
        log.setOperTime(new Date());
        log.setLoginTenantId(safeLoginTenantId());
        log.setTargetTenantId(targetTenantId);
        TenantHelper.ignore(() -> operLogMapper.insert(log));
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
            "套餐到期即停止发放套餐积分，续费后恢复；同档续费顺延，加油包积分不过期但仅在套餐有效期内可用。"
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

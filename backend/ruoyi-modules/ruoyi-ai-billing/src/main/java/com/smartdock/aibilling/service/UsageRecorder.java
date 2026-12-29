package com.smartdock.aibilling.service;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.aibilling.support.AiCreditPricing;
import com.smartdock.aibilling.support.AiUsageCostSupport;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiModelPrice;
import com.smartdock.domain.AiUsage;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiUsageMapper;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.AiBillingCalculator;
import com.smartdock.service.support.AiBillingResolver;
import com.smartdock.service.support.AiTokenUsageSnapshot;
import com.smartdock.service.support.TenantWalletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 用量记账的唯一门面（平台转向 §3.4.4「No-Op 不是不记账」）。
 *
 * <p>写 {@code ai_usage} 只走这里：先按 {@code billing_state} 决定要不要动钱。</p>
 * <ul>
 *   <li>{@link #BILLED}：计费模块开着——按两层账本批口径扣减（有生效订阅先扣周池/加油包，
 *       缺口是否扣钱包由租户「余额兜底开关」决定；纯钱包租户照旧整笔扣钱包），写流水；</li>
 *   <li>{@link #PAUSED}：计费模块关着——用量照记，<b>不碰</b> {@link TenantWalletService} /
 *       {@link IAiCreditService}，只打一行 {@code [BILLING_PAUSED]}；</li>
 *   <li>{@link #FREE}：调用方显式声明的免费调用（v1 预留值，当前没有产生它的路径）。</li>
 * </ul>
 *
 * <p><b>顺序</b>：事务路径先完成重放短路，再算价、结算两层、最后插入用量行（同事务，
 * 插入失败即整笔回滚，不会先扣了钱再丢单据）。非事务后台路径先落用量行再扣费并回写结果，
 * 避免「扣了钱没单据」。「非本币只记单据不扣钱包」「余额不足留痕免扣」两类旧口径原样保留。</p>
 *
 * <p><b>在途 run</b>：装饰器在创建时取一次闸状态（起点快照）并显式传 {@code billingOpen}，
 * 本 run 全部用量按这份快照记账——run 中途关模块不改变本次 run 的计费语义。</p>
 *
 * @author smartdock
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UsageRecorder {

    /** 计费状态：正常扣费 */
    public static final String BILLED = "BILLED";
    /** 计费状态：计费模块关闭，用量照记、不扣费 */
    public static final String PAUSED = "PAUSED";
    /** 计费状态：调用方显式声明的免费调用（v1 预留，不产生） */
    public static final String FREE = "FREE";

    /** AI 用量台账 Mapper（写口只在本类） */
    private final AiUsageMapper usageMapper;
    /** 模型价格服务（取生效计费单价） */
    private final IAiModelPriceService modelPriceService;
    /** 租户钱包服务（BILLED 才调用） */
    private final TenantWalletService tenantWalletService;
    /** 积分流水 Mapper（积分/预付层重放短路判定） */
    private final AiCreditLedgerMapper creditLedgerMapper;
    /** 积分服务（BILLED 且预付层/积分模式才调用） */
    private final IAiCreditService creditService;
    /** 计费模块闸（决定 BILLED / PAUSED） */
    private final BillingGate billingGate;
    /** 两层账本批（2026-12-11）：预付层 / 余额兜底解析器 */
    private final AiBillingResolver billingResolver;
    /** 计费计算器（内部构造，按 token / 单价算金额） */
    private final AiBillingCalculator billingCalculator = new AiBillingCalculator();

    /**
     * 一次落账的结果（计费批 Q5=1：供回合角标展示「扣费来源 / 积分 / 钱包金额」）。
     * source=WALLET / PREPAID / PREPAID+WALLET / NONE。
     */
    public record SettlementResult(Long usageId, String source, long credits, BigDecimal walletYuan) {
    }

    // ============================================================
    // 非事务路径（后台调用：AiChatClientFactory 等）
    // ============================================================

    /**
     * 记录一次 AI 调用消耗（无 usage 快照重载）。
     */
    public void record(AiConfig config, String caller, String scene, long latencyMs,
                       boolean success, String errorMsg) {
        record(config, caller, scene, null, latencyMs, success, errorMsg);
    }

    /**
     * 记录一次 AI 调用消耗：先落用量行，BILLED 才按两层账本结算，失败只 warn 不影响主流程。
     *
     * @param usageSnapshot Spring AI usage 元数据快照，取不到时自动回退固定单价
     */
    public void record(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                       long latencyMs, boolean success, String errorMsg) {
        try {
            boolean billingOpen = billingGate.isOpen(config.getTenantId());
            AiModelPrice price = modelPriceService.findEffectivePrice(
                config.getTenantId(), config.getProvider(), config.getModelName());
            AiBillingCalculator.Result billing = billingCalculator.calculate(config, price, usageSnapshot, success);
            AiUsage usage = newUsage(config, caller, scene, billing, usageSnapshot, latencyMs,
                safeOperatorId(), success, errorMsg);
            usage.setBillingState(billingOpen ? BILLED : PAUSED);
            String snapshot = snapshotWithPriceFlag(billing, config, price);
            usage.setPricingSnapshot(snapshot);
            usageMapper.insert(usage);
            if (!billingOpen) {
                log.info("[BILLING_PAUSED] tenant={} caller={} usageId={}",
                    config.getTenantId(), caller, usage.getUsageId());
                return;
            }
            boolean prepaid = billingResolver != null && billingResolver.hasPrepaidLayer(config.getTenantId());
            BigDecimal multiplier = prepaid ? effectiveMultiplier(config) : BigDecimal.ONE;
            boolean explicitCredit = prepaid && AiCreditPricing.hasExplicitPricing(config);
            long explicitCredits = explicitCredit && success
                ? usageCreditsOf(config, usageSnapshot) : 0;
            boolean explicitFree = AiCreditPricing.isExplicitFree(config.getCreditPricingMode());
            // 成功调用才扣；失败不扣。积分优先：显式积分价按积分价算，不看人民币成本是否为 0；
            // 显式免费（credit_pricing_mode=FREE）两种租户都不扣
            boolean chargeable = success && !explicitFree && (explicitCredit
                ? explicitCredits > 0
                : billing.costAmount() != null && billing.costAmount().compareTo(BigDecimal.ZERO) > 0);
            if (!chargeable) {
                return;
            }
            try {
                // 幂等键绑定本次用量单据：同一次调用内的重复扣减可幂等, 业务层重试=新调用新单据
                String idempotencyKey = "ai-usage:" + config.getTenantId() + ":" + config.getConfigId()
                    + ":" + usage.getUsageId();
                // 两层账本：同一轮两层流水共用一个请求号（usageId 天然唯一）
                String requestId = "req-" + usage.getUsageId();
                ChargeOutcome outcome = settleLayers(config, usage, billing, idempotencyKey, requestId,
                    multiplier, prepaid, billing.costAmount(), null, usageSnapshot, price);
                if (outcome.replayed()) {
                    return;
                }
                String finalSnapshot = applyChargeFlags(snapshot, outcome);
                Long walletLedgerId = outcome.walletLedgerId();
                if (walletLedgerId != null || !finalSnapshot.equals(snapshot)) {
                    updateUsageMark(usage.getUsageId(), walletLedgerId, finalSnapshot);
                }
            } catch (Exception we) {
                // 扣费失败不阻塞记录, 只记日志(usage 仍写, wallet_deducted 为空)
                log.warn("[AiBilling] 钱包扣费失败 config={} caller={}: {}",
                    config.getConfigId(), caller, we.getMessage());
            }
        } catch (Exception e) {
            // 计费失败不影响主流程
            log.warn("[AiBilling] 记录消耗失败 config={} caller={}: {}", config.getConfigId(), caller, e.getMessage());
        }
    }

    // ============================================================
    // 事务路径（助手会话：用量 + 扣费同事务）
    // ============================================================

    /**
     * 记录一次 AI 调用消耗（事务化+幂等键参数化），计费状态按当前闸状态实时判定。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long recordTransactional(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                                    long latencyMs, boolean success, String errorMsg,
                                    Long operatorId, String idempotencyKey) {
        return recordTransactional(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg,
            operatorId, idempotencyKey, billingGate.isOpen(config.getTenantId()));
    }

    /**
     * 记录一次 AI 调用消耗（事务化+幂等键参数化），计费状态用调用方给的起点快照。
     *
     * @param billingOpen 本 run 起点的计费闸快照（装饰器在实例创建时取一次）
     * @return usage 单据 ID（事务提交后供对账）
     */
    @Transactional(rollbackFor = Exception.class)
    public Long recordTransactional(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                                    long latencyMs, boolean success, String errorMsg,
                                    Long operatorId, String idempotencyKey, boolean billingOpen) {
        return doRecordTransactional(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg,
            operatorId, idempotencyKey, true, billingOpen, false, null, null, null, null).usageId();
    }

    /**
     * 两层账本批（2026-12-11）：助手主链统一落账——有生效订阅则先扣周池/加油包，
     * 缺口且余额兜底开关开着才扣钱包；纯钱包租户照旧整笔扣钱包。usage 与两层流水
     * 仍在同一事务内（重放/异常口径与既有 {@link #recordTransactional} 一致）。
     *
     * @param multiplier  进门预检时取好的倍率快照（平台系数 × 手工系数），两处共用
     * @param prepaidMode 进门时是否有预付层（true=按积分口径结算；false=纯钱包）
     * @param requestId   本轮关联请求号（<b>不是幂等键</b>：幂等仍由 idempotencyKey 决定）；
     *                    空则由 usageId 派生 req-&lt;usageId&gt;，两层流水同值，供对账按单据回查
     */
    @Transactional(rollbackFor = Exception.class)
    public Long recordTransactionalUnified(AiConfig config, String caller, String scene,
                                           AiTokenUsageSnapshot usageSnapshot, long latencyMs,
                                           boolean success, String errorMsg, Long operatorId,
                                           String idempotencyKey, BigDecimal multiplier,
                                           boolean prepaidMode, String requestId,
                                           BigDecimal unitPriceSnapshot, Long automationRunId) {
        return recordTransactionalUnified(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg,
            operatorId, idempotencyKey, multiplier, prepaidMode, requestId, unitPriceSnapshot, automationRunId,
            billingGate.isOpen(config.getTenantId()));
    }

    /**
     * 两层账本统一落账（计费状态用调用方给的起点快照）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long recordTransactionalUnified(AiConfig config, String caller, String scene,
                                           AiTokenUsageSnapshot usageSnapshot, long latencyMs,
                                           boolean success, String errorMsg, Long operatorId,
                                           String idempotencyKey, BigDecimal multiplier,
                                           boolean prepaidMode, String requestId,
                                           BigDecimal unitPriceSnapshot, Long automationRunId,
                                           boolean billingOpen) {
        return recordTransactionalUnifiedDetail(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg,
            operatorId, idempotencyKey, multiplier, prepaidMode, requestId, unitPriceSnapshot, automationRunId,
            billingOpen).usageId();
    }

    /**
     * 计费批 Q5=1：同 {@link #recordTransactionalUnified}，但把「这次实际从哪层扣了多少」
     * 一并返回——回合角标用它展示扣费来源/积分/钱包金额（账本流水仍是唯一真源）。
     */
    @Transactional(rollbackFor = Exception.class)
    public SettlementResult recordTransactionalUnifiedDetail(AiConfig config, String caller, String scene,
                                                            AiTokenUsageSnapshot usageSnapshot, long latencyMs,
                                                            boolean success, String errorMsg, Long operatorId,
                                                            String idempotencyKey, BigDecimal multiplier,
                                                            boolean prepaidMode, String requestId,
                                                            BigDecimal unitPriceSnapshot, Long automationRunId) {
        return recordTransactionalUnifiedDetail(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg,
            operatorId, idempotencyKey, multiplier, prepaidMode, requestId, unitPriceSnapshot, automationRunId,
            billingGate.isOpen(config.getTenantId()));
    }

    /**
     * 两层账本统一落账 + 明细（计费状态用调用方给的起点快照）。
     */
    @Transactional(rollbackFor = Exception.class)
    public SettlementResult recordTransactionalUnifiedDetail(AiConfig config, String caller, String scene,
                                                            AiTokenUsageSnapshot usageSnapshot, long latencyMs,
                                                            boolean success, String errorMsg, Long operatorId,
                                                            String idempotencyKey, BigDecimal multiplier,
                                                            boolean prepaidMode, String requestId,
                                                            BigDecimal unitPriceSnapshot, Long automationRunId,
                                                            boolean billingOpen) {
        return doRecordTransactional(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg,
            operatorId, idempotencyKey, true, billingOpen, prepaidMode, multiplier, requestId,
            unitPriceSnapshot, automationRunId);
    }

    /**
     * 记录一次 AI 调用消耗——积分模式重载，计费状态按当前闸状态实时判定。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long recordTransactionalCredits(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                                           long latencyMs, boolean success, String errorMsg,
                                           Long operatorId, String idempotencyKey, Long creditsToCharge) {
        return recordTransactionalCredits(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg,
            operatorId, idempotencyKey, creditsToCharge, null, null, null, billingGate.isOpen(config.getTenantId()));
    }

    /**
     * 带快照的积分模式重载（modelName / multiplier / unitPrice 由装饰器在进门预检那一刻取好）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long recordTransactionalCredits(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                                           long latencyMs, boolean success, String errorMsg,
                                           Long operatorId, String idempotencyKey, Long creditsToCharge,
                                           String modelName, BigDecimal multiplier, BigDecimal unitPrice) {
        return recordTransactionalCredits(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg,
            operatorId, idempotencyKey, creditsToCharge, modelName, multiplier, unitPrice,
            billingGate.isOpen(config.getTenantId()));
    }

    /**
     * 积分模式重载（计费状态用调用方给的起点快照）：只记 usage 单据不动钱包；
     * 只有计费开着才在同一事务内扣积分。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long recordTransactionalCredits(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                                           long latencyMs, boolean success, String errorMsg,
                                           Long operatorId, String idempotencyKey, Long creditsToCharge,
                                           String modelName, BigDecimal multiplier, BigDecimal unitPrice,
                                           boolean billingOpen) {
        SettlementResult r = doRecordTransactional(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg,
            operatorId, idempotencyKey, false, billingOpen, false, multiplier, null, unitPrice, null);
        Long usageId = r.usageId();
        if (billingOpen && creditsToCharge != null && usageId != null) {
            // 同事务扣积分: deductTwoLayer 内部已按订阅态/余量夹逼, 失效留 WARN、缺口进 remark;
            // operatorId=会话用户（DEDUCT 行 create_by 数据源）
            // Q4 多审回修：请求号同样按单据派生——否则该路径的积分流水对不上 usage，
            // 两层覆盖巡检会把它们当成「两边都没扣」。
            creditService.deductTwoLayer(config.getTenantId(), creditsToCharge, scene, idempotencyKey + ":credit",
                operatorId, modelName, multiplier, unitPrice, "req-" + usageId, null);
        }
        return usageId;
    }

    /**
     * 事务化记账主体：重放短路 → 算价 → 结算两层 → 落用量行（同事务同生共死）。
     *
     * @param chargeWallet 是否走钱包/两层结算路径（false=积分重载，扣积分由外层负责）
     * @param billingOpen  本 run 起点的计费闸快照
     * @param prepaid      两层结算模式：true=预付层优先；false=纯钱包整笔
     */
    private SettlementResult doRecordTransactional(AiConfig config, String caller, String scene,
                                                   AiTokenUsageSnapshot usageSnapshot, long latencyMs,
                                                   boolean success, String errorMsg, Long operatorId,
                                                   String idempotencyKey, boolean chargeWallet, boolean billingOpen,
                                                   boolean prepaid, BigDecimal multiplier, String requestId,
                                                   BigDecimal unitPriceSnapshot, Long automationRunId) {
        // 计费关：不碰钱包 / 积分台账（含重放查询）——用量照记 PAUSED 后直接返回
        if (!billingOpen) {
            AiModelPrice price = modelPriceService.findEffectivePrice(
                config.getTenantId(), config.getProvider(), config.getModelName());
            AiBillingCalculator.Result billing = billingCalculator.calculate(config, price, usageSnapshot, success);
            AiUsage usage = newUsage(config, caller, scene, billing, usageSnapshot, latencyMs,
                operatorId, success, errorMsg);
            usage.setBillingState(PAUSED);
            usage.setPricingSnapshot(snapshotWithPriceFlag(billing, config, price));
            usageMapper.insert(usage);
            log.info("[BILLING_PAUSED] tenant={} caller={} usageId={}",
                config.getTenantId(), caller, usage.getUsageId());
            return new SettlementResult(usage.getUsageId(), "NONE", 0, null);
        }
        // 重放短路: 同键已落过账(usage+ledger 同事务成功)则直接返回原 usageId——
        // 否则顺序重放会再插一条 usage 挂同一 ledger, 对账④金额不平(2026-10-05 设计期发现)
        // 两层账本批：三种键都要查——纯钱包键 / 余额兜底钱包键 / 预付层积分键
        Long replayed = tenantWalletService.deductedBizIdByIdempotency(idempotencyKey);
        if (replayed == null) {
            replayed = tenantWalletService.deductedBizIdByIdempotency(idempotencyKey + ":wallet");
        }
        if (replayed == null && creditLedgerMapper.existsByIdempotencyKey(idempotencyKey + ":credit") > 0) {
            log.info("[AiBilling] 积分/预付层幂等键重放短路: key={}", idempotencyKey);
            return new SettlementResult(null, null, 0, null);
        }
        if (replayed != null) {
            log.info("[AiBilling] 幂等键重放短路, 沿用原单据: key={} usageId={}", idempotencyKey, replayed);
            return new SettlementResult(replayed, null, 0, null);
        }
        AiModelPrice price = modelPriceService.findEffectivePrice(
            config.getTenantId(), config.getProvider(), config.getModelName());
        AiBillingCalculator.Result billing = billingCalculator.calculate(config, price, usageSnapshot, success);
        AiUsage usage = newUsage(config, caller, scene, billing, usageSnapshot, latencyMs,
            operatorId, success, errorMsg);
        usage.setBillingState(BILLED);
        String snapshot = snapshotWithPriceFlag(billing, config, price);
        // 计费运营闭环 Q4（2026-12-13）：请求号必须绑定本次用量单据。助手链此前传的是
        // 另一个独立雪花号，「req-<usageId>」永远对不上，两层覆盖巡检会把助手预扣行全报成缺口。
        // 调用方不指定请求号时，在单据号生成后统一派生。
        if (requestId == null || requestId.isBlank()) {
            requestId = "req-" + usage.getUsageId();
        }
        boolean prepaidExplicitCredit = prepaid && AiCreditPricing.hasExplicitPricing(config);
        long explicitCredits = prepaidExplicitCredit && success
            ? usageCreditsOf(config, usageSnapshot) : 0;
        boolean explicitFree = AiCreditPricing.isExplicitFree(config.getCreditPricingMode());
        boolean chargeable = success && !explicitFree && (prepaidExplicitCredit
            ? explicitCredits > 0
            : billing.costAmount() != null && billing.costAmount().compareTo(BigDecimal.ZERO) > 0);
        if (!chargeable) {
            usage.setPricingSnapshot(snapshot);
            usageMapper.insert(usage);
            return new SettlementResult(usage.getUsageId(), "NONE", 0, null);
        }
        if (!chargeWallet) {
            // R5 积分模式: 只记单据不动钱包（扣的是积分池），标记口径与 USD 分支区分
            usage.setPricingSnapshot(mergeSnapshotFlag(snapshot, "walletDeducted", false, "credits"));
            usageMapper.insert(usage);
            return new SettlementResult(usage.getUsageId(), "NONE", 0, null);
        }
        ChargeOutcome outcome = settleLayers(config, usage, billing, idempotencyKey, requestId,
            multiplier, prepaid, unitPriceSnapshot, automationRunId, usageSnapshot, price);
        if (outcome.replayed()) {
            // 同事务内重放：不插 usage、不再扣钱包（ON CONFLICT 已吸收）
            return new SettlementResult(null, null, 0, null);
        }
        if (outcome.walletLedgerId() != null) {
            usage.setWalletLedgerId(outcome.walletLedgerId());
        }
        usage.setPricingSnapshot(applyChargeFlags(snapshot, outcome));
        usageMapper.insert(usage);
        String source = "NONE";
        if (outcome.credits() > 0 && outcome.walletAmount() != null) {
            source = "PREPAID+WALLET";
        } else if (outcome.credits() > 0) {
            source = "PREPAID";
        } else if (outcome.walletAmount() != null) {
            source = "WALLET";
        }
        return new SettlementResult(usage.getUsageId(), source, outcome.credits(), outcome.walletAmount());
    }

    /** 两层账本（Q2/Q4）：旧人民币换算共用平台系数 × 手工系数；显式积分价即最终价，倍率记 1 */
    private BigDecimal effectiveMultiplier(AiConfig config) {
        if (AiCreditPricing.hasExplicitPricing(config)) {
            return BigDecimal.ONE;
        }
        BigDecimal model = config.getCreditMultiplier();
        BigDecimal manual = (model == null || model.signum() <= 0) ? BigDecimal.ONE : model;
        try {
            return creditService.platformFactor().multiply(manual);
        } catch (Exception e) {
            log.warn("[AiBilling] 平台系数读取失败, 按 1.0 × 手工系数结算: config={}", config.getConfigId());
            return manual;
        }
    }

    /** 显式积分价按实际 token 用量算分（免费/按次/按量走 AiCreditPricing；无显式积分价返回 0） */
    private long usageCreditsOf(AiConfig config, AiTokenUsageSnapshot usageSnapshot) {
        if (config == null || !AiCreditPricing.hasExplicitPricing(config)) {
            return 0;
        }
        int prompt = usageSnapshot == null || usageSnapshot.promptTokens() == null ? 0 : usageSnapshot.promptTokens();
        int cached = usageSnapshot == null || usageSnapshot.cachedPromptTokens() == null ? 0 : usageSnapshot.cachedPromptTokens();
        int completion = usageSnapshot == null || usageSnapshot.completionTokens() == null ? 0 : usageSnapshot.completionTokens();
        return AiCreditPricing.usageCredits(config, prompt, cached, completion);
    }

    /** 元值 × 100 × 倍率 → 积分（1 积分=1 分钱；付费调用最低 1 积分，与装饰器最终扣费同口径） */
    private long creditsOf(BigDecimal costAmount, BigDecimal multiplier) {
        if (costAmount == null || costAmount.signum() <= 0) {
            return 0;
        }
        BigDecimal m = multiplier == null || multiplier.signum() <= 0 ? BigDecimal.ONE : multiplier;
        return Math.max(1, costAmount.movePointRight(2).multiply(m)
            .setScale(0, RoundingMode.HALF_UP).longValue());
    }

    /**
     * 两层结算（Q2=1 / Q14=1）：预付层优先；缺口在开关开着时扣钱包；开关关着只留痕。
     * 钱包扣减失败不抛穿——usage 照记，snapshot 打免扣标记（与既有余额不足口径一致）。
     */
    private ChargeOutcome settleLayers(AiConfig config, AiUsage usage, AiBillingCalculator.Result billing,
                                       String idempotencyKey, String requestId, BigDecimal multiplier,
                                       boolean prepaid, BigDecimal unitPriceSnapshot, Long automationRunId,
                                       AiTokenUsageSnapshot usageSnapshot, AiModelPrice price) {
        boolean explicitCredit = prepaid && AiCreditPricing.hasExplicitPricing(config);
        boolean creditPriceOnly = explicitCredit
            && !(price != null && "CNY".equalsIgnoreCase(price.getCurrency()));
        if (prepaid) {
            long credits;
            if (explicitCredit) {
                credits = usageCreditsOf(config, usageSnapshot);
                if (credits <= 0) {
                    // FREE 模式或积分为 0：不扣积分也不扣钱包
                    return new ChargeOutcome(null, "free", false, false, 0, null);
                }
            } else {
                if (!"CNY".equalsIgnoreCase(billing.currency())) {
                    // 钱包单币种 CNY: 美元价直接扣=把美元当人民币花, 只记单据打免扣标记, 人工汇率结算
                    log.warn("[AiBilling] 非本币计费不入钱包(仅记 usage): tenant={} model={} currency={} cost={}",
                        config.getTenantId(), config.getModelName(), billing.currency(), billing.costAmount());
                    return new ChargeOutcome(null, "currency:" + billing.currency(), false, false, 0, null);
                }
                credits = creditsOf(billing.costAmount(), multiplier);
            }
            IAiCreditService.CreditDeduction deduction = creditService.deductTwoLayer(
                config.getTenantId(), credits, usage.getScene(), idempotencyKey + ":credit",
                usage.getOperatorId(), config.getModelName(), explicitCredit ? BigDecimal.ONE : multiplier,
                unitPriceSnapshot, requestId, automationRunId);
            if (deduction.replayed()) {
                return new ChargeOutcome(null, null, false, true, 0, null);
            }
            // dsflash P1 回修：角标只报预付层「实际扣」的积分——缺口走钱包/免扣时
            // 不能报请求值（否则显示「套餐 N 积分 + 钱包补缺口」= 同笔消费展示两次）
            long prepaidDeducted = deduction.fromWeekly() + deduction.fromTank();
            if (deduction.gap() <= 0) {
                return new ChargeOutcome(null, "credits", false, false, prepaidDeducted, null);
            }
            boolean walletFallbackAllowed = !creditPriceOnly
                && billingResolver.walletFallbackEnabled(config.getTenantId());
            if (!walletFallbackAllowed) {
                return new ChargeOutcome(null, creditPriceOnly ? "credit_price_only" : "fallback_off",
                    false, false, prepaidDeducted, null);
            }
            // 缺口按 1 积分=1 分钱折现金；与预付层同一价格口径，避免倍率被绕过
            BigDecimal amount = BigDecimal.valueOf(deduction.gap()).movePointLeft(2)
                .setScale(4, RoundingMode.HALF_UP);
            try {
                Long walletLedgerId = tenantWalletService.deductForAiUsageJoinTx(config.getTenantId(), amount,
                    mapCallerToServiceCode(usage.getCaller()), usage.getUsageId(),
                    idempotencyKey + ":wallet", requestId, automationRunId);
                return new ChargeOutcome(walletLedgerId, null, true, false, prepaidDeducted, amount);
            } catch (ServiceException e) {
                if (!isInsufficientBalance(e)) {
                    throw e;
                }
                log.warn("[AiBilling] 余额兜底扣费不足 tenant={}: {}", config.getTenantId(), e.getMessage());
                return new ChargeOutcome(null, "insufficient", false, false, prepaidDeducted, null);
            }
        }
        if (!"CNY".equalsIgnoreCase(billing.currency())) {
            // 纯钱包单币种 CNY：美元价不扣钱包，只记单据打免扣标记
            log.warn("[AiBilling] 非本币计费不入钱包(仅记 usage): tenant={} model={} currency={} cost={}",
                config.getTenantId(), config.getModelName(), billing.currency(), billing.costAmount());
            return new ChargeOutcome(null, "currency:" + billing.currency(), false, false, 0, null);
        }
        // 纯钱包租户：整笔按实价扣（不乘积分倍率，维持既有口径）
        BigDecimal amount = billing.costAmount().setScale(4, RoundingMode.HALF_UP);
        try {
            Long walletLedgerId = tenantWalletService.deductForAiUsageJoinTx(config.getTenantId(), amount,
                mapCallerToServiceCode(usage.getCaller()), usage.getUsageId(), idempotencyKey, requestId,
                automationRunId);
            return new ChargeOutcome(walletLedgerId, null, false, false, 0, amount);
        } catch (ServiceException e) {
            // 商业化 P0-2：只有真实的余额不足才是有意免扣留痕；冻结/停用/DB 失败必须上抛
            if (!isInsufficientBalance(e)) {
                throw e;
            }
            log.warn("[AiBilling] 钱包扣费不足 tenant={}: {}", config.getTenantId(), e.getMessage());
            return new ChargeOutcome(null, "insufficient", false, false, 0, null);
        }
    }

    /** 是否为真实的余额不足（钱包状态异常 / 系统失败不得落成免扣） */
    private static boolean isInsufficientBalance(ServiceException e) {
        return e.getCode() != null && e.getCode() == TenantWalletService.CODE_INSUFFICIENT_BALANCE;
    }

    /** 计费快照并入缺价格标记（成本看板据此显示未知金额 --） */
    private static String snapshotWithPriceFlag(AiBillingCalculator.Result billing, AiConfig config,
                                                AiModelPrice price) {
        String snapshot = billing.pricingSnapshot();
        if (AiUsageCostSupport.isPriceMissing(config, price)) {
            snapshot = AiUsageCostSupport.markPriceMissing(snapshot);
        }
        return snapshot;
    }

    /** 把结算结果写进 usage 快照：免扣标记 / 兜底标记 */
    private String applyChargeFlags(String snapshot, ChargeOutcome outcome) {
        String out = snapshot;
        if (outcome.falseReason() != null) {
            out = mergeSnapshotFlag(out, "walletDeducted", false, outcome.falseReason());
        }
        if (outcome.fallbackWallet()) {
            out = mergeSnapshotFlag(out, "walletFallback", true, "prepaid_exhausted");
        }
        return out;
    }

    /**
     * 两层结算结果。
     *
     * @param walletLedgerId 成功扣钱包的流水 id（null=没扣钱包）
     * @param falseReason    非空=写 walletDeducted:false + 原因
     * @param fallbackWallet 是否走了第四层（余额兜底）
     * @param replayed       幂等重放（调用方不得再插 usage）
     * @param credits        本次预付层实际扣的积分（0=没扣预付层）
     * @param walletAmount   本次钱包实际扣的金额（null=没扣钱包；Q5 用户可见明细）
     */
    private record ChargeOutcome(Long walletLedgerId, String falseReason, boolean fallbackWallet,
                                 boolean replayed, long credits, BigDecimal walletAmount) {
    }

    /**
     * 组装一条用量行（字段口径与原 AiBillingService 逐字一致，金额/流水不变）。
     */
    private AiUsage newUsage(AiConfig config, String caller, String scene, AiBillingCalculator.Result billing,
                             AiTokenUsageSnapshot usageSnapshot, long latencyMs, Long operatorId,
                             boolean success, String errorMsg) {
        AiUsage usage = new AiUsage();
        // 预生成雪花主键: 供扣费幂等键与流水 bizId 绑定本次单据（全局 ASSIGN_ID 下预置值不会被覆盖）
        usage.setUsageId(IdWorker.getId());
        usage.setTenantId(config.getTenantId());
        usage.setConfigId(config.getConfigId());
        usage.setProvider(config.getProvider());
        usage.setModelName(config.getModelName());
        usage.setCaller(caller);
        usage.setScene(scene);
        usage.setOperatorId(operatorId);
        usage.setLatencyMs((int) Math.min(latencyMs, Integer.MAX_VALUE));
        usage.setUnitPrice(billing.unitPrice());
        usage.setBaseCostAmount(billing.baseCostAmount());
        usage.setServiceFeeRate(billing.serviceFeeRate());
        usage.setServiceFeeAmount(billing.serviceFeeAmount());
        usage.setCostAmount(billing.costAmount());
        usage.setCurrency(billing.currency());
        usage.setBillingMode(billing.billingMode());
        if (usageSnapshot != null) {
            usage.setPromptTokens(usageSnapshot.promptTokens());
            usage.setCachedPromptTokens(usageSnapshot.cachedPromptTokens());
            usage.setCompletionTokens(usageSnapshot.completionTokens());
            usage.setTotalTokens(usageSnapshot.totalTokens());
        }
        usage.setSuccess(success ? "1" : "0");
        if (StrUtil.isNotBlank(errorMsg)) {
            usage.setErrorMsg(StrUtil.maxLength(errorMsg, 480));
        }
        return usage;
    }

    /**
     * 扣费结果回写用量行（流水 ID / 免扣标记）；两列都为 null 时不发 UPDATE。
     */
    private void updateUsageMark(Long usageId, Long walletLedgerId, String pricingSnapshot) {
        LambdaUpdateWrapper<AiUsage> update = new LambdaUpdateWrapper<AiUsage>()
            .eq(AiUsage::getUsageId, usageId);
        boolean dirty = false;
        if (walletLedgerId != null) {
            update.set(AiUsage::getWalletLedgerId, walletLedgerId);
            dirty = true;
        }
        if (pricingSnapshot != null) {
            update.set(AiUsage::getPricingSnapshot, pricingSnapshot);
            dirty = true;
        }
        if (dirty) {
            usageMapper.update(null, update);
        }
    }

    /**
     * 在计费快照 JSON 顶层并入一个标记（快照为空/非对象/空对象 "{}" 时重建；
     * 拼接分支必须在 flag 与原首键之间补逗号，且 "{}" 重建分支不残留尾逗号）。
     */
    private String mergeSnapshotFlag(String snapshot, String key, boolean value, String reason) {
        String flag = "\"" + key + "\":" + value + ",\"reason\":\"" + reason + "\"";
        if (snapshot == null || snapshot.length() < 2 || snapshot.charAt(0) != '{') {
            return "{" + flag + "}";
        }
        String rest = snapshot.substring(1).trim();
        if (rest.isEmpty() || rest.equals("}")) {
            return "{" + flag + "}";
        }
        return "{" + flag + "," + rest;
    }

    /**
     * 安全获取当前登录用户 ID（未登录或异常时返回 null）。
     */
    private Long safeOperatorId() {
        try {
            return LoginHelper.getUserId();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 将 AI 调用方标签映射为服务计费规则 service_code。
     */
    private String mapCallerToServiceCode(String caller) {
        if (StrUtil.isBlank(caller)) {
            return "AI_PROFILE_SCORE";
        }
        return switch (caller) {
            case "PROFILE_DIAGNOSE" -> "AI_PROFILE_DIAGNOSE";
            case "FIELD_GENERATE" -> "AI_FIELD_GENERATE";
            case "SCORE_ENHANCE" -> "AI_SCORE_ENHANCE";
            case "SCORE_RULE_RECOMMEND" -> "AI_SCORE_RULE_RECOMMEND";
            case "ASSISTANT_CHAT" -> "AI_ASSISTANT_CHAT";
            default -> "AI_PROFILE_SCORE";
        };
    }
}

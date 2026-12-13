package com.smartdock.aibilling.service;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiModelPrice;
import com.smartdock.domain.AiUsage;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiUsageMapper;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.AiBillingCalculator;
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
 * <p>写 {@code ai_usage} 只走这里：先落用量行，再按 {@code billing_state} 决定要不要动钱。</p>
 * <ul>
 *   <li>{@link #BILLED}：计费模块开着——照旧扣钱包 / 积分并写流水；</li>
 *   <li>{@link #PAUSED}：计费模块关着——用量照记，<b>不碰</b> {@link TenantWalletService} /
 *       {@link IAiCreditService}，只打一行 {@code [BILLING_PAUSED]}；</li>
 *   <li>{@link #FREE}：调用方显式声明的免费调用（v1 预留值，当前没有产生它的路径）。</li>
 * </ul>
 *
 * <p><b>顺序</b>：用量行先插入，扣费在同一事务里后做（{@code recordTransactional*} 路径），
 * 插入失败即整笔回滚、不会先扣了钱再丢单据。「非本币只记单据不扣钱包」「余额不足留痕免扣」
 * 两类旧口径原样保留，只在提交前补一次 UPDATE 把扣款结果（流水 ID / 免扣标记）写回用量行。</p>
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
    /** 积分流水 Mapper（积分模式重放短路判定） */
    private final AiCreditLedgerMapper creditLedgerMapper;
    /** 积分服务（BILLED 且积分模式才调用） */
    private final IAiCreditService creditService;
    /** 计费模块闸（决定 BILLED / PAUSED） */
    private final BillingGate billingGate;
    /** 计费计算器（内部构造，按 token / 单价算金额） */
    private final AiBillingCalculator billingCalculator = new AiBillingCalculator();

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
     * 记录一次 AI 调用消耗：先落用量行，BILLED 才扣钱包（REQUIRES_NEW），失败只 warn 不影响主流程。
     *
     * @param usageSnapshot Spring AI usage 元数据快照，取不到时自动回退固定单价
     */
    public void record(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                       long latencyMs, boolean success, String errorMsg) {
        try {
            String billingState = billingGate.isOpen(config.getTenantId()) ? BILLED : PAUSED;
            AiModelPrice price = modelPriceService.findEffectivePrice(
                config.getTenantId(), config.getProvider(), config.getModelName());
            AiBillingCalculator.Result billing = billingCalculator.calculate(config, price, usageSnapshot, success);
            AiUsage usage = newUsage(config, caller, scene, billing, usageSnapshot, latencyMs,
                safeOperatorId(), success, errorMsg);
            usage.setBillingState(billingState);
            String snapshot = billing.pricingSnapshot();
            usage.setPricingSnapshot(snapshot);
            usageMapper.insert(usage);
            if (!BILLED.equals(billingState)) {
                log.info("[BILLING_PAUSED] tenant={} caller={} usageId={}",
                    config.getTenantId(), caller, usage.getUsageId());
                return;
            }
            // 成功调用才扣钱包；失败不扣
            if (success && billing.costAmount() != null && billing.costAmount().compareTo(BigDecimal.ZERO) > 0) {
                try {
                    // 幂等键绑定本次用量单据：同一次调用内的重复扣减可幂等, 业务层重试=新调用新单据
                    String idempotencyKey = "ai-usage:" + config.getTenantId() + ":" + config.getConfigId()
                        + ":" + usage.getUsageId();
                    Long walletLedgerId = tenantWalletService.deductForAiUsage(
                        config.getTenantId(), billing.costAmount(), mapCallerToServiceCode(caller),
                        usage.getUsageId(), idempotencyKey);
                    if (walletLedgerId != null) {
                        updateUsageMark(usage.getUsageId(), walletLedgerId, null);
                    }
                } catch (Exception we) {
                    // 扣费失败不阻塞记录, 只记日志(usage 仍写, wallet_deducted 为空)
                    log.warn("[AiBilling] 钱包扣费失败 config={} caller={}: {}",
                        config.getConfigId(), caller, we.getMessage());
                }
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
            operatorId, idempotencyKey, true, billingOpen);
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
        Long usageId = doRecordTransactional(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg,
            operatorId, idempotencyKey, false, billingOpen);
        if (billingOpen && creditsToCharge != null && usageId != null) {
            // 同事务扣积分: deduct 内部已按订阅态/余量夹逼, 失效留 WARN、缺口进 remark;
            // operatorId=会话用户（DEDUCT 行 create_by 数据源）
            creditService.deduct(config.getTenantId(), creditsToCharge, scene, idempotencyKey + ":credit", operatorId,
                modelName, multiplier, unitPrice);
        }
        return usageId;
    }

    /**
     * 事务化记账主体：重放短路 → 算价 → 先落用量行 → 仅 BILLED 才扣钱并回写结果。
     *
     * @param chargeWallet 是否走钱包路径（false=积分模式，扣积分由外层负责）
     * @param billingOpen  本 run 起点的计费闸快照
     */
    private Long doRecordTransactional(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                                       long latencyMs, boolean success, String errorMsg,
                                       Long operatorId, String idempotencyKey, boolean chargeWallet, boolean billingOpen) {
        // 计费关：不碰钱包 / 积分台账（含重放查询）——用量照记后直接返回
        if (!billingOpen) {
            AiModelPrice price = modelPriceService.findEffectivePrice(
                config.getTenantId(), config.getProvider(), config.getModelName());
            AiBillingCalculator.Result billing = billingCalculator.calculate(config, price, usageSnapshot, success);
            AiUsage usage = newUsage(config, caller, scene, billing, usageSnapshot, latencyMs,
                operatorId, success, errorMsg);
            usage.setBillingState(PAUSED);
            usage.setPricingSnapshot(billing.pricingSnapshot());
            usageMapper.insert(usage);
            log.info("[BILLING_PAUSED] tenant={} caller={} usageId={}",
                config.getTenantId(), caller, usage.getUsageId());
            return usage.getUsageId();
        }
        // 重放短路: 同键已落过账(usage+ledger 同事务成功)则直接返回原 usageId
        Long replayed = tenantWalletService.deductedBizIdByIdempotency(idempotencyKey);
        if (replayed == null && !chargeWallet) {
            // 积分模式: 钱包流水不含该键属常态, 改查积分流水（装饰器落账键=同键+":credit"）
            if (creditLedgerMapper.existsByIdempotencyKey(idempotencyKey + ":credit") > 0) {
                log.info("[AiBilling] 积分模式幂等键重放短路: key={}", idempotencyKey);
                return null;
            }
        }
        if (replayed != null) {
            log.info("[AiBilling] 幂等键重放短路, 沿用原单据: key={} usageId={}", idempotencyKey, replayed);
            return replayed;
        }
        String billingState = BILLED;
        AiModelPrice price = modelPriceService.findEffectivePrice(
            config.getTenantId(), config.getProvider(), config.getModelName());
        AiBillingCalculator.Result billing = billingCalculator.calculate(config, price, usageSnapshot, success);
        AiUsage usage = newUsage(config, caller, scene, billing, usageSnapshot, latencyMs,
            operatorId, success, errorMsg);
        usage.setBillingState(billingState);
        String snapshot = billing.pricingSnapshot();
        boolean chargeable = success && billing.costAmount() != null
            && billing.costAmount().compareTo(BigDecimal.ZERO) > 0;
        if (!chargeable) {
            usage.setPricingSnapshot(snapshot);
            usageMapper.insert(usage);
            return usage.getUsageId();
        }
        if (!chargeWallet) {
            // R5 积分模式: 只记单据不动钱包（扣的是积分池），标记口径与 USD 分支区分
            usage.setPricingSnapshot(mergeSnapshotFlag(snapshot, "walletDeducted", false, "credits"));
            usageMapper.insert(usage);
            return usage.getUsageId();
        }
        if (!"CNY".equalsIgnoreCase(billing.currency())) {
            // 钱包单币种 CNY: 美元价直接扣=把美元当人民币花, 只记单据打免扣标记, 人工汇率结算
            log.warn("[AiBilling] 非本币计费不入钱包(仅记 usage): tenant={} model={} currency={} cost={}",
                config.getTenantId(), config.getModelName(), billing.currency(), billing.costAmount());
            usage.setPricingSnapshot(mergeSnapshotFlag(snapshot, "walletDeducted", false,
                "currency:" + billing.currency()));
            usageMapper.insert(usage);
            return usage.getUsageId();
        }
        // 先落用量行再扣钱：同事务里插入失败即整笔回滚，不会出现「先扣后记」
        usage.setPricingSnapshot(snapshot);
        usageMapper.insert(usage);
        try {
            // 坑68 同精度: 计算在 scale-8, 入钱包/流水前四舍五入一次到 scale-4,
            // 之后 wallet 扣减与 ledger 金额共用这一个值——两侧各自舍入会差尾数断链
            BigDecimal walletAmount = billing.costAmount().setScale(4, RoundingMode.HALF_UP);
            Long walletLedgerId = tenantWalletService.deductForAiUsageJoinTx(
                config.getTenantId(), walletAmount, mapCallerToServiceCode(caller),
                usage.getUsageId(), idempotencyKey);
            if (walletLedgerId != null) {
                updateUsageMark(usage.getUsageId(), walletLedgerId, null);
            }
        } catch (ServiceException insufficient) {
            // 余额不足: usage 照记(消费事实), 打免扣标记(对账不误报), 前置闸下轮拦
            log.warn("[AiBilling] 助手扣费余额不足 tenant={}: {}", config.getTenantId(), insufficient.getMessage());
            updateUsageMark(usage.getUsageId(), null,
                mergeSnapshotFlag(snapshot, "walletDeducted", false, "insufficient"));
        }
        return usage.getUsageId();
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

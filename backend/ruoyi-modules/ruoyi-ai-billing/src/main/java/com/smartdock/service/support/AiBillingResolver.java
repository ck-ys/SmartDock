package com.smartdock.service.support;

import com.smartdock.common.text.HumanText;
import com.smartdock.domain.vo.FallbackDecision;
import com.smartdock.service.IAiCreditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 两层账本扣减解析器（2026-12-11 计费批 Q2=1 / Q3=1 / Q14=1）。
 *
 * <p>顺序写死：<b>免费额度（本批留位）→ 订阅周池 → 加油包 → 钱包余额（需开启兜底）→ 拦</b>。
 * 周池受 5 小时窗口约束，加油包不受窗口限制；钱包是第四层且<b>默认关闭</b>——
 * 租户不开「余额兜底」时，预付费额度用完直接拦，绝不偷偷动现金（照腾讯云后付费设置）。</p>
 *
 * <p>本类只做「能不能用」的判定；真正的两层落账在 {@code AiBillingService} 与
 * {@code IAiCreditService#deductTwoLayer}。纯钱包租户（没有生效订阅）不走本类的预付逻辑，
 * 由调用方沿用既有的钱包余额闸与兜底策略。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiBillingResolver {

    /** 2026-12-30 定价中心 Q5：套餐到期且未开启「自动扣余额」时的统一阻断话术 */
    public static final String SUBSCRIPTION_EXPIRED_MESSAGE =
        "套餐已到期，已停止套餐积分；请续费或购买新套餐；如要继续用钱包余额，请先开启「自动扣余额」。";

    private final IAiCreditService creditService;
    private final TenantWalletService walletService;

    /** 是否已有预付层（生效订阅）。没有=纯钱包租户，开关与预付闸都不参与。 */
    public boolean hasPrepaidLayer(String tenantId) {
        return tenantId != null && !tenantId.isBlank()
            && creditService.activeSubscription(tenantId).isPresent();
    }

    /** 第四层是否允许参与（租户开关 + 平台总闸；无行=关） */
    public boolean walletFallbackEnabled(String tenantId) {
        return creditService.walletFallbackEnabled(tenantId);
    }

    /**
     * 2026-12-30 定价中心 Q5：到期即停主链判定——仅用于无生效预付层的纯钱包入口。
     * 到期且余额兜底关 → true（调用方应阻断并提示续费）；兜底开或未到期 → false（走既有纯钱包逻辑）。
     */
    public boolean subscriptionExpiredBlocked(String tenantId) {
        return creditService.subscriptionExpired(tenantId) && !walletFallbackEnabled(tenantId);
    }

    /**
     * 助手主链进门闸。estimateCredits=本回合估算积分（≥1，按入口快照倍率算）。
     *
     * <p>返回 {@code WALLET_ONLY} 时调用方继续走既有钱包门槛（含欠费地板价）；
     * 返回 {@code PREPAID}/{@code WALLET_FALLBACK} 即放行；{@code blocked=true} 带人话原因。</p>
     */
    public Gate gate(String tenantId, long estimateCredits) {
        return gate(tenantId, estimateCredits, true);
    }

    /**
     * 主链进门闸重载：allowWalletFallback=false 用于「只有积分价、没有人民币价」的模型，
     * 缺口不能拿钱包余额兜底（结算层也不允许），只能买加油包或等周额度恢复。
     */
    public Gate gate(String tenantId, long estimateCredits, boolean allowWalletFallback) {
        String blockedMessage = walletService.walletBlockedMessage(tenantId);
        if (blockedMessage != null) {
            return new Gate(true, blockedMessage, Gate.Source.WALLET_ONLY, 0, 0);
        }
        // 2026-12-30 定价中心 Q5：套餐到期即停——到期且兜底关=阻断提示续费；兜底开=按纯钱包走现有逻辑
        if (creditService.subscriptionExpired(tenantId)) {
            if (!walletFallbackEnabled(tenantId)) {
                return new Gate(true, SUBSCRIPTION_EXPIRED_MESSAGE, Gate.Source.WALLET_ONLY, 0, 0);
            }
            return new Gate(false, null, Gate.Source.WALLET_ONLY, 0, 0);
        }
        if (!hasPrepaidLayer(tenantId)) {
            return new Gate(false, null, Gate.Source.WALLET_ONLY, 0, 0);
        }
        IAiCreditService.CreditSummary s = creditService.summary(tenantId);
        long room = s.prepaidRoom();
        if (room >= estimateCredits) {
            return new Gate(false, null, Gate.Source.PREPAID, room, 0);
        }
        long gap = Math.max(0, estimateCredits - room);
        boolean fallbackOn = allowWalletFallback && walletFallbackEnabled(tenantId);
        if (fallbackOn) {
            // 1 积分=1 分钱：缺口积分换成现金就是 gap/100
            BigDecimal need = BigDecimal.valueOf(gap).movePointLeft(2).setScale(4, RoundingMode.HALF_UP);
            BigDecimal available = walletService.availableBalanceOf(tenantId);
            if (available.signum() > 0 && available.compareTo(need) >= 0) {
                return new Gate(false, null, Gate.Source.WALLET_FALLBACK, room, gap);
            }
            String msg = "套餐额度已用完（本周期剩 " + s.weeklyRemaining() + " 积分，加油包 "
                + s.tankBalance() + " 积分）。「自动扣余额」已开启，但钱包可用 " + HumanText.money(available)
                + " 元不足以支付本回合预计 " + HumanText.money(need) + " 元，请充值后再试。";
            return new Gate(true, msg, Gate.Source.PREPAID, room, gap);
        }
        return new Gate(true, prepaidExhaustedMessage(s, gap, allowWalletFallback), Gate.Source.PREPAID, room, gap);
    }

    /**
     * 后台调用进门闸（Q3=1）：预付费有额度=放行；没有且兜底开着=按钱包余额判；
     * 没有且兜底关着=按该服务自己的 fallback 策略处理（算法降级 / 免费 / 阻断），
     * 绝不放行后再偷偷扣现金。
     */
    public BackgroundGate gateBackground(String tenantId, String serviceCode, BigDecimal estimateCny) {
        // 冻结/停用钱包直接拒绝：即使预付费周池还有额度，也不允许继续消费
        String blockedMessage = walletService.walletBlockedMessage(tenantId);
        if (blockedMessage != null) {
            return BackgroundGate.wallet(FallbackDecision.block(blockedMessage));
        }
        // 2026-12-30 定价中心 Q5：套餐到期即停（后台调用同样先拦；兜底开才走钱包判定）
        if (creditService.subscriptionExpired(tenantId)) {
            if (!walletFallbackEnabled(tenantId)) {
                return BackgroundGate.wallet(FallbackDecision.block(SUBSCRIPTION_EXPIRED_MESSAGE));
            }
            return BackgroundGate.wallet(walletService.checkSufficientOrFallback(tenantId, serviceCode, estimateCny));
        }
        if (!hasPrepaidLayer(tenantId)) {
            return BackgroundGate.wallet(walletService.checkSufficientOrFallback(tenantId, serviceCode, estimateCny));
        }
        IAiCreditService.CreditSummary s = creditService.summary(tenantId);
        if (s.prepaidRoom() > 0) {
            return BackgroundGate.pass();
        }
        if (walletFallbackEnabled(tenantId)) {
            return BackgroundGate.wallet(walletService.checkSufficientOrFallback(tenantId, serviceCode, estimateCny));
        }
        log.info("[AiBilling] 预付费额度用完且余额兜底未开启，后台调用按策略处理: tenant={} service={}",
            tenantId, serviceCode);
        return BackgroundGate.wallet(walletService.fallbackPolicyDecision(tenantId, serviceCode,
            "套餐额度已用完且未开启「自动扣余额」"));
    }

    /** 预付费拦截话术：区分「周池用完」与「窗口顶格」，并明确告诉用户余额为什么没被动。 */
    private String prepaidExhaustedMessage(IAiCreditService.CreditSummary s, long gap) {
        return prepaidExhaustedMessage(s, gap, true);
    }

    private String prepaidExhaustedMessage(IAiCreditService.CreditSummary s, long gap,
                                           boolean allowWalletFallback) {
        String base;
        if (s.weeklyRemaining() <= 0) {
            base = "本周期积分已用完（" + s.weeklyCap() + " 积分/周，按订阅起算每 7 天恢复）";
        } else if (s.windowCap() - s.windowUsed() <= 0) {
            base = "连续使用达到 " + s.windowHours() + " 小时窗口上限（" + s.windowCap() + " 积分）";
        } else {
            base = "套餐额度不足（本周期剩 " + s.weeklyRemaining() + " 积分、加油包 "
                + s.tankBalance() + " 积分，本回合预计还需 " + gap + " 积分）";
        }
        if (!allowWalletFallback) {
            return base + "。当前模型只配置了积分价，不能用钱包余额支付；请购买加油包或等待周额度恢复。";
        }
        return base + "。未开启「自动扣余额」，当前不会扣钱包余额。三个可选出口：购买加油包、"
            + "开启「自动扣余额」（开启后才扣钱包）、或联系管理员充值。";
    }

    /**
     * 主链闸结果。
     *
     * @param source         WALLET_ONLY=没有订阅，调用方走既有钱包闸；PREPAID=预付层足够；
     *                       WALLET_FALLBACK=预付层不够但兜底钱包可用
     * @param prepaidRoom    当前可动用预付积分
     * @param fallbackGap    需要钱包兜底的缺口积分（source=WALLET_FALLBACK 时 >0）
     */
    public record Gate(boolean blocked, String message, Source source, long prepaidRoom, long fallbackGap) {

        public enum Source { WALLET_ONLY, PREPAID, WALLET_FALLBACK }
    }

    /**
     * 后台闸结果：prepaid=true 直接放行；否则看 walletDecision（可能 PASS / ALLOW_FREE /
     * ALGORITHM_FALLBACK / BLOCK）。
     */
    public record BackgroundGate(boolean prepaid, FallbackDecision walletDecision) {

        static BackgroundGate pass() {
            return new BackgroundGate(true, null);
        }

        static BackgroundGate wallet(FallbackDecision decision) {
            return new BackgroundGate(false, decision);
        }
    }
}

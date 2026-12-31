package com.smartdock.service.support;

import com.smartdock.domain.vo.FallbackDecision;
import com.smartdock.service.IAiCreditService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-12-30 定价中心 Q5：套餐到期即停——到期且余额兜底关 → 阻断提示续费；
 * 兜底开 → 按纯钱包走既有逻辑；未到期 → 行为不变。
 */
@Tag("local")
class AiBillingResolverExpiryTest {

    private static final String TENANT = "t-exp";

    private final IAiCreditService creditService = mock(IAiCreditService.class);
    private final TenantWalletService walletService = mock(TenantWalletService.class);
    private final AiBillingResolver resolver = new AiBillingResolver(creditService, walletService);

    @Test
    void 到期且兜底关_主链闸阻断并提示续费() {
        when(walletService.walletBlockedMessage(TENANT)).thenReturn(null);
        when(creditService.subscriptionExpired(TENANT)).thenReturn(true);
        when(creditService.walletFallbackEnabled(TENANT)).thenReturn(false);

        AiBillingResolver.Gate gate = resolver.gate(TENANT, 10L);

        assertThat(gate.blocked()).isTrue();
        assertThat(gate.message())
            .isEqualTo(AiBillingResolver.SUBSCRIPTION_EXPIRED_MESSAGE)
            .contains("套餐已到期").contains("续费")
            .contains("自动扣余额")
            .doesNotContain("余额兜底")
            .doesNotContain("按量计费");
        assertThat(gate.source()).isEqualTo(AiBillingResolver.Gate.Source.WALLET_ONLY);
        verify(creditService, never()).summary(anyString());
    }

    @Test
    void 到期且兜底关_后台闸阻断_不走降级策略() {
        when(walletService.walletBlockedMessage(TENANT)).thenReturn(null);
        when(creditService.subscriptionExpired(TENANT)).thenReturn(true);
        when(creditService.walletFallbackEnabled(TENANT)).thenReturn(false);

        AiBillingResolver.BackgroundGate gate = resolver.gateBackground(TENANT, "AI_ASSISTANT_CHAT", null);

        assertThat(gate.prepaid()).isFalse();
        assertThat(gate.walletDecision().isBlock()).isTrue();
        assertThat(gate.walletDecision().getMessage())
            .isEqualTo(AiBillingResolver.SUBSCRIPTION_EXPIRED_MESSAGE)
            .contains("自动扣余额")
            .doesNotContain("余额兜底");
        verify(walletService, never()).fallbackPolicyDecision(anyString(), anyString(), anyString());
    }

    @Test
    void 到期且兜底开_主链按纯钱包放行_后台按钱包判定() {
        when(walletService.walletBlockedMessage(TENANT)).thenReturn(null);
        when(creditService.subscriptionExpired(TENANT)).thenReturn(true);
        when(creditService.walletFallbackEnabled(TENANT)).thenReturn(true);
        FallbackDecision allowed = FallbackDecision.allowFree();
        when(walletService.checkSufficientOrFallback(TENANT, "AI_ASSISTANT_CHAT", null)).thenReturn(allowed);

        AiBillingResolver.Gate gate = resolver.gate(TENANT, 10L);
        assertThat(gate.blocked()).isFalse();
        assertThat(gate.source()).isEqualTo(AiBillingResolver.Gate.Source.WALLET_ONLY);

        AiBillingResolver.BackgroundGate bg = resolver.gateBackground(TENANT, "AI_ASSISTANT_CHAT", null);
        assertThat(bg.prepaid()).isFalse();
        assertThat(bg.walletDecision().getDecision()).isEqualTo("ALLOW_FREE");
        verify(walletService).checkSufficientOrFallback(TENANT, "AI_ASSISTANT_CHAT", null);
    }

    @Test
    void 未到期_不触发到期阻断_保持既有判定() {
        when(walletService.walletBlockedMessage(TENANT)).thenReturn(null);
        when(creditService.subscriptionExpired(TENANT)).thenReturn(false);

        AiBillingResolver.Gate gate = resolver.gate(TENANT, 10L);

        assertThat(gate.blocked()).isFalse();
        assertThat(gate.source()).isEqualTo(AiBillingResolver.Gate.Source.WALLET_ONLY);
    }

    @Test
    void 深审P0_无预付层主链判定_到期且兜底关返回应阻断() {
        when(creditService.subscriptionExpired(TENANT)).thenReturn(true);
        when(creditService.walletFallbackEnabled(TENANT)).thenReturn(false);

        assertThat(resolver.subscriptionExpiredBlocked(TENANT)).isTrue();
    }

    @Test
    void 深审P0_无预付层主链判定_到期但兜底开不阻断() {
        when(creditService.subscriptionExpired(TENANT)).thenReturn(true);
        when(creditService.walletFallbackEnabled(TENANT)).thenReturn(true);

        assertThat(resolver.subscriptionExpiredBlocked(TENANT)).isFalse();
    }

    @Test
    void 深审P0_无预付层主链判定_未到期不阻断() {
        when(creditService.subscriptionExpired(TENANT)).thenReturn(false);

        assertThat(resolver.subscriptionExpiredBlocked(TENANT)).isFalse();
    }
}

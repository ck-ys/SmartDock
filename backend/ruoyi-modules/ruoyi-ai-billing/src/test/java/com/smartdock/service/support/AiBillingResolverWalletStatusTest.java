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
 * 商业化 P0-2：冻结/停用钱包在预检闸被直接拦截——即使存在生效订阅或兜底策略是 ALLOW_FREE/ADMIN_OVERRIDE，
 * 也不能被放行。正常 ACTIVE 钱包的既有策略语义保持不变。
 */
@Tag("local")
class AiBillingResolverWalletStatusTest {

    private static final String TENANT = "t-a";

    private final IAiCreditService creditService = mock(IAiCreditService.class);
    private final TenantWalletService walletService = mock(TenantWalletService.class);
    private final AiBillingResolver resolver = new AiBillingResolver(creditService, walletService);

    @Test
    void 冻结钱包_主链闸直接阻断_不看订阅也不看兜底策略() {
        when(walletService.walletBlockedMessage(TENANT)).thenReturn("钱包已冻结，无法使用 AI 服务，请联系平台管理员处理");

        AiBillingResolver.Gate gate = resolver.gate(TENANT, 10L);

        assertThat(gate.blocked()).isTrue();
        assertThat(gate.message()).contains("冻结");
        verify(creditService, never()).activeSubscription(anyString());
        verify(creditService, never()).summary(anyString());
    }

    @Test
    void 停用钱包_后台闸直接阻断_不按ALLOW_FREE或ADMIN_OVERRIDE放行() {
        when(walletService.walletBlockedMessage(TENANT)).thenReturn("钱包已停用，无法使用 AI 服务，请联系平台管理员处理");

        AiBillingResolver.BackgroundGate gate = resolver.gateBackground(TENANT, "AI_ASSISTANT_CHAT", null);

        assertThat(gate.prepaid()).isFalse();
        assertThat(gate.walletDecision()).isNotNull();
        assertThat(gate.walletDecision().isBlock()).isTrue();
        assertThat(gate.walletDecision().getMessage()).contains("停用");
        verify(walletService, never()).checkSufficientOrFallback(anyString(), anyString(), any());
        verify(creditService, never()).activeSubscription(anyString());
    }

    @Test
    void 正常ACTIVE钱包_主链闸仍按既有订阅与钱包口径判断() {
        when(walletService.walletBlockedMessage(TENANT)).thenReturn(null);

        AiBillingResolver.Gate gate = resolver.gate(TENANT, 10L);

        assertThat(gate.blocked()).isFalse();
        assertThat(gate.source()).isEqualTo(AiBillingResolver.Gate.Source.WALLET_ONLY);
    }

    @Test
    void 正常ACTIVE钱包_后台闸仍按既有兜底策略判断() {
        when(walletService.walletBlockedMessage(TENANT)).thenReturn(null);
        FallbackDecision allowed = FallbackDecision.allowFree();
        when(walletService.checkSufficientOrFallback(TENANT, "AI_ASSISTANT_CHAT", null)).thenReturn(allowed);

        AiBillingResolver.BackgroundGate gate = resolver.gateBackground(TENANT, "AI_ASSISTANT_CHAT", null);

        assertThat(gate.prepaid()).isFalse();
        assertThat(gate.walletDecision().getDecision()).isEqualTo("ALLOW_FREE");
        verify(walletService).checkSufficientOrFallback(TENANT, "AI_ASSISTANT_CHAT", null);
    }
}

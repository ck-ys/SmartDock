package com.smartdock.service.support;

import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.domain.ServiceChargeRule;
import com.smartdock.domain.TenantWallet;
import com.smartdock.domain.vo.FallbackDecision;
import com.smartdock.mapper.ServiceChargeRuleMapper;
import com.smartdock.mapper.TenantWalletLedgerMapper;
import com.smartdock.mapper.TenantWalletMapper;
import com.smartdock.mapper.WalletAlertStateMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.mapper.SysTenantMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 商业化 P0-2：冻结 / 停用钱包必须在预检和扣减入口被拦截；
 * 既有的 ALLOW_FREE / ADMIN_OVERRIDE 真实业务豁免只对「正常钱包、余额不足」生效。
 */
@Tag("local")
class TenantWalletStatusGuardUnitTest {

    private static final String TENANT = "t1";
    private static final long WALLET_ID = 1001L;

    private final TenantWalletMapper walletMapper = mock(TenantWalletMapper.class);
    private final TenantWalletLedgerMapper ledgerMapper = mock(TenantWalletLedgerMapper.class);
    private final ServiceChargeRuleMapper ruleMapper = mock(ServiceChargeRuleMapper.class);
    private final WalletAlertStateMapper alertStateMapper = mock(WalletAlertStateMapper.class);
    private final SysTenantMapper tenantMapper = mock(SysTenantMapper.class);
    private final BillingGate billingGate = mock(BillingGate.class);

    private TenantWalletService service() {
        return new TenantWalletService(walletMapper, ledgerMapper, ruleMapper, alertStateMapper,
            tenantMapper, billingGate);
    }

    private static TenantWallet wallet(String status, String balance) {
        TenantWallet w = new TenantWallet();
        w.setWalletId(WALLET_ID);
        w.setTenantId(TENANT);
        w.setWalletType("MAIN");
        w.setStatus(status);
        w.setBalanceAmount(new BigDecimal(balance));
        w.setFrozenAmount(BigDecimal.ZERO);
        w.setNegativeAllowed("0");
        w.setCurrency("CNY");
        w.setVersion(0);
        w.setDelFlag("0");
        return w;
    }

    private static ServiceChargeRule rule(String policy) {
        ServiceChargeRule r = new ServiceChargeRule();
        r.setRuleId(1L);
        r.setTenantId("000000");
        r.setServiceCode("AI_ASSISTANT_CHAT");
        r.setFallbackPolicy(policy);
        r.setEnabled("1");
        r.setDelFlag("0");
        return r;
    }

    @Test
    void 冻结钱包_可用余额对外按0计_不能放行预检() {
        when(walletMapper.selectOne(any())).thenReturn(wallet("FROZEN", "100.0000"));

        assertThat(service().availableBalanceOf(TENANT)).isEqualByComparingTo("0");
    }

    @Test
    void 停用钱包_可用余额对外按0计_不能放行预检() {
        when(walletMapper.selectOne(any())).thenReturn(wallet("DISABLED", "100.0000"));

        assertThat(service().availableBalanceOf(TENANT)).isEqualByComparingTo("0");
    }

    @Test
    void 冻结钱包_即使规则ALLOW_FREE也必须阻断() {
        when(ruleMapper.selectList(any())).thenReturn(List.of(rule("ALLOW_FREE")));
        when(walletMapper.selectOne(any())).thenReturn(wallet("FROZEN", "100.0000"));

        FallbackDecision d = service().checkSufficientOrFallback(TENANT, "AI_ASSISTANT_CHAT", new BigDecimal("0.01"));

        assertThat(d.isBlock()).isTrue();
        assertThat(d.getMessage()).contains("冻结");
    }

    @Test
    void 停用钱包_即使规则ADMIN_OVERRIDE也必须阻断() {
        when(ruleMapper.selectList(any())).thenReturn(List.of(rule("ADMIN_OVERRIDE")));
        when(walletMapper.selectOne(any())).thenReturn(wallet("DISABLED", "100.0000"));

        FallbackDecision d = service().checkSufficientOrFallback(TENANT, "AI_ASSISTANT_CHAT", new BigDecimal("0.01"));

        assertThat(d.isBlock()).isTrue();
        assertThat(d.getMessage()).contains("停用");
    }

    @Test
    void 正常钱包余额不足_既有ALLOW_FREE与ADMIN_OVERRIDE豁免照旧生效() {
        when(walletMapper.selectOne(any())).thenReturn(wallet("ACTIVE", "0.0000"));

        when(ruleMapper.selectList(any())).thenReturn(List.of(rule("ALLOW_FREE")));
        assertThat(service().checkSufficientOrFallback(TENANT, "AI_ASSISTANT_CHAT", new BigDecimal("0.01"))
            .getDecision()).isEqualTo("ALLOW_FREE");

        when(ruleMapper.selectList(any())).thenReturn(List.of(rule("ADMIN_OVERRIDE")));
        assertThat(service().checkSufficientOrFallback(TENANT, "AI_ASSISTANT_CHAT", new BigDecimal("0.01"))
            .isPass()).isTrue();
    }

    @Test
    void 条件扣减命中冻结钱包_抛出冻结错误码而不是余额不足() {
        TenantWallet frozen = wallet("FROZEN", "100.0000");
        when(walletMapper.selectOne(any())).thenReturn(frozen);
        when(ledgerMapper.selectOne(any())).thenReturn(null);
        when(walletMapper.conditionalDeduct(eq(WALLET_ID), any())).thenReturn(0);
        when(walletMapper.selectById(WALLET_ID)).thenReturn(frozen);

        assertThatThrownBy(() -> service().deductForAiUsageJoinTx(TENANT, new BigDecimal("0.0200"),
            "AI_ASSISTANT_CHAT", 99L, "idem-frozen"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("冻结")
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(423);
    }

    @Test
    void 条件扣减命中停用钱包_抛出停用错误码() {
        TenantWallet disabled = wallet("DISABLED", "100.0000");
        when(walletMapper.selectOne(any())).thenReturn(disabled);
        when(ledgerMapper.selectOne(any())).thenReturn(null);
        when(walletMapper.conditionalDeduct(eq(WALLET_ID), any())).thenReturn(0);
        when(walletMapper.selectById(WALLET_ID)).thenReturn(disabled);

        assertThatThrownBy(() -> service().deductForAiUsageJoinTx(TENANT, new BigDecimal("0.0200"),
            "AI_ASSISTANT_CHAT", 99L, "idem-disabled"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("停用")
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(423);
    }

    @Test
    void 条件扣减真正余额不足_仍抛出余额不足专用错误码() {
        TenantWallet active = wallet("ACTIVE", "0.0100");
        when(walletMapper.selectOne(any())).thenReturn(active);
        when(ledgerMapper.selectOne(any())).thenReturn(null);
        when(walletMapper.conditionalDeduct(eq(WALLET_ID), any())).thenReturn(0);
        when(walletMapper.selectById(WALLET_ID)).thenReturn(active);

        assertThatThrownBy(() -> service().deductForAiUsageJoinTx(TENANT, new BigDecimal("0.0200"),
            "AI_ASSISTANT_CHAT", 99L, "idem-insufficient"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("额度不足")
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(402);
    }
}

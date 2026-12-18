package com.smartdock.service.support;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.domain.TenantWallet;
import com.smartdock.domain.TenantWalletLedger;
import com.smartdock.mapper.ServiceChargeRuleMapper;
import com.smartdock.mapper.TenantWalletLedgerMapper;
import com.smartdock.mapper.TenantWalletMapper;
import com.smartdock.mapper.WalletAlertStateMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.mapper.SysTenantMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 商业化 P0-1：订单确认入账的钱包内部方法——订单租户与钱包归属不一致拒绝；
 * 同幂等键重复调用不重复加钱。
 */
@Tag("local")
class TenantWalletConfirmedRechargeUnitTest {

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant =
            new MapperBuilderAssistant(new MybatisConfiguration(), "confirm-recharge-test");
        TableInfoHelper.initTableInfo(assistant, TenantWallet.class);
        TableInfoHelper.initTableInfo(assistant, TenantWalletLedger.class);
    }

    private static final long WALLET_ID = 990001L;
    private static final String TENANT_A = "t-a";
    private static final String TENANT_B = "t-b";

    private final TenantWalletMapper walletMapper = mock(TenantWalletMapper.class);
    private final TenantWalletLedgerMapper ledgerMapper = mock(TenantWalletLedgerMapper.class);
    private final TenantWalletService service = new TenantWalletService(walletMapper, ledgerMapper,
        mock(ServiceChargeRuleMapper.class), mock(WalletAlertStateMapper.class),
        mock(SysTenantMapper.class), mock(com.smartdock.aibilling.service.BillingGate.class));

    private static TenantWallet wallet(String tenantId) {
        TenantWallet w = new TenantWallet();
        w.setWalletId(WALLET_ID);
        w.setTenantId(tenantId);
        w.setStatus("ACTIVE");
        w.setBalanceAmount(new BigDecimal("100.0000"));
        w.setFrozenAmount(BigDecimal.ZERO);
        w.setNegativeAllowed("0");
        w.setCurrency("CNY");
        w.setVersion(0);
        w.setDelFlag("0");
        return w;
    }

    @Test
    void 订单租户与钱包归属不一致_403拒绝且不动余额不写流水() {
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A));

        assertThatThrownBy(() -> service.rechargeForConfirmedOrder(WALLET_ID, TENANT_B,
            new BigDecimal("50.00"), "充值订单入账", "order:1", 1L))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));

        verify(walletMapper, never()).update(any(), any());
        verify(ledgerMapper, never()).insert(any(TenantWalletLedger.class));
    }

    @Test
    void 同幂等键已入账_不重复加钱() {
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A));
        TenantWalletLedger existing = new TenantWalletLedger();
        existing.setLedgerId(123L);
        existing.setIdempotencyKey("order:1");
        when(ledgerMapper.selectOne(any())).thenReturn(existing);

        service.rechargeForConfirmedOrder(WALLET_ID, TENANT_A, new BigDecimal("50.00"),
            "充值订单入账", "order:1", 1L);

        verify(walletMapper, never()).update(any(), any());
        verify(ledgerMapper, never()).insert(any(TenantWalletLedger.class));
    }

    @Test
    void 首次确认入账_更新余额并写IN流水() {
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A));
        when(ledgerMapper.selectOne(any())).thenReturn(null);
        when(walletMapper.update(any(), any())).thenReturn(1);
        when(ledgerMapper.insert(any(TenantWalletLedger.class))).thenReturn(1);

        service.rechargeForConfirmedOrder(WALLET_ID, TENANT_A, new BigDecimal("50.00"),
            "充值订单入账", "order:1", 1L);

        verify(walletMapper).update(any(), any());
        verify(ledgerMapper).insert(any(TenantWalletLedger.class));
        verify(walletMapper, never()).conditionalDeduct(anyLong(), any());
    }
}

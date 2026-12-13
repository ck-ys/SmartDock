package org.dromara.test.billing;

import com.smartdock.aibilling.service.BillingCoreProvisioner;
import com.smartdock.domain.TenantWallet;
import com.smartdock.mapper.TenantWalletMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 平台转向 §3.6 ④ / 工单 B3 §6：新租户建一行主钱包。
 *
 * <p>钉四件事：① 新租户插一行 MAIN、tenantId 显式写入（建租户事务没有租户上下文）；
 * ② 列默认值跟表走——只写 tenantId / walletType；③ 已有 MAIN 钱包幂等跳过；
 * ④ 建租户失败要回滚，异常向上传不吞。</p>
 *
 * @author smartdock
 */
@Tag("local")
class BillingCoreProvisionerTest {

    private final TenantWalletMapper walletMapper = mock(TenantWalletMapper.class);

    private BillingCoreProvisioner provisioner() {
        return new BillingCoreProvisioner(walletMapper);
    }

    @Test
    void 新租户_插一行主钱包且只写归属与类型() {
        when(walletMapper.selectCount(any())).thenReturn(0L);

        provisioner().provision("000777");

        ArgumentCaptor<TenantWallet> captor = ArgumentCaptor.forClass(TenantWallet.class);
        verify(walletMapper).insert(captor.capture());
        TenantWallet wallet = captor.getValue();
        assertThat(wallet.getTenantId()).isEqualTo("000777");
        assertThat(wallet.getWalletType()).isEqualTo("MAIN");
        // 其余列（币种/状态/阈值/禁透支/版本）跟表默认值走，代码不代填
        assertThat(wallet.getBalanceAmount()).isNull();
        assertThat(wallet.getStatus()).isNull();
        assertThat(wallet.getLowBalanceThreshold()).isNull();
    }

    @Test
    void 已有主钱包_幂等跳过不重复插() {
        when(walletMapper.selectCount(any())).thenReturn(1L);

        provisioner().provision("000777");

        verify(walletMapper, never()).insert(any(TenantWallet.class));
    }

    @Test
    void 空租户号_直接拒绝且不碰库() {
        assertThatThrownBy(() -> provisioner().provision(" "))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("tenantId");
        verifyNoInteractions(walletMapper);
    }

    @Test
    void 查询异常_向上传不吞() {
        when(walletMapper.selectCount(any())).thenThrow(new RuntimeException("db down"));

        assertThatThrownBy(() -> provisioner().provision("000777"))
            .isInstanceOf(RuntimeException.class)
            .hasMessageContaining("db down");
        verify(walletMapper, never()).insert(any(TenantWallet.class));
    }
}

package com.smartdock.controller;

import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.domain.bo.WalletOperationBo;
import com.smartdock.domain.bo.WalletThresholdBo;
import com.smartdock.domain.vo.TenantWalletVo;
import com.smartdock.service.support.TenantWalletService;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 商业化 P0-1：租户管理员即使被误授 smartdock:wallet:recharge，也不能直接加钱/初始化钱包。
 * 直接调账入口只允许平台管理员（账号 1 / 部署 owner / platform_admin）。
 */
@Tag("local")
class TenantWalletControllerGuardTest {

    private static final long WALLET_ID = 990001L;
    private static final long TENANT_ADMIN_USER_ID = 6001L;

    private final TenantWalletService walletService = mock(TenantWalletService.class);
    private final PermissionService permissionService = mock(PermissionService.class);
    private final BillingGate billingGate = mock(BillingGate.class);
    private final TenantWalletController controller =
        new TenantWalletController(walletService, permissionService, billingGate);

    private static WalletOperationBo rechargeBo() {
        WalletOperationBo bo = new WalletOperationBo();
        bo.setAmount(new BigDecimal("100.00"));
        bo.setReason("租户管理员尝试直接加余额");
        bo.setIdempotencyKey("try-direct-recharge");
        return bo;
    }

    @Test
    void 租户管理员直接手动充值_403且不碰钱包() {
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);
            login.when(LoginHelper::getTenantId).thenReturn("t-a");

            assertThatThrownBy(() -> controller.manualRecharge(WALLET_ID, rechargeBo()))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(walletService, never()).manualRecharge(anyLong(), any());
    }

    @Test
    void 租户管理员初始化主钱包_403且不送体验金() {
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);
            login.when(LoginHelper::getTenantId).thenReturn("t-a");

            assertThatThrownBy(() -> controller.initMain("t-a"))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(walletService, never()).initMainWallet(any());
    }

    @Test
    void 平台管理员手动充值_放行() {
        when(permissionService.isPlatformAdmin(1L)).thenReturn(true);
        TenantWalletVo vo = new TenantWalletVo();
        vo.setWalletId(WALLET_ID);
        when(walletService.manualRecharge(anyLong(), any())).thenReturn(vo);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(1L);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            TenantWalletVo result = controller.manualRecharge(WALLET_ID, rechargeBo()).getData();
            assertThat(result.getWalletId()).isEqualTo(WALLET_ID);
        }
        verify(walletService).manualRecharge(anyLong(), any());
    }

    @Test
    void 租户管理员手动扣减_403且不碰钱包() {
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);
            login.when(LoginHelper::getTenantId).thenReturn("t-a");

            assertThatThrownBy(() -> controller.manualDeduct(WALLET_ID, rechargeBo()))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(walletService, never()).manualDeduct(anyLong(), any());
    }

    @Test
    void 租户管理员修改钱包阈值_403且不碰钱包() {
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        WalletThresholdBo bo = new WalletThresholdBo();
        bo.setLowBalanceThreshold(new BigDecimal("10.00"));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);
            login.when(LoginHelper::getTenantId).thenReturn("t-a");

            assertThatThrownBy(() -> controller.updateThreshold(WALLET_ID, bo))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(walletService, never()).updateThreshold(anyLong(), any());
    }

    @Test
    void 租户管理员修改钱包状态_403且不碰钱包() {
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);
            login.when(LoginHelper::getTenantId).thenReturn("t-a");

            assertThatThrownBy(() -> controller.updateStatus(WALLET_ID, "FROZEN"))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(walletService, never()).updateStatus(anyLong(), any());
    }

    @Test
    void 平台管理员手动扣减阈值状态_放行() {
        when(permissionService.isPlatformAdmin(1L)).thenReturn(true);
        TenantWalletVo vo = new TenantWalletVo();
        vo.setWalletId(WALLET_ID);
        when(walletService.manualDeduct(anyLong(), any())).thenReturn(vo);
        when(walletService.updateThreshold(anyLong(), any())).thenReturn(vo);
        when(walletService.updateStatus(anyLong(), any())).thenReturn(vo);
        WalletThresholdBo thresholdBo = new WalletThresholdBo();
        thresholdBo.setLowBalanceThreshold(new BigDecimal("10.00"));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(1L);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            assertThat(controller.manualDeduct(WALLET_ID, rechargeBo()).getData().getWalletId())
                .isEqualTo(WALLET_ID);
            assertThat(controller.updateThreshold(WALLET_ID, thresholdBo).getData().getWalletId())
                .isEqualTo(WALLET_ID);
            assertThat(controller.updateStatus(WALLET_ID, "FROZEN").getData().getWalletId())
                .isEqualTo(WALLET_ID);
        }
        verify(walletService).manualDeduct(anyLong(), any());
        verify(walletService).updateThreshold(anyLong(), any());
        verify(walletService).updateStatus(anyLong(), any());
    }

    @Test
    void 租户管理员设置计费关闭每日上限_403且不落库() {
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);
            login.when(LoginHelper::getTenantId).thenReturn("t-a");

            assertThatThrownBy(() -> controller.updateClosedBillingCallCap("t-a", 100))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(billingGate, never()).updateClosedCallCap(any(), any());
    }

    @Test
    void 平台管理员设置与读取计费关闭每日上限_放行() {
        when(permissionService.isPlatformAdmin(1L)).thenReturn(true);
        when(billingGate.getClosedCallCap("t-a")).thenReturn(100);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(1L);
            login.when(LoginHelper::getTenantId).thenReturn("000000");

            controller.updateClosedBillingCallCap("t-a", 100);
            assertThat(controller.getClosedBillingCallCap("t-a").getData()).isEqualTo(100);
        }
        verify(billingGate).updateClosedCallCap("t-a", 100);
        verify(billingGate).getClosedCallCap("t-a");
    }
}

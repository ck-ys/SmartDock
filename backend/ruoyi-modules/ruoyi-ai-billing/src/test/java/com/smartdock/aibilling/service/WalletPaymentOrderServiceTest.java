package com.smartdock.aibilling.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.domain.TenantWallet;
import com.smartdock.domain.WalletPaymentOrder;
import com.smartdock.domain.bo.WalletPaymentOrderAddBo;
import com.smartdock.domain.vo.WalletPaymentOrderVo;
import com.smartdock.mapper.TenantWalletMapper;
import com.smartdock.mapper.WalletPaymentOrderMapper;
import com.smartdock.service.support.TenantWalletService;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 商业化 P0-1：租户管理员充值必须走「申请（金额+凭证）→ owner/平台管理员确认入账」。
 * 覆盖：申请只落 PENDING 不动钱包、确认权限/归属、状态只转一次、并发幂等、跨租户与普通成员拒绝。
 */
@Tag("local")
class WalletPaymentOrderServiceTest {

    private static final String TENANT_A = "t-a";
    private static final String TENANT_B = "t-b";
    private static final long ORDER_ID = 880001L;
    private static final long WALLET_ID = 990001L;
    private static final long TENANT_ADMIN_ID = 6001L;
    private static final long PLATFORM_ADMIN_ID = 9001L;
    private static final long MEMBER_ID = 5001L;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(
            new MybatisConfiguration(), "wallet-payment-order-test");
        TableInfoHelper.initTableInfo(assistant, WalletPaymentOrder.class);
        TableInfoHelper.initTableInfo(assistant, TenantWallet.class);
    }

    private final WalletPaymentOrderMapper orderMapper = mock(WalletPaymentOrderMapper.class);
    private final TenantWalletMapper walletMapper = mock(TenantWalletMapper.class);
    private final TenantWalletService walletService = mock(TenantWalletService.class);
    private final PermissionService permissionService = mock(PermissionService.class);
    private final WalletPaymentOrderService service =
        new WalletPaymentOrderService(orderMapper, walletMapper, walletService, permissionService);

    private static WalletPaymentOrderAddBo applyBo() {
        WalletPaymentOrderAddBo bo = new WalletPaymentOrderAddBo();
        bo.setWalletId(WALLET_ID);
        bo.setAmount(new BigDecimal("50.00"));
        bo.setChannel("MANUAL");
        bo.setVoucherNo("  TRX-20261216-001  ");
        bo.setRemark(" 线下转账 ");
        return bo;
    }

    private static TenantWallet wallet(String tenantId) {
        return wallet(tenantId, "ACTIVE");
    }

    private static TenantWallet wallet(String tenantId, String status) {
        TenantWallet w = new TenantWallet();
        w.setWalletId(WALLET_ID);
        w.setTenantId(tenantId);
        w.setWalletType("MAIN");
        w.setStatus(status);
        w.setBalanceAmount(new BigDecimal("100.0000"));
        w.setFrozenAmount(BigDecimal.ZERO);
        w.setCurrency("CNY");
        w.setDelFlag("0");
        return w;
    }

    private static WalletPaymentOrder order(String status, String tenantId) {
        WalletPaymentOrder o = new WalletPaymentOrder();
        o.setOrderId(ORDER_ID);
        o.setTenantId(tenantId);
        o.setWalletId(WALLET_ID);
        o.setOrderNo("WPO-0001");
        o.setChannel("MANUAL");
        o.setAmount(new BigDecimal("50.0000"));
        o.setCurrency("CNY");
        o.setStatus(status);
        o.setVoucherNo("TRX-20261216-001");
        o.setOperatorId(TENANT_ADMIN_ID);
        o.setDelFlag("0");
        return o;
    }

    private static WalletPaymentOrderVo vo(String status) {
        WalletPaymentOrderVo vo = new WalletPaymentOrderVo();
        vo.setOrderId(ORDER_ID);
        vo.setTenantId(TENANT_A);
        vo.setWalletId(WALLET_ID);
        vo.setOrderNo("WPO-0001");
        vo.setChannel("MANUAL");
        vo.setAmount(new BigDecimal("50.0000"));
        vo.setCurrency("CNY");
        vo.setStatus(status);
        if ("PAID".equals(status)) {
            vo.setPayTime(new Date());
        }
        vo.setVoucherNo("TRX-20261216-001");
        return vo;
    }

    private void tenantAdminSession() {
        when(permissionService.isPlatformAdmin(TENANT_ADMIN_ID)).thenReturn(false);
    }

    private void platformAdminSession() {
        when(permissionService.isPlatformAdmin(PLATFORM_ADMIN_ID)).thenReturn(true);
    }

    @Test
    void 租户管理员申请充值_只创建PENDING订单_凭证落库_绝不直接入账() {
        tenantAdminSession();
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A));
        when(orderMapper.insert(any(WalletPaymentOrder.class))).thenAnswer(inv -> {
            WalletPaymentOrder o = inv.getArgument(0);
            o.setOrderId(ORDER_ID);
            return 1;
        });
        when(orderMapper.selectVoById(ORDER_ID)).thenReturn(vo("PENDING"));

        WalletPaymentOrderVo result;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            result = service.add(applyBo());
        }

        ArgumentCaptor<WalletPaymentOrder> captor = ArgumentCaptor.forClass(WalletPaymentOrder.class);
        verify(orderMapper).insert(captor.capture());
        WalletPaymentOrder saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo("PENDING");
        assertThat(saved.getTenantId()).isEqualTo(TENANT_A);
        assertThat(saved.getWalletId()).isEqualTo(WALLET_ID);
        assertThat(saved.getAmount()).isEqualByComparingTo("50.00");
        assertThat(saved.getVoucherNo()).isEqualTo("TRX-20261216-001");
        assertThat(saved.getRemark()).isEqualTo("线下转账");
        assertThat(saved.getOperatorId()).isEqualTo(TENANT_ADMIN_ID);
        assertThat(saved.getPayTime()).isNull();
        assertThat(result.getStatus()).isEqualTo("PENDING");
        verify(walletService, never()).rechargeForConfirmedOrder(any(), anyString(), any(), anyString(),
            anyString(), any());
        verify(walletService, never()).manualRecharge(any(), any());
    }

    @Test
    void 租户管理员不能给别租户钱包申请_403且不落单() {
        tenantAdminSession();
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_B));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);

            assertThatThrownBy(() -> service.add(applyBo()))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(orderMapper, never()).insert(any(WalletPaymentOrder.class));
    }

    @Test
    void 租户管理员确认自己提交的订单_403且不入账() {
        tenantAdminSession();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order("PENDING", TENANT_A));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);

            assertThatThrownBy(() -> service.confirm(ORDER_ID))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(orderMapper, never()).confirmPending(anyLong(), anyLong());
        verify(walletService, never()).rechargeForConfirmedOrder(any(), anyString(), any(), anyString(),
            anyString(), any());
    }

    @Test
    void 跨租户确认_非平台管理员_403拒绝() {
        tenantAdminSession();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order("PENDING", TENANT_B));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);

            assertThatThrownBy(() -> service.confirm(ORDER_ID))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(orderMapper, never()).confirmPending(anyLong(), anyLong());
        verify(walletService, never()).rechargeForConfirmedOrder(any(), anyString(), any(), anyString(),
            anyString(), any());
    }

    @Test
    void 普通成员确认订单_403拒绝() {
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);

            assertThatThrownBy(() -> service.confirm(ORDER_ID))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(walletService, never()).rechargeForConfirmedOrder(any(), anyString(), any(), anyString(),
            anyString(), any());
    }

    @Test
    void 平台管理员确认_PENDING转PAID只入账一次() {
        platformAdminSession();
        WalletPaymentOrder pending = order("PENDING", TENANT_A);
        WalletPaymentOrder paid = order("PAID", TENANT_A);
        // 第一次读 PENDING，第二次（重复确认）读 PAID
        when(orderMapper.selectById(ORDER_ID)).thenReturn(pending, paid);
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A));
        when(orderMapper.confirmPending(eq(ORDER_ID), eq(PLATFORM_ADMIN_ID))).thenReturn(1);
        when(orderMapper.selectVoById(ORDER_ID)).thenReturn(vo("PAID"));

        WalletPaymentOrderVo first;
        WalletPaymentOrderVo second;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            first = service.confirm(ORDER_ID);
            second = service.confirm(ORDER_ID);
        }

        assertThat(first.getStatus()).isEqualTo("PAID");
        assertThat(second.getStatus()).isEqualTo("PAID");
        verify(orderMapper, times(1)).confirmPending(ORDER_ID, PLATFORM_ADMIN_ID);
        verify(walletService, times(1)).rechargeForConfirmedOrder(
            eq(WALLET_ID), eq(TENANT_A), any(BigDecimal.class), anyString(),
            eq("order:" + ORDER_ID), eq(PLATFORM_ADMIN_ID));
    }

    @Test
    void 并发确认_条件更新未命中回读已PAID_幂等返回不重复入账() {
        platformAdminSession();
        WalletPaymentOrder pending = order("PENDING", TENANT_A);
        WalletPaymentOrder paid = order("PAID", TENANT_A);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(pending, paid);
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A));
        when(orderMapper.confirmPending(ORDER_ID, PLATFORM_ADMIN_ID)).thenReturn(0);
        when(orderMapper.selectVoById(ORDER_ID)).thenReturn(vo("PAID"));

        WalletPaymentOrderVo result;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            result = service.confirm(ORDER_ID);
        }

        assertThat(result.getStatus()).isEqualTo("PAID");
        verify(orderMapper, times(1)).confirmPending(ORDER_ID, PLATFORM_ADMIN_ID);
        verify(walletService, never()).rechargeForConfirmedOrder(any(), anyString(), any(), anyString(),
            anyString(), any());
    }

    @Test
    void 已关闭订单确认_409拒绝且不入账() {
        platformAdminSession();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order("CLOSED", TENANT_A));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");

            assertThatThrownBy(() -> service.confirm(ORDER_ID))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        }
        verify(orderMapper, never()).confirmPending(anyLong(), anyLong());
        verify(walletService, never()).rechargeForConfirmedOrder(any(), anyString(), any(), anyString(),
            anyString(), any());
    }

    @Test
    void 同凭证第二笔PENDING被拒_409且不落单() {
        tenantAdminSession();
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A));
        when(orderMapper.selectCount(any())).thenReturn(1L);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);

            assertThatThrownBy(() -> service.add(applyBo()))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("凭证")
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        }
        verify(orderMapper, never()).insert(any(WalletPaymentOrder.class));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<WalletPaymentOrder>> captor =
            ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(orderMapper).selectCount(captor.capture());
        assertThat(captor.getValue().getSqlSegment().toLowerCase())
            .contains("tenant_id").contains("voucher_no");
        assertThat(captor.getValue().getParamNameValuePairs())
            .containsValue(TENANT_A)
            .containsValue("TRX-20261216-001");
    }

    @Test
    void 并发同凭证撞唯一索引_转409人话且不落单() {
        tenantAdminSession();
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A));
        when(orderMapper.selectCount(any())).thenReturn(0L);
        when(orderMapper.insert(any(WalletPaymentOrder.class)))
            .thenThrow(new DuplicateKeyException("duplicate key value violates unique constraint"));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);

            assertThatThrownBy(() -> service.add(applyBo()))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("凭证")
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        }
    }

    @Test
    void 申请金额超过四位小数_400且不落单() {
        tenantAdminSession();
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A));
        WalletPaymentOrderAddBo bo = applyBo();
        bo.setAmount(new BigDecimal("10.12345"));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);

            assertThatThrownBy(() -> service.add(bo))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("4 位小数")
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
        verify(orderMapper, never()).selectCount(any());
        verify(orderMapper, never()).insert(any(WalletPaymentOrder.class));
    }

    @Test
    void 租户管理员关闭待支付订单_允许只改本租户订单() {
        tenantAdminSession();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order("PENDING", TENANT_A));
        when(orderMapper.closePending(ORDER_ID)).thenReturn(1);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            service.close(ORDER_ID);
        }
        verify(orderMapper).closePending(ORDER_ID);

        when(orderMapper.selectById(ORDER_ID)).thenReturn(order("PENDING", TENANT_B));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT_A);
            assertThatThrownBy(() -> service.close(ORDER_ID))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
    }

    @Test
    void 确认时冻结钱包_409拒绝且不转PAID不入账() {
        platformAdminSession();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order("PENDING", TENANT_A));
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A, "FROZEN"));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");

            assertThatThrownBy(() -> service.confirm(ORDER_ID))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("冻结")
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        }
        verify(orderMapper, never()).confirmPending(anyLong(), anyLong());
        verify(walletService, never()).rechargeForConfirmedOrder(any(), anyString(), any(), anyString(),
            anyString(), any());
    }

    @Test
    void 确认时停用钱包_409拒绝且不转PAID不入账() {
        platformAdminSession();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order("PENDING", TENANT_A));
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A, "DISABLED"));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");

            assertThatThrownBy(() -> service.confirm(ORDER_ID))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("停用")
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        }
        verify(orderMapper, never()).confirmPending(anyLong(), anyLong());
        verify(walletService, never()).rechargeForConfirmedOrder(any(), anyString(), any(), anyString(),
            anyString(), any());
    }

    @Test
    void 确认时订单与钱包租户不一致_403拒绝且不转PAID不入账() {
        platformAdminSession();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order("PENDING", TENANT_A));
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_B, "ACTIVE"));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");

            assertThatThrownBy(() -> service.confirm(ORDER_ID))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("租户")
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(orderMapper, never()).confirmPending(anyLong(), anyLong());
        verify(walletService, never()).rechargeForConfirmedOrder(any(), anyString(), any(), anyString(),
            anyString(), any());
    }

    @Test
    void 确认时金额超过四位小数_400拒绝且不转PAID不入账() {
        platformAdminSession();
        WalletPaymentOrder bad = order("PENDING", TENANT_A);
        bad.setAmount(new BigDecimal("50.12345"));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(bad);
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");

            assertThatThrownBy(() -> service.confirm(ORDER_ID))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("4 位小数")
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
        verify(orderMapper, never()).confirmPending(anyLong(), anyLong());
        verify(walletService, never()).rechargeForConfirmedOrder(any(), anyString(), any(), anyString(),
            anyString(), any());
    }

    @Test
    void 确认时金额超过字段范围_400拒绝且不转PAID不入账() {
        platformAdminSession();
        WalletPaymentOrder bad = order("PENDING", TENANT_A);
        bad.setAmount(new BigDecimal("10000000000.00"));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(bad);
        when(walletMapper.selectById(WALLET_ID)).thenReturn(wallet(TENANT_A));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");

            assertThatThrownBy(() -> service.confirm(ORDER_ID))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("过大")
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
        verify(orderMapper, never()).confirmPending(anyLong(), anyLong());
        verify(walletService, never()).rechargeForConfirmedOrder(any(), anyString(), any(), anyString(),
            anyString(), any());
    }
}

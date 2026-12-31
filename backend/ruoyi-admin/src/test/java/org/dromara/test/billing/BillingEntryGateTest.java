package org.dromara.test.billing;

import com.smartdock.config.WalletReconcileProperties;
import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.domain.TenantWallet;
import com.smartdock.domain.vo.WalletReconcileNetVo;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiCreditSubscriptionMapper;
import com.smartdock.mapper.TenantWalletMapper;
import com.smartdock.mapper.WalletReconcileMapper;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.support.AiBillingResolver;
import com.smartdock.service.support.CreditAlertScheduler;
import com.smartdock.service.support.WalletAlertScheduler;
import com.smartdock.service.support.WalletAlertService;
import com.smartdock.service.support.WalletReconcileJob;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.dromara.common.core.utils.SpringUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 平台转向 §4 / 工单 B3 §7-6：计费后台入口接闸（钱包扫描 / 积分扫描 / 对账）。
 *
 * <p>钉两件事：① 计费全关 → 下游 Mapper 零调用；② A 开 B 关 → 只处理 A
 * （钱包告警与对账告警都只对 A 发）。第四个入口 WalletAlertNoticeAdapter 的关闭跳过
 * 由 {@code org.dromara.test.adapter.WalletAlertNoticeAdapterTest} 覆盖。</p>
 *
 * @author smartdock
 */
@Tag("local")
class BillingEntryGateTest {

    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    private final ModuleGate moduleGate = mock(ModuleGate.class);

    @BeforeAll
    static void seedTenantHelperContext() {
        // 调度线程逐租户进 TenantHelper.dynamic；无 Spring 环境时动态租户读开关会炸
        org.springframework.context.ConfigurableApplicationContext ctx =
            org.mockito.Mockito.mock(org.springframework.context.ConfigurableApplicationContext.class);
        org.springframework.core.env.ConfigurableEnvironment env =
            org.mockito.Mockito.mock(org.springframework.core.env.ConfigurableEnvironment.class);
        org.mockito.Mockito.when(env.getProperty("tenant.enable")).thenReturn("true");
        org.mockito.Mockito.when(ctx.getEnvironment()).thenReturn(env);
        org.mockito.Mockito.when(ctx.getBean(org.springframework.core.env.Environment.class)).thenReturn(env);
        new SpringUtils().setApplicationContext(ctx);
    }

    private static TenantWallet wallet(String tenantId, long walletId) {
        TenantWallet wallet = new TenantWallet();
        wallet.setWalletId(walletId);
        wallet.setTenantId(tenantId);
        wallet.setBalanceAmount(BigDecimal.ZERO);
        wallet.setFrozenAmount(BigDecimal.ZERO);
        wallet.setLowBalanceThreshold(BigDecimal.ONE);
        return wallet;
    }

    private static AiCreditSubscription subscription(long id, String tenantId, int daysLeft) {
        AiCreditSubscription sub = new AiCreditSubscription();
        sub.setId(id);
        sub.setTenantId(tenantId);
        sub.setPlanCode("STD");
        sub.setPlanName("标准档");
        sub.setStatus("1");
        sub.setEndTime(Date.from(LocalDate.now(BEIJING).plusDays(daysLeft)
            .atStartOfDay(BEIJING).plusHours(9).toInstant()));
        return sub;
    }

    private static WalletReconcileNetVo netRow(String tenantId, long walletId) {
        WalletReconcileNetVo row = new WalletReconcileNetVo();
        row.setTenantId(tenantId);
        row.setWalletId(walletId);
        row.setBalanceAmount(new BigDecimal("10.00"));
        row.setLedgerNet(new BigDecimal("5.00"));
        return row;
    }

    @Test
    void 钱包扫描_计费全关_下游零调用() {
        when(moduleGate.openTenantIds(ModuleKeys.BILLING)).thenReturn(List.of());
        TenantWalletMapper walletMapper = mock(TenantWalletMapper.class);
        WalletAlertService alertService = mock(WalletAlertService.class);

        new WalletAlertScheduler(walletMapper, alertService, mock(AiCreditSubscriptionMapper.class),
            mock(AiBillingResolver.class), moduleGate).scanLowBalance();

        verifyNoInteractions(walletMapper, alertService);
    }

    @Test
    void 钱包扫描_只处理计费开着的租户() {
        when(moduleGate.openTenantIds(ModuleKeys.BILLING)).thenReturn(List.of("A"));
        TenantWallet open = wallet("A", 1L);
        TenantWallet closed = wallet("B", 2L);
        TenantWalletMapper walletMapper = mock(TenantWalletMapper.class);
        when(walletMapper.selectList(any())).thenReturn(List.of(open, closed));
        WalletAlertService alertService = mock(WalletAlertService.class);
        when(alertService.tryAlert(any(), anyString(), any())).thenReturn(true);
        AiCreditSubscriptionMapper subscriptionMapper = mock(AiCreditSubscriptionMapper.class);
        when(subscriptionMapper.selectCount(any())).thenReturn(0L);

        new WalletAlertScheduler(walletMapper, alertService, subscriptionMapper,
            mock(AiBillingResolver.class), moduleGate).scanLowBalance();

        verify(alertService).tryAlert(same(open), anyString(), any());
        verify(alertService, never()).tryAlert(same(closed), anyString(), any());
    }

    @Test
    void 积分扫描_计费全关_下游零调用() {
        when(moduleGate.openTenantIds(ModuleKeys.BILLING)).thenReturn(List.of());
        AiCreditSubscriptionMapper subscriptionMapper = mock(AiCreditSubscriptionMapper.class);
        WalletAlertService alertService = mock(WalletAlertService.class);

        new CreditAlertScheduler(subscriptionMapper, mock(IAiCreditService.class),
            alertService, mock(AiBillingResolver.class), moduleGate,
            mock(AiCreditLedgerMapper.class)).scanCreditState();

        verifyNoInteractions(subscriptionMapper, alertService);
    }

    @Test
    void 积分扫描_只对计费开着的租户发告警() {
        when(moduleGate.openTenantIds(ModuleKeys.BILLING)).thenReturn(List.of("A"));
        AiCreditSubscription openSub = subscription(1L, "A", 7);
        AiCreditSubscription closedSub = subscription(2L, "B", 7);
        AiCreditSubscriptionMapper subscriptionMapper = mock(AiCreditSubscriptionMapper.class);
        when(subscriptionMapper.selectList(any()))
            .thenReturn(List.of(openSub, closedSub))
            .thenReturn(List.of());
        WalletAlertService alertService = mock(WalletAlertService.class);

        new CreditAlertScheduler(subscriptionMapper, mock(IAiCreditService.class),
            alertService, mock(AiBillingResolver.class), moduleGate,
            mock(AiCreditLedgerMapper.class)).scanCreditState();

        verify(alertService).publishCreditAlert(eq("A"), eq("CREDIT_SUBSCRIPTION_EXPIRING"),
            anyString(), anyString(), anyString(), any(),
            eq("creditSubExpiring:1:" + openSub.getEndTime().getTime() + ":7"));
        verify(alertService, never()).publishCreditAlert(eq("B"), anyString(), anyString(),
            anyString(), anyString(), any(), anyString());
    }

    @Test
    void 对账巡检_计费全关_下游零调用() {
        when(moduleGate.openTenantIds(ModuleKeys.BILLING)).thenReturn(List.of());
        WalletReconcileMapper reconcileMapper = mock(WalletReconcileMapper.class);
        WalletAlertService alertService = mock(WalletAlertService.class);
        WalletReconcileJob job = new WalletReconcileJob(reconcileMapper, alertService,
            new WalletReconcileProperties(), moduleGate);

        job.reconcile();

        verifyNoInteractions(reconcileMapper, alertService);
    }

    @Test
    void 对账巡检_只对计费开着的租户发告警() {
        when(moduleGate.openTenantIds(ModuleKeys.BILLING)).thenReturn(List.of("A"));
        WalletReconcileMapper reconcileMapper = mock(WalletReconcileMapper.class);
        when(reconcileMapper.selectWalletNet()).thenReturn(List.of(netRow("A", 1L), netRow("B", 2L)));
        when(reconcileMapper.selectChainBreaks()).thenReturn(List.of());
        when(reconcileMapper.selectDeductNullByTenant()).thenReturn(List.of());
        when(reconcileMapper.selectAssistantUsageLedgerDiff(any())).thenReturn(List.of());
        WalletAlertService alertService = mock(WalletAlertService.class);
        WalletReconcileJob job = new WalletReconcileJob(reconcileMapper, alertService,
            new WalletReconcileProperties(), moduleGate);

        job.reconcile();

        verify(alertService).publishReconcileAlert(eq("A"), anyString(), anyString(), any());
        verify(alertService, never()).publishReconcileAlert(eq("B"), anyString(), anyString(), any());
    }
}

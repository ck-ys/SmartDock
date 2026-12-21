package org.dromara.test.billing;

import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.assistant.controller.AssistantStatusController;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.infrastructure.AssistantModelFactory;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota;
import com.smartdock.assistant.query.AssistantStatusContextService;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.engine.persist.AssistantRunRecorder;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantFollowupService;
import com.smartdock.assistant.service.AssistantSkillUsageService;
import com.smartdock.assistant.service.AssistantSkillVisibilityService;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.mapper.ServiceChargeRuleMapper;
import com.smartdock.mapper.TenantWalletLedgerMapper;
import com.smartdock.mapper.TenantWalletMapper;
import com.smartdock.mapper.WalletAlertStateMapper;
import com.smartdock.service.support.AiBillingService;
import com.smartdock.service.support.TenantWalletService;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.service.ConfigService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.system.mapper.SysTenantMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 平台转向 §3.4.5 / 工单 B3 §7-5：读计费数据的聚合端点，模块关时给缺省值、不抛异常。
 *
 * <p>钉两件事：① 钱包汇总 → 全零（钱包数 / 余额 / 冻结 / 低于阈值 / 异常）；
 * ② /status → billingEnabled=false、回合上限按「不限」、日预算 0、不读积分年龄列。</p>
 *
 * @author smartdock
 */
@Tag("local")
class BillingAggregateDefaultsTest {

    private static final String TENANT = "000000";
    private static final long USER = 9100000001L;

    @Test
    void 计费关闭_钱包汇总给全零缺省值且不查钱包表() {
        TenantWalletMapper walletMapper = mock(TenantWalletMapper.class);
        BillingGate billingGate = mock(BillingGate.class);
        when(billingGate.isOpen(TENANT)).thenReturn(false);
        TenantWalletService service = new TenantWalletService(walletMapper,
            mock(TenantWalletLedgerMapper.class), mock(ServiceChargeRuleMapper.class),
            mock(WalletAlertStateMapper.class), mock(SysTenantMapper.class), billingGate);

        Map<String, Object> summary;
        try (MockedStatic<LoginHelper> loginHelper = Mockito.mockStatic(LoginHelper.class)) {
            loginHelper.when(LoginHelper::isSuperAdmin).thenReturn(true);
            summary = service.walletSummary(TENANT);
        }

        assertThat(summary.get("walletCount")).isEqualTo(0);
        assertThat(summary.get("totalBalance")).isEqualTo(BigDecimal.ZERO);
        assertThat(summary.get("totalFrozen")).isEqualTo(BigDecimal.ZERO);
        assertThat(summary.get("belowThreshold")).isEqualTo(0L);
        assertThat(summary.get("abnormal")).isEqualTo(0L);
        verifyNoInteractions(walletMapper);
    }

    @Test
    void 计费关闭_状态端点下发限额不生效的缺省值() {
        AssistantConfigService configService = mock(AssistantConfigService.class);
        AssistantDailyQuota dailyQuota = mock(AssistantDailyQuota.class);
        BillingGate billingGate = mock(BillingGate.class);
        AssistantUserQuotaService quotaService = mock(AssistantUserQuotaService.class);
        AssistantWebSearchQuota webSearchQuota = mock(AssistantWebSearchQuota.class);
        AssistantModelFactory modelFactory = mock(AssistantModelFactory.class);
        AiBillingService aiBillingService = mock(AiBillingService.class);

        when(billingGate.isOpen(TENANT)).thenReturn(false);
        when(configService.effective(TENANT)).thenReturn(new AssistantConfigService.EffectiveConfig(
            false, true, 5, new BigDecimal("50.00"), "1", 1000, 10, "0", "小助手", Map.of(), null, Map.of()));
        when(quotaService.billingAwareLimits(TENANT, USER))
            .thenReturn(new AssistantUserQuotaService.BillingAwareLimits(5, 0, false, false, "WALLET", false));
        when(dailyQuota.turnsUsed(TENANT, USER)).thenReturn(3L);
        when(webSearchQuota.searchesUsed(TENANT, USER)).thenReturn(0L);
        when(aiBillingService.assistantCacheHitToday(TENANT, USER)).thenReturn(Map.of("samples", 0));
        when(modelFactory.resolveConfigWithUserChoice(anyString(), any())).thenThrow(new RuntimeException("no model"));

        AssistantStatusController controller = new AssistantStatusController(configService, dailyQuota,
            billingGate, mock(ConversationQueryService.class), quotaService,
            mock(AssistantSkillUsageService.class), mock(AssistantSkillVisibilityService.class),
            webSearchQuota, aiBillingService, mock(ConfigService.class), mock(AssistantRunRecorder.class),
            mock(AssistantFollowupService.class), modelFactory, mock(AssistantStatusContextService.class),
            mock(WorkspaceManager.class), mock(com.smartdock.assistant.support.PlatformAdminResolver.class));

        R<Map<String, Object>> result;
        try (MockedStatic<LoginHelper> loginHelper = Mockito.mockStatic(LoginHelper.class)) {
            loginHelper.when(LoginHelper::getTenantId).thenReturn(TENANT);
            loginHelper.when(LoginHelper::getUserId).thenReturn(USER);
            result = controller.status(null);
        }

        Map<String, Object> data = result.getData();
        assertThat(data.get("billingEnabled")).isEqualTo(false);
        assertThat(data.get("dailyRoundLimitPerUser")).isEqualTo(AssistantUserQuotaService.UNLIMITED_ROUNDS);
        assertThat(data.get("dailyBudgetAmount")).isEqualTo(BigDecimal.ZERO);
        assertThat(data.get("remainingTurnsToday")).isEqualTo(AssistantUserQuotaService.UNLIMITED_ROUNDS - 3L);
        assertThat(data.get("billingMode")).isEqualTo("wallet");
        assertThat(data).doesNotContainKey("creditLimit");
        assertThat(data).doesNotContainKey("creditsUsedToday");
        // 计费关：个人积分列不查
        verify(dailyQuota, never()).creditsUsedToday(anyString(), anyLong());
    }
}

package com.smartdock.aibilling.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiProviderAccess;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiProviderAccessMapper;
import com.smartdock.mapper.AiUsageMapper;
import com.smartdock.mapper.TenantBillingModeMapper;
import com.smartdock.shared.module.domain.ModuleDisableGuard;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q21 billing-layer safety guard:
 * 1) closing the billing module requires at least one usable key in the tenant;
 * 2) a billing-closed tenant may have a platform-admin daily call cap.
 */
@Tag("local")
class BillingClosedGuardTest {

    private static final String TENANT = "t-q21";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "billing-closed-guard-test");
        TableInfoHelper.initTableInfo(assistant, AiProviderAccess.class);
        TableInfoHelper.initTableInfo(assistant, AiConfig.class);
    }

    private final ModuleGate moduleGate = mock(ModuleGate.class);
    private final TenantBillingModeMapper billingModeMapper = mock(TenantBillingModeMapper.class);
    private final AiUsageMapper usageMapper = mock(AiUsageMapper.class);
    private final AiProviderAccessMapper accessMapper = mock(AiProviderAccessMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);

    private BillingGate gate() {
        return new BillingGate(moduleGate, billingModeMapper, usageMapper, accessMapper, aiConfigMapper);
    }

    @Test
    void billingGateImplementsModuleDisableGuardPortForBillingOnly() {
        when(accessMapper.selectCount(any())).thenReturn(0L);
        when(aiConfigMapper.selectCount(any())).thenReturn(0L);
        BillingGate gate = gate();

        assertThat(gate).isInstanceOf(ModuleDisableGuard.class);
        assertThat(((ModuleDisableGuard) gate).moduleKey()).isEqualTo(ModuleKeys.BILLING);
        assertThatThrownBy(() -> ((ModuleDisableGuard) gate).assertCanDisable(TENANT))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));

        when(accessMapper.selectCount(any())).thenReturn(1L);
        assertThatCode(() -> ((ModuleDisableGuard) gate).assertCanDisable(TENANT)).doesNotThrowAnyException();
    }

    @Test
    void closeBillingWithoutUsableKey_isRejected409() {
        when(accessMapper.selectCount(any())).thenReturn(0L);
        when(aiConfigMapper.selectCount(any())).thenReturn(0L);

        assertThatThrownBy(() -> gate().assertCanDisableBilling(TENANT))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不能关闭计费")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
    }

    @Test
    void closeBillingWithBlankTenant_isRejected400() {
        assertThatThrownBy(() -> gate().assertCanDisableBilling(" "))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verifyNoInteractions(accessMapper, aiConfigMapper);
    }

    @Test
    void closeBillingWithEnabledProviderKey_isAllowed() {
        when(accessMapper.selectCount(any())).thenReturn(1L);

        assertThatCode(() -> gate().assertCanDisableBilling(TENANT)).doesNotThrowAnyException();
        verifyNoInteractions(aiConfigMapper);
    }

    @Test
    void closeBillingWithLegacyInlineEnabledKey_isAllowed() {
        when(accessMapper.selectCount(any())).thenReturn(0L);
        when(aiConfigMapper.selectCount(any())).thenReturn(1L);

        assertThatCode(() -> gate().assertCanDisableBilling(TENANT)).doesNotThrowAnyException();
    }

    @Test
    void usableKeyQueriesRequireTenantEnabledAndNonBlankApiKey() {
        when(accessMapper.selectCount(any())).thenReturn(0L);
        when(aiConfigMapper.selectCount(any())).thenReturn(0L);

        assertThatThrownBy(() -> gate().assertCanDisableBilling(TENANT)).isInstanceOf(ServiceException.class);

        ArgumentCaptor<LambdaQueryWrapper<AiProviderAccess>> accessCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(accessMapper).selectCount(accessCaptor.capture());
        String accessSql = accessCaptor.getValue().getSqlSegment();
        assertThat(accessSql).contains("tenant_id").contains("enabled").contains("api_key");
        assertThat(accessSql.toUpperCase()).contains("IS NULL").contains("IS NOT NULL");
        assertThat(accessCaptor.getValue().getParamNameValuePairs().values()).contains(TENANT);

        ArgumentCaptor<LambdaQueryWrapper<AiConfig>> configCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(aiConfigMapper).selectCount(configCaptor.capture());
        String configSql = configCaptor.getValue().getSqlSegment();
        assertThat(configSql).contains("tenant_id").contains("enabled").contains("api_key");
        assertThat(configCaptor.getValue().getParamNameValuePairs().values()).contains(TENANT).contains("1");
    }

    @Test
    void closedTenantWithoutDailyCap_passesAndSkipsUsageCount() {
        when(billingModeMapper.selectDailyCallCap(TENANT)).thenReturn(null);

        assertThatCode(() -> gate().assertClosedBillingCallAllowed(TENANT)).doesNotThrowAnyException();
        verifyNoInteractions(usageMapper);
    }

    @Test
    void closedTenantUnderDailyCap_passesAndCountsTodaySuccessCalls() {
        when(billingModeMapper.selectDailyCallCap(TENANT)).thenReturn(5);
        when(usageMapper.countSuccessSince(eq(TENANT), any(Date.class))).thenReturn(4L);
        ZonedDateTime before = LocalDate.now(ZONE).atStartOfDay(ZONE);

        assertThatCode(() -> gate().assertClosedBillingCallAllowed(TENANT)).doesNotThrowAnyException();
        ZonedDateTime after = LocalDate.now(ZONE).atStartOfDay(ZONE);

        ArgumentCaptor<Date> sinceCaptor = ArgumentCaptor.forClass(Date.class);
        verify(usageMapper).countSuccessSince(eq(TENANT), sinceCaptor.capture());
        assertThat(sinceCaptor.getValue().toInstant()).isIn(before.toInstant(), after.toInstant());
    }

    @Test
    void closedTenantAtDailyCap_isRejected429WithHumanMessage() {
        when(billingModeMapper.selectDailyCallCap(TENANT)).thenReturn(3);
        when(usageMapper.countSuccessSince(eq(TENANT), any(Date.class))).thenReturn(3L);

        assertThatThrownBy(() -> gate().assertClosedBillingCallAllowed(TENANT))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("每日")
            .hasMessageContaining("上限")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(429));
    }

    @Test
    void closedTenantOverDailyCap_isRejected429() {
        when(billingModeMapper.selectDailyCallCap(TENANT)).thenReturn(3);
        when(usageMapper.countSuccessSince(eq(TENANT), any(Date.class))).thenReturn(9L);

        assertThatThrownBy(() -> gate().assertClosedBillingCallAllowed(TENANT))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(429));
    }

    @Test
    void updateDailyCap_nonPositiveValue_isRejected400AndNotPersisted() {
        assertThatThrownBy(() -> gate().updateClosedCallCap(TENANT, 0))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> gate().updateClosedCallCap(TENANT, -1))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verifyNoInteractions(billingModeMapper);
    }

    @Test
    void updateDailyCap_positiveValueUpsertsWithOperatorAndTime() {
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(77L);

            gate().updateClosedCallCap(TENANT, 100);
        }
        verify(billingModeMapper).upsertDailyCallCap(eq(TENANT), eq(100), eq(77L), any(Date.class));
    }

    @Test
    void updateDailyCap_nullValueClearsCap() {
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(77L);

            gate().updateClosedCallCap(TENANT, null);
        }
        verify(billingModeMapper).upsertDailyCallCap(eq(TENANT), isNull(), eq(77L), any(Date.class));
    }

    @Test
    void getDailyCap_readsTenantCap() {
        when(billingModeMapper.selectDailyCallCap(TENANT)).thenReturn(50);

        assertThat(gate().getClosedCallCap(TENANT)).isEqualTo(50);
    }
}

package com.smartdock.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.aibilling.service.IAiModelRateService;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiModelPrice;
import com.smartdock.domain.vo.AiConfigVo;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiModelHealthMapper;
import com.smartdock.mapper.AiProviderAccessMapper;
import com.smartdock.mapper.AiUsageMapper;
import com.smartdock.mapper.AssistantBackendDefaultMapper;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.AiChatClientFactory;
import com.smartdock.service.support.AiProviderProbeClient;
import com.smartdock.service.support.ProviderKeyPool;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 模型倍率接线测试（2026-12-17 模型倍率板）：AiConfigServiceImpl.enrichWithPrice
 * 必须把标准轮成本与租户厂商倍率交给 fillRate；读失败按 1.00/默认成本兜底，不阻断列表。
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
class AiConfigServiceModelRateWiringTest {

    @Mock private AiConfigMapper aiConfigMapper;
    @Mock private AiProviderAccessMapper accessMapper;
    @Mock private AiChatClientFactory chatClientFactory;
    @Mock private AiProviderProbeClient providerProbeClient;
    @Mock private IAiModelPriceService modelPriceService;
    @Mock private ProviderKeyPool keyPool;
    @Mock private AssistantBackendDefaultMapper backendDefaultMapper;
    @Mock private AiModelHealthMapper healthMapper;
    @Mock private AiUsageMapper usageMapper;
    @Mock private PermissionService permissionService;
    @Mock private IAiModelRateService modelRateService;

    @Mock
    private com.smartdock.service.IAiCreditService creditService;

    private AiConfigServiceImpl service() {
        return new AiConfigServiceImpl(aiConfigMapper, accessMapper, chatClientFactory,
            providerProbeClient, modelPriceService, keyPool, backendDefaultMapper,
            healthMapper, usageMapper, permissionService, modelRateService, creditService, event -> {});
    }

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), "ai-config-rate-wiring"), AiConfig.class);
    }

    private static void stubIgnore(MockedStatic<TenantHelper> tenant) {
        tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
    }

    private static AiConfigVo row() {
        AiConfigVo vo = new AiConfigVo();
        vo.setConfigId(1L);
        vo.setTenantId("t1");
        vo.setProvider("DEEPSEEK");
        vo.setModelName("deepseek-chat");
        vo.setBillingMode("OFFICIAL_TOKEN");
        return vo;
    }

    private static AiModelPrice price() {
        AiModelPrice p = new AiModelPrice();
        p.setCurrency("CNY");
        p.setInputPricePerMillion(new BigDecimal("2.0"));
        p.setOutputPricePerMillion(new BigDecimal("8.0"));
        return p;
    }

    @Test
    void 列表下发时把标准轮成本与厂商倍率交给fillRate() {
        AiConfigVo vo = row();
        AiModelPrice price = price();
        when(aiConfigMapper.selectVoList(any())).thenReturn(List.of(vo));
        when(modelPriceService.findEffectivePrice("t1", "DEEPSEEK", "deepseek-chat")).thenReturn(price);
        when(modelRateService.standardRoundCost()).thenReturn(new BigDecimal("0.05"));
        when(modelRateService.providerMultipliers("t1")).thenReturn(Map.of("DEEPSEEK", new BigDecimal("1.20")));

        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            List<AiConfigVo> rows = service().listUsableWithPrice("t1", "CHAT");
            assertThat(rows).hasSize(1);
            assertThat(rows.get(0).getInputPricePerMillion()).isEqualByComparingTo(new BigDecimal("2.0"));
            assertThat(rows.get(0).getCurrency()).isEqualTo("CNY");
            verify(modelRateService).fillRate(same(vo), same(price),
                eq(new BigDecimal("0.05")), eq(new BigDecimal("1.20")));
        }
    }

    @Test
    void 厂商倍率读失败时按100兜底_仍计算模型倍率() {
        AiConfigVo vo = row();
        AiModelPrice price = price();
        when(aiConfigMapper.selectVoList(any())).thenReturn(List.of(vo));
        when(modelPriceService.findEffectivePrice("t1", "DEEPSEEK", "deepseek-chat")).thenReturn(price);
        when(modelRateService.standardRoundCost()).thenReturn(new BigDecimal("0.05"));
        when(modelRateService.providerMultipliers("t1")).thenThrow(new RuntimeException("db down"));

        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            service().listUsableWithPrice("t1", "CHAT");
            verify(modelRateService).fillRate(same(vo), same(price),
                eq(new BigDecimal("0.05")), eq(new BigDecimal("1.00")));
        }
    }

    @Test
    void 标准轮成本读失败时按默认005兜底_列表不中断() {
        AiConfigVo vo = row();
        AiModelPrice price = price();
        when(aiConfigMapper.selectVoList(any())).thenReturn(List.of(vo));
        when(modelPriceService.findEffectivePrice("t1", "DEEPSEEK", "deepseek-chat")).thenReturn(price);
        when(modelRateService.standardRoundCost()).thenThrow(new RuntimeException("db down"));
        when(modelRateService.providerMultipliers("t1")).thenReturn(Map.of());

        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            service().listUsableWithPrice("t1", "CHAT");
            verify(modelRateService).fillRate(same(vo), same(price),
                eq(new BigDecimal("0.05")), eq(new BigDecimal("1.00")));
        }
    }
}

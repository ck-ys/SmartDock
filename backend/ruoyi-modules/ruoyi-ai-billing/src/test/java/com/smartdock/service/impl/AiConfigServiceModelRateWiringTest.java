package com.smartdock.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.aibilling.service.IAiModelRateService;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiModelPrice;
import com.smartdock.domain.bo.AiConfigBo;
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
import org.apache.ibatis.reflection.SystemMetaObject;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.BeanUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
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
    static void initTableInfo() throws Exception {
        // 两组测试共用 MapstructUtils 的静态转换器，首次加载时需在 Mockito 用例外初始化。
        AiProviderAccessServiceImplListAllKeysUnitTest.initConverterAndTableInfo();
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
    void 手工重存同一免费价也要更新版本并撤销自动来源_冲突不得成功() {
        AiConfig origin = new AiConfig();
        origin.setConfigId(7L);
        origin.setTenantId("t1");
        origin.setProvider("ZHIPU");
        origin.setModelName("glm-5.3");
        origin.setCreditPricingMode("FREE");
        origin.setCreditInputPerMillion(BigDecimal.ZERO);
        origin.setCreditCachedInputPerMillion(BigDecimal.ZERO);
        origin.setCreditOutputPerMillion(BigDecimal.ZERO);
        // 同一用例也可在尚无来源列的旧版本上重放。
        var stored = SystemMetaObject.forObject(origin);
        if (stored.hasSetter("creditPriceVersion")) {
            stored.setValue("creditPriceVersion", 5L);
            stored.setValue("creditAutoFreeVersion", 5L);
        }
        AiConfigBo edit = new AiConfigBo();
        BeanUtils.copyProperties(origin, edit);
        List<LambdaUpdateWrapper<AiConfig>> writes = new ArrayList<>();
        when(aiConfigMapper.selectById(7L)).thenReturn(origin);
        lenient().when(aiConfigMapper.updateById(any(AiConfig.class))).thenReturn(1);
        when(aiConfigMapper.update(any(), any())).thenAnswer(inv -> {
            writes.add(inv.getArgument(1));
            return writes.size() == 1 ? 1 : 0;
        });
        assertThat(saveEdit(edit)).isTrue();
        var write = writes.getFirst();
        assertThat(write.getSqlSegment()).contains("tenant_id", "config_id", "credit_price_version");
        assertThat(write.getSqlSet()).contains("credit_pricing_mode", "credit_auto_free_version", "credit_price_version");
        assertThat(write.getParamNameValuePairs().values()).contains("FREE", "t1", 7L, 5L, 6L);
        var marker = Pattern.compile("credit_auto_free_version=#\\{ew.paramNameValuePairs\\.(\\w+)")
            .matcher(write.getSqlSet());
        assertThat(marker.find()).isTrue();
        assertThat(write.getParamNameValuePairs()).containsEntry(marker.group(1), null);
        assertThatThrownBy(() -> saveEdit(edit)).isInstanceOf(ServiceException.class).hasMessageContaining("冲突");
    }

    @Test
    void 自动免费后手动改成按量价_保留上次自动版本直到明确清空积分价() {
        AiConfig origin = new AiConfig();
        origin.setConfigId(7L);
        origin.setTenantId("t1");
        origin.setProvider("ZHIPU");
        origin.setModelName("glm-5.3");
        origin.setCreditPricingMode("FREE");
        origin.setCreditPriceVersion(5L);
        origin.setCreditAutoFreeVersion(5L);
        when(aiConfigMapper.selectById(7L)).thenReturn(origin);
        when(aiConfigMapper.update(any(), any())).thenAnswer(inv -> {
            LambdaUpdateWrapper<AiConfig> write = inv.getArgument(1);
            var marker = Pattern.compile("credit_auto_free_version=#\\{ew.paramNameValuePairs\\.(\\w+)")
                .matcher(write.getSqlSet());
            assertThat(marker.find()).isTrue();
            var values = write.getParamNameValuePairs();
            assertThat(values).containsEntry(marker.group(1), values.containsValue("TOKEN") ? 5L : null);
            return 1;
        });
        for (String mode : List.of("TOKEN", "TOKEN", "")) {
            AiConfigBo edit = new AiConfigBo();
            BeanUtils.copyProperties(origin, edit);
            edit.setCreditPricingMode(mode);
            edit.setCreditInputPerMillion(new BigDecimal("900"));
            edit.setCreditOutputPerMillion(new BigDecimal("900"));
            assertThat(saveEdit(edit)).isTrue();
            origin.setCreditPricingMode(mode);
            origin.setCreditPriceVersion(origin.getCreditPriceVersion() + 1);
        }
    }

    @Test
    void 只提交启用状态不回写缺省价格或撤销免费来源() {
        AiConfigBo edit = new AiConfigBo();
        edit.setConfigId(7L);
        edit.setTenantId("t1");
        edit.setProvider("ZHIPU");
        edit.setModelName("glm-5.3");
        edit.setEnabled("0");
        AiConfig origin = new AiConfig();
        BeanUtils.copyProperties(edit, origin);
        origin.setBillingMode("FIXED_PER_CALL");
        origin.setUnitPricePerCall(BigDecimal.ZERO);
        when(aiConfigMapper.selectById(7L)).thenReturn(origin);
        when(aiConfigMapper.updateById(any(AiConfig.class))).thenAnswer(inv -> {
            AiConfig patch = inv.getArgument(0);
            assertThat(patch.getBillingMode()).isNull();
            assertThat(patch.getServiceFeeRate()).isNull();
            assertThat(patch.getCreditPricingMode()).isNull();
            assertThat(patch.getEnabled()).isEqualTo("0");
            return 1;
        });
        assertThat(saveEdit(edit)).isTrue();
    }

    private boolean saveEdit(AiConfigBo edit) {
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class);
             MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<MapstructUtils> converter = mockStatic(MapstructUtils.class)) {
            stubIgnore(tenant);
            login.when(LoginHelper::getTenantId).thenReturn("t1");
            converter.when(() -> MapstructUtils.convert(edit, AiConfig.class)).thenAnswer(inv -> {
                AiConfig patch = new AiConfig();
                BeanUtils.copyProperties(edit, patch);
                return patch;
            });
            return service().updateByBo(edit);
        }
    }

    @Test
    void 旧倍率入口写入也要核对租户和价格版本_零行返回冲突() {
        AiConfig origin = new AiConfig();
        origin.setConfigId(7L);
        origin.setTenantId("t1");
        when(aiConfigMapper.selectById(7L)).thenReturn(origin);
        when(aiConfigMapper.update(any(), any())).thenAnswer(inv -> {
            LambdaUpdateWrapper<AiConfig> write = inv.getArgument(1);
            assertThat(write.getSqlSegment()).contains("tenant_id", "config_id", "credit_price_version");
            assertThat(write.getSqlSet()).contains("credit_multiplier", "credit_price_version", "credit_auto_free_version");
            return 0;
        });
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            AiCreditServiceImpl legacy = new AiCreditServiceImpl(null, null, null, null, aiConfigMapper,
                null, null, null, null);
            assertThatThrownBy(() -> legacy.updateModelMultiplier("t1", 7L, BigDecimal.TEN))
                .isInstanceOf(ServiceException.class).hasMessageContaining("冲突");
        }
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

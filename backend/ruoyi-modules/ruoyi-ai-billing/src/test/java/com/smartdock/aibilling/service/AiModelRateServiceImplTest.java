package com.smartdock.aibilling.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.aibilling.domain.model.AiProviderRate;
import com.smartdock.aibilling.domain.vo.AiProviderRateVo;
import com.smartdock.aibilling.mapper.AiProviderRateMapper;
import com.smartdock.domain.AiModelPrice;
import com.smartdock.domain.vo.AiConfigVo;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.SysConfig;
import org.dromara.system.mapper.SysConfigMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 模型倍率展示服务单测（2026-12-17 模型倍率板 Q1-1 / Q2-1）。
 *
 * <p>覆盖：标准轮成本读写与默认/坏值兜底、厂商倍率 upsert/校验/默认值、
 * 模型倍率下发（正常/免费/缺价/厂商倍率叠加/标准成本变化）。</p>
 */
@Tag("local")
class AiModelRateServiceImplTest {

    private final AiProviderRateMapper providerRateMapper = mock(AiProviderRateMapper.class);
    private final SysConfigMapper sysConfigMapper = mock(SysConfigMapper.class);

    private AiModelRateServiceImpl service() {
        return new AiModelRateServiceImpl(providerRateMapper, sysConfigMapper);
    }

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), "ai-provider-rate-test"), AiProviderRate.class);
        TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), "sys-config-rate-test"), SysConfig.class);
    }

    private static void stubIgnore(MockedStatic<TenantHelper> tenant) {
        tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
    }

    private static SysConfig sysConfig(String value) {
        SysConfig c = new SysConfig();
        c.setConfigId(9L);
        c.setTenantId("000000");
        c.setConfigKey(AiModelRateServiceImpl.STANDARD_ROUND_COST_KEY);
        c.setConfigValue(value);
        return c;
    }

    private static AiProviderRate providerRate(Long id, String tenantId, String provider, BigDecimal multiplier) {
        AiProviderRate r = new AiProviderRate();
        r.setId(id);
        r.setTenantId(tenantId);
        r.setProvider(provider);
        r.setProviderMultiplier(multiplier);
        r.setDelFlag("0");
        return r;
    }

    private static AiModelPrice price(String currency, String input, String output) {
        AiModelPrice p = new AiModelPrice();
        p.setCurrency(currency);
        p.setInputPricePerMillion(input == null ? null : new BigDecimal(input));
        p.setOutputPricePerMillion(output == null ? null : new BigDecimal(output));
        return p;
    }

    private static AiConfigVo config(String billingMode, BigDecimal unitPricePerCall) {
        AiConfigVo vo = new AiConfigVo();
        vo.setTenantId("t1");
        vo.setProvider("DEEPSEEK");
        vo.setModelName("deepseek-chat");
        vo.setBillingMode(billingMode);
        vo.setUnitPricePerCall(unitPricePerCall);
        return vo;
    }

    /* ===== 标准轮成本 ===== */

    @Test
    void 标准轮成本_无配置行回落默认005() {
        when(sysConfigMapper.selectOne(any())).thenReturn(null);
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            assertThat(service().standardRoundCost()).isEqualByComparingTo(new BigDecimal("0.05"));
        }
    }

    @Test
    void 标准轮成本_读取平台配置值() {
        when(sysConfigMapper.selectOne(any())).thenReturn(sysConfig("0.08"));
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            assertThat(service().standardRoundCost()).isEqualByComparingTo(new BigDecimal("0.08"));
        }
    }

    @Test
    void 标准轮成本_配置坏值回落默认005() {
        when(sysConfigMapper.selectOne(any())).thenReturn(sysConfig("0"));
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            assertThat(service().standardRoundCost()).isEqualByComparingTo(new BigDecimal("0.05"));
        }
    }

    @Test
    void 标准轮成本_读库异常回落默认005() {
        when(sysConfigMapper.selectOne(any())).thenThrow(new RuntimeException("db down"));
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            assertThat(service().standardRoundCost()).isEqualByComparingTo(new BigDecimal("0.05"));
        }
    }

    @Test
    void 标准轮成本_保存校验范围_越界或空拒绝() {
        assertThatThrownBy(() -> service().updateStandardRoundCost(null))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> service().updateStandardRoundCost(new BigDecimal("0.00009")))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> service().updateStandardRoundCost(new BigDecimal("1000.01")))
            .isInstanceOf(ServiceException.class);
        verify(sysConfigMapper, never()).updateById(any(SysConfig.class));
        verify(sysConfigMapper, never()).insert(any(SysConfig.class));
    }

    @Test
    void 标准轮成本_已有行更新_不新增() {
        when(sysConfigMapper.selectOne(any())).thenReturn(sysConfig("0.05"));
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            service().updateStandardRoundCost(new BigDecimal("0.08"));
        }
        ArgumentCaptor<SysConfig> captor = ArgumentCaptor.forClass(SysConfig.class);
        verify(sysConfigMapper).updateById(captor.capture());
        assertThat(captor.getValue().getConfigId()).isEqualTo(9L);
        assertThat(captor.getValue().getConfigValue()).isEqualTo("0.08");
        verify(sysConfigMapper, never()).insert(any(SysConfig.class));
    }

    @Test
    void 标准轮成本_无行插入平台行() {
        when(sysConfigMapper.selectOne(any())).thenReturn(null);
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            service().updateStandardRoundCost(new BigDecimal("0.0800"));
        }
        ArgumentCaptor<SysConfig> captor = ArgumentCaptor.forClass(SysConfig.class);
        verify(sysConfigMapper).insert(captor.capture());
        SysConfig row = captor.getValue();
        assertThat(row.getTenantId()).isEqualTo(AiModelRateServiceImpl.PLATFORM_TENANT_ID);
        assertThat(row.getConfigKey()).isEqualTo(AiModelRateServiceImpl.STANDARD_ROUND_COST_KEY);
        assertThat(row.getConfigValue()).isEqualTo("0.08");
        assertThat(row.getConfigType()).isEqualTo("N");
    }

    /* ===== 厂商倍率 ===== */

    @Test
    void 厂商倍率_未配置默认100_配置值生效_脏值回落100() {
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            when(providerRateMapper.selectOne(any())).thenReturn(null);
            assertThat(service().providerMultiplier("t1", "DEEPSEEK"))
                .isEqualByComparingTo(new BigDecimal("1.00"));

            when(providerRateMapper.selectOne(any()))
                .thenReturn(providerRate(1L, "t1", "DEEPSEEK", new BigDecimal("1.50")));
            assertThat(service().providerMultiplier("t1", "DEEPSEEK"))
                .isEqualByComparingTo(new BigDecimal("1.50"));

            when(providerRateMapper.selectOne(any()))
                .thenReturn(providerRate(1L, "t1", "DEEPSEEK", BigDecimal.ZERO));
            assertThat(service().providerMultiplier("t1", "DEEPSEEK"))
                .isEqualByComparingTo(new BigDecimal("1.00"));
        }
    }

    @Test
    void 厂商倍率_空租户或空厂商回默认100_不查库() {
        assertThat(service().providerMultiplier(null, "DEEPSEEK"))
            .isEqualByComparingTo(new BigDecimal("1.00"));
        assertThat(service().providerMultiplier("t1", " "))
            .isEqualByComparingTo(new BigDecimal("1.00"));
        verify(providerRateMapper, never()).selectOne(any());
    }

    @Test
    void 厂商倍率_批量读取返回映射() {
        when(providerRateMapper.selectList(any())).thenReturn(List.of(
            providerRate(1L, "t1", "DEEPSEEK", new BigDecimal("1.20")),
            providerRate(2L, "t1", "QWEN", new BigDecimal("0.80")),
            providerRate(3L, "t1", "OPENAI", BigDecimal.ZERO)));
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            Map<String, BigDecimal> rates = service().providerMultipliers("t1");
            assertThat(rates.get("DEEPSEEK")).isEqualByComparingTo(new BigDecimal("1.20"));
            assertThat(rates.get("QWEN")).isEqualByComparingTo(new BigDecimal("0.80"));
            assertThat(rates.get("OPENAI")).isEqualByComparingTo(new BigDecimal("1.00"));
        }
    }

    @Test
    void 厂商倍率_读库异常回默认100() {
        when(providerRateMapper.selectOne(any())).thenThrow(new RuntimeException("db down"));
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            assertThat(service().providerMultiplier("t1", "DEEPSEEK"))
                .isEqualByComparingTo(new BigDecimal("1.00"));
        }
    }

    @Test
    void 厂商倍率_保存校验范围_越界或空拒绝() {
        assertThatThrownBy(() -> service().saveProviderRate("t1", "DEEPSEEK", null))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> service().saveProviderRate("t1", "DEEPSEEK", new BigDecimal("0.009")))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> service().saveProviderRate("t1", "DEEPSEEK", new BigDecimal("100.01")))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> service().saveProviderRate(" ", "DEEPSEEK", new BigDecimal("1.2")))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> service().saveProviderRate("t1", " ", new BigDecimal("1.2")))
            .isInstanceOf(ServiceException.class);
        verify(providerRateMapper, never()).insert(any(AiProviderRate.class));
        verify(providerRateMapper, never()).updateById(any(AiProviderRate.class));
    }

    @Test
    void 厂商倍率_不存在插入_按四位小数落库() {
        when(providerRateMapper.selectOne(any())).thenReturn(null);
        AiProviderRateVo vo;
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            vo = service().saveProviderRate("t1", "DEEPSEEK", new BigDecimal("1.2"));
        }
        ArgumentCaptor<AiProviderRate> captor = ArgumentCaptor.forClass(AiProviderRate.class);
        verify(providerRateMapper).insert(captor.capture());
        AiProviderRate row = captor.getValue();
        assertThat(row.getTenantId()).isEqualTo("t1");
        assertThat(row.getProvider()).isEqualTo("DEEPSEEK");
        assertThat(row.getProviderMultiplier()).isEqualByComparingTo(new BigDecimal("1.2000"));
        assertThat(row.getProviderMultiplier().scale()).isEqualTo(4);
        assertThat(row.getDelFlag()).isEqualTo("0");
        assertThat(vo.getProviderMultiplier()).isEqualByComparingTo(new BigDecimal("1.2000"));
        verify(providerRateMapper, never()).updateById(any(AiProviderRate.class));
    }

    @Test
    void 厂商倍率_已存在更新_不新增() {
        when(providerRateMapper.selectOne(any()))
            .thenReturn(providerRate(5L, "t1", "DEEPSEEK", new BigDecimal("1.00")));
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            service().saveProviderRate("t1", "DEEPSEEK", new BigDecimal("1.25"));
        }
        ArgumentCaptor<AiProviderRate> captor = ArgumentCaptor.forClass(AiProviderRate.class);
        verify(providerRateMapper).updateById(captor.capture());
        assertThat(captor.getValue().getId()).isEqualTo(5L);
        assertThat(captor.getValue().getProviderMultiplier()).isEqualByComparingTo(new BigDecimal("1.2500"));
        verify(providerRateMapper, never()).insert(any(AiProviderRate.class));
    }

    @Test
    void 厂商倍率_查询未配置回100() {
        when(providerRateMapper.selectOne(any())).thenReturn(null);
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            AiProviderRateVo vo = service().getProviderRate("t1", "DEEPSEEK");
            assertThat(vo.getTenantId()).isEqualTo("t1");
            assertThat(vo.getProvider()).isEqualTo("DEEPSEEK");
            assertThat(vo.getProviderMultiplier()).isEqualByComparingTo(new BigDecimal("1.00"));
        }
    }

    /* ===== fillRate：模型选择器/厂商详情模型卡下发 ===== */

    @Test
    void fillRate_正常_模型倍率与最终倍率叠加() {
        AiConfigVo vo = config("OFFICIAL_TOKEN", null);
        service().fillRate(vo, price("CNY", "2.0", "8.0"), new BigDecimal("0.05"), new BigDecimal("1.20"));
        assertThat(vo.getProviderMultiplier()).isEqualByComparingTo(new BigDecimal("1.20"));
        assertThat(vo.getFree()).isFalse();
        assertThat(vo.getCostKnown()).isTrue();
        assertThat(vo.getModelMultiplier()).isEqualByComparingTo(new BigDecimal("0.93"));
        // 0.93 × 1.20 = 1.116 → 1.12
        assertThat(vo.getFinalMultiplier()).isEqualByComparingTo(new BigDecimal("1.12"));
    }

    @Test
    void fillRate_免费档显示000_厂商倍率不改变零() {
        AiConfigVo vo = config("FIXED_PER_CALL", BigDecimal.ZERO);
        service().fillRate(vo, null, new BigDecimal("0.05"), new BigDecimal("2.00"));
        assertThat(vo.getFree()).isTrue();
        assertThat(vo.getCostKnown()).isTrue();
        assertThat(vo.getModelMultiplier()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(vo.getFinalMultiplier()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(vo.getProviderMultiplier()).isEqualByComparingTo(new BigDecimal("2.00"));
    }

    @Test
    void fillRate_显式积分价覆盖旧免费_且不依赖人民币价目() {
        AiConfigVo vo = config("FIXED_PER_CALL", BigDecimal.ZERO);
        vo.setCreditPricingMode("PER_CALL");
        vo.setCreditPerCall(new BigDecimal("15"));
        service().fillRate(vo, null, new BigDecimal("0.05"), new BigDecimal("1.20"));
        assertThat(vo.getFree()).isFalse();
        assertThat(vo.getCostKnown()).isTrue();
        assertThat(vo.getModelMultiplier()).isNull();
        assertThat(vo.getFinalMultiplier()).isNull();
        assertThat(vo.getProviderMultiplier()).isEqualByComparingTo(new BigDecimal("1.20"));
    }

    @Test
    void fillRate_缺价显示空_不编零() {
        AiConfigVo vo = config("OFFICIAL_TOKEN", null);
        service().fillRate(vo, null, new BigDecimal("0.05"), new BigDecimal("1.20"));
        assertThat(vo.getFree()).isFalse();
        assertThat(vo.getCostKnown()).isFalse();
        assertThat(vo.getModelMultiplier()).isNull();
        assertThat(vo.getFinalMultiplier()).isNull();
        assertThat(vo.getProviderMultiplier()).isEqualByComparingTo(new BigDecimal("1.20"));
    }

    @Test
    void fillRate_非CNY价目按缺价处理_不做汇率换算() {
        AiConfigVo vo = config("OFFICIAL_TOKEN", null);
        service().fillRate(vo, price("USD", "2.0", "8.0"), new BigDecimal("0.05"), new BigDecimal("1.20"));
        assertThat(vo.getCostKnown()).isFalse();
        assertThat(vo.getModelMultiplier()).isNull();
        assertThat(vo.getFinalMultiplier()).isNull();
    }

    @Test
    void fillRate_标准轮成本变化_模型倍率按比例变化() {
        AiConfigVo vo = config("OFFICIAL_TOKEN", null);
        service().fillRate(vo, price("CNY", "2.0", "8.0"), new BigDecimal("0.10"), new BigDecimal("1.00"));
        // 0.0464 ÷ 0.10 = 0.464 → 0.46
        assertThat(vo.getModelMultiplier()).isEqualByComparingTo(new BigDecimal("0.46"));
        assertThat(vo.getFinalMultiplier()).isEqualByComparingTo(new BigDecimal("0.46"));
    }

    @Test
    void fillRate_免费档无价目也显示000而不是缺价() {
        AiConfigVo vo = config("FIXED_PER_CALL", BigDecimal.ZERO);
        service().fillRate(vo, null, new BigDecimal("0.05"), null);
        assertThat(vo.getFree()).isTrue();
        assertThat(vo.getCostKnown()).isTrue();
        assertThat(vo.getFinalMultiplier()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(vo.getProviderMultiplier()).isEqualByComparingTo(new BigDecimal("1.00"));
    }

    @Test
    void fillRate_空VO不抛异常() {
        service().fillRate(null, price("CNY", "2.0", "8.0"), new BigDecimal("0.05"), new BigDecimal("1.00"));
    }

    @Test
    void fillRate_按次计费正单价_按每轮一次调用成本算倍率() {
        AiConfigVo vo = config("FIXED_PER_CALL", new BigDecimal("0.02"));
        service().fillRate(vo, null, new BigDecimal("0.05"), new BigDecimal("1.20"));
        assertThat(vo.getFree()).isFalse();
        assertThat(vo.getCostKnown()).isTrue();
        // 0.02 ÷ 0.05 = 0.40；0.40 × 1.20 = 0.48
        assertThat(vo.getModelMultiplier()).isEqualByComparingTo(new BigDecimal("0.40"));
        assertThat(vo.getFinalMultiplier()).isEqualByComparingTo(new BigDecimal("0.48"));
    }

    @Test
    void fillRate_按次计费单价缺失_按计费默认001算倍率_不显示000() {
        AiConfigVo vo = config("FIXED_PER_CALL", null);
        service().fillRate(vo, null, new BigDecimal("0.05"), new BigDecimal("1.00"));
        assertThat(vo.getFree()).isFalse();
        assertThat(vo.getCostKnown()).isTrue();
        // 计费侧空单价按 0.01 兜底 → 0.01 ÷ 0.05 = 0.20
        assertThat(vo.getModelMultiplier()).isEqualByComparingTo(new BigDecimal("0.20"));
        assertThat(vo.getFinalMultiplier()).isEqualByComparingTo(new BigDecimal("0.20"));
    }

    @Test
    void fillRate_官方价加每次服务费_服务费计入一轮成本() {
        AiConfigVo vo = config("OFFICIAL_PLUS_FEE", new BigDecimal("0.01"));
        service().fillRate(vo, price("CNY", "0", "0"), new BigDecimal("0.05"), new BigDecimal("1.20"));
        assertThat(vo.getFree()).isFalse();
        assertThat(vo.getCostKnown()).isTrue();
        // (0 + 0.01) ÷ 0.05 = 0.20；0.20 × 1.20 = 0.24
        assertThat(vo.getModelMultiplier()).isEqualByComparingTo(new BigDecimal("0.20"));
        assertThat(vo.getFinalMultiplier()).isEqualByComparingTo(new BigDecimal("0.24"));
    }

    @Test
    void fillRate_官方价加服务费_缺CNY价目仍按缺价显示() {
        AiConfigVo vo = config("OFFICIAL_PLUS_FEE", new BigDecimal("0.01"));
        service().fillRate(vo, null, new BigDecimal("0.05"), new BigDecimal("1.00"));
        assertThat(vo.getFree()).isFalse();
        assertThat(vo.getCostKnown()).isFalse();
        assertThat(vo.getFinalMultiplier()).isNull();
    }

    @Test
    void 厂商倍率_厂商键大小写归一_读写都用大写() {
        when(providerRateMapper.selectOne(any())).thenReturn(null);
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            AiProviderRateVo vo = service().saveProviderRate("t1", "deepseek", new BigDecimal("1.20"));
            assertThat(vo.getProvider()).isEqualTo("DEEPSEEK");
        }
    }

    @Test
    void 厂商倍率_不支持的厂商_400拒绝且不落库() {
        assertThatThrownBy(() -> service().saveProviderRate("t1", "NOT_A_PROVIDER", new BigDecimal("1.20")))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> service().getProviderRate("t1", "NOT_A_PROVIDER"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verify(providerRateMapper, never()).insert(any(AiProviderRate.class));
    }

    @Test
    void 厂商倍率_插入撞唯一键_409转人话() {
        when(providerRateMapper.selectOne(any())).thenReturn(null);
        when(providerRateMapper.insert(any(AiProviderRate.class)))
            .thenThrow(new org.springframework.dao.DuplicateKeyException("uk_ai_provider_rate"));
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            assertThatThrownBy(() -> service().saveProviderRate("t1", "DEEPSEEK", new BigDecimal("1.20")))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        }
    }

    @Test
    void fillRate_正成本舍入成0_标记低于001而非免费() {
        // 2.32 元/百万输入 → 一轮成本 0.0464；标准轮成本 1000 → 0.0000464 舍入为 0.00
        AiConfigVo vo = config("OFFICIAL_TOKEN", null);
        service().fillRate(vo, price("CNY", "2.32", "0"), new BigDecimal("1000"), new BigDecimal("1.00"));
        assertThat(vo.getFree()).isFalse();
        assertThat(vo.getCostKnown()).isTrue();
        assertThat(vo.getModelMultiplier()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(vo.getFinalMultiplier()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(vo.getRateUnderflow()).isTrue();
    }

    @Test
    void fillRate_厂商倍率过小把最终倍率舍成0_标记低于001() {
        // 0.02 ÷ 0.05 = 0.40；× 厂商倍率 0.01 = 0.004 → 0.00
        AiConfigVo vo = config("FIXED_PER_CALL", new BigDecimal("0.02"));
        service().fillRate(vo, null, new BigDecimal("0.05"), new BigDecimal("0.01"));
        assertThat(vo.getFree()).isFalse();
        assertThat(vo.getModelMultiplier()).isEqualByComparingTo(new BigDecimal("0.40"));
        assertThat(vo.getFinalMultiplier()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(vo.getRateUnderflow()).isTrue();
    }

    @Test
    void fillRate_零成本非免费_不标低于001() {
        AiConfigVo vo = config("OFFICIAL_TOKEN", null);
        service().fillRate(vo, price("CNY", "0", "0"), new BigDecimal("0.05"), new BigDecimal("1.00"));
        assertThat(vo.getFree()).isFalse();
        assertThat(vo.getCostKnown()).isTrue();
        assertThat(vo.getFinalMultiplier()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(vo.getRateUnderflow()).isFalse();
    }

    @Test
    void fillRate_正常与免费与缺价_均不标低于001() {
        AiConfigVo normal = config("OFFICIAL_TOKEN", null);
        service().fillRate(normal, price("CNY", "2.0", "8.0"), new BigDecimal("0.05"), new BigDecimal("1.20"));
        assertThat(normal.getRateUnderflow()).isFalse();

        AiConfigVo free = config("FIXED_PER_CALL", BigDecimal.ZERO);
        service().fillRate(free, null, new BigDecimal("0.05"), new BigDecimal("1.20"));
        assertThat(free.getRateUnderflow()).isFalse();

        AiConfigVo missing = config("OFFICIAL_TOKEN", null);
        service().fillRate(missing, null, new BigDecimal("0.05"), new BigDecimal("1.20"));
        assertThat(missing.getRateUnderflow()).isFalse();
    }
}

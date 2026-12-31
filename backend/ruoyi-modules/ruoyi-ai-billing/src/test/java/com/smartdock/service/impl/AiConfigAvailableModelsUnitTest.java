package com.smartdock.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.aibilling.service.IAiModelRateService;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiProviderAccess;
import com.smartdock.domain.vo.AiConfigAvailableVo;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 工作台普通成员只读可用模型（2026-12-26 拍板 Q4-1）单测。
 *
 * <p>钉五件事：① 复用管理端可用口径查询（当前登录租户 / enabled='1' / CHAT /
 * Chat Completions / 默认行优先、update_time 倒序）；② 禁用行不出现在成员列表；
 * ③ 只映射展示白名单字段，金额/钥匙等字段不外泄；④ free/defaultModel 口径正确；
 * ⑤ 不逐行查价格、不取钥匙（成员接口只读六个展示字段，不该跟着解密 API Key）。</p>
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
class AiConfigAvailableModelsUnitTest {

    @Mock
    private AiConfigMapper aiConfigMapper;
    @Mock
    private AiProviderAccessMapper accessMapper;
    @Mock
    private AiChatClientFactory chatClientFactory;
    @Mock
    private AiProviderProbeClient providerProbeClient;
    @Mock
    private IAiModelPriceService modelPriceService;
    @Mock
    private ProviderKeyPool keyPool;
    @Mock
    private AssistantBackendDefaultMapper backendDefaultMapper;
    @Mock
    private AiModelHealthMapper healthMapper;
    @Mock
    private AiUsageMapper usageMapper;
    @Mock
    private PermissionService permissionService;
    @Mock
    private IAiModelRateService modelRateService;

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
            new MapperBuilderAssistant(new MybatisConfiguration(), "ai-config-available-test"), AiConfig.class);
    }

    private static void stubIgnore(MockedStatic<TenantHelper> tenant) {
        tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
    }

    private static AiConfigVo row(long configId, String provider, String modelName,
                                  String billingMode, BigDecimal unitPricePerCall) {
        AiConfigVo vo = new AiConfigVo();
        vo.setConfigId(configId);
        vo.setTenantId("T1");
        vo.setProvider(provider);
        vo.setModelName(modelName);
        vo.setUseType("CHAT");
        vo.setEnabled("1");
        vo.setBillingMode(billingMode);
        vo.setUnitPricePerCall(unitPricePerCall);
        vo.setApiKey("sk-secret-key-123456789");
        vo.setBaseUrl("https://secret.example.com/v1");
        return vo;
    }

    @Test
    @SuppressWarnings("unchecked")
    void mapsOnlyWhitelistedFieldsAndComputesFreeAndDefault() {
        AiConfigVo freeDefault = row(1L, "OPENCODE", "longcat-2.5-preview-free",
            "FIXED_PER_CALL", BigDecimal.ZERO);
        freeDefault.setIsDefault("1");
        freeDefault.setInputPricePerMillion(new BigDecimal("9.99"));
        AiConfigVo paid = row(2L, "DEEPSEEK", "deepseek-chat",
            "OFFICIAL_TOKEN", new BigDecimal("0.01"));
        AiConfigVo disabled = row(3L, "QWEN", "qwen-plus",
            "OFFICIAL_TOKEN", new BigDecimal("0.01"));
        disabled.setEnabled("0");

        when(aiConfigMapper.selectVoList(any())).thenReturn(new ArrayList<>(List.of(freeDefault, paid, disabled)));

        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);

            List<AiConfigAvailableVo> out = service().listAvailableModels("T1");

            assertThat(out).hasSize(2);
            AiConfigAvailableVo first = out.get(0);
            assertThat(first.getConfigId()).isEqualTo(1L);
            assertThat(first.getProvider()).isEqualTo("OPENCODE");
            assertThat(first.getProviderName()).isEqualTo("OpenCode Go");
            assertThat(first.getModelName()).isEqualTo("longcat-2.5-preview-free");
            assertThat(first.getFree()).isTrue();
            assertThat(first.getDefaultModel()).isTrue();

            AiConfigAvailableVo second = out.get(1);
            assertThat(second.getConfigId()).isEqualTo(2L);
            assertThat(second.getProvider()).isEqualTo("DEEPSEEK");
            assertThat(second.getProviderName()).isEqualTo("DeepSeek");
            assertThat(second.getModelName()).isEqualTo("deepseek-chat");
            assertThat(second.getFree()).isFalse();
            assertThat(second.getDefaultModel()).isFalse();
        }

        ArgumentCaptor<LambdaQueryWrapper<AiConfig>> captor =
            ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(aiConfigMapper).selectVoList(captor.capture());
        String sql = captor.getValue().getSqlSegment().toLowerCase();
        assertThat(sql).contains("tenant_id").contains("enabled").contains("use_type")
            .contains("api_format is null").contains("api_format =")
            .contains("is_default desc").contains("update_time desc");
        assertThat(captor.getValue().getParamNameValuePairs().values())
            .contains("T1", "1", "CHAT", "CHAT_COMPLETIONS");
        // 只查一次表：不逐行查价格目录、不取厂商钥匙、不算倍率
        verifyNoInteractions(modelPriceService, keyPool, modelRateService);
    }

    @Test
    void blankTenantReturnsEmptyWithoutQuerying() {
        assertThat(service().listAvailableModels("   ")).isEmpty();
        verifyNoInteractions(aiConfigMapper);
    }
}

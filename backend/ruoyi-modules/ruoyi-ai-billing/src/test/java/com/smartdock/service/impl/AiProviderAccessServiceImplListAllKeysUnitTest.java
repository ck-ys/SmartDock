package com.smartdock.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.domain.AiProviderAccess;
import com.smartdock.domain.vo.AiProviderAccessVo;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiProviderAccessMapper;
import com.smartdock.mapper.AssistantBackendDefaultMapper;
import com.smartdock.service.support.AiProviderProbeClient;
import com.smartdock.service.support.ProviderKeyPool;
import io.github.linpeilie.Converter;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.context.ApplicationContext;

import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q3 厂商并集全部钥匙列表单测（2026-12-26）：listAllKeys 查全租户厂商（不带 provider 条件）、
 * 按 provider/id 升序、掩码出参不含明文钥匙；旧 listKeys 仍保持按 provider 过滤。
 */
@Tag("local")
class AiProviderAccessServiceImplListAllKeysUnitTest {

    private static final String TENANT = "t1";
    private static final long MEMBER_ID = 8002L;

    private final AiProviderAccessMapper accessMapper = mock(AiProviderAccessMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
    private final AiProviderProbeClient probeClient = mock(AiProviderProbeClient.class);
    private final ProviderKeyPool keyPool = mock(ProviderKeyPool.class);
    private final AssistantBackendDefaultMapper backendDefaultMapper =
        mock(AssistantBackendDefaultMapper.class);
    private final PermissionService permissionService = mock(PermissionService.class);

    private AiProviderAccessServiceImpl service() {
        return new AiProviderAccessServiceImpl(accessMapper, aiConfigMapper, probeClient,
            keyPool, backendDefaultMapper, permissionService);
    }

    @BeforeAll
    static void initConverterAndTableInfo() throws Exception {
        TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), "provider-access-list-all-test"),
            AiProviderAccess.class);
        // 纯单测无 Spring：MapstructUtils.CONVERTER 为 static final，先给 SpringUtils 绑定
        // 一个返回手写 VO 的 Converter mock，再触发 MapstructUtils 类初始化（一次性绑定）。
        Converter converter = mock(Converter.class);
        when(converter.convert(any(AiProviderAccess.class), eq(AiProviderAccessVo.class)))
            .thenAnswer(inv -> {
                AiProviderAccess row = inv.getArgument(0);
                AiProviderAccessVo vo = new AiProviderAccessVo();
                vo.setId(row.getId());
                vo.setTenantId(row.getTenantId());
                vo.setProvider(row.getProvider());
                vo.setBaseUrl(row.getBaseUrl());
                vo.setLabel(row.getLabel());
                vo.setEnabled(row.getEnabled());
                return vo;
            });
        ApplicationContext context = mock(ApplicationContext.class);
        when(context.getBean(Converter.class)).thenReturn(converter);
        new SpringUtils().setApplicationContext(context);
        Class.forName("org.dromara.common.core.utils.MapstructUtils");
    }

    private static AiProviderAccess row(long id, String provider, String apiKey, String enabled) {
        AiProviderAccess row = new AiProviderAccess();
        row.setId(id);
        row.setTenantId(TENANT);
        row.setProvider(provider);
        row.setBaseUrl("https://api.example.com/v1");
        row.setApiKey(apiKey);
        row.setEnabled(enabled);
        row.setLabel("钥匙-" + id);
        row.setDelFlag("0");
        return row;
    }

    private static void stubIgnore(MockedStatic<TenantHelper> tenant) {
        tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
    }

    private static void stubMember(MockedStatic<LoginHelper> login) {
        login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
        login.when(LoginHelper::getTenantId).thenReturn(TENANT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void listAllKeysReturnsAllProvidersMaskedAndOrderedWithoutProviderFilter() throws Exception {
        List<AiProviderAccess> rows = List.of(
            row(11L, "DEEPSEEK", "sk-secret-alpha-1234", "1"),
            row(12L, "DEEPSEEK", "sk-secret-beta-5678", "0"),
            row(21L, "OPENCODE", "sk-secret-gamma-9999", "1"));
        when(accessMapper.selectList(any())).thenReturn(rows);
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);

        List<AiProviderAccessVo> out;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubMember(login);
            stubIgnore(tenant);

            out = service().listAllKeys(TENANT);
        }

        assertThat(out).hasSize(3);
        assertThat(out).extracting(AiProviderAccessVo::getId).containsExactly(11L, 12L, 21L);
        assertThat(out).extracting(AiProviderAccessVo::getProvider)
            .containsExactly("DEEPSEEK", "DEEPSEEK", "OPENCODE");
        assertThat(out).extracting(AiProviderAccessVo::getProviderName)
            .containsExactly("DeepSeek", "DeepSeek", "OpenCode Go");
        assertThat(out).extracting(AiProviderAccessVo::getPrimary)
            .containsExactly(true, false, true);
        assertThat(out).allSatisfy(vo -> {
            assertThat(vo.getApiKeyMask()).contains("****");
            assertThat(vo.getApiKeyMask()).doesNotContain("sk-secret");
        });

        String json = new ObjectMapper().writeValueAsString(out);
        assertThat(json).doesNotContain("sk-secret").doesNotContain("\"apiKey\"");

        ArgumentCaptor<LambdaQueryWrapper<AiProviderAccess>> captor =
            ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(accessMapper).selectList(captor.capture());
        String sql = captor.getValue().getSqlSegment().toLowerCase();
        assertThat(sql).contains("tenant_id").doesNotContain("provider =")
            .contains("provider asc").contains("id asc");
        assertThat(captor.getValue().getParamNameValuePairs().values()).contains(TENANT);
    }

    @Test
    void listAllKeysRejectsCrossTenantForNonPlatformMemberBeforeQuery() {
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT);

            assertThatThrownBy(() -> service().listAllKeys("t2"))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("租户");
        }
        verify(accessMapper, org.mockito.Mockito.never()).selectList(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void listKeysKeepsProviderFilterAndIdOrder() {
        when(accessMapper.selectList(any())).thenReturn(List.of(
            row(11L, "DEEPSEEK", "sk-secret-alpha-1234", "1"),
            row(12L, "DEEPSEEK", "sk-secret-beta-5678", "0")));
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);

        List<AiProviderAccessVo> out;
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubMember(login);
            stubIgnore(tenant);

            out = service().listKeys(TENANT, "DEEPSEEK");
        }

        assertThat(out).hasSize(2);
        assertThat(out).extracting(AiProviderAccessVo::getId).containsExactly(11L, 12L);
        assertThat(out).extracting(AiProviderAccessVo::getPrimary).containsExactly(true, false);

        ArgumentCaptor<LambdaQueryWrapper<AiProviderAccess>> captor =
            ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(accessMapper).selectList(captor.capture());
        String sql = captor.getValue().getSqlSegment().toLowerCase();
        assertThat(sql).contains("tenant_id").contains("provider =")
            .contains("id asc").doesNotContain("provider asc");
        assertThat(captor.getValue().getParamNameValuePairs().values())
            .contains(TENANT, "DEEPSEEK");
    }
}

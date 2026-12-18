package com.smartdock.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.domain.AiProviderAccess;
import com.smartdock.domain.bo.AiProviderAccessBo;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiProviderAccessMapper;
import com.smartdock.mapper.AssistantBackendDefaultMapper;
import com.smartdock.service.support.AiProviderProbeClient;
import com.smartdock.service.support.ProviderKeyPool;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 03C P1 #10 + Q22：厂商钥匙接口判据统一 isPlatformAdmin，租户判定与 TenantContext 同口径。
 *
 * <p>Org owner / platform_admin 通过 {@link PermissionService#isPlatformAdmin(Long)} 放行读写；
 * 非平台管理员强制登录租户（忽略动态租户），跨租户拒绝且不落库。</p>
 */
@Tag("local")
class AiProviderAccessServiceImplTenantGuardTest {

    private static final String ORG_A = "org-a";
    private static final String ORG_B = "org-b";
    private static final long ORG_ADMIN_ID = 8001L;
    private static final long MEMBER_ID = 8002L;
    private static final long ACCESS_ID = 660001L;

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), "provider-access-guard-test"),
            AiProviderAccess.class);
    }

    private final AiProviderAccessMapper accessMapper = mock(AiProviderAccessMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
    private final AiProviderProbeClient probeClient = mock(AiProviderProbeClient.class);
    private final ProviderKeyPool keyPool = mock(ProviderKeyPool.class);
    private final AssistantBackendDefaultMapper backendDefaultMapper = mock(AssistantBackendDefaultMapper.class);
    private final PermissionService permissionService = mock(PermissionService.class);

    private AiProviderAccessServiceImpl service() {
        return new AiProviderAccessServiceImpl(accessMapper, aiConfigMapper, probeClient,
            keyPool, backendDefaultMapper, permissionService);
    }

    private static AiProviderAccess access(String tenantId, String provider) {
        AiProviderAccess row = new AiProviderAccess();
        row.setId(ACCESS_ID);
        row.setTenantId(tenantId);
        row.setProvider(provider);
        row.setBaseUrl("https://api.example.com/v1");
        row.setApiKey("sk-test-secret");
        row.setEnabled("1");
        row.setLabel("主钥匙");
        row.setDelFlag("0");
        return row;
    }

    private static void stubIgnore(MockedStatic<TenantHelper> tenant) {
        tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
    }

    @Test
    void 平台管理员动态租户下可读别租户钥匙_不受登录租户限制() {
        when(permissionService.isPlatformAdmin(ORG_ADMIN_ID)).thenReturn(true);
        when(accessMapper.selectList(any())).thenReturn(List.of());
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(ORG_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            login.when(LoginHelper::isSuperAdmin).thenReturn(false);
            tenant.when(TenantHelper::getTenantId).thenReturn(ORG_A);
            stubIgnore(tenant);

            assertThatCode(() -> service().getAccess(ORG_B, "DEEPSEEK")).doesNotThrowAnyException();
            verify(permissionService).isPlatformAdmin(ORG_ADMIN_ID);
        }
    }

    @Test
    void 平台管理员可修改租户钥匙状态_按isPlatformAdmin放行() {
        when(permissionService.isPlatformAdmin(ORG_ADMIN_ID)).thenReturn(true);
        when(accessMapper.selectById(ACCESS_ID)).thenReturn(access(ORG_B, "DEEPSEEK"));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(ORG_ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            login.when(LoginHelper::isSuperAdmin).thenReturn(false);
            tenant.when(TenantHelper::getTenantId).thenReturn(ORG_A);
            stubIgnore(tenant);

            assertThatCode(() -> service().changeKeyStatus(ACCESS_ID, "1"))
                .doesNotThrowAnyException();
        }
        verify(accessMapper).updateById(any(AiProviderAccess.class));
        verify(keyPool).evict(ORG_B, "DEEPSEEK", ACCESS_ID);
    }

    @Test
    void 普通成员强制登录租户_忽略动态租户() {
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        when(accessMapper.selectList(any())).thenReturn(List.of());
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            // 破坏性证明：登录租户是 ORG_B，动态租户是 ORG_A；与 TenantContext 同口径
            // 必须按登录租户认（非平台管理员不认动态租户，否则挂动态租户即可跨租户读钥匙）
            login.when(LoginHelper::getTenantId).thenReturn(ORG_B);
            tenant.when(TenantHelper::getTenantId).thenReturn(ORG_A);
            stubIgnore(tenant);

            assertThat(service().listKeys(ORG_B, "DEEPSEEK")).isEmpty();
            assertThatThrownBy(() -> service().listKeys(ORG_A, "DEEPSEEK"))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("租户");
        }
    }

    @Test
    void 普通成员跨租户改钥匙_拒绝且不落库() {
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        when(accessMapper.selectById(ACCESS_ID)).thenReturn(access(ORG_B, "DEEPSEEK"));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(ORG_A);
            tenant.when(TenantHelper::getTenantId).thenReturn(ORG_A);
            stubIgnore(tenant);

            assertThatThrownBy(() -> service().changeKeyStatus(ACCESS_ID, "0"))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("租户");
        }
        verify(accessMapper, never()).updateById(any(AiProviderAccess.class));
        verify(keyPool, never()).evict(any(), any(), any());
    }

    @Test
    void 普通成员跨租户新增钥匙_拒绝且不落库() {
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        AiProviderAccessBo bo = new AiProviderAccessBo();
        bo.setTenantId(ORG_B);
        bo.setProvider("DEEPSEEK");
        bo.setBaseUrl("https://api.example.com/v1");
        bo.setApiKey("sk-new-secret");
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(ORG_A);
            tenant.when(TenantHelper::getTenantId).thenReturn(ORG_A);
            stubIgnore(tenant);

            assertThatThrownBy(() -> service().addKey(bo))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("租户");
        }
        verify(accessMapper, never()).insert(any(AiProviderAccess.class));
    }

    @Test
    void 动态租户取不到时回退登录租户_本租户放行() {
        when(permissionService.isPlatformAdmin(MEMBER_ID)).thenReturn(false);
        when(accessMapper.selectList(any())).thenReturn(List.of());
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER_ID);
            login.when(LoginHelper::getTenantId).thenReturn(ORG_A);
            tenant.when(TenantHelper::getTenantId).thenReturn(null);
            stubIgnore(tenant);

            assertThat(service().listKeys(ORG_A, "DEEPSEEK")).isEmpty();
        }
    }

    @Test
    void 钥匙接口源码不再用isSuperAdmin_统一isPlatformAdmin与TenantHelper动态租户() throws Exception {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null && !Files.isDirectory(p.resolve("backend/ruoyi-modules/ruoyi-ai-billing/src/main"))) {
            p = p.getParent();
        }
        assertThat(p).as("定位仓根").isNotNull();
        String src = Files.readString(p.resolve(
            "backend/ruoyi-modules/ruoyi-ai-billing/src/main/java/com/smartdock/service/impl/"
                + "AiProviderAccessServiceImpl.java"), StandardCharsets.UTF_8);
        assertThat(src).doesNotContain("LoginHelper.isSuperAdmin()");
        assertThat(src).contains("permissionService.isPlatformAdmin(userId)");
        assertThat(src).contains("TenantHelper.getTenantId()");
    }
}

package com.smartdock.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.domain.AiProviderAccess;
import com.smartdock.mapper.AiProviderAccessMapper;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AssistantBackendDefaultMapper;
import com.smartdock.service.support.AiProviderProbeClient;
import com.smartdock.service.support.ProviderKeyPool;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 03C P1 #12: last-enabled-key guard uses a transactional row lock and re-reads/re-counts
 * after locking, instead of the old check-then-write path.
 */
@Tag("local")
class AiProviderAccessServiceImplConcurrencyTest {

    private static final String TENANT = "t-a";
    private static final String PROVIDER = "DEEPSEEK";
    private static final long ACCESS_ID = 670001L;
    private static final long ADMIN_ID = 1L;
    private static final String LAST_KEY_MSG = "\u6700\u540e\u4e00\u628a";

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), "provider-access-lock-test"),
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

    private static AiProviderAccess key(String enabled) {
        AiProviderAccess row = new AiProviderAccess();
        row.setId(ACCESS_ID);
        row.setTenantId(TENANT);
        row.setProvider(PROVIDER);
        row.setBaseUrl("https://api.example.com/v1");
        row.setApiKey("sk-test");
        row.setEnabled(enabled);
        row.setLabel("main");
        row.setDelFlag("0");
        return row;
    }

    private void runAsPlatformAdmin(Runnable action) {
        when(permissionService.isPlatformAdmin(ADMIN_ID)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(ADMIN_ID);
            login.when(LoginHelper::getTenantId).thenReturn(TENANT);
            tenant.when(TenantHelper::getTenantId).thenReturn(TENANT);
            tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
            action.run();
        }
    }

    @Test
    void disableOneOfTwoEnabledKeys_locksThenCountsAndUpdates() {
        AiProviderAccess row = key("1");
        when(accessMapper.selectById(ACCESS_ID)).thenReturn(row);
        when(accessMapper.lockProviderKeys(TENANT, PROVIDER)).thenReturn(List.of(1L, 2L));
        when(accessMapper.selectCount(any(LambdaQueryWrapper.class))).thenReturn(2L);

        runAsPlatformAdmin(() -> service().changeKeyStatus(ACCESS_ID, "0"));

        ArgumentCaptor<AiProviderAccess> captor = ArgumentCaptor.forClass(AiProviderAccess.class);
        verify(accessMapper).updateById(captor.capture());
        assertThat(captor.getValue().getEnabled()).isEqualTo("0");
        verify(accessMapper).lockProviderKeys(TENANT, PROVIDER);
        verify(keyPool).evict(TENANT, PROVIDER, ACCESS_ID);
    }

    @Test
    void disableLastEnabledKey_countAfterLockIsOne_409AndNoUpdate() {
        AiProviderAccess row = key("1");
        when(accessMapper.selectById(ACCESS_ID)).thenReturn(row);
        when(accessMapper.lockProviderKeys(TENANT, PROVIDER)).thenReturn(List.of(ACCESS_ID));
        when(accessMapper.selectCount(any(LambdaQueryWrapper.class))).thenReturn(1L);

        runAsPlatformAdmin(() -> assertThatThrownBy(() -> service().changeKeyStatus(ACCESS_ID, "0"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining(LAST_KEY_MSG)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409)));

        verify(accessMapper).lockProviderKeys(TENANT, PROVIDER);
        verify(accessMapper, never()).updateById(any(AiProviderAccess.class));
        verify(keyPool, never()).evict(any(), any(), any());
    }

    @Test
    void lockBeforeRereadCountAndUpdate_inOrder() {
        AiProviderAccess row = key("1");
        when(accessMapper.selectById(ACCESS_ID)).thenReturn(row);
        when(accessMapper.lockProviderKeys(TENANT, PROVIDER)).thenReturn(List.of(1L, 2L));
        when(accessMapper.selectCount(any(LambdaQueryWrapper.class))).thenReturn(2L);

        runAsPlatformAdmin(() -> service().changeKeyStatus(ACCESS_ID, "0"));

        InOrder order = inOrder(accessMapper);
        order.verify(accessMapper).selectById(ACCESS_ID);
        order.verify(accessMapper).lockProviderKeys(TENANT, PROVIDER);
        order.verify(accessMapper).selectById(ACCESS_ID);
        order.verify(accessMapper).selectCount(any(LambdaQueryWrapper.class));
        order.verify(accessMapper).updateById(any(AiProviderAccess.class));
    }

    @Test
    void disableAlreadyDisabledKey_idempotentAndSkipsCount() {
        AiProviderAccess row = key("0");
        when(accessMapper.selectById(ACCESS_ID)).thenReturn(row);
        when(accessMapper.lockProviderKeys(TENANT, PROVIDER)).thenReturn(List.of(ACCESS_ID));

        runAsPlatformAdmin(() -> service().changeKeyStatus(ACCESS_ID, "0"));

        verify(accessMapper, never()).selectCount(any());
        verify(accessMapper).updateById(any(AiProviderAccess.class));
    }

    @Test
    void deleteLastEnabledKey_countAfterLockIsOne_409AndNoDelete() {
        AiProviderAccess row = key("1");
        when(accessMapper.selectById(ACCESS_ID)).thenReturn(row);
        when(accessMapper.lockProviderKeys(TENANT, PROVIDER)).thenReturn(List.of(ACCESS_ID));
        when(accessMapper.selectCount(any(LambdaQueryWrapper.class))).thenReturn(1L);

        runAsPlatformAdmin(() -> assertThatThrownBy(() -> service().deleteKey(ACCESS_ID))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining(LAST_KEY_MSG)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409)));

        verify(accessMapper).lockProviderKeys(TENANT, PROVIDER);
        verify(accessMapper, never()).deleteById(any());
        verify(keyPool, never()).evict(any(), any(), any());
    }

    @Test
    void deleteDisabledKey_allowedEvenWhenOnlyOneEnabledRemains() {
        AiProviderAccess row = key("0");
        when(accessMapper.selectById(ACCESS_ID)).thenReturn(row);
        when(accessMapper.lockProviderKeys(TENANT, PROVIDER)).thenReturn(List.of(ACCESS_ID));

        runAsPlatformAdmin(() -> service().deleteKey(ACCESS_ID));

        verify(accessMapper, never()).selectCount(any());
        verify(accessMapper).deleteById(ACCESS_ID);
        verify(keyPool).evict(TENANT, PROVIDER, ACCESS_ID);
    }

    @Test
    void lockProviderKeysUsesForUpdateWithTenantProviderAndDelFlag() throws Exception {
        Select select = AiProviderAccessMapper.class
            .getMethod("lockProviderKeys", String.class, String.class)
            .getAnnotation(Select.class);
        assertThat(select).isNotNull();
        String sql = String.join(" ", Arrays.asList(select.value())).toUpperCase();
        assertThat(sql).contains("SELECT ID").contains("FOR UPDATE")
            .contains("TENANT_ID").contains("PROVIDER").contains("DEL_FLAG");
    }
}

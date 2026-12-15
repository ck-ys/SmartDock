package com.smartdock.profile.monitor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.profile.ProfileEventPublisher;
import com.smartdock.profile.engine.ProfileEngineConfigService;
import com.smartdock.profile.mapper.ProfileSubjectMapper;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.dromara.common.core.constant.Constants;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.log.event.LogininforEvent;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录自监控监听器的模块闸：画像关闭的租户登录不再写自监控事件；
 * 状态读不出来按「跳过本次」处理，绝不阻断登录。
 *
 * @author smartdock
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProfileSelfMonitorListenerGateTest {

    private static final String A = "000000";

    private static final String B = "111111";

    @Mock
    private ProfileEventPublisher eventPublisher;

    @Mock
    private ProfileEngineConfigService configService;

    @Mock
    private ProfileSubjectMapper subjectMapper;

    @Mock
    private ModuleGate moduleGate;

    @InjectMocks
    private ProfileSelfMonitorListener listener;

    @BeforeAll
    static void seedPureUnitTestInfrastructure() {
        org.springframework.context.ConfigurableApplicationContext ctx =
            Mockito.mock(org.springframework.context.ConfigurableApplicationContext.class);
        org.springframework.core.env.ConfigurableEnvironment env =
            Mockito.mock(org.springframework.core.env.ConfigurableEnvironment.class);
        Mockito.when(env.getProperty("tenant.enable")).thenReturn("true");
        Mockito.when(ctx.getEnvironment()).thenReturn(env);
        Mockito.when(ctx.getBean(org.springframework.core.env.Environment.class)).thenReturn(env);
        Mockito.when(ctx.getBean(ObjectMapper.class)).thenReturn(new ObjectMapper());
        new SpringUtils().setApplicationContext(ctx);
    }

    @BeforeEach
    void stubHappyPath() {
        when(configService.selfMonitorEnabled(anyString(), anyString())).thenReturn(true);
        when(subjectMapper.selectUserIdByName(anyString(), anyString()))
            .thenReturn(Map.of("userId", 1L, "nickName", "张三"));
    }

    @AfterEach
    void unbindTenant() {
        TenantHelper.clearDynamic();
    }

    @Test
    void 画像关着时登录不再写自监控事件() {
        when(moduleGate.isEnabled(A, ModuleKeys.PROFILE)).thenReturn(false);

        listener.onLogin(login(A, "zhangsan"));

        verify(eventPublisher, never()).publishQuiet(any());
    }

    @Test
    void 只给开着画像的租户写自监控事件() {
        when(moduleGate.isEnabled(A, ModuleKeys.PROFILE)).thenReturn(true);
        when(moduleGate.isEnabled(B, ModuleKeys.PROFILE)).thenReturn(false);

        listener.onLogin(login(A, "zhangsan"));
        listener.onLogin(login(B, "zhangsan"));

        verify(eventPublisher, times(1)).publishQuiet(any());
    }

    @Test
    void 模块状态读不出来时跳过本次且不阻断登录() {
        when(moduleGate.isEnabled(eq(A), eq(ModuleKeys.PROFILE)))
            .thenThrow(new ModuleGateException("db down", null));

        assertDoesNotThrow(() -> listener.onLogin(login(A, "zhangsan")));
        verify(eventPublisher, never()).publishQuiet(any());
    }

    private static LogininforEvent login(String tenantId, String username) {
        LogininforEvent event = new LogininforEvent();
        event.setTenantId(tenantId);
        event.setUsername(username);
        event.setStatus(Constants.LOGIN_SUCCESS);
        return event;
    }
}

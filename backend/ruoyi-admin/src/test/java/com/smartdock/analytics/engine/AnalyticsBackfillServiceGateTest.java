package com.smartdock.analytics.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.analytics.mapper.AnalyticsEventMapper;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.dromara.common.core.utils.SpringUtils;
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

import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 日汇总补数的服务层闸：手工触发接口与凌晨兜底任务共用本方法，两条路都只重算
 * 「画像开着」的租户；状态读不出来按跳过处理，不向外抛。
 *
 * @author smartdock
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AnalyticsBackfillServiceGateTest {

    @Mock
    private AnalyticsEventMapper eventMapper;

    @Mock
    private ModuleGate moduleGate;

    @InjectMocks
    private AnalyticsService injected;

    private AnalyticsService service;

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
    void spyServiceAndStubRebuild() {
        service = spy(injected);
        doReturn(Map.of("sessions", 0)).when(service)
            .rebuildRange(anyString(), anyString(), any(Date.class), any(Date.class), anyBoolean(), anyString());
        TenantHelper.setDynamic("A");
    }

    @AfterEach
    void unbindTenant() {
        TenantHelper.clearDynamic();
    }

    @Test
    void 画像全关时_一个租户都不重算且如实返回零对() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of());

        Map<String, Object> out = service.backfillDaily("2026-12-10");

        verify(service, never()).rebuildRange(anyString(), anyString(), any(), any(), anyBoolean(), anyString());
        assertEquals(0, out.get("pairs"));
    }

    @Test
    void A开B关时_只重算A的行() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of("A"));
        when(eventMapper.selectActivePairsSince(any())).thenReturn(List.of(
            Map.of("tenantId", "A", "source", "web"),
            Map.of("tenantId", "B", "source", "web")));

        Map<String, Object> out = service.backfillDaily("2026-12-10");

        verify(service, times(1)).rebuildRange(eq("A"), eq("web"), any(), any(), anyBoolean(), eq("BACKFILL"));
        verify(service, never()).rebuildRange(eq("B"), anyString(), any(), any(), anyBoolean(), anyString());
        assertEquals(1, out.get("pairs"));
    }

    @Test
    void 模块状态读不出来时_跳过补数且不向外抛() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE))
            .thenThrow(new ModuleGateException("db down", null));

        Map<String, Object> out = assertDoesNotThrow(() -> service.backfillDaily("2026-12-10"));

        verify(service, never()).rebuildRange(anyString(), anyString(), any(), any(), anyBoolean(), anyString());
        assertEquals(0, out.get("pairs"));
    }
}

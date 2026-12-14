package com.smartdock.profile.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.analytics.engine.AnalyticsHealthService;
import com.smartdock.profile.domain.ProfileEngineConfig;
import com.smartdock.profile.domain.ProfileSegment;
import com.smartdock.profile.engine.ProfileReachService;
import com.smartdock.profile.engine.ProfileSegmentService;
import com.smartdock.profile.mapper.ProfileEngineConfigMapper;
import com.smartdock.profile.mapper.ProfileEventMapper;
import com.smartdock.profile.mapper.ProfileReviewQueueMapper;
import com.smartdock.profile.mapper.ProfileSegmentMapper;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import com.smartdock.shared.deployment.domain.SysDeployment;
import com.smartdock.shared.deployment.service.DeploymentService;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 画像三个运营定时任务（分群保鲜 / 复核 SLA / 引擎健康）的模块闸：
 * 没有租户开着画像时整轮跳过；只开 A 时 B 的行一律不处理。
 *
 * @author smartdock
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProfileOpsJobGateTest {

    private static final String A = "000000";

    private static final String B = "111111";

    @Mock
    private ProfileSegmentMapper segmentMapper;

    @Mock
    private ProfileSegmentService segmentService;

    @Mock
    private ProfileEngineConfigMapper configMapper;

    @Mock
    private ProfileReviewQueueMapper reviewMapper;

    @Mock
    private ProfileReachService reachService;

    @Mock
    private ProfileEventMapper eventMapper;

    @Mock
    private AnalyticsHealthService healthService;

    @Mock
    private ModuleGate moduleGate;

    @Mock
    private DeploymentService deploymentService;

    @InjectMocks
    private ProfileOpsJob job;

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

    @AfterEach
    void unbindTenant() {
        TenantHelper.clearDynamic();
    }

    // ---------------------------------------------------------------- 分群保鲜

    @Test
    void 画像全关时分群保鲜不查库也不评估() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of());

        job.refreshSegments();

        verify(segmentMapper, never()).selectList(any());
        verifyNoInteractions(segmentService);
    }

    @Test
    void 分群保鲜只评估开着画像的租户() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of(A));
        when(segmentMapper.selectList(any())).thenReturn(List.of(
            segment(1L, A), segment(2L, B)));
        List<String> seenTenants = new ArrayList<>();
        doAnswer(inv -> {
            seenTenants.add(TenantHelper.getTenantId());
            return null;
        }).when(segmentService).evaluate(anyLong(), eq("SCHEDULE"));

        job.refreshSegments();

        verify(segmentService).evaluate(1L, "SCHEDULE");
        verify(segmentService, never()).evaluate(2L, "SCHEDULE");
        assertEquals(List.of(A), seenTenants);
    }

    @Test
    void 分群保鲜遇到状态读不出来时整轮跳过且不抛() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE))
            .thenThrow(new ModuleGateException("db down", null));

        assertDoesNotThrow(() -> job.refreshSegments());

        verify(segmentMapper, never()).selectList(any());
        verifyNoInteractions(segmentService);
    }

    // ---------------------------------------------------------------- 复核 SLA

    @Test
    void 画像全关时复核SLA不查库也不提醒() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of());

        job.scanReviewSla();

        verify(configMapper, never()).selectList(any());
        verifyNoInteractions(reachService);
    }

    @Test
    void 复核SLA只提醒开着画像的租户() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of(A));
        when(configMapper.selectList(any())).thenReturn(List.of(config(A), config(B)));
        when(reviewMapper.selectCount(any())).thenReturn(1L);
        List<String> seenTenants = new ArrayList<>();
        doAnswer(inv -> {
            seenTenants.add(TenantHelper.getTenantId());
            return true;
        }).when(reachService).sendToUser(anyLong(), anyString(), anyString(), anyString());

        job.scanReviewSla();

        assertEquals(List.of(A), seenTenants);
    }

    @Test
    void 复核SLA默认租户发给部署owner而不是固定的1号账号() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of(A));
        when(configMapper.selectList(any())).thenReturn(List.of(config(A)));
        when(reviewMapper.selectCount(any())).thenReturn(1L);
        SysDeployment row = new SysDeployment();
        row.setOwnerUserId(777L);
        when(deploymentService.row()).thenReturn(row);

        job.scanReviewSla();

        verify(reachService).sendToUser(eq(777L), anyString(), anyString(), anyString());
    }

    @Test
    void 复核SLA遇到状态读不出来时整轮跳过且不抛() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE))
            .thenThrow(new ModuleGateException("db down", null));

        assertDoesNotThrow(() -> job.scanReviewSla());

        verify(configMapper, never()).selectList(any());
        verifyNoInteractions(reachService);
    }

    // ---------------------------------------------------------------- 引擎健康

    @Test
    void 画像全关时健康巡检不查活跃源也不告警() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of());

        job.scanHealth();

        verify(eventMapper, never()).selectActiveSources(any());
        verifyNoInteractions(healthService, reachService);
    }

    @Test
    void 健康巡检只算开着画像的租户() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of(A));
        when(eventMapper.selectActiveSources(any())).thenReturn(List.of(
            Map.of("tenantId", A, "source", "web"),
            Map.of("tenantId", B, "source", "web")));
        when(healthService.health(A, "web")).thenReturn(Map.of(
            "alerts", List.of(Map.of("metric", "latency", "message", "延迟偏高"))));
        when(reachService.sendToUser(anyLong(), anyString(), anyString(), anyString())).thenReturn(true);

        job.scanHealth();

        verify(healthService).health(A, "web");
        verify(healthService, never()).health(B, "web");
    }

    @Test
    void 健康巡检遇到状态读不出来时整轮跳过且不抛() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE))
            .thenThrow(new ModuleGateException("db down", null));

        assertDoesNotThrow(() -> job.scanHealth());

        verify(eventMapper, never()).selectActiveSources(any());
        verifyNoInteractions(healthService, reachService);
    }

    private static ProfileSegment segment(Long id, String tenantId) {
        ProfileSegment segment = new ProfileSegment();
        segment.setSegmentId(id);
        segment.setTenantId(tenantId);
        segment.setStatus("ENABLED");
        segment.setSegmentType("DYNAMIC");
        segment.setRefreshMode("HOURLY");
        return segment;
    }

    private static ProfileEngineConfig config(String tenantId) {
        ProfileEngineConfig config = new ProfileEngineConfig();
        config.setTenantId(tenantId);
        config.setSource("web");
        config.setReviewEnabled("1");
        config.setReviewSlaDays(7);
        config.setCreateTime(new Date());
        return config;
    }
}

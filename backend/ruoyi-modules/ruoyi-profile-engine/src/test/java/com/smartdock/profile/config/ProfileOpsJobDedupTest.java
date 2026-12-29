package com.smartdock.profile.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.analytics.engine.AnalyticsHealthService;
import com.smartdock.profile.domain.ProfileEngineConfig;
import com.smartdock.profile.engine.ProfileReachService;
import com.smartdock.profile.engine.ProfileSegmentService;
import com.smartdock.profile.mapper.ProfileEngineConfigMapper;
import com.smartdock.profile.mapper.ProfileEventMapper;
import com.smartdock.profile.mapper.ProfileReviewQueueMapper;
import com.smartdock.profile.mapper.ProfileSegmentMapper;
import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q6.3 画像运营告警去重键：去掉日期，按状态（超时条数 / 健康来源+指标）变化才换键。
 * 同一条提醒重复扫描键稳定 → 下游 notice 唯一索引拦截，不再每日重复落通知。
 *
 * @author smartdock
 */
@Tag("local")
class ProfileOpsJobDedupTest {

    private static final String A = "000000";

    private ProfileSegmentMapper segmentMapper;
    private ProfileSegmentService segmentService;
    private ProfileEngineConfigMapper configMapper;
    private ProfileReviewQueueMapper reviewMapper;
    private ProfileReachService reachService;
    private ProfileEventMapper eventMapper;
    private AnalyticsHealthService healthService;
    private ModuleGate moduleGate;
    private DeploymentService deploymentService;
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

    @BeforeEach
    void setUp() {
        segmentMapper = Mockito.mock(ProfileSegmentMapper.class);
        segmentService = Mockito.mock(ProfileSegmentService.class);
        configMapper = Mockito.mock(ProfileEngineConfigMapper.class);
        reviewMapper = Mockito.mock(ProfileReviewQueueMapper.class);
        reachService = Mockito.mock(ProfileReachService.class);
        eventMapper = Mockito.mock(ProfileEventMapper.class);
        healthService = Mockito.mock(AnalyticsHealthService.class);
        moduleGate = Mockito.mock(ModuleGate.class);
        deploymentService = Mockito.mock(DeploymentService.class);
        job = new ProfileOpsJob(segmentMapper, segmentService, configMapper, reviewMapper, reachService,
            eventMapper, healthService, moduleGate, deploymentService);
    }

    @AfterEach
    void unbindTenant() {
        TenantHelper.clearDynamic();
    }

    @Test
    void 复核超时提醒去重键无日期_同条数同键_条数变化换键() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of(A));
        when(configMapper.selectList(any())).thenReturn(List.of(config()));
        when(reviewMapper.selectCount(any())).thenReturn(2L, 2L, 3L);
        when(reviewMapper.selectList(any())).thenReturn(List.of());
        when(reachService.sendToUser(anyLong(), anyString(), anyString(), anyString())).thenReturn(true);

        job.scanReviewSla();
        job.scanReviewSla();
        job.scanReviewSla();

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(reachService, times(3)).sendToUser(anyLong(), anyString(), content.capture(), key.capture());
        assertThat(key.getAllValues())
            .containsExactly("review_sla:dcs:2", "review_sla:dcs:2", "review_sla:dcs:3");
        assertThat(content.getAllValues().get(0))
            .contains("业务事件有 2 条低分复核已超过 7 天未处理")
            .doesNotContain("dcs").doesNotContain("SLA").doesNotContain("DEDUCT")
            .doesNotContain("error").doesNotContain("{");
    }

    @Test
    void 健康告警去重键无日期_同来源指标同键_动态数值不换键() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of(A));
        when(eventMapper.selectActiveSources(any())).thenReturn(List.of(
            Map.of("tenantId", A, "source", "dcs")));
        when(healthService.health(A, "dcs")).thenReturn(Map.of(
            "alerts", List.of(Map.of("metric", "failureRate", "message", "任务失败率 6.25% 超过阈值 5%"))));
        when(reachService.sendToUser(anyLong(), anyString(), anyString(), anyString())).thenReturn(true);

        job.scanHealth();
        job.scanHealth();
        when(healthService.health(A, "dcs")).thenReturn(Map.of(
            "alerts", List.of(Map.of("metric", "failureRate", "message", "任务失败率 9.00% 超过阈值 5%"))));
        job.scanHealth();
        when(healthService.health(A, "dcs")).thenReturn(Map.of(
            "alerts", List.of(Map.of("metric", "backlog", "message", "去抖队列积压 20 条 超过阈值 10"))));
        job.scanHealth();

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(reachService, times(4)).sendToUser(anyLong(), anyString(), content.capture(), key.capture());
        List<String> keys = key.getAllValues();
        assertThat(keys.get(0)).isEqualTo("health:dcs:failureRate");
        // 动态百分比变化不换键（同一指标只提醒一次，避免每小时重复告警）
        assertThat(keys.get(1)).isEqualTo(keys.get(0));
        assertThat(keys.get(2)).isEqualTo(keys.get(0));
        // 换了指标才换键
        assertThat(keys.get(3)).isEqualTo("health:dcs:backlog");
        assertThat(content.getAllValues()).allSatisfy(text -> assertThat(text)
            .contains("业务事件 ")
            .doesNotContain("dcs").doesNotContain("SLA").doesNotContain("DEDUCT")
            .doesNotContain("error").doesNotContain("{"));
    }

    private static ProfileEngineConfig config() {
        ProfileEngineConfig config = new ProfileEngineConfig();
        config.setTenantId(A);
        config.setSource("dcs");
        config.setReviewEnabled("1");
        config.setReviewSlaDays(7);
        config.setCreateTime(new Date());
        return config;
    }
}

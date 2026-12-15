package com.smartdock.analytics.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.analytics.domain.AnalyticsReplayTask;
import com.smartdock.analytics.mapper.AnalyticsReplayTaskMapper;
import com.smartdock.profile.engine.ProfileScoreModelService;
import com.smartdock.profile.mapper.ProfileScoreModelMapper;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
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
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 回放执行器（@Async）的模块闸：回放租户的画像关着时把任务标成 PAUSED（最贴近「没跑」的状态，
 * 重开后可从断点续跑），不删任何派生数据；状态读不出来同样让位，不抛。
 *
 * @author smartdock
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AnalyticsReplayRunnerGateTest {

    @Mock
    private AnalyticsReplayTaskMapper taskMapper;

    @Mock
    private AnalyticsService analyticsService;

    @Mock
    private ProfileScoreModelMapper modelMapper;

    @Mock
    private ProfileScoreModelService modelService;

    @Mock
    private RedissonClient redisson;

    @Mock
    private RLock lock;

    @Mock
    private ModuleGate moduleGate;

    @InjectMocks
    private AnalyticsReplayRunner runner;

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

    @Test
    void 画像关着时回放标暂停且不重算任何一天() throws InterruptedException {
        when(taskMapper.selectById(1L)).thenReturn(task(1L, "A"));
        when(taskMapper.markPaused("A", 1L)).thenReturn(1);
        stubSourceLock();

        runner.execute(1L);

        verify(taskMapper).markPaused("A", 1L);
        verify(analyticsService, never()).rebuildRange(anyString(), anyString(), any(), any(), anyBoolean(), anyString());
    }

    @Test
    void 只跑开着画像的租户回放_关着的租户标暂停() throws InterruptedException {
        when(moduleGate.isEnabled("A", ModuleKeys.PROFILE)).thenReturn(true);
        when(moduleGate.isEnabled("B", ModuleKeys.PROFILE)).thenReturn(false);
        when(taskMapper.selectById(1L)).thenReturn(task(1L, "A"));
        when(taskMapper.selectById(2L)).thenReturn(task(2L, "B"));
        when(taskMapper.markPaused("B", 2L)).thenReturn(1);
        when(analyticsService.rebuildRange(anyString(), anyString(), any(), any(), anyBoolean(), anyString()))
            .thenReturn(java.util.Map.of());
        stubSourceLock();

        runner.execute(1L);
        runner.execute(2L);

        verify(analyticsService).rebuildRange(eq("A"), eq("web"), any(), any(), eq(false), eq("REPLAY"));
        verify(analyticsService, never()).rebuildRange(eq("B"), anyString(), any(), any(), anyBoolean(), anyString());
        verify(taskMapper).markPaused("B", 2L);
    }

    @Test
    void 模块状态读不出来时回放让位且不抛() throws InterruptedException {
        when(taskMapper.selectById(1L)).thenReturn(task(1L, "A"));
        when(moduleGate.isEnabled("A", ModuleKeys.PROFILE))
            .thenThrow(new ModuleGateException("db down", null));
        when(taskMapper.markPaused("A", 1L)).thenReturn(1);

        assertDoesNotThrow(() -> runner.execute(1L));

        verify(taskMapper).markPaused("A", 1L);
        verify(analyticsService, never()).rebuildRange(anyString(), anyString(), any(), any(), anyBoolean(), anyString());
    }

    private void stubSourceLock() throws InterruptedException {
        when(redisson.getLock(anyString())).thenReturn(lock);
        when(lock.tryLock(anyLong(), any(TimeUnit.class))).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
    }

    private static AnalyticsReplayTask task(Long replayId, String tenantId) {
        // 用 Date.from(本地零点)——java.sql.Date.toInstant() 会抛 UnsupportedOperationException
        Date day = Date.from(LocalDate.of(2026, 12, 1).atStartOfDay(ZoneId.systemDefault()).toInstant());
        AnalyticsReplayTask task = new AnalyticsReplayTask();
        task.setReplayId(replayId);
        task.setTenantId(tenantId);
        task.setSource("web");
        task.setChains("DAILY");
        task.setStatus("RUNNING");
        task.setFromDay(day);
        task.setToDay(day);
        task.setCurrentDay(day);
        task.setDaysDone(0);
        return task;
    }
}

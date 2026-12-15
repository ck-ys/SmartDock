package com.smartdock.analytics.config;

import com.smartdock.analytics.engine.AnalyticsService;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 凌晨日汇总兜底任务的模块闸：没有租户开着画像时这一轮什么都不跑；
 * 有租户开着时交给服务层按行上的租户过滤（服务层另有自己的闸测试）。
 *
 * @author smartdock
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AnalyticsDailyBackfillJobGateTest {

    @Mock
    private AnalyticsService analyticsService;

    @Mock
    private ModuleGate moduleGate;

    @InjectMocks
    private AnalyticsDailyBackfillJob job;

    @BeforeEach
    void enableJob() {
        setEnabled(job, true);
    }

    @Test
    void 没有租户开着画像时_服务一次都不调用() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of());

        job.backfillRecentDays();

        verify(analyticsService, never()).backfillDaily(anyString());
    }

    @Test
    void 有租户开着画像时_三天回填照常交给服务层() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of("A"));
        when(analyticsService.backfillDaily(anyString())).thenReturn(Map.of());

        job.backfillRecentDays();

        verify(analyticsService, times(3)).backfillDaily(anyString());
    }

    @Test
    void 模块状态读不出来时_跳过本轮且不向外抛() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE))
            .thenThrow(new ModuleGateException("db down", null));

        assertDoesNotThrow(() -> job.backfillRecentDays());
        verify(analyticsService, never()).backfillDaily(anyString());
    }

    private static void setEnabled(AnalyticsDailyBackfillJob target, boolean value) {
        try {
            Field field = AnalyticsDailyBackfillJob.class.getDeclaredField("enabled");
            field.setAccessible(true);
            field.setBoolean(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot set enabled", e);
        }
    }
}

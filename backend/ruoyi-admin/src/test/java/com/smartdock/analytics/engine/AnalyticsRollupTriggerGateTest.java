package com.smartdock.analytics.engine;

import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 事件驱动的自动汇总触发器（@Async）入口闸：画像关闭的租户不重建会话与日汇总；
 * 状态读不出来按跳过本轮处理，不把异常抛进异步线程。
 *
 * @author smartdock
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AnalyticsRollupTriggerGateTest {

    @Mock
    private AnalyticsService analyticsService;

    @Mock
    private ModuleGate moduleGate;

    @InjectMocks
    private AnalyticsRollupTrigger trigger;

    @Test
    void 画像关着时异步汇总一次都不跑() {
        trigger.onEvent("A", "web", new Date());

        verify(analyticsService, never()).rebuildRecent(any(), any(), any());
    }

    @Test
    void 只给开着画像的租户跑异步汇总() {
        when(moduleGate.isEnabled("A", ModuleKeys.PROFILE)).thenReturn(true);
        when(moduleGate.isEnabled("B", ModuleKeys.PROFILE)).thenReturn(false);
        when(analyticsService.rebuildRecent(any(), any(), any())).thenReturn(false);

        trigger.onEvent("A", "web", new Date());
        trigger.onEvent("B", "web", new Date());

        verify(analyticsService, times(1)).rebuildRecent(eq("A"), eq("web"), any());
        verify(analyticsService, never()).rebuildRecent(eq("B"), any(), any());
    }

    @Test
    void 模块状态读不出来时异步汇总跳过且不抛() {
        when(moduleGate.isEnabled("A", ModuleKeys.PROFILE))
            .thenThrow(new ModuleGateException("db down", null));

        assertDoesNotThrow(() -> trigger.onEvent("A", "web", new Date()));
        verify(analyticsService, never()).rebuildRecent(any(), any(), any());
    }
}

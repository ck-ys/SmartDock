package com.smartdock.profile.engine;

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
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 事件驱动的分数自动重算触发器（@Async）入口闸：画像关闭的租户连自动重算开关都不读，
 * 更不跑打分；状态读不出来按跳过本轮处理，不抛进异步线程。
 *
 * @author smartdock
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProfileRecalcTriggerGateTest {

    @Mock
    private ProfileEngineConfigService configService;

    @Mock
    private ProfileScoreEngine scoreEngine;

    @Mock
    private ProfileScoreModelService modelService;

    @Mock
    private RedissonClient redisson;

    @Mock
    private RLock lock;

    @Mock
    private ModuleGate moduleGate;

    @InjectMocks
    private ProfileRecalcTrigger trigger;

    @Test
    void 画像关着时不读重算开关也不打分() {
        trigger.onEvent("A", "web", "user", "1");

        verify(configService, never()).autoRecalc(any(), any());
        verify(scoreEngine, never()).recalcSubject(any(), any(), any());
    }

    @Test
    void 只给开着画像的租户跑自动重算() throws InterruptedException {
        when(moduleGate.isEnabled("A", ModuleKeys.PROFILE)).thenReturn(true);
        when(moduleGate.isEnabled("B", ModuleKeys.PROFILE)).thenReturn(false);
        when(configService.autoRecalc(anyString(), anyString())).thenReturn(true);
        when(configService.debounceMs(anyString(), anyString())).thenReturn(0);
        when(redisson.getLock(anyString())).thenReturn(lock);
        when(lock.tryLock(anyLong(), anyLong(), any(TimeUnit.class))).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);

        trigger.onEvent("A", "web", "user", "1");
        trigger.onEvent("B", "web", "user", "2");

        verify(scoreEngine).recalcSubject(eq("web"), eq("user"), eq("1"));
        verify(scoreEngine, never()).recalcSubject(any(), any(), eq("2"));
        verify(configService).autoRecalc("A", "web");
        verify(configService, never()).autoRecalc("B", "web");
    }

    @Test
    void 模块状态读不出来时自动重算跳过且不抛() {
        when(moduleGate.isEnabled("A", ModuleKeys.PROFILE))
            .thenThrow(new ModuleGateException("db down", null));

        assertDoesNotThrow(() -> trigger.onEvent("A", "web", "user", "1"));
        verify(scoreEngine, never()).recalcSubject(any(), any(), any());
    }
}

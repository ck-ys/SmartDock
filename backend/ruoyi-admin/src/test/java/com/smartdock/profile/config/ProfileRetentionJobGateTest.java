package com.smartdock.profile.config;

import com.smartdock.analytics.mapper.AnalyticsDailyMapper;
import com.smartdock.analytics.mapper.AnalyticsRebuildLogMapper;
import com.smartdock.analytics.mapper.AnalyticsSessionMapper;
import com.smartdock.profile.mapper.ProfileEngineConfigMapper;
import com.smartdock.profile.mapper.ProfileEventMapper;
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
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 事件保留期清理的模块闸：画像关闭期间**不归档、不删除**该租户的数据（包括重建留痕），
 * 重开后下一轮调度照常跑。
 *
 * @author smartdock
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProfileRetentionJobGateTest {

    private static final String A = "000000";

    private static final String B = "111111";

    @Mock
    private ProfileEventMapper eventMapper;

    @Mock
    private AnalyticsRebuildLogMapper rebuildLogMapper;

    @Mock
    private ProfileEngineConfigMapper configMapper;

    @Mock
    private AnalyticsSessionMapper sessionMapper;

    @Mock
    private AnalyticsDailyMapper dailyMapper;

    @Mock
    private ModuleGate moduleGate;

    @InjectMocks
    private ProfileRetentionJob job;

    @BeforeEach
    void keepRetentionEnabled() {
        setRetentionDays(job, 730);
    }

    @Test
    void 画像全关时既不清事件也不清重建留痕() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of());

        job.cleanup();

        verify(eventMapper, never()).selectSourcesWithOldEvents(anyInt());
        verifyNoInteractions(rebuildLogMapper);
    }

    @Test
    void 只清开着画像的租户_关着的租户事件保留() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of(A));
        when(eventMapper.selectSourcesWithOldEvents(anyInt())).thenReturn(List.of(
            Map.of("tenantId", A, "source", "web"),
            Map.of("tenantId", B, "source", "web")));
        when(configMapper.selectList(any())).thenReturn(List.of());
        when(eventMapper.archiveExpiredBatch(anyString(), anyString(), any(Date.class), anyInt())).thenReturn(0);

        job.cleanup();

        verify(eventMapper).archiveExpiredBatch(eq(A), eq("web"), any(Date.class), anyInt());
        verify(eventMapper, never()).archiveExpiredBatch(eq(B), anyString(), any(Date.class), anyInt());
        verify(eventMapper, never()).deleteExpiredBatch(eq(B), anyString(), any(Date.class), anyInt());
        verify(rebuildLogMapper).deleteBefore(any(Date.class), eq(Set.of(A)));
    }

    @Test
    void 模块状态读不出来时_不清任何租户且不向外抛() {
        when(moduleGate.openTenantIds(ModuleKeys.PROFILE))
            .thenThrow(new ModuleGateException("db down", null));

        assertDoesNotThrow(() -> job.cleanup());

        verify(eventMapper, never()).selectSourcesWithOldEvents(anyInt());
        verifyNoInteractions(rebuildLogMapper);
    }

    private static void setRetentionDays(ProfileRetentionJob target, int value) {
        try {
            Field field = ProfileRetentionJob.class.getDeclaredField("retentionDays");
            field.setAccessible(true);
            field.setInt(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot set retentionDays", e);
        }
    }
}

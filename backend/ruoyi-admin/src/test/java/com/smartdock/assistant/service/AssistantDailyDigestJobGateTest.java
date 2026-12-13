package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.TenantConfigGateway;
import com.smartdock.mission.mapper.TaskMapper;
import com.smartdock.mission.mapper.UserLookupMapper;
import com.smartdock.mission.service.NoticeService;
import com.smartdock.mission.service.SubmissionService;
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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 每日未交摘要（核心 job，但读任务表）的任务模块闸：只给任务模块开着的租户推送；
 * 没有任何租户开着任务时整轮跳过；状态读不出来同样跳过，不抛。
 *
 * @author smartdock
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AssistantDailyDigestJobGateTest {

    @Mock
    private TenantConfigGateway tenantConfig;

    @Mock
    private AssistantAutomationService automationService;

    @Mock
    private TaskMapper taskMapper;

    @Mock
    private SubmissionService submissionService;

    @Mock
    private NoticeService noticeService;

    @Mock
    private UserLookupMapper userLookupMapper;

    @Mock
    private ModuleGate moduleGate;

    @InjectMocks
    private AssistantDailyDigestJob job;

    @Test
    void 任务模块全关时一条摘要都不扫() {
        when(tenantConfig.digestEnabledTenantIds()).thenReturn(List.of("A"));

        job.push();

        verify(taskMapper, never()).selectList(any());
    }

    @Test
    void 只给任务模块开着的租户扫摘要() {
        when(tenantConfig.digestEnabledTenantIds()).thenReturn(List.of("A", "B"));
        when(moduleGate.isEnabled("A", ModuleKeys.MISSION)).thenReturn(true);
        when(moduleGate.isEnabled("B", ModuleKeys.MISSION)).thenReturn(false);
        when(taskMapper.selectList(any())).thenReturn(List.of());

        job.push();

        verify(taskMapper, times(1)).selectList(any());
        verify(automationService, times(1)).recordBuiltinRun(eq("A"), any(), any());
        verify(automationService, never()).recordBuiltinRun(eq("B"), any(), any());
    }

    @Test
    void 模块状态读不出来时跳过且不抛() {
        when(tenantConfig.digestEnabledTenantIds()).thenReturn(List.of("A"));
        when(moduleGate.isEnabled("A", ModuleKeys.MISSION))
            .thenThrow(new ModuleGateException("db down", null));

        assertDoesNotThrow(() -> job.push());
        verify(taskMapper, never()).selectList(any());
    }
}

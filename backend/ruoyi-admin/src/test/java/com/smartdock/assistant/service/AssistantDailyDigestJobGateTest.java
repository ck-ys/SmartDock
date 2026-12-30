package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.TenantConfigGateway;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AutomationMapper;
import com.smartdock.assistant.mapper.AutomationRunMapper;
import com.smartdock.mission.domain.Notice;
import com.smartdock.mission.service.NoticeService;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q5（2026-12-27 对齐 ZCode）每日工作摘要：平台通用（不依赖任务 demo 模块），
 * 08:00 汇总昨天助手使用 + 自动化运行推给租户管理员；安静日不推但记一行内置运行；
 * 租户停用/到期跳过不查不记；单管理员失败不影响其他管理员。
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
    private AssistantConversationMapper conversationMapper;

    @Mock
    private AssistantMessageMapper messageMapper;

    @Mock
    private AutomationRunMapper automationRunMapper;

    @Mock
    private AutomationMapper automationMapper;

    @Mock
    private ISysUserService userService;

    @Mock
    private NoticeService noticeService;

    @Mock
    private TenantAvailabilityGate availabilityGate;

    @InjectMocks
    private AssistantDailyDigestJob job;

    @BeforeEach
    void gateAvailable() {
        when(availabilityGate.isAvailable(anyString())).thenReturn(true);
    }

    @Test
    void 没有租户打开摘要开关时整轮跳过() {
        when(tenantConfig.digestEnabledTenantIds()).thenReturn(List.of());

        job.push();

        verifyNoInteractions(conversationMapper, messageMapper, automationRunMapper, automationMapper,
            userService, noticeService, automationService);
    }

    @Test
    void 租户不可用时跳过摘要_不查统计不记运行() {
        when(tenantConfig.digestEnabledTenantIds()).thenReturn(List.of("A"));
        when(availabilityGate.isAvailable("A")).thenReturn(false);

        job.push();

        verifyNoInteractions(conversationMapper, messageMapper, automationRunMapper, automationMapper,
            userService, noticeService, automationService);
    }

    @Test
    void 安静日_不推通知_但记一行内置运行() {
        when(tenantConfig.digestEnabledTenantIds()).thenReturn(List.of("A"));

        job.push();

        verifyNoInteractions(userService, noticeService);
        verify(automationService).recordBuiltinRun(eq("A"), any(LocalDateTime.class),
            eq("昨天没有新活动或无可推送对象（安静日，未推送）"));
    }

    @Test
    void 有活动时推给租户管理员_文案与幂等键正确() {
        when(tenantConfig.digestEnabledTenantIds()).thenReturn(List.of("A"));
        when(conversationMapper.countCreatedBetween(eq("A"), any(), any())).thenReturn(2L);
        when(messageMapper.countBetween(eq("A"), any(), any())).thenReturn(9L);
        when(messageMapper.countActiveUsersBetween(eq("A"), any(), any())).thenReturn(3L);
        when(automationRunMapper.countOwnRunsBetween(eq("A"), any(), any())).thenReturn(4L);
        when(automationRunMapper.countOwnSuccessBetween(eq("A"), any(), any())).thenReturn(3L);
        when(automationRunMapper.countOwnFailedBetween(eq("A"), any(), any())).thenReturn(1L);
        when(automationMapper.countOwnScheduledBetween(eq("A"), any(), any())).thenReturn(2L);
        when(userService.selectTenantAdminUserIds("A")).thenReturn(List.of(7L, 8L));
        when(noticeService.notifyIdem(eq("A"), any(Long.class), eq(Notice.TYPE_DAILY_DIGEST), anyString(),
            anyString(), isNull(), anyString())).thenReturn(true);

        job.push();

        LocalDate today = LocalDate.now(AssistantDailyDigestJob.ZONE);
        LocalDate yesterday = today.minusDays(1);
        String day = today.toString().replace("-", "");
        String expectedTitle = "昨日工作摘要（" + yesterday.getMonthValue() + "月" + yesterday.getDayOfMonth() + "日）";
        String expectedContent = "助手：新增会话 2 个，消息 9 条，活跃成员 3 人\n"
            + "自建任务：昨天运行 4 次（成功 3，失败 1 次）；今天计划运行 2 条";
        verify(noticeService).notifyIdem("A", 7L, Notice.TYPE_DAILY_DIGEST, expectedTitle, expectedContent,
            null, "digest:A:7:" + day);
        verify(noticeService).notifyIdem("A", 8L, Notice.TYPE_DAILY_DIGEST, expectedTitle, expectedContent,
            null, "digest:A:8:" + day);
        verify(automationService).recordBuiltinRun(eq("A"), any(LocalDateTime.class),
            eq("已向 2 位管理员推送每日工作摘要"));
    }

    @Test
    void 没有管理员时不发通知() {
        when(tenantConfig.digestEnabledTenantIds()).thenReturn(List.of("A"));
        when(messageMapper.countBetween(eq("A"), any(), any())).thenReturn(1L);
        when(userService.selectTenantAdminUserIds("A")).thenReturn(List.of());

        job.push();

        verifyNoInteractions(noticeService);
        verify(automationService).recordBuiltinRun(eq("A"), any(LocalDateTime.class),
            eq("昨天没有新活动或无可推送对象（安静日，未推送）"));
    }

    @Test
    void 单个管理员通知失败不影响其他管理员() {
        when(tenantConfig.digestEnabledTenantIds()).thenReturn(List.of("A"));
        when(messageMapper.countBetween(eq("A"), any(), any())).thenReturn(1L);
        when(userService.selectTenantAdminUserIds("A")).thenReturn(List.of(7L, 8L));
        when(noticeService.notifyIdem(eq("A"), eq(7L), anyString(), anyString(), anyString(), isNull(), anyString()))
            .thenThrow(new RuntimeException("db down"));
        when(noticeService.notifyIdem(eq("A"), eq(8L), anyString(), anyString(), anyString(), isNull(), anyString()))
            .thenReturn(true);

        job.push();

        verify(noticeService).notifyIdem(eq("A"), eq(8L), eq(Notice.TYPE_DAILY_DIGEST), anyString(), anyString(),
            isNull(), anyString());
        verify(automationService).recordBuiltinRun(eq("A"), any(LocalDateTime.class),
            eq("已向 1 位管理员推送每日工作摘要"));
    }

    @Test
    void 幂等已落过通知_不重复计数() {
        when(tenantConfig.digestEnabledTenantIds()).thenReturn(List.of("A"));
        when(messageMapper.countBetween(eq("A"), any(), any())).thenReturn(1L);
        when(userService.selectTenantAdminUserIds("A")).thenReturn(List.of(7L));
        when(noticeService.notifyIdem(eq("A"), eq(7L), anyString(), anyString(), anyString(), isNull(), anyString()))
            .thenReturn(false);

        job.push();

        verify(automationService).recordBuiltinRun(eq("A"), any(LocalDateTime.class),
            eq("昨天没有新活动或无可推送对象（安静日，未推送）"));
    }

    @Test
    void 只处理可用租户_不可用租户不查统计() {
        when(tenantConfig.digestEnabledTenantIds()).thenReturn(List.of("A", "B"));
        when(availabilityGate.isAvailable("B")).thenReturn(false);
        when(messageMapper.countBetween(eq("A"), any(), any())).thenReturn(1L);
        when(userService.selectTenantAdminUserIds("A")).thenReturn(List.of(7L));
        when(noticeService.notifyIdem(eq("A"), eq(7L), anyString(), anyString(), anyString(), isNull(), anyString()))
            .thenReturn(true);

        job.push();

        verify(conversationMapper, never()).countCreatedBetween(eq("B"), any(), any());
        verify(messageMapper, never()).countBetween(eq("B"), any(), any());
        verify(automationRunMapper, never()).countOwnRunsBetween(eq("B"), any(), any());
        verify(automationMapper, never()).countOwnScheduledBetween(eq("B"), any(), any());
        verify(automationService, never()).recordBuiltinRun(eq("B"), any(), any());
        verify(automationService).recordBuiltinRun(eq("A"), any(LocalDateTime.class),
            eq("已向 1 位管理员推送每日工作摘要"));
    }

    @Test
    void 单租户入口_租户不可用直接返回0不查统计() {
        when(availabilityGate.isAvailable("A")).thenReturn(false);

        int sent = job.pushTenant("A");

        assertEquals(0, sent);
        verifyNoInteractions(conversationMapper, messageMapper, automationRunMapper, automationMapper,
            userService, noticeService);
    }
}

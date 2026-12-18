package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantBlockedCapability;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.vo.BlockedCapabilityNeedVo;
import com.smartdock.assistant.domain.vo.BlockedCapabilityStatsVo;
import com.smartdock.assistant.mapper.AssistantBlockedCapabilityMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 被挡能力登记服务（三张板并行 Q2，2026-12-17）：工具 / 按钮登记、60 秒去重、归属校验、
 * 管理台统计聚合与租户范围。纯 Mockito 单测，不连库。
 */
@Tag("local")
class AssistantBlockedCapabilityServiceTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;
    private static final String THREAD = "th-blocked-1";

    private final AssistantBlockedCapabilityMapper mapper = mock(AssistantBlockedCapabilityMapper.class);
    private final AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
    private final AssistantRuntimeService runtime = mock(AssistantRuntimeService.class);
    private final AssistantBlockedCapabilityService service =
        new AssistantBlockedCapabilityService(mapper, conversations, runtime);

    private static AssistantConversation conversation(String thread, Long owner) {
        AssistantConversation c = new AssistantConversation();
        c.setTenantId(TENANT);
        c.setThreadId(thread);
        c.setUserId(owner);
        return c;
    }

    private static AssistantRuntimeService.RuntimeVo runtime(boolean enabled, boolean ready) {
        return new AssistantRuntimeService.RuntimeVo(enabled, ready, null, null, null, null, List.of(), null, null,
            null, List.of(), null, List.of(), null, List.of(), null);
    }

    // ---------------------------------------------------------------- 工具登记

    @Test
    void 工具登记写A和B_state统一大写_空需求用兜底() {
        service.recordFromTool(TENANT, USER, THREAD, "  按公式重算这张表  ", "a");
        service.recordFromTool(TENANT, USER, THREAD, "   ", "B");

        ArgumentCaptor<AssistantBlockedCapability> captor = ArgumentCaptor.forClass(AssistantBlockedCapability.class);
        verify(mapper, times(2)).insert(captor.capture());
        AssistantBlockedCapability a = captor.getAllValues().get(0);
        assertThat(a.getTenantId()).isEqualTo(TENANT);
        assertThat(a.getUserId()).isEqualTo(USER);
        assertThat(a.getThreadId()).isEqualTo(THREAD);
        assertThat(a.getNeedText()).isEqualTo("按公式重算这张表");
        assertThat(a.getState()).isEqualTo("A");
        assertThat(a.getSource()).isEqualTo("tool");
        assertThat(a.getCreateTime()).isNotNull();

        AssistantBlockedCapability b = captor.getAllValues().get(1);
        assertThat(b.getState()).isEqualTo("B");
        assertThat(b.getSource()).isEqualTo("tool");
        assertThat(b.getNeedText()).isEqualTo(AssistantBlockedCapabilityService.DEFAULT_NEED);
    }

    @Test
    void 工具登记拒绝非法状态和缺失归属() {
        assertThatThrownBy(() -> service.recordFromTool(TENANT, USER, THREAD, "x", "C"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("A 或 B");
        assertThatThrownBy(() -> service.recordFromTool(TENANT, USER, THREAD, "x", null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recordFromTool(null, USER, THREAD, "x", "A"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("租户");
        assertThatThrownBy(() -> service.recordFromTool(TENANT, null, THREAD, "x", "A"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("用户");
        verifyNoInteractions(mapper);
    }

    // ---------------------------------------------------------------- 按钮登记

    @Test
    void 按钮登记_当前可用C_不写库且recorded为false() {
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(conversation(THREAD, USER));
        when(runtime.view()).thenReturn(runtime(true, true));

        BlockedCapabilityNeedVo vo = service.recordFromButton(TENANT, USER, THREAD, "跑脚本");

        assertThat(vo.isOk()).isTrue();
        assertThat(vo.isRecorded()).isFalse();
        verify(mapper, never()).insert(any(AssistantBlockedCapability.class));
        verify(mapper, never()).selectLatestButton(any(), any(), any());
    }

    @Test
    void 按钮登记_职场A_写button登记_60秒内重复只记一条() {
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(conversation(THREAD, USER));
        when(runtime.view()).thenReturn(runtime(false, false));
        AtomicReference<AssistantBlockedCapability> latestButton = new AtomicReference<>();
        AtomicLong ids = new AtomicLong(100L);
        when(mapper.selectLatestButton(TENANT, USER, THREAD)).thenAnswer(inv -> latestButton.get());
        when(mapper.selectLatest(TENANT, USER, THREAD)).thenAnswer(inv -> latestButton.get());
        doAnswer(inv -> {
            AssistantBlockedCapability row = inv.getArgument(0);
            row.setId(ids.incrementAndGet());
            latestButton.set(row);
            return 1;
        }).when(mapper).insert(any(AssistantBlockedCapability.class));

        LocalDateTime t0 = LocalDateTime.of(2026, 12, 17, 12, 0, 0);

        // 第一次点击：A 状态 → 写一条 source=button、state=A
        BlockedCapabilityNeedVo first = service.recordFromButton(TENANT, USER, THREAD, "按公式重算", t0);
        assertThat(first.isOk()).isTrue();
        assertThat(first.isRecorded()).isTrue();
        ArgumentCaptor<AssistantBlockedCapability> captor = ArgumentCaptor.forClass(AssistantBlockedCapability.class);
        verify(mapper, times(1)).insert(captor.capture());
        AssistantBlockedCapability row = captor.getValue();
        assertThat(row.getSource()).isEqualTo("button");
        assertThat(row.getState()).isEqualTo("A");
        assertThat(row.getNeedText()).isEqualTo("按公式重算");
        assertThat(row.getCreateTime()).isEqualTo(t0);

        // 30 秒后再点：60 秒窗口内，幂等返回成功但不再写第二条（换了 need 也不覆盖）
        BlockedCapabilityNeedVo second = service.recordFromButton(TENANT, USER, THREAD, "换个说法", t0.plusSeconds(30));
        assertThat(second.isOk()).isTrue();
        assertThat(second.isRecorded()).isTrue();
        verify(mapper, times(1)).insert(any(AssistantBlockedCapability.class));

        // 满 60 秒再点：允许再记一条；need 为空时取本会话最近一条的摘要
        BlockedCapabilityNeedVo third = service.recordFromButton(TENANT, USER, THREAD, "  ", t0.plusSeconds(60));
        assertThat(third.isOk()).isTrue();
        ArgumentCaptor<AssistantBlockedCapability> all = ArgumentCaptor.forClass(AssistantBlockedCapability.class);
        verify(mapper, times(2)).insert(all.capture());
        AssistantBlockedCapability secondRow = all.getAllValues().get(1);
        assertThat(secondRow.getNeedText()).isEqualTo("按公式重算");
        assertThat(secondRow.getSource()).isEqualTo("button");
        assertThat(secondRow.getCreateTime()).isEqualTo(t0.plusSeconds(60));
    }

    @Test
    void 按钮登记_B状态写B_need为空且无历史时用契约兜底文案() {
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(conversation(THREAD, USER));
        when(runtime.view()).thenReturn(runtime(true, false));
        when(mapper.selectLatestButton(TENANT, USER, THREAD)).thenReturn(null);
        when(mapper.selectLatest(TENANT, USER, THREAD)).thenReturn(null);

        BlockedCapabilityNeedVo vo = service.recordFromButton(TENANT, USER, THREAD, null);

        assertThat(vo.isOk()).isTrue();
        assertThat(vo.isRecorded()).isTrue();
        ArgumentCaptor<AssistantBlockedCapability> captor = ArgumentCaptor.forClass(AssistantBlockedCapability.class);
        verify(mapper).insert(captor.capture());
        assertThat(captor.getValue().getState()).isEqualTo("B");
        assertThat(captor.getValue().getSource()).isEqualTo("button");
        assertThat(captor.getValue().getNeedText()).isEqualTo(AssistantBlockedCapabilityService.DEFAULT_BUTTON_NEED);
    }

    @Test
    void 按钮登记_会话不存在或不属于本人_一律404且不写库() {
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(null);
        assertThatThrownBy(() -> service.recordFromButton(TENANT, USER, THREAD, "x"))
            .isInstanceOf(ServiceException.class)
            .extracting("code").isEqualTo(404);

        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(conversation(THREAD, 999L));
        assertThatThrownBy(() -> service.recordFromButton(TENANT, USER, THREAD, "x"))
            .isInstanceOf(ServiceException.class)
            .extracting("code").isEqualTo(404);

        assertThatThrownBy(() -> service.recordFromButton(TENANT, USER, "  ", "x"))
            .isInstanceOf(ServiceException.class)
            .extracting("code").isEqualTo(400);

        verify(mapper, never()).insert(any(AssistantBlockedCapability.class));
    }

    @Test
    void 按钮登记_读运行环境状态失败按A处理不抛() {
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(conversation(THREAD, USER));
        when(runtime.view()).thenThrow(new IllegalStateException("boom"));
        when(mapper.selectLatestButton(TENANT, USER, THREAD)).thenReturn(null);
        when(mapper.selectLatest(TENANT, USER, THREAD)).thenReturn(null);

        BlockedCapabilityNeedVo vo = service.recordFromButton(TENANT, USER, THREAD, "跑脚本");

        assertThat(vo.isOk()).isTrue();
        ArgumentCaptor<AssistantBlockedCapability> captor = ArgumentCaptor.forClass(AssistantBlockedCapability.class);
        verify(mapper).insert(captor.capture());
        assertThat(captor.getValue().getState()).isEqualTo("A");
    }

    // ---------------------------------------------------------------- 管理台统计

    @Test
    void 统计_租户管理员只看本租户_今日按GMT8边界() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 17, 23, 59, 59);
        LocalDateTime todayStart = LocalDateTime.of(2026, 12, 17, 0, 0);
        LocalDateTime tomorrow = LocalDateTime.of(2026, 12, 18, 0, 0);
        LocalDateTime from = LocalDateTime.of(2026, 12, 11, 0, 0);

        when(mapper.countRange(eq(TENANT), eq(todayStart), eq(tomorrow))).thenReturn(2L);
        when(mapper.countRange(eq(TENANT), eq(from), eq(tomorrow))).thenReturn(9L);
        when(mapper.countByDay(TENANT, from, tomorrow)).thenReturn(List.of(
            Map.of("day", "2026-12-16", "cnt", 1),
            Map.of("day", "2026-12-17", "cnt", 2)));
        when(mapper.countByTenantOne(TENANT, from, tomorrow)).thenReturn(List.of(
            Map.of("tenantid", TENANT, "tenantname", "默认租户", "cnt", 9)));

        BlockedCapabilityStatsVo vo = service.stats(TENANT, 7, false, now);

        assertThat(vo.getTodayCount()).isEqualTo(2);
        assertThat(vo.getTenantTodayCount()).isEqualTo(2);
        assertThat(vo.getTotal()).isEqualTo(9);
        assertThat(vo.getByDay()).hasSize(2);
        assertThat(vo.getByDay().get(0).getDay()).isEqualTo("2026-12-16");
        assertThat(vo.getByDay().get(0).getCount()).isEqualTo(1);
        assertThat(vo.getByDay().get(1).getDay()).isEqualTo("2026-12-17");
        assertThat(vo.getByDay().get(1).getCount()).isEqualTo(2);
        assertThat(vo.getByTenant()).hasSize(1);
        assertThat(vo.getByTenant().get(0).getTenantId()).isEqualTo(TENANT);
        assertThat(vo.getByTenant().get(0).getTenantName()).isEqualTo("默认租户");
        assertThat(vo.getByTenant().get(0).getCount()).isEqualTo(9);
        verify(mapper, never()).countRange(isNull(), any(), any());
        verify(mapper, never()).countByDay(isNull(), any(), any());
        verify(mapper, never()).countByTenantAll(any(), any());
    }

    @Test
    void 统计_平台超管跨租户_租户名取不到回tenantId_列名大小写不敏感() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 17, 8, 0);
        LocalDateTime todayStart = LocalDateTime.of(2026, 12, 17, 0, 0);
        LocalDateTime tomorrow = LocalDateTime.of(2026, 12, 18, 0, 0);
        LocalDateTime from = LocalDateTime.of(2026, 12, 11, 0, 0);

        when(mapper.countRange(isNull(), eq(todayStart), eq(tomorrow))).thenReturn(2L);
        when(mapper.countRange(eq(TENANT), eq(todayStart), eq(tomorrow))).thenReturn(1L);
        when(mapper.countRange(isNull(), eq(from), eq(tomorrow))).thenReturn(9L);
        when(mapper.countByDay(isNull(), eq(from), eq(tomorrow))).thenReturn(List.of(
            Map.of("DAY", "2026-12-17", "CNT", "2")));
        when(mapper.countByTenantAll(from, tomorrow)).thenReturn(List.of(
            Map.of("tenantid", TENANT, "tenantname", "默认租户", "cnt", 5),
            Map.of("TENANTID", "123456", "TENANTNAME", "", "CNT", 4)));

        BlockedCapabilityStatsVo vo = service.stats(TENANT, 7, true, now);

        assertThat(vo.getTodayCount()).isEqualTo(2);
        assertThat(vo.getTenantTodayCount()).isEqualTo(1);
        assertThat(vo.getTotal()).isEqualTo(9);
        assertThat(vo.getByDay()).hasSize(1);
        assertThat(vo.getByDay().get(0).getDay()).isEqualTo("2026-12-17");
        assertThat(vo.getByDay().get(0).getCount()).isEqualTo(2);
        assertThat(vo.getByTenant()).hasSize(2);
        assertThat(vo.getByTenant().get(0).getTenantId()).isEqualTo(TENANT);
        assertThat(vo.getByTenant().get(0).getTenantName()).isEqualTo("默认租户");
        assertThat(vo.getByTenant().get(0).getCount()).isEqualTo(5);
        assertThat(vo.getByTenant().get(1).getTenantId()).isEqualTo("123456");
        assertThat(vo.getByTenant().get(1).getTenantName()).isEqualTo("123456");
        assertThat(vo.getByTenant().get(1).getCount()).isEqualTo(4);
        verify(mapper, never()).countByTenantOne(any(), any(), any());
    }

    @Test
    void 统计_days默认7_夹在1到90() {
        assertThat(AssistantBlockedCapabilityService.clampDays(null)).isEqualTo(7);
        assertThat(AssistantBlockedCapabilityService.clampDays(0)).isEqualTo(1);
        assertThat(AssistantBlockedCapabilityService.clampDays(-5)).isEqualTo(1);
        assertThat(AssistantBlockedCapabilityService.clampDays(30)).isEqualTo(30);
        assertThat(AssistantBlockedCapabilityService.clampDays(1000)).isEqualTo(90);

        LocalDateTime now = LocalDateTime.of(2026, 12, 17, 10, 0);
        when(mapper.countRange(any(), any(), any())).thenReturn(0L);
        when(mapper.countRange((String) isNull(), any(), any())).thenReturn(0L);
        when(mapper.countByDay(any(), any(), any())).thenReturn(List.of());
        when(mapper.countByTenantOne(any(), any(), any())).thenReturn(List.of());

        // days=null → 7 天：from = 12-11
        service.stats(TENANT, null, false, now);
        verify(mapper).countByDay(TENANT, LocalDateTime.of(2026, 12, 11, 0, 0), LocalDateTime.of(2026, 12, 18, 0, 0));

        // days=1000 → 夹到 90 天：from = 09-19
        service.stats(TENANT, 1000, false, now);
        verify(mapper).countByDay(TENANT, LocalDateTime.of(2026, 9, 19, 0, 0), LocalDateTime.of(2026, 12, 18, 0, 0));
    }

    @Test
    void stateOf纯函数与工具同口径() {
        assertThat(AssistantBlockedCapabilityService.stateOf(false, false)).isEqualTo("A");
        assertThat(AssistantBlockedCapabilityService.stateOf(false, true)).isEqualTo("A");
        assertThat(AssistantBlockedCapabilityService.stateOf(true, false)).isEqualTo("B");
        assertThat(AssistantBlockedCapabilityService.stateOf(true, true)).isEqualTo("C");
    }
}

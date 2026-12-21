package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.domain.model.AssistantMemoryAutoTask;
import com.smartdock.assistant.domain.model.AssistantMemoryPref;
import com.smartdock.assistant.domain.vo.AssistantMemoryOverviewVo;
import com.smartdock.assistant.infrastructure.AssistantMemoryAutoQuota;
import com.smartdock.assistant.mapper.AssistantMemoryAutoTaskMapper;
import com.smartdock.assistant.mapper.AssistantMemoryMapper;
import com.smartdock.assistant.mapper.AssistantMemoryPrefMapper;
import com.smartdock.assistant.support.AssistantMemoryFacts;
import com.smartdock.assistant.support.AssistantPiiFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 概览 P1 补值（P1-8）：租户自动记开关、今日自动调用数/上限、最近 30 分钟「刚刚自动记下」
 * （只算关联记忆行仍在的）。依赖通过可空 setter 注入，纯单测直连假表访问层。
 */
@Tag("local")
class AssistantMemoryAutoOverviewTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private final AssistantMemoryMapper memoryMapper = mock(AssistantMemoryMapper.class);
    private final AssistantMemoryPrefMapper prefMapper = mock(AssistantMemoryPrefMapper.class);
    private final AssistantConfigService configService = mock(AssistantConfigService.class);
    private final AssistantMemoryAutoTaskMapper autoTaskMapper = mock(AssistantMemoryAutoTaskMapper.class);
    private final AssistantMemoryAutoQuota quota = mock(AssistantMemoryAutoQuota.class);

    private AssistantMemoryService service;

    @BeforeEach
    void setUp() {
        AssistantPiiFilter pii = mock(AssistantPiiFilter.class);
        when(pii.mask(anyString(), anyString())).thenAnswer(inv -> inv.getArgument(0));
        service = new AssistantMemoryService(memoryMapper, prefMapper, pii, configService);
        service.setAutoMemoryDependencies(autoTaskMapper, quota);
        when(prefMapper.selectOwn(TENANT, USER)).thenReturn(pref("1"));
        when(memoryMapper.listByUserStatus(TENANT, USER, AssistantMemoryFacts.ST_ACTIVE)).thenReturn(List.of());
    }

    private static AssistantConfigService.EffectiveConfig cfg(String memoryEnabled, Map<String, String> options) {
        return new AssistantConfigService.EffectiveConfig(true, true, 50, BigDecimal.ZERO,
            memoryEnabled, 60000, 20, "0", "助手", Map.of(), null, options);
    }

    private static AssistantMemoryPref pref(String enabled) {
        AssistantMemoryPref p = new AssistantMemoryPref();
        p.setTenantId(TENANT);
        p.setUserId(USER);
        p.setEnabled(enabled);
        return p;
    }

    private static AssistantMemory memory(long id) {
        AssistantMemory m = new AssistantMemory();
        m.setId(id);
        m.setTenantId(TENANT);
        m.setUserId(USER);
        return m;
    }

    private static AssistantMemoryAutoTask doneTask(long id, String resultJson, Date updateTime) {
        AssistantMemoryAutoTask t = new AssistantMemoryAutoTask();
        t.setId(id);
        t.setTenantId(TENANT);
        t.setUserId(USER);
        t.setStatus("DONE");
        t.setSavedCount(1);
        t.setResultJson(resultJson);
        t.setUpdateTime(updateTime);
        return t;
    }

    @Test
    void overviewFillsP1ValuesWhenDependenciesWired() {
        when(configService.effective(TENANT)).thenReturn(cfg("1", Map.of()));
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(3);
        when(memoryMapper.listByUser(TENANT, USER)).thenReturn(List.of(memory(7001L), memory(7003L)));
        when(quota.usedToday(TENANT, USER)).thenReturn(7L);
        Date t1 = new Date(System.currentTimeMillis() - 5 * 60_000L);
        Date t2 = new Date(System.currentTimeMillis() - 2 * 60_000L);
        AssistantMemoryAutoTask first = doneTask(101L,
            "{\"saved\":[{\"memoryId\":7001,\"actionId\":9001,\"title\":\"周报格式\"},"
                + "{\"memoryId\":7002,\"actionId\":9002,\"title\":\"已经删掉的\"}]}", t1);
        AssistantMemoryAutoTask second = doneTask(102L,
            "{\"saved\":[{\"memoryId\":7003,\"actionId\":9003,\"title\":\"深色模式\"}]}", t2);
        when(autoTaskMapper.listRecentDone(eq(TENANT), eq(USER), any(Date.class), anyInt()))
            .thenReturn(List.of(first, second));

        AssistantMemoryOverviewVo vo = service.overview(TENANT, USER);

        assertThat(vo.getTenantEnabled()).isTrue();
        assertThat(vo.getTenantAutoEnabled()).isTrue();
        assertThat(vo.getAutoCallsToday()).isEqualTo(7);
        assertThat(vo.getAutoCallLimit()).isEqualTo(60);
        assertThat(vo.getRecentAuto()).hasSize(2);
        AssistantMemoryOverviewVo.RecentAuto r1 = vo.getRecentAuto().get(0);
        assertThat(r1.getMemoryId()).isEqualTo(7001L);
        assertThat(r1.getActionId()).isEqualTo(9001L);
        assertThat(r1.getTitle()).isEqualTo("周报格式");
        assertThat(r1.getCreateTime()).isEqualTo(t1);
        AssistantMemoryOverviewVo.RecentAuto r2 = vo.getRecentAuto().get(1);
        assertThat(r2.getMemoryId()).isEqualTo(7003L);
        assertThat(r2.getActionId()).isEqualTo(9003L);
        assertThat(r2.getTitle()).isEqualTo("深色模式");

        ArgumentCaptor<Date> sinceCaptor = ArgumentCaptor.forClass(Date.class);
        verify(autoTaskMapper).listRecentDone(eq(TENANT), eq(USER), sinceCaptor.capture(), eq(20));
        long age = System.currentTimeMillis() - sinceCaptor.getValue().getTime();
        assertThat(age).isBetween(29 * 60_000L, 31 * 60_000L);
    }

    @Test
    void overviewTenantAutoOffWhenOptionIsZero() {
        when(configService.effective(TENANT)).thenReturn(cfg("1", Map.of("auto", "0")));
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(0);
        when(memoryMapper.listByUser(TENANT, USER)).thenReturn(List.of());
        when(quota.usedToday(TENANT, USER)).thenReturn(0L);
        when(autoTaskMapper.listRecentDone(eq(TENANT), eq(USER), any(Date.class), anyInt()))
            .thenReturn(List.of());

        AssistantMemoryOverviewVo vo = service.overview(TENANT, USER);

        assertThat(vo.getTenantEnabled()).isTrue();
        assertThat(vo.getTenantAutoEnabled()).isFalse();
        assertThat(vo.getRecentAuto()).isEmpty();
    }

    @Test
    void overviewTenantAutoOffWhenTenantMemorySwitchIsOff() {
        when(configService.effective(TENANT)).thenReturn(cfg("0", Map.of()));
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(0);
        when(memoryMapper.listByUser(TENANT, USER)).thenReturn(List.of());
        when(quota.usedToday(TENANT, USER)).thenReturn(0L);
        when(autoTaskMapper.listRecentDone(eq(TENANT), eq(USER), any(Date.class), anyInt()))
            .thenReturn(List.of());

        AssistantMemoryOverviewVo vo = service.overview(TENANT, USER);

        assertThat(vo.getTenantEnabled()).isFalse();
        assertThat(vo.getTenantAutoEnabled()).as("自动记永远跟随记忆总开关").isFalse();
    }

    @Test
    void overviewIgnoresMalformedResultJson() {
        when(configService.effective(TENANT)).thenReturn(cfg("1", Map.of()));
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(0);
        when(memoryMapper.listByUser(TENANT, USER)).thenReturn(List.of());
        when(quota.usedToday(TENANT, USER)).thenReturn(0L);
        AssistantMemoryAutoTask bad = doneTask(103L, "not-json", new Date());
        AssistantMemoryAutoTask nullResult = doneTask(104L, null, new Date());
        when(autoTaskMapper.listRecentDone(eq(TENANT), eq(USER), any(Date.class), anyInt()))
            .thenReturn(List.of(bad, nullResult));

        AssistantMemoryOverviewVo vo = service.overview(TENANT, USER);

        assertThat(vo.getRecentAuto()).isEmpty();
    }
}

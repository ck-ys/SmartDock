package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantMemoryPref;
import com.smartdock.assistant.domain.vo.AssistantMemoryOverviewVo;
import com.smartdock.assistant.mapper.AssistantMemoryAutoTaskMapper;
import com.smartdock.assistant.mapper.AssistantMemoryConsolidationBatchMapper;
import com.smartdock.assistant.mapper.AssistantMemoryMapper;
import com.smartdock.assistant.mapper.AssistantMemoryPrefMapper;
import com.smartdock.assistant.infrastructure.AssistantMemoryAutoQuota;
import com.smartdock.assistant.support.AssistantMemoryFacts;
import com.smartdock.assistant.support.AssistantPiiFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 概览 P3 补值（P3-2）：最近一次整理时间与待确认整理数来自整理批次表；
 * 未注入整理批次映射器时保持占位空值（旧纯单测手工构造不炸）。
 */
@Tag("local")
class AssistantMemoryConsolidationOverviewTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private final AssistantMemoryMapper memoryMapper = mock(AssistantMemoryMapper.class);
    private final AssistantMemoryPrefMapper prefMapper = mock(AssistantMemoryPrefMapper.class);
    private final AssistantConfigService configService = mock(AssistantConfigService.class);
    private final AssistantMemoryConsolidationBatchMapper consolidationMapper =
        mock(AssistantMemoryConsolidationBatchMapper.class);
    private final AssistantMemoryAutoTaskMapper autoTaskMapper = mock(AssistantMemoryAutoTaskMapper.class);

    private AssistantMemoryService service;

    @BeforeEach
    void setUp() {
        AssistantPiiFilter pii = mock(AssistantPiiFilter.class);
        when(pii.mask(anyString(), anyString())).thenAnswer(inv -> inv.getArgument(0));
        service = new AssistantMemoryService(memoryMapper, prefMapper, pii, configService);
        service.setConsolidationMapper(consolidationMapper);
        service.setAutoMemoryDependencies(autoTaskMapper, mock(AssistantMemoryAutoQuota.class), null);

        AssistantMemoryPref pref = new AssistantMemoryPref();
        pref.setTenantId(TENANT);
        pref.setUserId(USER);
        pref.setEnabled("1");
        when(prefMapper.selectOwn(TENANT, USER)).thenReturn(pref);
        when(memoryMapper.listByUserStatus(TENANT, USER, AssistantMemoryFacts.ST_ACTIVE)).thenReturn(List.of());
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(0);
        when(configService.effective(TENANT)).thenReturn(new AssistantConfigService.EffectiveConfig(
            true, true, 50, BigDecimal.ZERO, "1", 60000, 20, "0", "助手", Map.of(), null, Map.of()));
    }

    @Test
    void overviewFillsConsolidationLastAtAndPendingPreviewCount() {
        Date lastAt = new Date(System.currentTimeMillis() - 3 * 3600_000L);
        when(consolidationMapper.latestActivityAt(TENANT, USER)).thenReturn(lastAt);
        when(consolidationMapper.countByStatus(TENANT, USER, "PREVIEW")).thenReturn(2);

        AssistantMemoryOverviewVo vo = service.overview(TENANT, USER);

        assertThat(vo.getConsolidation()).isNotNull();
        assertThat(vo.getConsolidation().getLastAt()).isEqualTo(lastAt);
        assertThat(vo.getConsolidation().getPendingPreviewCount()).isEqualTo(2);
        verify(consolidationMapper).countByStatus(TENANT, USER, "PREVIEW");
    }

    @Test
    void overviewGivesNullLastAtAndZeroPendingWhenNoBatches() {
        when(consolidationMapper.latestActivityAt(TENANT, USER)).thenReturn(null);
        when(consolidationMapper.countByStatus(TENANT, USER, "PREVIEW")).thenReturn(0);

        AssistantMemoryOverviewVo vo = service.overview(TENANT, USER);

        assertThat(vo.getConsolidation().getLastAt()).isNull();
        assertThat(vo.getConsolidation().getPendingPreviewCount()).isZero();
    }

    @Test
    void overviewKeepsPlaceholdersWhenConsolidationMapperNotInjected() {
        AssistantPiiFilter pii = mock(AssistantPiiFilter.class);
        AssistantMemoryService bare = new AssistantMemoryService(memoryMapper, prefMapper, pii, configService);

        AssistantMemoryOverviewVo vo = bare.overview(TENANT, USER);

        assertThat(vo.getConsolidation()).isNotNull();
        assertThat(vo.getConsolidation().getLastAt()).isNull();
        assertThat(vo.getConsolidation().getPendingPreviewCount()).isZero();
    }

    @Test
    void clearAllAlsoPurgesAutoTasksAndConsolidationBatches() {
        when(memoryMapper.clearAllOwn(TENANT, USER)).thenReturn(3);

        int n = service.clearAll(TENANT, USER);

        assertThat(n).isEqualTo(3);
        verify(autoTaskMapper).purgeUser(TENANT, USER);
        verify(consolidationMapper).purgeUser(TENANT, USER);
    }
}

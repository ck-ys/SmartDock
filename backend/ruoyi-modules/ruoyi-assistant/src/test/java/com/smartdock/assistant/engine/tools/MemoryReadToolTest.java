package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.domain.model.AssistantMemoryPref;
import com.smartdock.assistant.mapper.AssistantMemoryMapper;
import com.smartdock.assistant.mapper.AssistantMemoryPrefMapper;
import com.smartdock.assistant.service.AssistantMemoryService;
import com.smartdock.assistant.support.AssistantPiiFilter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * memory_read 工具（P2，2026-12-20）：本人能读完整卡片、外人与不存在的编号统一话术、
 * 一次最多 10 个、只有真正读到的编号才回写 {@code last_used_at}。
 */
@Tag("local")
class MemoryReadToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TENANT = "000000";
    private static final Long USER_ID = 7L;

    private static AssistantMemoryService svc(AssistantMemoryMapper mapper) {
        return new AssistantMemoryService(mapper, mock(AssistantMemoryPrefMapper.class),
            new AssistantPiiFilter(null), null);
    }

    private static MemoryReadTool tool(AssistantMemoryService svc) {
        return new MemoryReadTool(new ToolIdentity(USER_ID, TENANT, ToolIdentity.LEVEL_MEMBER, null), svc);
    }

    private static AssistantMemory row(long id, long userId, String content) {
        AssistantMemory m = new AssistantMemory();
        m.setId(id);
        m.setTenantId(TENANT);
        m.setUserId(userId);
        m.setTitle("称呼偏好");
        m.setSummary("称呼我为小林");
        m.setContent(content);
        m.setWhy("用户明确要求这样称呼");
        m.setAppliesWhen("每次回答开头");
        m.setRelatedIds("[12]");
        m.setMemoryType("user");
        m.setSource("AI");
        m.setStatus("ACTIVE");
        return m;
    }

    @Test
    void readsOwnFullCardAndTouchesUsage() throws Exception {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.listActiveByIds(TENANT, USER_ID, List.of(11L)))
            .thenReturn(List.of(row(11L, USER_ID, "称呼我为小林")));
        MemoryReadTool tool = tool(svc(mapper));

        JsonNode out = MAPPER.readTree(tool.readMemory("11"));
        assertThat(out.path("status").asText()).isEqualTo("OK");
        assertThat(out.path("count").asInt()).isEqualTo(1);
        JsonNode card = out.path("cards").get(0);
        assertThat(card.path("id").asText()).isEqualTo("11");
        assertThat(card.path("title").asText()).isEqualTo("称呼偏好");
        assertThat(card.path("summary").asText()).isEqualTo("称呼我为小林");
        assertThat(card.path("content").asText()).isEqualTo("称呼我为小林");
        assertThat(card.path("why").asText()).isEqualTo("用户明确要求这样称呼");
        assertThat(card.path("appliesWhen").asText()).isEqualTo("每次回答开头");
        assertThat(card.path("memoryType").asText()).isEqualTo("user");
        assertThat(card.path("source").asText()).isEqualTo("AI");
        assertThat(card.path("relatedIds").get(0).asText()).isEqualTo("12");
        verify(mapper).touchUsed(eq(TENANT), eq(USER_ID), eq(List.of(11L)), any(Date.class));
    }

    @Test
    void foreignOrMissingIdsReportSameNotFoundMessageWithoutTouchingUsage() throws Exception {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.listActiveByIds(anyString(), anyLong(), any())).thenReturn(List.of());
        MemoryReadTool tool = tool(svc(mapper));

        JsonNode out = MAPPER.readTree(tool.readMemory("22"));
        assertThat(out.path("status").asText()).isEqualTo("NOT_FOUND");
        assertThat(out.path("count").asInt()).isZero();
        assertThat(out.path("message").asText()).contains("不存在或无权查看");
        verify(mapper, never()).touchUsed(anyString(), anyLong(), any(), any(Date.class));
    }

    @Test
    void returnedRowOwnedBySomeoneElseIsFilteredOutAndNeverTouched() throws Exception {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.listActiveByIds(anyString(), anyLong(), any()))
            .thenReturn(List.of(row(22L, 8L, "别人的秘密")));
        MemoryReadTool tool = tool(svc(mapper));

        JsonNode out = MAPPER.readTree(tool.readMemory("22"));
        assertThat(out.path("status").asText()).isEqualTo("NOT_FOUND");
        assertThat(out.toString()).doesNotContain("别人的秘密");
        assertThat(out.path("message").asText()).contains("不存在或无权查看");
        verify(mapper, never()).touchUsed(anyString(), anyLong(), any(), any(Date.class));
    }

    @Test
    void disabledUserSwitchReportsSameNotFoundWithoutReadingOrTouching() throws Exception {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        AssistantMemoryPrefMapper prefMapper = mock(AssistantMemoryPrefMapper.class);
        AssistantMemoryPref pref = new AssistantMemoryPref();
        pref.setTenantId(TENANT);
        pref.setUserId(USER_ID);
        pref.setEnabled("0");
        when(prefMapper.selectOwn(TENANT, USER_ID)).thenReturn(pref);
        when(mapper.listActiveByIds(TENANT, USER_ID, List.of(11L)))
            .thenReturn(List.of(row(11L, USER_ID, "称呼我为小林")));
        AssistantMemoryService svc = new AssistantMemoryService(mapper, prefMapper,
            new AssistantPiiFilter(null), null);

        JsonNode out = MAPPER.readTree(tool(svc).readMemory("11"));

        assertThat(out.path("status").asText()).isEqualTo("NOT_FOUND");
        assertThat(out.path("count").asInt()).isZero();
        assertThat(out.path("message").asText()).contains("不存在或无权查看");
        assertThat(out.toString()).doesNotContain("称呼我为小林");
        verify(mapper, never()).listActiveByIds(anyString(), anyLong(), any());
        verify(mapper, never()).touchUsed(anyString(), anyLong(), any(), any(Date.class));
    }

    @Test
    void moreThanTenIdsRejectedBeforeQuery() throws Exception {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        MemoryReadTool tool = tool(svc(mapper));
        String ids = IntStream.rangeClosed(1, 11).mapToObj(String::valueOf)
            .collect(Collectors.joining(","));

        JsonNode out = MAPPER.readTree(tool.readMemory(ids));
        assertThat(out.path("status").asText()).isEqualTo("ERROR");
        assertThat(out.path("message").asText()).contains("最多");
        verify(mapper, never()).listActiveByIds(anyString(), anyLong(), any());
        verify(mapper, never()).touchUsed(anyString(), anyLong(), any(), any(Date.class));
    }

    @Test
    void onlyCardsActuallyReturnedTouchUsageTime() throws Exception {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.listActiveByIds(eq(TENANT), eq(USER_ID), any()))
            .thenReturn(List.of(row(11L, USER_ID, "称呼我为小林")));
        MemoryReadTool tool = tool(svc(mapper));

        JsonNode out = MAPPER.readTree(tool.readMemory("11,22"));
        assertThat(out.path("status").asText()).isEqualTo("PARTIAL");
        assertThat(out.path("count").asInt()).isEqualTo(1);
        assertThat(out.path("message").asText()).contains("不存在或无权查看").contains("22");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Long>> touched = ArgumentCaptor.forClass(List.class);
        verify(mapper).touchUsed(eq(TENANT), eq(USER_ID), touched.capture(), any(Date.class));
        assertThat(touched.getValue()).containsExactly(11L);
    }
}

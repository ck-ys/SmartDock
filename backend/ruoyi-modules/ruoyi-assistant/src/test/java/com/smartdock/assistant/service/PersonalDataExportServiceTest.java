package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantAction;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.domain.model.AssistantMemoryPref;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.domain.model.AssistantUserPref;
import com.smartdock.assistant.domain.model.Automation;
import com.smartdock.assistant.domain.vo.CleanupReportVo;
import com.smartdock.assistant.mapper.AssistantActionMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMemoryMapper;
import com.smartdock.assistant.mapper.AssistantMemoryPrefMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantUserPrefMapper;
import com.smartdock.assistant.mapper.AutomationMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q20-1 个人数据导出（本人全量 JSON）与成员离场摘要（只含清理报告，不含私聊正文）。
 */
@Tag("local")
class PersonalDataExportServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final AssistantMessageMapper messageMapper = mock(AssistantMessageMapper.class);
    private final AssistantMemoryMapper memoryMapper = mock(AssistantMemoryMapper.class);
    private final AssistantMemoryPrefMapper memoryPrefMapper = mock(AssistantMemoryPrefMapper.class);
    private final AssistantUserPrefMapper userPrefMapper = mock(AssistantUserPrefMapper.class);
    private final AutomationMapper automationMapper = mock(AutomationMapper.class);
    private final AssistantActionMapper actionMapper = mock(AssistantActionMapper.class);
    private final CleanupReportService cleanupReportService = mock(CleanupReportService.class);
    private final PersonalDataExportService service = new PersonalDataExportService(
        conversationMapper, messageMapper, memoryMapper, memoryPrefMapper, userPrefMapper,
        automationMapper, actionMapper, cleanupReportService);

    @Test
    void 本人导出_全部个人内容按租户与本人查询_JSON字段齐全() throws Exception {
        AssistantConversation conv = new AssistantConversation();
        conv.setId(11L);
        conv.setTenantId(TENANT);
        conv.setUserId(USER);
        conv.setThreadId("th-1");
        AssistantMessage msg = new AssistantMessage();
        msg.setId(21L);
        AssistantMemory mem = new AssistantMemory();
        mem.setId(31L);
        AssistantMemoryPref mp = new AssistantMemoryPref();
        mp.setId(41L);
        AssistantUserPref up = new AssistantUserPref();
        up.setId(51L);
        Automation auto = new Automation();
        auto.setId(61L);
        AssistantAction act = new AssistantAction();
        act.setId(71L);
        CleanupReportVo report = new CleanupReportVo();
        report.setId(81L);

        when(conversationMapper.selectAllOwned(TENANT, USER)).thenReturn(List.of(conv));
        when(messageMapper.selectAllOwned(TENANT, USER)).thenReturn(List.of(msg));
        when(memoryMapper.listByUser(TENANT, USER)).thenReturn(List.of(mem));
        when(memoryPrefMapper.selectOwn(TENANT, USER)).thenReturn(mp);
        when(userPrefMapper.selectOwn(TENANT, USER)).thenReturn(up);
        when(automationMapper.selectOwnedForExport(TENANT, USER)).thenReturn(List.of(auto));
        when(actionMapper.selectForUser(TENANT, USER, null, null)).thenReturn(List.of(act));
        when(cleanupReportService.listAllOwned(TENANT, USER)).thenReturn(List.of(report));

        JsonNode root = JSON.readTree(service.exportMyData(TENANT, USER));

        assertThat(root.get("exportedAt").asText()).matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");
        assertThat(root.get("tenantId").asText()).isEqualTo(TENANT);
        assertThat(root.get("userId").asLong()).isEqualTo(USER);
        assertThat(root.get("conversations").get(0).get("id").asLong()).isEqualTo(11L);
        assertThat(root.get("messages").get(0).get("id").asLong()).isEqualTo(21L);
        assertThat(root.get("memories").get(0).get("id").asLong()).isEqualTo(31L);
        assertThat(root.get("memoryPref").get("id").asLong()).isEqualTo(41L);
        assertThat(root.get("userPref").get("id").asLong()).isEqualTo(51L);
        assertThat(root.get("automations").get(0).get("id").asLong()).isEqualTo(61L);
        assertThat(root.get("actions").get(0).get("id").asLong()).isEqualTo(71L);
        assertThat(root.get("cleanupReports").get(0).get("id").asLong()).isEqualTo(81L);

        verify(conversationMapper).selectAllOwned(TENANT, USER);
        verify(messageMapper).selectAllOwned(TENANT, USER);
        verify(memoryMapper).listByUser(TENANT, USER);
        verify(memoryPrefMapper).selectOwn(TENANT, USER);
        verify(userPrefMapper).selectOwn(TENANT, USER);
        verify(automationMapper).selectOwnedForExport(TENANT, USER);
        verify(actionMapper).selectForUser(TENANT, USER, null, null);
        verify(cleanupReportService).listAllOwned(TENANT, USER);
    }

    @Test
    void 成员离场摘要_只含清理报告与保留口径_不查任何私聊或业务内容() throws Exception {
        CleanupReportVo report = new CleanupReportVo();
        report.setId(91L);
        report.setTenantId(TENANT);
        report.setUserId(88L);
        when(cleanupReportService.listAllOwned(TENANT, 88L)).thenReturn(List.of(report));

        JsonNode root = JSON.readTree(service.exportMemberSummary(TENANT, 88L));

        assertThat(root.get("tenantId").asText()).isEqualTo(TENANT);
        assertThat(root.get("userId").asLong()).isEqualTo(88L);
        assertThat(root.get("exportedAt").asText()).isNotBlank();
        assertThat(root.get("containsPrivateContent").asBoolean()).isFalse();
        assertThat(root.get("note").asText()).contains("不含私聊正文");
        assertThat(root.get("retentionPolicy").asText()).contains("消息90天").contains("会话180天");
        assertThat(root.get("cleanupReports").get(0).get("id").asLong()).isEqualTo(91L);
        assertThat(root.has("conversations")).isFalse();
        assertThat(root.has("messages")).isFalse();
        assertThat(root.has("memories")).isFalse();
        assertThat(root.has("actions")).isFalse();
        assertThat(root.has("automations")).isFalse();
        verify(cleanupReportService).listAllOwned(TENANT, 88L);
        verifyNoInteractions(conversationMapper, messageMapper, memoryMapper, memoryPrefMapper,
            userPrefMapper, automationMapper, actionMapper);
    }
}

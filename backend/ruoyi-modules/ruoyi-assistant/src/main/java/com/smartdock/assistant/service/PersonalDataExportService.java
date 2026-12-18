package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.mapper.AssistantActionMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMemoryMapper;
import com.smartdock.assistant.mapper.AssistantMemoryPrefMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantUserPrefMapper;
import com.smartdock.assistant.mapper.AutomationMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class PersonalDataExportService {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AssistantConversationMapper conversationMapper;
    private final AssistantMessageMapper messageMapper;
    private final AssistantMemoryMapper memoryMapper;
    private final AssistantMemoryPrefMapper memoryPrefMapper;
    private final AssistantUserPrefMapper userPrefMapper;
    private final AutomationMapper automationMapper;
    private final AssistantActionMapper actionMapper;
    private final CleanupReportService cleanupReportService;

    public byte[] exportMyData(String tenantId, Long userId) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("exportedAt", LocalDateTime.now(ZONE).format(TIME));
        root.put("tenantId", tenantId);
        root.put("userId", userId);
        root.put("conversations", conversationMapper.selectAllOwned(tenantId, userId));
        root.put("messages", messageMapper.selectAllOwned(tenantId, userId));
        root.put("memories", memoryMapper.listByUser(tenantId, userId));
        root.put("memoryPref", memoryPrefMapper.selectOwn(tenantId, userId));
        root.put("userPref", userPrefMapper.selectOwn(tenantId, userId));
        root.put("automations", automationMapper.selectOwnedForExport(tenantId, userId));
        root.put("actions", actionMapper.selectForUser(tenantId, userId, null, null));
        root.put("cleanupReports", cleanupReportService.listAllOwned(tenantId, userId));
        return writeJson(root);
    }

    public byte[] exportMemberSummary(String tenantId, Long userId) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("exportedAt", LocalDateTime.now(ZONE).format(TIME));
        root.put("tenantId", tenantId);
        root.put("userId", userId);
        root.put("containsPrivateContent", false);
        root.put("note", "成员离场导出仅含清理报告与保留口径，不含私聊正文");
        root.put("retentionPolicy", "消息90天/会话180天/写操作审计180天/工作区30天");
        root.put("cleanupReports", cleanupReportService.listAllOwned(tenantId, userId));
        return writeJson(root);
    }

    private static byte[] writeJson(Map<String, Object> value) {
        try {
            return JSON.writeValueAsBytes(value);
        } catch (Exception e) {
            throw new IllegalStateException("导出 JSON 序列化失败", e);
        }
    }
}

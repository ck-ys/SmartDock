package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

/**
 * 会话元数据写（批 7 · 7B，2026-11-20 拍板 Q2 ★ 按用途三分）。
 * 归档 / 重命名 / 恢复 / 置顶：先 selectOwned 归属校验，再按 (tenant_id, id) 条件更新。
 */
@Service
@RequiredArgsConstructor
public class ConversationMetaService {

    private final AssistantConversationMapper conversationMapper;

    public void archiveConversation(String tenantId, Long userId, Long conversationId) {
        requireOwned(tenantId, userId, conversationId);
        conversationMapper.update(null, new LambdaUpdateWrapper<AssistantConversation>()
            .eq(AssistantConversation::getTenantId, tenantId)
            .eq(AssistantConversation::getId, conversationId)
            .set(AssistantConversation::getStatus, "ARCHIVED"));
    }

    public void renameConversation(String tenantId, Long userId, Long conversationId, String title) {
        String safe = title == null ? "" : title.trim();
        if (safe.isEmpty() || safe.length() > 60) {
            throw new ServiceException("标题须为 1-60 个字符", 400);
        }
        requireOwned(tenantId, userId, conversationId);
        conversationMapper.update(null, new LambdaUpdateWrapper<AssistantConversation>()
            .eq(AssistantConversation::getTenantId, tenantId)
            .eq(AssistantConversation::getId, conversationId)
            .set(AssistantConversation::getTitle, safe));
    }

    public void restoreConversation(String tenantId, Long userId, Long conversationId) {
        AssistantConversation conv = conversationMapper.selectOwned(tenantId, conversationId, userId);
        if (conv == null) {
            // Q20-1：会话已按保留策略清理时恢复应跳过并给明确提示，不误报「无权」
            throw new ServiceException("会话已按保留策略清理，恢复已跳过", 410);
        }
        conversationMapper.update(null, new LambdaUpdateWrapper<AssistantConversation>()
            .eq(AssistantConversation::getTenantId, tenantId)
            .eq(AssistantConversation::getId, conversationId)
            .set(AssistantConversation::getStatus, "ACTIVE"));
    }

    /** 置顶/取消置顶（Q20-1：置顶会话豁免 180 天保留清理；草稿不可置顶）。 */
    public void pinConversation(String tenantId, Long userId, Long conversationId, boolean pinned) {
        AssistantConversation conv = requireOwned(tenantId, userId, conversationId);
        if ("1".equals(conv.getIsDraft())) {
            throw new ServiceException("草稿会话不能置顶", 400);
        }
        if (conversationMapper.updatePinned(tenantId, conversationId, userId, pinned ? "1" : "0") == 0) {
            throw new ServiceException("会话不存在或无权访问", 403);
        }
    }

    private AssistantConversation requireOwned(String tenantId, Long userId, Long conversationId) {
        AssistantConversation conv = conversationMapper.selectOwned(tenantId, conversationId, userId);
        if (conv == null) {
            throw new ServiceException("会话不存在或无权访问", 403);
        }
        return conv;
    }
}

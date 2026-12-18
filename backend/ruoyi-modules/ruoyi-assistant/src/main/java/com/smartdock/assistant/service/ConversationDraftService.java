package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

/**
 * 草稿会话（Q13）：新会话首次上传前幂等创建 is_draft=1 的会话行；
 * 同 tenant+thread 异主一律 403（防探测）；首条消息发送时由 RunLedgerService 转正。
 */
@Service
@RequiredArgsConstructor
public class ConversationDraftService {

    private final AssistantConversationMapper conversationMapper;

    public AssistantConversation ensureDraft(String tenantId, Long userId, String threadId) {
        String tid = threadId == null ? "" : threadId.trim();
        if (tid.isEmpty() || tid.length() > 128) {
            throw new ServiceException("缺少会话标识", 400);
        }
        AssistantConversation row = conversationMapper.selectByThread(tenantId, tid);
        if (row != null) {
            return requireOwned(row, userId);
        }
        AssistantConversation draft = new AssistantConversation();
        draft.setId(IdWorker.getId());
        draft.setTenantId(tenantId);
        draft.setUserId(userId);
        draft.setThreadId(tid);
        draft.setTitle(null);
        draft.setStatus("ACTIVE");
        draft.setIsDraft("1");
        draft.setIsPinned("0");
        draft.setDelFlag("0");
        conversationMapper.insertDraftIgnore(draft);
        row = conversationMapper.selectByThread(tenantId, tid);
        if (row == null) {
            throw new ServiceException("草稿会话创建失败", 500);
        }
        return requireOwned(row, userId);
    }

    private AssistantConversation requireOwned(AssistantConversation row, Long userId) {
        if (row == null || userId == null || !userId.equals(row.getUserId())) {
            throw new ServiceException("会话不存在或无权访问", 403);
        }
        return row;
    }
}

package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

/**
 * 文件夹任务（图标接线板 Q1补-1，2026-12-18）：左侧「文件夹」区上传本地文件夹时，
 * 先落一条正式会话行（is_draft=0 / folder_task=1 / title=用户确认的名称），随后文件副本
 * 传到该 threadId 的会话文件夹（复用现有上传接口与配额）。
 *
 * <p>幂等：同一 threadId 重复提交（连点/重试）返回已建本人行；同 thread 异主一律 403（防探测）；
 * 该 threadId 已被普通会话占用时 409，不让文件夹标记覆盖普通会话。</p>
 */
@Service
@RequiredArgsConstructor
public class ConversationFolderTaskService {

    private final AssistantConversationMapper conversationMapper;

    public AssistantConversation create(String tenantId, Long userId, String threadId, String name) {
        String tid = threadId == null ? "" : threadId.trim();
        if (tid.isEmpty() || tid.length() > 128) {
            throw new ServiceException("缺少会话标识", 400);
        }
        String safeName = name == null ? "" : name.trim();
        if (safeName.isEmpty() || safeName.length() > 60) {
            throw new ServiceException("文件夹名称须为 1-60 个字符", 400);
        }
        AssistantConversation row = conversationMapper.selectByThread(tenantId, tid);
        if (row != null) {
            return requireOwnedFolderTask(row, userId);
        }
        AssistantConversation task = new AssistantConversation();
        task.setId(IdWorker.getId());
        task.setTenantId(tenantId);
        task.setUserId(userId);
        task.setThreadId(tid);
        task.setTitle(safeName);
        task.setStatus("ACTIVE");
        task.setIsDraft("0");
        task.setIsPinned("0");
        task.setDelFlag("0");
        task.setFolderTask("1");
        conversationMapper.insertFolderTaskIgnore(task);
        row = conversationMapper.selectByThread(tenantId, tid);
        if (row == null) {
            throw new ServiceException("文件夹任务创建失败", 500);
        }
        return requireOwnedFolderTask(row, userId);
    }

    private AssistantConversation requireOwnedFolderTask(AssistantConversation row, Long userId) {
        if (row == null || userId == null || !userId.equals(row.getUserId())) {
            throw new ServiceException("会话不存在或无权访问", 403);
        }
        if (!"1".equals(row.getFolderTask())) {
            throw new ServiceException("会话标识已被占用，请重试", 409);
        }
        return row;
    }
}

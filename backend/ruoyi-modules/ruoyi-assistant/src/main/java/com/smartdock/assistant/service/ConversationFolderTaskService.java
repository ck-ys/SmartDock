package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 项目任务（历史字段名 folder_task；图标接线板 Q1补-1，2026-12-18 时叫「文件夹任务」；
 * 项目工作区 2026-12-19 增 folder_id 挂接）：从左侧项目列表上传本地文件夹新建项目时，
 * 先按 threadId 幂等确保项目行，再落项目下的第一条任务
 * （is_draft=0 / folder_task=1 / folder_id=项目 id / title=用户确认的名称），随后文件副本
 * 传到该项目的共享目录（复用现有上传接口、配额与项目工作区目录）。
 *
 * <p>幂等：同一 threadId 重复提交（连点/重试）返回已建本人行；同 thread 异主一律 403（防探测）；
 * 该 threadId 已被普通会话占用时 409，不让项目任务标记覆盖普通会话；历史缺 folder_id 的任务行
 * 走补挂分支（ensureForWorkspace + bindFolder CAS + 回查），绝不返回 folderId=null 的行。</p>
 */
@Service
@RequiredArgsConstructor
public class ConversationFolderTaskService {

    private final AssistantConversationMapper conversationMapper;
    private final AssistantFolderService folderService;

    @Transactional(rollbackFor = Exception.class)
    public AssistantConversation create(String tenantId, Long userId, String threadId, String name) {
        String tid = threadId == null ? "" : threadId.trim();
        if (tid.isEmpty() || tid.length() > 128) {
            throw new ServiceException("缺少会话标识", 400);
        }
        String safeName = AssistantFolderService.normalizeName(name);
        AssistantConversation row = conversationMapper.selectByThread(tenantId, tid);
        if (row != null) {
            requireOwnedFolderTask(row, userId);
            if (row.getFolderId() != null) {
                return row;
            }
            return bindLegacyFolder(tenantId, userId, tid, row, safeName);
        }
        AssistantFolder folder = folderService.ensureForWorkspace(tenantId, userId, tid, safeName);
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
        task.setFolderId(folder.getId());
        conversationMapper.insertFolderTaskIgnore(task);
        AssistantConversation stored = conversationMapper.selectByThread(tenantId, tid);
        if (stored == null) {
            throw new ServiceException("项目任务创建失败", 500);
        }
        requireOwnedFolderTask(stored, userId);
        if ("1".equals(stored.getIsDraft())) {
            throw new ServiceException("会话状态已变化，请刷新后重试", 409);
        }
        if (stored.getFolderId() != null) {
            // 回查到的并发行不属于本次 ensureForWorkspace 的项目：抛错让外层事务回滚，避免留下孤儿项目行
            if (!stored.getFolderId().equals(folder.getId())) {
                throw new ServiceException("项目任务创建失败", 500);
            }
            return stored;
        }
        // 并发/旧格式行先占（P1-5）：插入未生效且回查到缺 folder_id 的旧任务行 → 同样走幂等补挂
        return bindLegacyFolder(tenantId, userId, tid, stored, safeName);
    }

    /** 旧任务行缺挂接（P1-5）：先按 workspace 幂等确保项目，再 CAS 补写 folder_id 并回查确认 */
    private AssistantConversation bindLegacyFolder(String tenantId, Long userId, String tid,
                                                   AssistantConversation row, String fallbackName) {
        String folderName = AssistantFolderService.normalizeName(
            row.getTitle() != null && !row.getTitle().isBlank() ? row.getTitle() : fallbackName);
        AssistantFolder folder = folderService.ensureForWorkspace(tenantId, userId, tid, folderName);
        conversationMapper.bindFolder(tenantId, userId, row.getId(), folder.getId());
        AssistantConversation latest = conversationMapper.selectByThread(tenantId, tid);
        if (latest == null) {
            throw new ServiceException("项目任务创建失败", 500);
        }
        requireOwnedFolderTask(latest, userId);
        if (latest.getFolderId() == null || !latest.getFolderId().equals(folder.getId())) {
            throw new ServiceException("项目任务创建失败", 500);
        }
        return latest;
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

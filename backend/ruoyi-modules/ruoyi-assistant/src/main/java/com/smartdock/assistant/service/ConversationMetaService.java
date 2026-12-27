package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 会话元数据写（批 7 · 7B，2026-11-20 拍板 Q2 ★ 按用途三分）。
 * 归档 / 重命名 / 恢复 / 置顶：先 selectOwned 归属校验，再按 (tenant_id, user_id, id, del_flag) 条件更新。
 */
@Service
@RequiredArgsConstructor
public class ConversationMetaService {

    private final AssistantConversationMapper conversationMapper;

    public void archiveConversation(String tenantId, Long userId, Long conversationId) {
        requireOwned(tenantId, userId, conversationId);
        // D-07：更新也带归属+未删谓词并校验影响行数，防校验后被并发软删仍返回成功
        int updated = conversationMapper.update(null, new LambdaUpdateWrapper<AssistantConversation>()
            .eq(AssistantConversation::getTenantId, tenantId)
            .eq(AssistantConversation::getUserId, userId)
            .eq(AssistantConversation::getId, conversationId)
            .eq(AssistantConversation::getDelFlag, "0")
            .set(AssistantConversation::getStatus, "ARCHIVED")
            .set(AssistantConversation::getArchivedAt, new Date()));
        if (updated == 0) {
            throw new ServiceException("会话不存在或无权访问", 404);
        }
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
        // D-07：更新也带归属+未删谓词并校验影响行数；校验后被清理/软删按已清理 410 返回
        int updated = conversationMapper.update(null, new LambdaUpdateWrapper<AssistantConversation>()
            .eq(AssistantConversation::getTenantId, tenantId)
            .eq(AssistantConversation::getUserId, userId)
            .eq(AssistantConversation::getId, conversationId)
            .eq(AssistantConversation::getDelFlag, "0")
            .set(AssistantConversation::getStatus, "ACTIVE")
            .set(AssistantConversation::getArchivedAt, null));
        if (updated == 0) {
            throw new ServiceException("会话已按保留策略清理，恢复已跳过", 410);
        }
    }

    /** 置顶/取消置顶（Q20-1：置顶会话豁免 180 天保留清理；草稿不可置顶；Q6 异主统一 404）。 */
    public void pinConversation(String tenantId, Long userId, Long conversationId, boolean pinned) {
        AssistantConversation conv = conversationMapper.selectOwned(tenantId, conversationId, userId);
        if (conv == null) {
            throw new ServiceException("会话不存在或无权访问", 404);
        }
        if ("1".equals(conv.getIsDraft())) {
            throw new ServiceException("草稿会话不能置顶", 400);
        }
        if (conversationMapper.updatePinned(tenantId, conversationId, userId, pinned ? "1" : "0") == 0) {
            throw new ServiceException("会话不存在或无权访问", 404);
        }
    }

    /** Q6 软删：只作用本人，del_flag 置 2；异主/不存在/已删一律 404。 */
    public void deleteConversation(String tenantId, Long userId, Long conversationId) {
        if (conversationId == null) {
            throw new ServiceException("会话 ID 不能为空", 400);
        }
        int updated = conversationMapper.update(null, new LambdaUpdateWrapper<AssistantConversation>()
            .eq(AssistantConversation::getTenantId, tenantId)
            .eq(AssistantConversation::getUserId, userId)
            .eq(AssistantConversation::getId, conversationId)
            .eq(AssistantConversation::getDelFlag, "0")
            .set(AssistantConversation::getDelFlag, "2"));
        if (updated == 0) {
            throw new ServiceException("会话不存在或无权访问", 404);
        }
    }

    /** Q6 批量恢复已归档会话：仅本人未删且已归档行，状态置 ACTIVE 并清 archived_at。 */
    public int batchRestoreConversations(String tenantId, Long userId, List<Long> conversationIds) {
        List<Long> safe = normalizeBatchIds(conversationIds);
        return conversationMapper.update(null, new LambdaUpdateWrapper<AssistantConversation>()
            .eq(AssistantConversation::getTenantId, tenantId)
            .eq(AssistantConversation::getUserId, userId)
            .eq(AssistantConversation::getDelFlag, "0")
            .eq(AssistantConversation::getStatus, "ARCHIVED")
            .in(AssistantConversation::getId, safe)
            .set(AssistantConversation::getStatus, "ACTIVE")
            .setSql("archived_at=NULL"));
    }

    /** Q6 批量软删：仅本人未删行，del_flag 置 2。 */
    public int batchDeleteConversations(String tenantId, Long userId, List<Long> conversationIds) {
        List<Long> safe = normalizeBatchIds(conversationIds);
        return conversationMapper.update(null, new LambdaUpdateWrapper<AssistantConversation>()
            .eq(AssistantConversation::getTenantId, tenantId)
            .eq(AssistantConversation::getUserId, userId)
            .eq(AssistantConversation::getDelFlag, "0")
            .in(AssistantConversation::getId, safe)
            .set(AssistantConversation::getDelFlag, "2"));
    }

    /** Q6 删除全部已归档：只删本人未删、已归档、非草稿会话。 */
    public int deleteAllArchivedConversations(String tenantId, Long userId) {
        return conversationMapper.update(null, new LambdaUpdateWrapper<AssistantConversation>()
            .eq(AssistantConversation::getTenantId, tenantId)
            .eq(AssistantConversation::getUserId, userId)
            .eq(AssistantConversation::getDelFlag, "0")
            .eq(AssistantConversation::getIsDraft, "0")
            .eq(AssistantConversation::getStatus, "ARCHIVED")
            .set(AssistantConversation::getDelFlag, "2"));
    }

    /** Q10 标记已读：last_read_at 置当前时间；只更新本人未删会话，异主/不存在/已删 404。 */
    public void markConversationRead(String tenantId, Long userId, Long conversationId) {
        if (conversationId == null) {
            throw new ServiceException("会话 ID 不能为空", 400);
        }
        int updated = conversationMapper.update(null, new LambdaUpdateWrapper<AssistantConversation>()
            .eq(AssistantConversation::getTenantId, tenantId)
            .eq(AssistantConversation::getUserId, userId)
            .eq(AssistantConversation::getId, conversationId)
            .eq(AssistantConversation::getDelFlag, "0")
            .set(AssistantConversation::getLastReadAt, new Date()));
        if (updated == 0) {
            throw new ServiceException("会话不存在或无权访问", 404);
        }
    }

    private static List<Long> normalizeBatchIds(List<Long> conversationIds) {
        if (conversationIds == null || conversationIds.isEmpty()) {
            throw new ServiceException("请选择要操作的会话", 400);
        }
        Set<Long> deduped = new LinkedHashSet<>();
        for (Long id : conversationIds) {
            if (id != null) {
                deduped.add(id);
            }
        }
        if (deduped.isEmpty() || deduped.size() > 200) {
            throw new ServiceException("一次最多操作 200 个会话", 400);
        }
        return new ArrayList<>(deduped);
    }

    private AssistantConversation requireOwned(String tenantId, Long userId, Long conversationId) {
        AssistantConversation conv = conversationMapper.selectOwned(tenantId, conversationId, userId);
        if (conv == null) {
            throw new ServiceException("会话不存在或无权访问", 403);
        }
        return conv;
    }
}

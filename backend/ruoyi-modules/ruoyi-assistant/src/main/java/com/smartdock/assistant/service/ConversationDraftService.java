package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.WorkspaceScope;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.stream.Stream;

/**
 * 草稿会话（Q13）：新会话首次上传前幂等创建 is_draft=1 的会话行；
 * 同 tenant+thread 异主一律 403（防探测）；首条消息发送时由 RunLedgerService 转正。
 *
 * <p>项目工作区（契约 §3.7.1）：带 {@code folderId} 时先校验项目归属且未归档；无会话则建带
 * {@code folder_id} + {@code folder_task='1'} 的草稿行；已有普通草稿且旧目录
 * {@code s/<租户>/<用户>/<threadId>} 为空时在会话锁内 CAS 补挂，有文件 409；正式会话或已归属
 * 其他项目一律 409，不改挂。</p>
 */
@Service
@RequiredArgsConstructor
public class ConversationDraftService {

    private final AssistantConversationMapper conversationMapper;
    /** 带 folderId 时的项目归属 / 归档解析（异主/不存在 404、归档 403） */
    private final AssistantWorkspaceScopeResolver scopeResolver;
    /** 普通草稿补挂项目前的磁盘空目录复核 */
    private final WorkspaceManager workspaceManager;

    /** 专家绑定校验（专家模式一期；必须注入——缺了这个 bean 启动就失败，免得用户选了专家却静默按普通会话跑；用 setter 而不用构造器，是为了既有单测的构造器调用不变） */
    private AssistantExpertService expertService;

    @org.springframework.beans.factory.annotation.Autowired
    void setExpertService(AssistantExpertService expertService) {
        this.expertService = expertService;
    }

    @Transactional(rollbackFor = Exception.class)
    public AssistantConversation ensureDraft(String tenantId, Long userId, String threadId) {
        return ensureDraft(tenantId, userId, threadId, null, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public AssistantConversation ensureDraft(String tenantId, Long userId, String threadId, Long folderId) {
        return ensureDraft(tenantId, userId, threadId, folderId, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public AssistantConversation ensureDraft(String tenantId, Long userId, String threadId, Long folderId,
                                             Long expertId) {
        String tid = threadId == null ? "" : threadId.trim();
        if (tid.isEmpty() || tid.length() > 128) {
            throw new ServiceException("缺少会话标识", 400);
        }
        if (folderId == null) {
            return ensurePlainDraft(tenantId, userId, tid, expertId);
        }
        WorkspaceScope scope = resolveFolderScope(tenantId, userId, folderId);
        if (scope.archived()) {
            throw new ServiceException("项目已归档（只读回放），请先恢复项目后再操作", 403);
        }
        AssistantConversation row = conversationMapper.selectByThread(tenantId, tid);
        if (row == null) {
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
            draft.setFolderId(folderId);
            draft.setFolderTask("1");
            // 专家模式一期收紧：新建草稿带 expertId 校验不过直接抛业务异常（不建行、不降级普通草稿）
            draft.setExpertId(validateExpertForNewRow(tenantId, expertId));
            conversationMapper.insertProjectDraftIgnore(draft);
            row = conversationMapper.selectByThread(tenantId, tid);
            if (row == null) {
                throw new ServiceException("草稿会话创建失败", 500);
            }
        }
        // 已有的行，或并发首建时插入被另一个请求抢先、回查拿到对方的行：都按「已有行带 expertId」的规矩处置
        //（2026-12-22 数据面审查席：原先只有进方法时行已存在才校验，被抢先的一方会成功拿到绑着别的专家的会话）
        applyExpertBinding(tenantId, userId, tid, row, expertId);
        return reconcileProjectDraft(tenantId, userId, tid, row, folderId);
    }

    /** 不带 folderId 的旧行为：幂等建普通草稿（folder_id 保持 NULL） */
    private AssistantConversation ensurePlainDraft(String tenantId, Long userId, String tid, Long expertId) {
        AssistantConversation row = conversationMapper.selectByThread(tenantId, tid);
        if (row == null) {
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
            draft.setExpertId(validateExpertForNewRow(tenantId, expertId));
            conversationMapper.insertDraftIgnore(draft);
            row = conversationMapper.selectByThread(tenantId, tid);
            if (row == null) {
                throw new ServiceException("草稿会话创建失败", 500);
            }
        }
        // 已有的行，或并发首建时插入被抢先、回查拿到对方的行（同 ensureDraft 带项目那条的口径）
        applyExpertBinding(tenantId, userId, tid, row, expertId);
        return requireOwned(row, userId);
    }

    /**
     * 已有会话行带 expertId 的处置（专家模式一期收紧）：异主行不在这里校验专家（避免探测，交给
     * requireOwned 403）；已绑不同专家 → 409；已绑同一专家 → 放行；草稿且未绑 → 校验后 CAS 补绑；
     * 正式会话且未绑 → 409「请新建会话后再选择专家」。
     */
    private void applyExpertBinding(String tenantId, Long userId, String tid, AssistantConversation row,
                                    Long expertId) {
        if (expertId == null || row == null) {
            return;
        }
        if (userId == null || !userId.equals(row.getUserId())) {
            return;
        }
        if (row.getExpertId() != null) {
            if (!row.getExpertId().equals(expertId)) {
                throw new ServiceException("会话已绑定的专家不能更换，请新建会话", 409);
            }
            return;
        }
        if (!"1".equals(row.getIsDraft())) {
            throw new ServiceException("请新建会话后再选择专家", 409);
        }
        Long bound = validateExpertForNewRow(tenantId, expertId);
        UpdateWrapper<AssistantConversation> uw = new UpdateWrapper<AssistantConversation>()
                .eq("tenant_id", tenantId).eq("user_id", userId).eq("thread_id", tid)
                .eq("is_draft", "1").eq("del_flag", "0").isNull("expert_id")
                .set("expert_id", bound);
        int rows = conversationMapper.update(null, uw);
        if (rows > 0) {
            row.setExpertId(bound);
            return;
        }
        AssistantConversation latest = conversationMapper.selectByThread(tenantId, tid);
        if (latest != null && latest.getExpertId() != null) {
            if (!latest.getExpertId().equals(bound)) {
                throw new ServiceException("会话已绑定的专家不能更换，请新建会话", 409);
            }
            row.setExpertId(bound);
            return;
        }
        throw new ServiceException("专家绑定失败，请刷新后重试", 409);
    }

    /** 新建草稿行的专家校验：不通过抛业务异常「这位专家已不可用，请重新选择」；空值返回 null。 */
    private Long validateExpertForNewRow(String tenantId, Long expertId) {
        if (expertId == null) {
            return null;
        }
        if (expertService == null) {
            throw new ServiceException("这位专家已不可用，请重新选择", 400);
        }
        return expertService.bindExpert(tenantId, expertId);
    }

    /** 已有行在带 folderId 请求下的处置：同项目返回 / 异项目 409 / 正式普通 409 / 普通草稿空目录 CAS 补挂 */
    private AssistantConversation reconcileProjectDraft(String tenantId, Long userId, String tid,
                                                        AssistantConversation row, Long folderId) {
        requireOwned(row, userId);
        Long existingFolderId = row.getFolderId();
        if (folderId.equals(existingFolderId)) {
            return row;
        }
        if (existingFolderId != null) {
            throw new ServiceException("该会话已归属其他项目，不能改挂，请新建任务", 409);
        }
        if (!"1".equals(row.getIsDraft())) {
            throw new ServiceException("该会话已有归属，不能改挂项目，请新建任务", 409);
        }
        return bindPlainDraft(tenantId, userId, tid, folderId);
    }

    /** 普通草稿补挂：会话锁（持有到事务完成）内复核旧目录为空 + CAS bindDraftFolder，回查确认归属 */
    private AssistantConversation bindPlainDraft(String tenantId, Long userId, String tid, Long folderId) {
        int[] affected = new int[1];
        try {
            WorkspaceStore.underSessionLockUntilCompletion(tenantId, userId, tid, () -> {
                assertDraftDirEmpty(tenantId, userId, tid);
                affected[0] = conversationMapper.bindDraftFolder(tenantId, userId, tid, folderId);
                return null;
            });
        } catch (IOException e) {
            throw new ServiceException("草稿状态校验失败，请稍后重试", 500);
        }
        AssistantConversation latest = conversationMapper.selectByThread(tenantId, tid);
        if (latest == null) {
            throw new ServiceException("草稿会话创建失败", 500);
        }
        requireOwned(latest, userId);
        if (folderId.equals(latest.getFolderId())) {
            return latest;
        }
        if (latest.getFolderId() != null) {
            throw new ServiceException("该会话已归属其他项目，不能改挂，请新建任务", 409);
        }
        throw new ServiceException("该会话已有归属，不能改挂项目，请新建任务", 409);
    }

    /** 草稿补挂前磁盘复核：s/<tenant>/<user>/<threadId> 不存在或空目录才算空；有任意 entry 或读不出来 409 */
    private void assertDraftDirEmpty(String tenantId, Long userId, String tid) {
        Path base;
        try {
            base = workspaceManager.getWorkspace();
        } catch (RuntimeException e) {
            throw new ServiceException("草稿已有文件，请新建任务", 409);
        }
        if (base == null) {
            throw new ServiceException("草稿已有文件，请新建任务", 409);
        }
        Path dir = WorkspacePaths.sessionDir(base, tenantId, userId, tid);
        try {
            if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                throw new ServiceException("草稿已有文件，请新建任务", 409);
            }
            try (Stream<Path> entries = Files.list(dir)) {
                if (entries.findAny().isPresent()) {
                    throw new ServiceException("草稿已有文件，请新建任务", 409);
                }
            }
        } catch (IOException e) {
            throw new ServiceException("草稿已有文件，请新建任务", 409);
        }
    }

    /** resolver 的 WorkspaceFileException 翻译成 R 风格 ServiceException（保留状态码与文案） */
    private WorkspaceScope resolveFolderScope(String tenantId, Long userId, Long folderId) {
        try {
            return scopeResolver.resolveByFolder(tenantId, userId, folderId);
        } catch (WorkspaceFileException e) {
            throw new ServiceException(e.getMessage(), e.status());
        }
    }

    private AssistantConversation requireOwned(AssistantConversation row, Long userId) {
        if (row == null || userId == null || !userId.equals(row.getUserId())) {
            throw new ServiceException("会话不存在或无权访问", 403);
        }
        return row;
    }
}

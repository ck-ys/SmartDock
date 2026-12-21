package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.engine.workspace.WorkspaceJanitor;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantFolderMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;

/**
 * 草稿会话清理（Q13）：建满 7 天仍无消息、无附件且盘上无文件的草稿删除；
 * 有盘上文件的保守跳过，避免误删用户上传内容。
 *
 * <p>项目工作区（契约 §4.3 / P1-2）：只清普通草稿（{@code folder_id IS NULL}）；每条候选在
 * {@link WorkspaceStore#underSessionLock} 会话锁内完成「复核磁盘无文件 → 条件删行
 * （is_draft='1' AND folder_id IS NULL）→ 复核同 workspace 项目未刚建 → 删草稿三目录」，
 * 与上传/首句新建互斥，防同 threadId 复用窗口误删新工作区。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DraftCleanupService {

    private static final int BATCH = 200;
    private static final int MAX_ROUNDS = 20;

    private final AssistantConversationMapper conversationMapper;
    private final WorkspaceManager workspaceManager;
    private final WorkspaceTrashLedger trashLedger;
    /** 删草稿行后、删目录前复核项目表（刚建的项目目录不删） */
    private final AssistantFolderMapper folderMapper;
    /** 跨轮续扫游标：单次 sweep 有 MAX_ROUNDS 上限，超过上限的后续页下一轮从断点继续，不被前段阻塞项饿死 */
    private volatile long resumeAfterId = 0L;

    /** 清理到期草稿，返回删除会话数。 */
    public int sweep() {
        int deleted = 0;
        long afterId = resumeAfterId;
        boolean completed = false;
        try {
            WorkspaceJanitor janitor = new WorkspaceJanitor(workspaceManager.getWorkspace(), trashLedger);
            for (int round = 0; round < MAX_ROUNDS; round++) {
                List<AssistantConversation> rows =
                    conversationMapper.selectStaleDrafts(RetentionPolicyService.DRAFT_RETENTION_DAYS, BATCH, afterId);
                if (rows == null || rows.isEmpty()) {
                    completed = true;
                    break;
                }
                for (AssistantConversation c : rows) {
                    if (c == null || c.getId() == null) {
                        continue;
                    }
                    afterId = Math.max(afterId, c.getId());
                    if (c.getThreadId() == null) {
                        continue;
                    }
                    // 项目任务永不进草稿清理（SQL 已加 folder_id IS NULL；代码再兜一层防 mock/旧 SQL）
                    if (c.getFolderId() != null) {
                        continue;
                    }
                    try {
                        deleted += sweepOne(janitor, c);
                    } catch (Exception e) {
                        // 单条失败不拖垮整轮（锁外异常/DB 抖动下轮续扫重试）
                        log.warn("[DraftCleanup] 单条草稿清理失败(跳过, 下轮重试) id={} thread={}: {}",
                            c.getId(), c.getThreadId(), e.toString());
                    }
                }
                // 走 id 游标：即使整批都是有文件的草稿（一条未删），下一页仍要继续扫，
                // 否则排在后面的可删草稿永远清不掉（P1-10）。不足一批即无后续页。
                if (rows.size() < BATCH) {
                    completed = true;
                    break;
                }
            }
        } catch (Exception e) {
            log.error("[DraftCleanup] 草稿清理失败(下轮重试, 幂等安全)", e);
        } finally {
            resumeAfterId = completed ? 0L : afterId;
        }
        if (deleted > 0) {
            log.info("[DraftCleanup] 清理 {} 条 7 天无消息无文件的草稿会话", deleted);
        }
        return deleted;
    }

    /**
     * 单条草稿清理（P1-2）：外层用户锁、内层会话锁（普通草稿 workspaceKey==threadId，顺序与 {@code lockWrite} 一致），
     * 锁内「磁盘无文件复核 → 条件删行 → 项目存在性复核 → 删目录」；返回本次实际删除会话数（0/1）。
     *
     * <p>外层用户锁（复核 P2-3）：上传在用户锁内「读草稿行 → 解析目录」，落盘前才拿会话锁；清理若只拿会话锁，
     * 会插在「读行」与「落盘」之间删行删目录，上传返回 200 却留下无主文件。同用户两件事在用户锁上完全串行。</p>
     */
    private int sweepOne(WorkspaceJanitor janitor, AssistantConversation c) {
        String tenantId = c.getTenantId();
        Long userId = c.getUserId();
        String threadId = c.getThreadId();
        int[] deleted = new int[1];
        try {
            WorkspaceStore.underUserLock(tenantId, userId, () -> WorkspaceStore.underSessionLock(tenantId, userId, threadId, () -> {
                if (janitor.sessionHasFiles(tenantId, userId, threadId)) {
                    return null;
                }
                int n = conversationMapper.deleteDraft(c.getId());
                if (n <= 0) {
                    return null;
                }
                // 锁内再核项目表：防「删行后同 threadId 刚建项目（尚无文件、不碰写锁）」窗口
                if (folderMapper.existsByWorkspace(tenantId, userId, threadId)) {
                    return null;
                }
                janitor.deleteDraftSessionDirs(tenantId, userId, threadId);
                deleted[0] = 1;
                return null;
            }));
        } catch (IOException e) {
            log.warn("[DraftCleanup] 草稿清理取锁/IO 失败(跳过, 下轮重试) id={} thread={}: {}",
                c.getId(), threadId, e.toString());
        }
        return deleted[0];
    }
}

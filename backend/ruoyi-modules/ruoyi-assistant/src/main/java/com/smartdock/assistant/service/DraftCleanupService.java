package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.engine.workspace.WorkspaceJanitor;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 草稿会话清理（Q13）：建满 7 天仍无消息、无附件且盘上无文件的草稿删除；
 * 有盘上文件的保守跳过，避免误删用户上传内容。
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
                    if (janitor.sessionHasFiles(c.getTenantId(), c.getUserId(), c.getThreadId())) {
                        continue;
                    }
                    int n = conversationMapper.deleteDraft(c.getId());
                    if (n > 0) {
                        janitor.deleteDraftSessionDirs(c.getTenantId(), c.getUserId(), c.getThreadId());
                        deleted++;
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
}

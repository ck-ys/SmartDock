package com.smartdock.assistant.infrastructure;

import com.smartdock.assistant.domain.model.AssistantWorkspaceTrash;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashRecord;
import com.smartdock.assistant.mapper.AssistantWorkspaceTrashMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 回收站台账端口的 MyBatis-Plus 实现（三张板并行 Q1，2026-12-17）。
 *
 * <p>引擎层（{@code WorkspaceStore} / {@code WorkspaceJanitor}）只认 {@link WorkspaceTrashLedger}；
 * 本类把记录翻成表 {@code assistant_workspace_trash} 的实体，走既有 mapper
 * （{@code @InterceptorIgnore(tenantLine="true")}；面向会话/用户的入口带显式归属谓词，清理任务专用的
 * {@code listExpired} / {@code deleteById} 按过期时间 / 主键处理）。单表 CRUD 不建 gateway，
 * 这是引擎跨到表访问的一处端口，放 infrastructure。</p>
 */
@Component
@RequiredArgsConstructor
public class WorkspaceTrashLedgerAdapter implements WorkspaceTrashLedger {

    private final AssistantWorkspaceTrashMapper mapper;

    @Override
    public Long insert(WorkspaceTrashRecord r) {
        if (r == null) {
            throw new IllegalArgumentException("回收站台账记录不能为空");
        }
        AssistantWorkspaceTrash row = new AssistantWorkspaceTrash();
        row.setTenantId(r.tenantId());
        row.setUserId(r.userId());
        row.setThreadId(r.threadId());
        row.setTrashKey(r.trashKey());
        row.setOriginalPath(r.originalPath());
        row.setName(r.name());
        row.setIsDir(r.isDir());
        row.setSizeBytes(r.sizeBytes());
        row.setDeletedAt(r.deletedAt());
        row.setExpiresAt(r.expiresAt());
        mapper.insert(row);
        return row.getId();
    }

    @Override
    public List<WorkspaceTrashRecord> listBySession(String tenantId, Long userId, String threadId) {
        return toRecords(mapper.listBySession(tenantId, userId, threadId));
    }

    @Override
    public WorkspaceTrashRecord find(String tenantId, Long userId, String threadId, String trashKey) {
        return toRecord(mapper.findByKey(tenantId, userId, threadId, trashKey));
    }

    @Override
    public void delete(String tenantId, Long userId, String threadId, String trashKey) {
        mapper.deleteByKey(tenantId, userId, threadId, trashKey);
    }

    @Override
    public void deleteBySession(String tenantId, Long userId, String threadId) {
        mapper.deleteBySession(tenantId, userId, threadId);
    }

    @Override
    public void deleteByUser(String tenantId, Long userId) {
        mapper.deleteByUser(tenantId, userId);
    }

    @Override
    public List<WorkspaceTrashRecord> listExpired(LocalDateTime now, int limit) {
        return toRecords(mapper.listExpired(now, limit <= 0 ? 1 : limit));
    }

    @Override
    public void deleteById(Long id) {
        if (id == null) {
            return;
        }
        mapper.deleteById(id);
    }

    private static List<WorkspaceTrashRecord> toRecords(List<AssistantWorkspaceTrash> rows) {
        List<WorkspaceTrashRecord> out = new ArrayList<>();
        if (rows == null) {
            return out;
        }
        for (AssistantWorkspaceTrash row : rows) {
            WorkspaceTrashRecord r = toRecord(row);
            if (r != null) {
                out.add(r);
            }
        }
        return out;
    }

    private static WorkspaceTrashRecord toRecord(AssistantWorkspaceTrash row) {
        if (row == null) {
            return null;
        }
        return new WorkspaceTrashRecord(row.getId(), row.getTenantId(), row.getUserId(), row.getThreadId(),
            row.getTrashKey(), row.getOriginalPath(), row.getName(), Boolean.TRUE.equals(row.getIsDir()),
            row.getSizeBytes() == null ? 0L : row.getSizeBytes(), row.getDeletedAt(), row.getExpiresAt());
    }
}

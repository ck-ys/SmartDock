package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.RetentionCleanupBo;
import com.smartdock.assistant.domain.vo.CleanupReportVo;
import com.smartdock.assistant.engine.workspace.WorkspaceJanitor;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 个人内容清除服务（Q20-1）：按选择清除个人内容，财务/审计记录保留并匿名化，
 * 记录清理报告；工作区文件随会话/附件类别一并清理。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PersonalDataCleanupService {

    private static final int AUDIT_BACKUP_RETENTION_YEARS = 3;

    static final Set<String> PERSONAL_CATEGORIES = Set.of(
        "messages", "conversations", "memory", "preferences", "attachments", "notices", "automations");

    private final PurgeService purgeService;
    private final CleanupReportService reportService;
    private final WorkspaceManager workspaceManager;
    private final WorkspaceTrashLedger trashLedger;

    public record CleanupOutcome(CleanupReportVo report, int total) {
    }

    @Transactional(rollbackFor = Exception.class)
    public CleanupReportVo cleanup(String tenantId, Long userId, RetentionCleanupBo bo) {
        return doCleanup(tenantId, userId, userId, bo).report();
    }

    /** 管理员代清（管理端清除用户会话）：操作人 requestedBy 独立记录，清理报告可审计。 */
    @Transactional(rollbackFor = Exception.class)
    public CleanupReportVo cleanupAs(String tenantId, Long userId, Long requestedBy, RetentionCleanupBo bo) {
        return doCleanup(tenantId, userId, requestedBy, bo).report();
    }

    /** 管理员代清并返回清除总行数（管理端清除用户会话沿用整数返回）。 */
    @Transactional(rollbackFor = Exception.class)
    public CleanupOutcome cleanupAsOutcome(String tenantId, Long userId, Long requestedBy, RetentionCleanupBo bo) {
        return doCleanup(tenantId, userId, requestedBy, bo);
    }

    private CleanupOutcome doCleanup(String tenantId, Long userId, Long requestedBy, RetentionCleanupBo bo) {
        Long actor = requestedBy == null ? userId : requestedBy;
        Set<String> chosen = normalizeCategories(bo);
        PurgeService.CleanupCounts counts = purgeService.purgePersonal(tenantId, userId, chosen);
        int files = purgeFiles(tenantId, userId, chosen);
        String countsJson = reportService.countsJson(counts);
        Date until = Date.from(Instant.now().plus((long) AUDIT_BACKUP_RETENTION_YEARS * 365L, ChronoUnit.DAYS));
        CleanupReportVo vo = reportService.recordReport(tenantId, userId, actor, counts.mode(),
            countsJson, files, 0, counts.automations(), until);
        scheduleFrameworkPurge(tenantId, userId);
        return new CleanupOutcome(vo, counts.total());
    }

    static Set<String> normalizeCategories(RetentionCleanupBo bo) {
        List<String> raw = bo == null ? null : bo.getCategories();
        if (raw == null || raw.isEmpty()) {
            return new LinkedHashSet<>(PERSONAL_CATEGORIES);
        }
        Set<String> out = new LinkedHashSet<>();
        for (String item : raw) {
            String c = item == null ? "" : item.trim().toLowerCase();
            if (c.isEmpty()) {
                continue;
            }
            if (!PERSONAL_CATEGORIES.contains(c) && !"audit".equals(c)) {
                throw new ServiceException("未知清理类别: " + c, 400);
            }
            out.add(c);
        }
        return out.isEmpty() ? new LinkedHashSet<>(PERSONAL_CATEGORIES) : out;
    }

    private int purgeFiles(String tenantId, Long userId, Set<String> chosen) {
        if (!chosen.contains("conversations") && !chosen.contains("attachments")) {
            return 0;
        }
        try {
            return new WorkspaceJanitor(workspaceManager.getWorkspace(), trashLedger)
                .purgeUserFiles(tenantId, userId);
        } catch (Exception e) {
            log.warn("[Cleanup] 工作区文件清理失败 tenant={} user={}: {}", tenantId, userId, e.toString());
            return 0;
        }
    }

    private void scheduleFrameworkPurge(String tenantId, Long userId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    purgeService.purgeAgentscopeSessions(tenantId, userId);
                }
            });
        } else {
            purgeService.purgeAgentscopeSessions(tenantId, userId);
        }
    }
}

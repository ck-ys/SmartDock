package com.smartdock.assistant.service;

import com.smartdock.assistant.engine.workspace.WorkspaceJanitor;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AutomationMapper;
import com.smartdock.assistant.mapper.AutomationRunMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.mapper.AssistantSubagentEventMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.mapper.AssistantWebSearchLogMapper;
import com.smartdock.assistant.mapper.KbCallLogMapper;
import com.smartdock.assistant.mapper.KbConnectionMapper;
import com.smartdock.assistant.mapper.KbDocumentMapper;
import com.smartdock.assistant.domain.model.Automation;
import com.smartdock.mission.service.NoticeService;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.system.domain.vo.SysTenantVo;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.event.TenantLifecycleEvent;
import org.dromara.system.event.UserLifecycleEvent;
import org.dromara.system.service.ISysUserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;

/**
 * 用户/租户离场止损（Q20-1）：成员停用/删除时暂停或转交自动化与待审批；
 * 租户停用/到期暂停全部自动化且不计失败不发通知；续期/启用后保持暂停，由租户管理员确认恢复。
 * 租户注销时清助理个人数据与工作区文件。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TenantLifecycleService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final AutomationMapper automationMapper;
    private final AutomationRunMapper runMapper;
    private final TenantAvailabilityGate tenantGate;
    private final ISysUserService userService;
    private final PurgeService purgeService;
    private final NoticeService noticeService;
    private final WorkspaceManager workspaceManager;
    private final CleanupReportService reportService;
    private final WorkspaceTrashLedger trashLedger;
    /** 2026-12-19 子智能体批：租户注销连定义/运行/事件/搜索账本一起物理清 */
    private final AssistantSubagentDefMapper subagentDefMapper;
    private final AssistantSubagentRunMapper subagentRunMapper;
    private final AssistantSubagentEventMapper subagentEventMapper;
    private final AssistantWebSearchLogMapper webSearchLogMapper;
    /** 专家模式一期：租户注销连审核记录一起物理清 */
    private final AssistantExpertReviewMapper expertReviewMapper;
    /** 二期之二：租户注销连知识库连接 / 文档台账 / 调用日志一起物理清 */
    private final KbDocumentMapper kbDocumentMapper;
    private final KbCallLogMapper kbCallLogMapper;
    private final KbConnectionMapper kbConnectionMapper;

    private JdbcTemplate jdbcTemplate;

    @Autowired(required = false)
    void setJdbcTemplate(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private void deleteTeamTableIfExists(String table, String sql, String tenantId) {
        try {
            if (jdbcTemplate == null) {
                return;
            }
            Boolean exists = jdbcTemplate.queryForObject(
                "SELECT to_regclass('public." + table + "') IS NOT NULL", Boolean.class);
            if (Boolean.TRUE.equals(exists)) {
                jdbcTemplate.update(sql, tenantId);
            }
        } catch (Exception e) {
            log.warn("[Lifecycle] 租户注销清理专家团表失败 tenant={} table={}: {}", tenantId, table, e.toString());
        }
    }

    /** 用户生命周期事件入口。 */
    public void onUser(UserLifecycleEvent event) {
        if (event == null || event.tenantId() == null || event.userId() == null) {
            return;
        }
        String tenantId = event.tenantId();
        Long userId = event.userId();
        switch (event.action()) {
            case DISABLED -> disabled(tenantId, userId);
            case DELETED -> deleted(tenantId, userId, event.transferToUserId());
            case ENABLED, ROLE_CHANGED -> log.info("[Lifecycle] 用户 {} 事件 {}，不自动恢复自动化",
                userId, event.action());
            default -> {
            }
        }
    }

    private void disabled(String tenantId, Long userId) {
        int own = automationMapper.pauseByUser(tenantId, userId, "USER_DISABLED");
        int appr = automationMapper.pauseByApprover(tenantId, userId, "APPROVER_DISABLED");
        log.info("[Lifecycle] 用户停用 tenant={} user={}：暂停自动化 {} 条、审批人相关 {} 条（不计失败）",
            tenantId, userId, own, appr);
    }

    private void deleted(String tenantId, Long userId, Long transferToUserId) {
        if (transferToUserId != null && !transferToUserId.equals(userId)) {
            validateRecipient(tenantId, transferToUserId);
            int own = automationMapper.countOwn(tenantId, transferToUserId);
            String reason = own >= AutomationSchedule.MAX_PER_USER
                ? "TRANSFER_PENDING_QUOTA" : "TRANSFER_PENDING_CONFIRM";
            int moved = automationMapper.transferOwner(tenantId, userId, transferToUserId, reason);
            int runs = runMapper.transferPendingOwner(tenantId, userId, transferToUserId);
            int appr = automationMapper.transferApprover(tenantId, userId, transferToUserId);
            log.info("[Lifecycle] 用户删除并转交 tenant={} from={} to={}: automation={} pendingRun={} approver={}",
                tenantId, userId, transferToUserId, moved, runs, appr);
            // Q20-1：转交同样留清理/离场报告（转交数可审计，操作人未知名留空）
            recordCleanupReport(tenantId, userId, "USER_DELETED_TRANSFER", "{}", 0, moved, 0, retentionUntil());
            return;
        }
        int own = automationMapper.pauseByUser(tenantId, userId, "USER_DELETED");
        int appr = automationMapper.pauseByApprover(tenantId, userId, "APPROVER_DELETED");
        log.info("[Lifecycle] 用户删除无接手人 tenant={} user={}: 暂停自动化 {} 条、审批 {} 条", tenantId, userId, own, appr);
    }

    private void validateRecipient(String tenantId, Long recipientId) {
        SysUserVo target = userService.selectUserById(recipientId);
        if (target == null) {
            throw new ServiceException("接手人账号不存在", 400);
        }
        if (!tenantId.equals(target.getTenantId())) {
            throw new ServiceException("接手人必须在本单位", 400);
        }
        if (!"0".equals(target.getStatus())) {
            throw new ServiceException("接手人账号已停用", 400);
        }
    }

    /** 租户生命周期事件入口。 */
    public void onTenant(TenantLifecycleEvent event) {
        if (event == null || event.tenantId() == null) {
            return;
        }
        String tenantId = event.tenantId();
        switch (event.action()) {
            case DISABLED -> {
                int n = automationMapper.pauseByTenant(tenantId, "TENANT_DISABLED");
                log.info("[Lifecycle] 租户停用 tenant={}：暂停自建自动化 {} 条（不计失败）", tenantId, n);
            }
            case CANCELLED -> purgeTenant(tenantId);
            case ENABLED, EXPIRING -> log.info("[Lifecycle] 租户 {} 事件 {}（保持暂停，待负责人确认）",
                tenantId, event.action());
            default -> {
            }
        }
    }

    /** 租户负责人确认后恢复本租户因租户停用/到期暂停的自动化。 */
    public int confirmTenantResume(String tenantId, Long actorUserId) {
        tenantGate.assertAvailable(tenantId);
        List<Automation> paused = automationMapper.selectTenantPaused(tenantId);
        int resumed = 0;
        for (Automation a : paused) {
            LocalDateTime next = AutomationSchedule.next(LocalDateTime.now(ZONE), a.getScheduleType(),
                a.getScheduleTime(), a.getWeekdays());
            if (automationMapper.resumeTenantPaused(tenantId, a.getId(), next, actorUserId) > 0) {
                resumed++;
            }
        }
        return resumed;
    }

    /** 租户注销：按用户清助理个人数据、工作区文件与框架会话；并清租户级子智能体数据。 */
    public void purgeTenant(String tenantId) {
        stopTenantSubagents(tenantId);
        List<Long> userIds = userService.selectTenantUserIds(tenantId);
        if (userIds != null) {
            for (Long userId : userIds) {
                if (userId == null) {
                    continue;
                }
                try {
                    PurgeService.CleanupCounts counts = purgeService.purgePersonal(tenantId, userId, null);
                    int files = 0;
                    try {
                        files = new WorkspaceJanitor(workspaceManager.getWorkspace(), trashLedger)
                            .purgeUserFiles(tenantId, userId);
                    } catch (Exception e) {
                        log.warn("[Lifecycle] 工作区文件清理失败 tenant={} user={}: {}", tenantId, userId, e.toString());
                    }
                    if (counts != null) {
                        try {
                            String countsJson = reportService.countsJson(counts);
                            recordCleanupReport(tenantId, userId, counts.mode(), countsJson, files, 0,
                                counts.automations(), retentionUntil());
                        } catch (Exception e) {
                            log.warn("[Lifecycle] 清理报告落库失败 tenant={} user={}: {}", tenantId, userId, e.toString());
                        }
                    }
                    purgeService.purgeAgentscopeSessions(tenantId, userId);
                } catch (Exception e) {
                    log.error("[Lifecycle] 租户注销清理失败 tenant={} user={}: {}", tenantId, userId, e.toString());
                }
            }
        }
        // 2026-12-19 子智能体批：租户级兜底（含无用户租户的 2 个内置定义、逐用户失败残留）
        purgeTenantSubagentData(tenantId);
        // 二期之二：知识库连接密文、文档台账与调用账本均为租户级数据，随注销物理清
        purgeTenantKbData(tenantId);
    }

    /** 租户注销前停本实例持有的该租户全部子体（含逐用户清单未覆盖的运行） */
    private void stopTenantSubagents(String tenantId) {
        try {
            SubagentRunControl control = SpringUtils.getBean(SubagentRunControl.class);
            if (control != null) {
                control.stopByTenant(tenantId);
            }
        } catch (Exception e) {
            log.warn("[Lifecycle] 租户注销前停止活跃子智能体失败 tenant={}: {}", tenantId, e.toString());
        }
    }

    /** 租户注销：子智能体定义/运行/事件/搜索账本/专家审核记录整租户物理删除（逐表 try/catch，单表失败不阻断其余） */
    private void purgeTenantSubagentData(String tenantId) {
        int defs = 0;
        int runs = 0;
        int events = 0;
        int searchLogs = 0;
        int reviews = 0;
        try {
            events = subagentEventMapper.deleteByTenant(tenantId);
        } catch (Exception e) {
            log.warn("[Lifecycle] 租户注销清理子会话事件失败 tenant={}: {}", tenantId, e.toString());
        }
        try {
            runs = subagentRunMapper.deleteByTenant(tenantId);
        } catch (Exception e) {
            log.warn("[Lifecycle] 租户注销清理子会话运行失败 tenant={}: {}", tenantId, e.toString());
        }
        try {
            searchLogs = webSearchLogMapper.deleteByTenant(tenantId);
        } catch (Exception e) {
            log.warn("[Lifecycle] 租户注销清理搜索账本失败 tenant={}: {}", tenantId, e.toString());
        }
        try {
            // 专家模式一期：审核记录含专家 id 与审核理由，随定义一并清理（先于定义删除执行）
            reviews = expertReviewMapper.deleteByTenant(tenantId);
        } catch (Exception e) {
            log.warn("[Lifecycle] 租户注销清理专家审核记录失败 tenant={}: {}", tenantId, e.toString());
        }
        try {
            defs = subagentDefMapper.deleteByTenant(tenantId);
        } catch (Exception e) {
            log.warn("[Lifecycle] 租户注销清理子智能体定义失败 tenant={}: {}", tenantId, e.toString());
        }
        deleteTeamTableIfExists("assistant_expert_team_run",
            "DELETE FROM assistant_expert_team_run WHERE tenant_id=?", tenantId);
        deleteTeamTableIfExists("assistant_expert_team_member",
            "DELETE FROM assistant_expert_team_member WHERE tenant_id=?", tenantId);
        deleteTeamTableIfExists("assistant_expert_team",
            "DELETE FROM assistant_expert_team WHERE tenant_id=?", tenantId);
        log.info("[Lifecycle] 租户注销清理子智能体数据 tenant={} def={} run={} event={} webSearchLog={} expertReview={}",
            tenantId, defs, runs, events, searchLogs, reviews);
    }

    /** 租户注销：知识库文档台账、调用日志、连接逐表物理删除（单表失败不阻断其余表） */
    private void purgeTenantKbData(String tenantId) {
        int docs = 0;
        int logs = 0;
        int connections = 0;
        try {
            docs = kbDocumentMapper.deleteByTenant(tenantId);
        } catch (Exception e) {
            log.warn("[Lifecycle] 租户注销清理知识库文档台账失败 tenant={}: {}", tenantId, e.toString());
        }
        try {
            logs = kbCallLogMapper.deleteByTenant(tenantId);
        } catch (Exception e) {
            log.warn("[Lifecycle] 租户注销清理知识库调用日志失败 tenant={}: {}", tenantId, e.toString());
        }
        try {
            connections = kbConnectionMapper.deleteByTenant(tenantId);
        } catch (Exception e) {
            log.warn("[Lifecycle] 租户注销清理知识库连接失败 tenant={}: {}", tenantId, e.toString());
        }
        log.info("[Lifecycle] 租户注销清理知识库数据 tenant={} doc={} callLog={} connection={}",
            tenantId, docs, logs, connections);
    }

    /**
     * Q20-1 清理报告写入口。
     *
     * <p>用户删除事件是同步监听、跑在 {@code SysUserServiceImpl.deleteUserById/Ids} 的事务里
     * （dsfh-data-boundary P0-1）：这里若直接写报告并吞异常，报告 INSERT 一旦失败就会把
     * PostgreSQL 外层事务打成 aborted，后续提交静默失败回滚整个删除。因此把报告写入推迟到
     * afterCommit，并用独立事务（{@link CleanupReportService#recordReportAfterCommit}）落库：
     * 删除回滚则报告不写，报告失败也不会污染主事务。</p>
     */
    private void recordCleanupReport(String tenantId, Long userId, String mode, String tableCounts, int fileCount,
                                     int transferred, int cancelled, Date retentionUntil) {
        Runnable write = () -> {
            try {
                reportService.recordReportAfterCommit(tenantId, userId, null, mode, tableCounts, fileCount,
                    transferred, cancelled, retentionUntil);
            } catch (Exception e) {
                log.warn("[Lifecycle] 清理报告落库失败 tenant={} user={} mode={}: {}",
                    tenantId, userId, mode, e.toString());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    write.run();
                }
            });
        } else {
            write.run();
        }
    }

    private static Date retentionUntil() {
        return Date.from(Instant.now().plus(
            (long) RetentionPolicyService.AUDIT_BACKUP_RETENTION_YEARS * 365L, ChronoUnit.DAYS));
    }

    /** 租户到期前 7 天提醒负责人（在岗管理员）收件箱，按租户+管理员+到期日幂等。 */
    public int notifyExpiringTenants() {
        int sent = 0;
        for (SysTenantVo tenant : tenantGate.listTenants()) {
            if (tenant == null || !tenantGate.isExpiringWithin(tenant)) {
                continue;
            }
            String tenantId = tenant.getTenantId();
            Date expire = tenant.getExpireTime();
            String day = expire == null ? "" : LocalDateTime.ofInstant(expire.toInstant(), ZONE).format(DATE);
            List<Long> admins = userService.selectTenantAdminUserIds(tenantId);
            if (admins == null) {
                continue;
            }
            for (Long admin : admins) {
                try {
                    boolean ok = noticeService.notifyIdem(tenantId, admin, "TENANT_EXPIRY",
                        "单位即将到期", "你的单位将在 " + day + " 到期，到期后登录与自动化将暂停，请及时续期。",
                        null, "tenant-expiring:" + tenantId + ":" + admin + ":" + day, null);
                    if (ok) {
                        sent++;
                    }
                } catch (Exception e) {
 log.warn("[Lifecycle] 租户到期提醒失败 tenant={} admin={}: {}", tenantId, admin, e.toString());
                }
            }
        }
        return sent;
    }
}

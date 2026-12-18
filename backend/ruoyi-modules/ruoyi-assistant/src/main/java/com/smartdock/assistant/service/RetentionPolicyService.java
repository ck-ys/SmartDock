package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.vo.RetentionPolicyVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.mission.service.NoticeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 数据保留说明与到期提醒（Q20-1）：固定口径对所有成员生效；
 * 会话到期前 7 天给本人收件箱提醒一次（幂等键按租户+用户+到期批次日）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RetentionPolicyService {

    public static final int MESSAGE_RETENTION_DAYS = 90;
    public static final int CONVERSATION_RETENTION_DAYS = 180;
    public static final int ACTION_RETENTION_DAYS = 180;
    public static final int WORKSPACE_RETENTION_DAYS = 30;
    public static final int DRAFT_RETENTION_DAYS = 7;
    public static final int REMIND_BEFORE_DAYS = 7;
    public static final int AUDIT_BACKUP_RETENTION_YEARS = 3;
    public static final String NOTICE_TYPE_RETENTION = "RETENTION";

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int BATCH = 200;

    private final AssistantConversationMapper conversationMapper;
    private final NoticeService noticeService;

    public RetentionPolicyVo currentPolicy() {
        RetentionPolicyVo vo = new RetentionPolicyVo();
        vo.setMessageRetentionDays(MESSAGE_RETENTION_DAYS);
        vo.setConversationRetentionDays(CONVERSATION_RETENTION_DAYS);
        vo.setSessionRetentionDays(CONVERSATION_RETENTION_DAYS);
        vo.setActionRetentionDays(ACTION_RETENTION_DAYS);
        vo.setWriteAuditRetentionDays(ACTION_RETENTION_DAYS);
        vo.setWorkspaceRetentionDays(WORKSPACE_RETENTION_DAYS);
        vo.setDraftRetentionDays(DRAFT_RETENTION_DAYS);
        vo.setRemindBeforeDays(REMIND_BEFORE_DAYS);
        vo.setAuditBackupRetentionYears(AUDIT_BACKUP_RETENTION_YEARS);
        vo.setPinnedExempt(true);
        vo.setDraftExcludedFromList(true);
        vo.setAuditAnonymized(true);
        vo.setAppliesToAllMembers(true);
        vo.setPinnedSessionExempt(true);
        vo.setRemindOnce(true);
        vo.setNonComplianceNotice("以上说明便于内部审计与追溯，不构成合规认证。");
        return vo;
    }

    /** 到期前 7 天提醒候选逐人发收件箱通知；返回实际落库条数。 */
    public int notifyExpiringSoon() {
        int sent = 0;
        String afterTenantId = null;
        Long afterUserId = null;
        int beforeDays = CONVERSATION_RETENTION_DAYS - REMIND_BEFORE_DAYS;
        while (true) {
            List<Map<String, Object>> rows = conversationMapper.selectExpiringSoon(
                beforeDays, CONVERSATION_RETENTION_DAYS, BATCH, afterTenantId, afterUserId);
            if (rows == null || rows.isEmpty()) {
                break;
            }
            for (Map<String, Object> row : rows) {
                String tenantId = str(row.get("tenant_id"));
                Long userId = longOf(row.get("user_id"));
                Object expireAt = row.get("expire_at");
                if (tenantId == null || userId == null) {
                    continue;
                }
                String key = dedupKey(tenantId, userId, expireAt);
                try {
                    boolean inserted = noticeService.notifyIdem(tenantId, userId, NOTICE_TYPE_RETENTION,
                        "有会话将在 7 天内按保留策略清理",
                        "你的部分会话即将满 180 天未活动，会按数据保留策略清理。置顶会话不会被清理；可到数据保留说明页查看口径。",
                        null, key, null);
                    if (inserted) {
                        sent++;
                    }
                } catch (Exception e) {
                    log.warn("[Retention] 到期提醒发送失败 tenant={} user={}: {}", tenantId, userId, e.toString());
                }
            }
            if (rows.size() < BATCH) {
                break;
            }
            Map<String, Object> last = rows.get(rows.size() - 1);
            String nextTenantId = str(last.get("tenant_id"));
            Long nextUserId = longOf(last.get("user_id"));
            if (nextTenantId == null || nextUserId == null
                || (nextTenantId.equals(afterTenantId) && nextUserId.equals(afterUserId))) {
                break;
            }
            afterTenantId = nextTenantId;
            afterUserId = nextUserId;
        }
        return sent;
    }

    static String dedupKey(String tenantId, Long userId, Object expireAt) {
        LocalDate day = expireDay(expireAt);
        return "retention-expiring:" + tenantId + ":" + userId + ":" + day.format(DateTimeFormatter.BASIC_ISO_DATE);
    }

    private static LocalDate expireDay(Object value) {
        if (value instanceof Date d) {
            return d.toInstant().atZone(ZONE).toLocalDate();
        }
        if (value instanceof LocalDateTime ldt) {
            return ldt.atZone(ZONE).toLocalDate();
        }
        if (value instanceof LocalDate ld) {
            return ld;
        }
        if (value != null) {
            try {
                return Instant.parse(value.toString()).atZone(ZONE).toLocalDate();
            } catch (Exception ignored) {
                // fall through
            }
        }
        return LocalDate.now(ZONE);
    }

    private static Long longOf(Object v) {
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            return v == null ? null : Long.valueOf(v.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String str(Object v) {
        return v == null ? null : v.toString();
    }
}

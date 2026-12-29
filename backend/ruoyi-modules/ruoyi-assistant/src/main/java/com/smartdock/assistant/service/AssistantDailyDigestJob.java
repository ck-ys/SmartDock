package com.smartdock.assistant.service;

import com.baomidou.lock.annotation.Lock4j;
import com.smartdock.assistant.domain.gateway.TenantConfigGateway;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AutomationMapper;
import com.smartdock.assistant.mapper.AutomationRunMapper;
import com.smartdock.mission.domain.Notice;
import com.smartdock.mission.service.NoticeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.service.ISysUserService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;

/**
 * 「每日工作摘要」定时任务（Q5 · 2026-12-27 对齐 ZCode）：兑现助手管理页与内置自动化卡的承诺——
 * 每天 08:00 汇总昨天本租户的助手使用与自动化运行情况，推给租户管理员；昨天没有新活动（安静日）不打扰。
 *
 * <p><b>平台通用</b>: 不再依赖任务 demo 模块（原「每日未交摘要」口径已随 Q5 拍板废弃），
 * 统计口径：新增会话数 / 消息条数 / 活跃成员数 / 自建自动化昨日运行（成功、失败）/ 今日计划运行条数。</p>
 *
 * <p><b>多实例</b>: {@code @Lock4j} 全局锁（与 AssistantRetentionJob 同款）——多台助手实例只发一次;
 * 另有 (租户, 管理员, 日期) 幂等键双保险, 锁漂移重跑也不会重复落通知。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantDailyDigestJob {

    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 批 8B 红桥：摘要开关租户清单只拿 ID，legacy 配置行不进门 */
    private final TenantConfigGateway tenantConfig;
    private final AssistantAutomationService automationService;
    private final AssistantConversationMapper conversationMapper;
    private final AssistantMessageMapper messageMapper;
    private final AutomationRunMapper automationRunMapper;
    private final AutomationMapper automationMapper;
    private final ISysUserService userService;
    private final NoticeService noticeService;
    /** Q20-1：租户停用/到期不推摘要（不执行、不通知） */
    private final TenantAvailabilityGate availabilityGate;

    @Lock4j(keys = {"'assistant-daily-digest'"})
    @Scheduled(cron = "0 0 8 * * ?")
    public void push() {
        List<String> tenants = tenantConfig.digestEnabledTenantIds();
        if (tenants.isEmpty()) {
            return;
        }
        int sent = 0;
        int pushedTenants = 0;
        for (String tenantId : tenants) {
            if (!availabilityGate.isAvailable(tenantId)) {
                log.info("[DailyDigest] tenant={} 已停用或到期，跳过摘要", tenantId);
                continue;
            }
            try {
                int tenantSent = TenantHelper.dynamic(tenantId, () -> pushTenant(tenantId));
                sent += tenantSent;
                pushedTenants++;
                // 2026-11-05 自动化批·题8 甲：收编成只读内置项后，运行历史要有据可查
                recordBuiltinRun(tenantId, tenantSent);
            } catch (Exception e) {
                log.warn("[DailyDigest] tenant={} failed: {}", tenantId, e.getMessage());
            }
        }
        if (sent > 0) {
            log.info("[DailyDigest] done, tenants={} notices={}", pushedTenants, sent);
        }
    }

    /** 内置项运行记录（安静日也记：证明「到点跑了、只是没打扰」） */
    private void recordBuiltinRun(String tenantId, int sent) {
        try {
            automationService.recordBuiltinRun(tenantId,
                LocalDate.now(ZONE).atTime(8, 0),
                sent > 0 ? "已向 " + sent + " 位管理员推送每日工作摘要" : "昨天没有新活动或无可推送对象（安静日，未推送）");
        } catch (Exception e) {
            log.warn("[DailyDigest] tenant={} 运行记录写入失败: {}", tenantId, e.getMessage());
        }
    }

    /** 单租户: 汇总昨天活动推给本租户管理员; 返回发出的通知数 */
    int pushTenant(String tenantId) {
        if (!availabilityGate.isAvailable(tenantId)) {
            return 0;
        }
        LocalDate today = LocalDate.now(ZONE);
        LocalDate yesterday = today.minusDays(1);
        LocalDateTime fromLdt = yesterday.atStartOfDay();
        LocalDateTime toLdt = today.atStartOfDay();
        Date from = Date.from(fromLdt.atZone(ZONE).toInstant());
        Date to = Date.from(toLdt.atZone(ZONE).toInstant());
        DigestStats stats = new DigestStats(
            conversationMapper.countCreatedBetween(tenantId, from, to),
            messageMapper.countBetween(tenantId, from, to),
            messageMapper.countActiveUsersBetween(tenantId, from, to),
            automationRunMapper.countOwnRunsBetween(tenantId, fromLdt, toLdt),
            automationRunMapper.countOwnSuccessBetween(tenantId, fromLdt, toLdt),
            automationRunMapper.countOwnFailedBetween(tenantId, fromLdt, toLdt),
            automationMapper.countOwnScheduledBetween(tenantId, toLdt, today.plusDays(1).atStartOfDay()));
        if (!hasActivity(stats)) {
            return 0;
        }
        List<Long> admins = userService.selectTenantAdminUserIds(tenantId);
        if (admins == null || admins.isEmpty()) {
            return 0;
        }
        String title = titleOf(yesterday);
        String content = contentOf(stats);
        int sent = 0;
        for (Long admin : admins) {
            try {
                // 显式传租户：调度线程没登录态，靠上下文兜底在单租户部署里会抛「缺少租户上下文」
                if (noticeService.notifyIdem(tenantId, admin, Notice.TYPE_DAILY_DIGEST, title, content, null,
                    dedupKey(tenantId, admin, today))) {
                    sent++;
                }
            } catch (Exception e) {
                log.warn("[DailyDigest] tenant={} admin={} notify failed: {}", tenantId, admin, e.getMessage());
            }
        }
        return sent;
    }

    // ---------------------------------------------------------------- 纯函数（单测锚点）

    /** 昨日统计快照（会话 / 消息 / 活跃成员 / 自动化运行与今日计划） */
    record DigestStats(long newConversations, long messages, long activeUsers,
                       long runs, long success, long failed, long plannedToday) {
    }

    /** 有活动才推送：昨天没新会话、没新消息、没跑自动化 = 安静日 */
    static boolean hasActivity(DigestStats s) {
        return s.newConversations() > 0 || s.messages() > 0 || s.runs() > 0;
    }

    /** 标题: 「昨日工作摘要（M月D日）」 */
    static String titleOf(LocalDate day) {
        return "昨日工作摘要（" + day.getMonthValue() + "月" + day.getDayOfMonth() + "日）";
    }

    /** 正文两行: 助手使用 + 自建任务运行（Q5.9：只数自建任务，不含内置任务） */
    static String contentOf(DigestStats s) {
        return "助手：新增会话 " + s.newConversations() + " 个，消息 " + s.messages() + " 条，活跃成员 " + s.activeUsers() + " 人\n"
            + "自建任务：昨天运行 " + s.runs() + " 次（成功 " + s.success() + "，失败 " + s.failed() + " 次）；今天计划运行 "
            + s.plannedToday() + " 条";
    }

    /** 幂等键: 同一租户同一管理员同一天只落一条（防锁漂移重跑重复推送） */
    static String dedupKey(String tenantId, Long userId, LocalDate day) {
        return "digest:" + tenantId + ":" + userId + ":" + day.toString().replace("-", "");
    }
}

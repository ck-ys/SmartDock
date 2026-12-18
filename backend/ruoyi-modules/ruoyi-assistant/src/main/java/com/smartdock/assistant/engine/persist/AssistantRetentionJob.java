package com.smartdock.assistant.engine.persist;

import com.baomidou.lock.annotation.Lock4j;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.service.PurgeService;
import com.smartdock.assistant.service.RunLedgerService;
import com.smartdock.assistant.service.DraftCleanupService;
import com.smartdock.assistant.service.RetentionPolicyService;
import com.smartdock.assistant.service.TenantLifecycleService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 助手保留期清理 job（批G G2，spec §4.4/P0-⑬）：每日 03:40。
 * message>90 天 / conversation·run·action>180 天，分批物理删；与 02:30 钱包对账 job
 * 错峰。agentscope 官方表副本（sessions 日志/卸载文件）由其会话行级联清理=P2 登记项。
 *
 * <p>悬挂 run 兜底（dspro P1-1，每分钟）：resolve 已扣回合但事件流未产出终态
 * （打错 agentId/框架侧同步异常走 SSE 错误帧=零事件）→ 15 分钟后迁移 INTERRUPTED
 * 并退回合——UPDATE...RETURNING 只对迁移成功的行退，天然防双退。</p>
 *
 * <p>悬挂 interrupt 缓存报读（二站 T3；三审回修 P0-2 改只读不删）：悬挂条目与框架
 * pending 同寿（框架无过期机制，javap 亲证），绝不时间清扫；本 job 只按超龄报读
 * 配对回收同 thread 的 stepBuffers（INTERRUPTED 滞留键无 run 终态到达，唯一兜底
 * 路径）。阈值 60 分钟=悬挂阈值 2 倍，防误伤 resume 轮在途 run 的步骤累积。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantRetentionJob {

    /** 7C-1：run 台账（悬挂候选扫描 + 条件终局化） */
    private final RunLedgerService runLedgerService;
    /** 7C-2：清人 / 保留期清理 / 清人补偿队列（七张表与框架表，同批搬进新根） */
    private final PurgeService purgeService;
    private final AssistantDailyQuota dailyQuota;
    /** 二站 T3：悬挂缓存报读（只读，不删悬挂条目） */
    private final AssistantPendingInterruptCache pendingInterrupts;
    private final AssistantRunRecorder runRecorder;
    /** 多实例：只有自己或 owner 租约已死的 run 才允许本实例收尸 */
    private final com.smartdock.assistant.engine.core.AssistantInstanceContext instanceContext;
    /** 多实例：收尸后补跑陈旧 ASKING 自愈（run 刚变 INTERRUPTED，启动期扫描错过的那批） */
    private final AssistantStaleAskingRecovery staleAskingRecovery;
    /** 四审（dsflash-P2-7）：直接注入配额服务，退款口径与 stop/resolver 同源 */
    private final com.smartdock.assistant.service.AssistantUserQuotaService quotaLookup;
    /** Q13：草稿会话 7 天清理 */
    private final DraftCleanupService draftCleanupService;
    /** Q20-1：保留到期前 7 天提醒 + 租户到期前提醒 */
    private final RetentionPolicyService retentionPolicyService;
    private final TenantLifecycleService tenantLifecycleService;

    @Lock4j(keys = {"'assistant-retention-daily'"})
    @Scheduled(cron = "0 40 3 * * ?")
    public void sweep() {
        try {
            purgeService.retentionSweep(5000);
        } catch (Exception e) {
            log.error("[AssistantRetention] 保留期清理失败(次日重试, 幂等安全)", e);
        }
        try {
            draftCleanupService.sweep();
        } catch (Exception e) {
            log.error("[AssistantRetention] 草稿清理失败(次日重试, 幂等安全)", e);
        }
        try {
            retentionPolicyService.notifyExpiringSoon();
        } catch (Exception e) {
            log.error("[AssistantRetention] 会话到期提醒失败(次日重试, 幂等安全)", e);
        }
        try {
            tenantLifecycleService.notifyExpiringTenants();
        } catch (Exception e) {
            log.error("[AssistantRetention] 租户到期提醒失败(次日重试, 幂等安全)", e);
        }
    }

    /** 手动触发入口（管理/测试用） */
    public void sweepNow() {
        sweep();
    }

    @Lock4j(keys = {"'assistant-stuck-runs'"})
    @Scheduled(fixedDelay = 60_000, initialDelay = 120_000)
    public void sweepStuckRuns() {
        try {
            List<AssistantRun> candidates = runLedgerService.listStuckRuns(15);
            int closedCount = 0;
            for (AssistantRun r : candidates) {
                String owner = r.getOwnerInstance();
                // owner 为空的旧数据：升级期先保护（旧实例可能还在跑），但超过 30 分钟
                // 仍无归属就按死单收——否则会话列表永久“正在回答”，额度也不退
                if (owner == null || owner.isBlank()) {
                    if (!legacyOwnerExpired(r)) {
                        continue;
                    }
                } else if (!owner.equals(instanceContext.current()) && instanceContext.isAlive(owner)) {
                    // 这轮还在别的活实例手上，绝不抢收
                    continue;
                }
                List<AssistantRun> closed = runLedgerService.finalizeStuckRun(r.getTenantId(), r.getRunId());
                for (AssistantRun row : closed) {
                    // 四审回修（dspro-P2-1）：credits 订阅租户建侧 tryTurn 本就跳过，这里
                    // 无条件退会把没扣过的回合退掉（钱包期计数一起被减）。与 stop/resolver
                    // 同口径；查不到模式按钱包口径退（fail-open，宁可多退不吞用户次数）。
                    if (!creditsMode(row.getTenantId(), row.getUserId())) {
                        dailyQuota.refundTurn(row.getTenantId(), row.getUserId());
                    }
                    closedCount++;
                }
            }
            if (closedCount > 0) {
                log.warn("[AssistantRetention] 悬挂 run 兜底迁移 {} 行(15 分钟无终态事件, 已退回合)",
                    closedCount);
                // 四审回修（dspro-P1-1）：只在本轮真收过尸时补扫——刚迁成 INTERRUPTED 的死主
                // 会话需要立刻翻转，否则启动期扫描会因当时还是 RUNNING 而跳过。
                staleAskingRecovery.recoverGoneOwners();
            }
        } catch (Exception e) {
            log.error("[AssistantRetention] 悬挂 run 兜底失败(下一轮重试, 幂等安全)", e);
        }
    }

    /**
     * 陈旧 ASKING 定期自愈（四审回修 dspro-P1-1）：原先把这次扫描无条件挂在每分钟的
     * 收尸 job 上，而它的检出 SQL 是 {@code state_data LIKE '%...%'}（text 列、无法走索引）
     * ——稳态每分钟一次整表顺序扫描，会话存量越大越慢，还会和心跳抢 2 线程调度池。
     * 改为：收尸成功时立即补扫 + 每 10 分钟兜底一次。HITL 挂起跨实例死主没有“收尸事件”，
     * 10 分钟窗口仍能救；代价从 1440 次/天降到 144 次/天。
     */
    @Lock4j(keys = {"'assistant-stale-asking'"})
    @Scheduled(fixedDelay = 600_000, initialDelay = 180_000)
    public void recoverStaleAsking() {
        try {
            staleAskingRecovery.recoverGoneOwners();
        } catch (Exception e) {
            log.error("[AssistantRetention] 陈旧 ASKING 定期自愈失败(下一轮重试, 幂等安全)", e);
        }
    }

    /** 退款口径：credits 订阅租户不占每日回合数，收尸时不能退（与 stop/resolver 同口径） */
    private boolean creditsMode(String tenantId, Long userId) {
        try {
            return quotaLookup.billingAwareLimits(tenantId, userId).creditsMode();
        } catch (Exception ignore) {
            return false;
        }
    }

    /** 旧数据（无 owner）保护期：30 分钟后仍无归属，按死单收 */
    private static boolean legacyOwnerExpired(AssistantRun r) {
        java.util.Date ref = r.getLastEventAt() != null ? r.getLastEventAt() : r.getCreateTime();
        return ref != null && System.currentTimeMillis() - ref.getTime() >= 30L * 60 * 1000;
    }

    /**
     * 二站 T3：超龄悬挂 thread 的 stepBuffers 配对回收（三审回修 P0-2：悬挂缓存本身
     * 绝不清——框架 pending 永不过期，清了就单边失配毒化 thread）。60 分钟=悬挂阈值
     * 2 倍；静默清理不留审计（区别于入口自动解锁的动作留痕）。
     */
    @Scheduled(fixedDelay = 60_000, initialDelay = 180_000)
    public void sweepStalePendingInterrupts() {
        try {
            List<String> stale = pendingInterrupts.staleThreadIds(60L * 60 * 1000);
            if (!stale.isEmpty()) {
                runRecorder.evictStepBuffers(stale);
                log.warn("[AssistantRetention] 超龄悬挂 thread stepBuffers 配对回收 {} 个"
                    + "(60 分钟, 悬挂条目按框架同寿保留)", stale.size());
            }
        } catch (Exception e) {
            log.error("[AssistantRetention] stepBuffers 配对回收失败(下一轮重试, 幂等安全)", e);
        }
    }

    /**
     * 二站② AU-42：agentscope 清除补偿重试——purge 四表已删但框架表清理失败时
     * 登记进 Redis 集合，这里每分钟重试直至干净（防 GDPR 半清除态复活旧历史）。
     */
    @Lock4j(keys = {"'assistant-purge-compensation'"})
    @Scheduled(fixedDelay = 60_000, initialDelay = 240_000)
    public void retryPurgeCompensation() {
        try {
            java.util.Set<String> queue = purgeService.purgeCompensationQueue();
            for (String entry : queue) {
                int sep = entry.lastIndexOf(':');
                if (sep <= 0) {
                    purgeService.dequeuePurgeCompensation(entry);
                    continue;
                }
                String tenantId = entry.substring(0, sep);
                Long userId;
                try {
                    userId = Long.valueOf(entry.substring(sep + 1));
                } catch (NumberFormatException bad) {
                    purgeService.dequeuePurgeCompensation(entry);
                    continue;
                }
                if (purgeService.retryPurgeAgentscopeSessions(tenantId, userId)) {
                    purgeService.dequeuePurgeCompensation(entry);
                    log.info("[AssistantRetention] agentscope 清除补偿成功出队: {}", entry);
                }
            }
        } catch (Exception e) {
            log.error("[AssistantRetention] 清除补偿重试失败(下一轮重试, 幂等安全)", e);
        }
    }
}

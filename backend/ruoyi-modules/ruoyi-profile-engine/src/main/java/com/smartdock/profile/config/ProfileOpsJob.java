package com.smartdock.profile.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdock.common.text.HumanText;
import com.smartdock.profile.domain.ProfileEngineConfig;
import com.smartdock.profile.domain.ProfileReviewQueue;
import com.smartdock.profile.domain.ProfileSegment;
import com.smartdock.profile.engine.ProfileReachService;
import com.smartdock.profile.engine.ProfileReviewService;
import com.smartdock.profile.engine.ProfileSegmentService;
import com.smartdock.profile.mapper.ProfileEngineConfigMapper;
import com.smartdock.profile.mapper.ProfileReviewQueueMapper;
import com.smartdock.profile.mapper.ProfileSegmentMapper;
import com.smartdock.shared.module.domain.ModuleEntry;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import com.smartdock.shared.deployment.domain.SysDeployment;
import com.smartdock.shared.deployment.service.DeploymentService;
import org.dromara.common.core.constant.TenantConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.tenant.helper.TenantHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 画像运营定时任务（批9 Q2/Q4-A）：
 * ① 每小时 :05 分群保鲜巡检——refresh_mode=HOURLY/DAILY 且到期的动态分群自动评估
 *   （复用手动评估链路, run 记录可重跑可追溯; 完成后自动裁剪保留最近 30 次）。
 * ② 每日 09:10 复核 SLA 巡检——超时未处理的 PENDING 条目给复核负责人发站内提醒
 *   （dedupKey=review_sla:{source}:{超时条数}, 无日期；同一状态只提醒一次，条数变化才再提醒）。
 *
 * <p>多实例部署下靠单 JVM AtomicBoolean 防重入（评估本身幂等, 重复执行无害;
 * 分布式锁统一在批 10 落地）。cron 按容器时区（GMT+8 铁律）。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProfileOpsJob {

    private static final long HOURLY_MS = 55 * 60_000L;
    private static final long DAILY_MS = 20 * 3_600_000L;

    private final ProfileSegmentMapper segmentMapper;
    private final ProfileSegmentService segmentService;
    private final ProfileEngineConfigMapper configMapper;
    private final ProfileReviewQueueMapper reviewMapper;
    private final ProfileReachService reachService;
    private final com.smartdock.profile.mapper.ProfileEventMapper eventMapper;
    private final com.smartdock.analytics.engine.AnalyticsHealthService healthService;
    private final ModuleGate moduleGate;
    private final DeploymentService deploymentService;

    private final AtomicBoolean refreshing = new AtomicBoolean(false);
    private final AtomicBoolean slaScanning = new AtomicBoolean(false);
    private final AtomicBoolean healthScanning = new AtomicBoolean(false);

    @Scheduled(cron = "0 5 * * * ?")
    @ModuleEntry(ModuleKeys.PROFILE)
    public void refreshSegments() {
        Set<String> open;
        try {
            open = new HashSet<>(moduleGate.openTenantIds(ModuleKeys.PROFILE));
        } catch (ModuleGateException e) {
            log.warn("[MODULE_SKIP] segment refresh skipped: module state unavailable", e);
            return;
        }
        if (open.isEmpty()) {
            log.info("[MODULE_SKIP] segment refresh skipped: no tenant has profile enabled");
            return;
        }
        if (!refreshing.compareAndSet(false, true)) {
            return;
        }
        try {
            List<ProfileSegment> due = TenantHelper.ignore(() ->
                segmentMapper.selectList(new LambdaQueryWrapper<ProfileSegment>()
                    .eq(ProfileSegment::getStatus, "ENABLED")
                    .eq(ProfileSegment::getSegmentType, "DYNAMIC")
                    .ne(ProfileSegment::getRefreshMode, "OFF")));
            long now = System.currentTimeMillis();
            int done = 0;
            for (ProfileSegment segment : due) {
                if (!open.contains(segment.getTenantId())) {
                    continue;
                }
                try {
                    long window = "HOURLY".equalsIgnoreCase(segment.getRefreshMode()) ? HOURLY_MS : DAILY_MS;
                    Long last = segment.getLastEvalTime() == null ? null : segment.getLastEvalTime().getTime();
                    if (last != null && now - last < window) {
                        continue;
                    }
                    // 调度线程无登录态: 必须显式落到分群所属租户, 否则候选集会回落默认租户
                    TenantHelper.dynamic(segment.getTenantId(),
                        () -> segmentService.evaluate(segment.getSegmentId(), "SCHEDULE"));
                    done++;
                } catch (Exception e) {
                    log.warn("[Profile] scheduled segment refresh failed segment={} err={}",
                        segment.getSegmentId(), e.getMessage());
                }
            }
            if (done > 0) {
                log.info("[Profile] scheduled segment refresh done count={}", done);
            }
        } catch (Exception e) {
            log.error("[Profile] scheduled segment refresh failed", e);
        } finally {
            refreshing.set(false);
        }
    }

    @Scheduled(cron = "0 10 9 * * ?")
    @ModuleEntry(ModuleKeys.PROFILE)
    public void scanReviewSla() {
        Set<String> open;
        try {
            open = new HashSet<>(moduleGate.openTenantIds(ModuleKeys.PROFILE));
        } catch (ModuleGateException e) {
            log.warn("[MODULE_SKIP] review SLA scan skipped: module state unavailable", e);
            return;
        }
        if (open.isEmpty()) {
            log.info("[MODULE_SKIP] review SLA scan skipped: no tenant has profile enabled");
            return;
        }
        if (!slaScanning.compareAndSet(false, true)) {
            return;
        }
        try {
            List<ProfileEngineConfig> configs = TenantHelper.ignore(() ->
                configMapper.selectList(new LambdaQueryWrapper<ProfileEngineConfig>()
                    .eq(ProfileEngineConfig::getReviewEnabled, "1")));
            Date now = new Date();
            for (ProfileEngineConfig config : configs) {
                if (!open.contains(config.getTenantId())) {
                    continue;
                }
                try {
                    int slaDays = config.getReviewSlaDays() == null ? 7 : config.getReviewSlaDays();
                    Date cutoff = new Date(now.getTime() - slaDays * 86_400_000L);
                    LambdaQueryWrapper<ProfileReviewQueue> overdueWhere = new LambdaQueryWrapper<ProfileReviewQueue>()
                        .eq(ProfileReviewQueue::getTenantId, config.getTenantId())
                        .eq(ProfileReviewQueue::getSource, config.getSource())
                        .eq(ProfileReviewQueue::getStatus, "PENDING")
                        .lt(ProfileReviewQueue::getCreateTime, cutoff);
                    // 数字要真：以前用「取 100 条再数长度」，积压 300 条时正文报「有 100 条」= 少报
                    long overdueCount = nz(TenantHelper.ignore(() -> reviewMapper.selectCount(overdueWhere)));
                    if (overdueCount == 0) {
                        continue;
                    }
                    // 正文只需要最早一条的入队时间，取 1 条比取 100 条省
                    List<ProfileReviewQueue> earliest = TenantHelper.ignore(() ->
                        reviewMapper.selectList(overdueWhere.orderByAsc(ProfileReviewQueue::getCreateTime)
                            .last("LIMIT 1")));
                    Date firstIn = earliest.isEmpty() ? null : earliest.get(0).getCreateTime();
                    // 提醒复核负责人：默认租户优先发给部署 owner（首启 owner 是雪花 ID，不是 1）；其它租户沿用 1 号
                    Long adminUserId = adminRecipient(config.getTenantId());
                    String title = "低分复核超时提醒";
                    String content = slaReminderContent(config.getSource(), overdueCount, slaDays, firstIn);
                    TenantHelper.dynamic(config.getTenantId(), () ->
                        reachService.sendToUser(adminUserId, title, content,
                            reviewSlaDedupKey(config.getSource(), overdueCount)));
                    log.info("[Profile] review SLA remind source={} overdue={} slaDays={}",
                        config.getSource(), overdueCount, slaDays);
                } catch (Exception e) {
                    // 单个租户失败不阻断后续租户当天的提醒
                    log.warn("[Profile] review SLA remind failed tenant={} source={} err={}",
                        config.getTenantId(), config.getSource(), e.getMessage());
                }
            }
        } catch (Exception e) {
            log.error("[Profile] review SLA scan failed", e);
        } finally {
            slaScanning.set(false);
        }
    }

    /**
     * 复核超时提醒的正文（2026-10-30 题4）：抽成纯函数便于单测逐字钉死——
     * 告警是给人看的，日期不能写成 {@code Mon Oct 19 23:08:19 GMT+08:00 2026}。
     *
     * <p>原句「已超过 7 天未处理（SLA 7 天）」把同一个数说了两遍，三审 P2 回修时合并成一句。</p>
     *
     * <p>2026-12-27（板 Q7 MSG-01）：去掉内部代号 {@code dcs} 与术语 {@code SLA}，
     * 来源显示名统一走 {@link #sourceDisplayName(String)}（历史源 dcs 显示「业务事件」）。</p>
     */
    static String slaReminderContent(String source, long overdueCount, int slaDays, Date earliest) {
        String head = sourceDisplayName(source) + "有 " + overdueCount + " 条低分复核已超过 " + slaDays + " 天未处理，请尽快处理。";
        return earliest == null ? head : head + "最早一条入队于 " + HumanText.dateTime(earliest) + "。";
    }

    /** 复核超时提醒去重键（Q6.3）：无日期，按来源+超时条数；同状态不重复提醒，条数变化才换键。 */
    static String reviewSlaDedupKey(String source, long overdueCount) {
        return "review_sla:" + source + ":" + overdueCount;
    }

    /**
     * 健康告警去重键（Q6.3）：无日期，按来源+指标+告警内容摘要；同一告警内容不重复提醒，
     * 指标恶化（内容变化）才换键再提醒。键长固定 12 位摘要，避免超 dedup_key 128 列宽。
     */
    static String healthDedupKey(String source, String metric, Object message) {
        String digest = DigestUtils.md5DigestAsHex(
            String.valueOf(message).getBytes(StandardCharsets.UTF_8)).substring(0, 12);
        return "health:" + source + ":" + metric + ":" + digest;
    }

    /** 健康告警正文（2026-12-27 板 Q7 MSG-01：同样用显示名，不出现内部代号） */
    static String healthAlertContent(String source, Object message) {
        return sourceDisplayName(source) + " " + message;
    }

    /**
     * 来源显示名：历史内置源 {@code dcs}（空值同义）显示为「业务事件」，
     * 其它自定义源保留原值并写成「数据源「X」」。
     */
    static String sourceDisplayName(String source) {
        if (source == null || source.isBlank() || "dcs".equalsIgnoreCase(source.trim())) {
            return "业务事件";
        }
        return "数据源「" + source.trim() + "」";
    }

    /** 复核 / 健康告警收件人：默认租户有部署 owner 时发给 owner，否则沿用 1 号账号 */
    private Long adminRecipient(String tenantId) {
        if (TenantConstants.DEFAULT_TENANT_ID.equals(tenantId) && deploymentService != null) {
            SysDeployment row = deploymentService.row();
            if (row != null && row.getOwnerUserId() != null) {
                return row.getOwnerUserId();
            }
        }
        return 1L;
    }

    private static long nz(Long value) {
        return value == null ? 0L : value;
    }

    /**
     * 引擎健康巡检(批10 Q5): 每小时 :15, 对近 24h 活跃源算四指标,
     * 越线给租户管理员发站内告警(dedupKey=health:{source}:{metric}:{内容摘要}, 无日期，
     * 同一告警内容只提醒一次，内容变化才再提醒)。
     */
    @Scheduled(cron = "0 15 * * * ?")
    @ModuleEntry(ModuleKeys.PROFILE)
    public void scanHealth() {
        Set<String> open;
        try {
            open = new HashSet<>(moduleGate.openTenantIds(ModuleKeys.PROFILE));
        } catch (ModuleGateException e) {
            log.warn("[MODULE_SKIP] health scan skipped: module state unavailable", e);
            return;
        }
        if (open.isEmpty()) {
            log.info("[MODULE_SKIP] health scan skipped: no tenant has profile enabled");
            return;
        }
        if (!healthScanning.compareAndSet(false, true)) {
            return;
        }
        try {
            Date since = new Date(System.currentTimeMillis() - 24 * 3600_000L);
            List<Map<String, Object>> sources = TenantHelper.ignore(() ->
                eventMapper.selectActiveSources(since));
            for (Map<String, Object> pair : sources) {
                String tenantId = String.valueOf(pair.get("tenantId"));
                String source = String.valueOf(pair.get("source"));
                if (!open.contains(tenantId)) {
                    continue;
                }
                try {
                    Map<String, Object> health = healthService.health(tenantId, source);
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> alerts = (List<Map<String, Object>>) health.get("alerts");
                    if (alerts == null || alerts.isEmpty()) {
                        continue;
                    }
                    for (Map<String, Object> alert : alerts) {
                        String metric = String.valueOf(alert.get("metric"));
                        TenantHelper.dynamic(tenantId, () ->
                            reachService.sendToUser(adminRecipient(tenantId), "引擎健康告警",
                                healthAlertContent(source, alert.get("message")),
                                healthDedupKey(source, metric, alert.get("message"))));
                    }
                    log.warn("[Profile] health alerts source={} count={}", source, alerts.size());
                } catch (Exception e) {
                    log.warn("[Profile] health scan failed tenant={} source={} err={}",
                        tenantId, source, e.getMessage());
                }
            }
        } catch (Exception e) {
            log.error("[Profile] health scan failed", e);
        } finally {
            healthScanning.set(false);
        }
    }
}

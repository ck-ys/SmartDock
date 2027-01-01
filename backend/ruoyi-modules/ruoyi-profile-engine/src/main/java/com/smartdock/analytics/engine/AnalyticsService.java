package com.smartdock.analytics.engine;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.analytics.domain.AnalyticsCustomReport;
import com.smartdock.analytics.domain.AnalyticsDaily;
import com.smartdock.analytics.domain.AnalyticsFunnel;
import com.smartdock.analytics.domain.AnalyticsSession;
import com.smartdock.analytics.mapper.AnalyticsDailyMapper;
import com.smartdock.analytics.mapper.AnalyticsEventMapper;
import com.smartdock.analytics.mapper.AnalyticsFunnelMapper;
import com.smartdock.analytics.mapper.AnalyticsSessionMapper;
import com.smartdock.analytics.query.AnalyticsBreakdownRow;
import com.smartdock.analytics.query.AnalyticsCustomBo;
import com.smartdock.analytics.query.AnalyticsEventRow;
import com.smartdock.analytics.query.AnalyticsFunnelBo;
import com.smartdock.analytics.query.AnalyticsImportBo;
import com.smartdock.analytics.query.AnalyticsReportSaveBo;
import com.smartdock.analytics.query.AnalyticsSessionQuery;
import com.smartdock.analytics.support.SessionLabels;
import com.smartdock.profile.ProfileEventPublisher;
import com.smartdock.profile.domain.ProfileEngineConfig;
import com.smartdock.profile.domain.ProfileExportLog;
import com.smartdock.profile.engine.ProfileScaleGuard;
import com.smartdock.profile.event.ProfileEventBo;
import com.smartdock.profile.mapper.ProfileEngineConfigMapper;
import com.smartdock.profile.mapper.ProfileExportLogMapper;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static java.sql.Date.valueOf;

/**
 * 分析中心：会话重建、日汇总、趋势/下钻/留存/漏斗/自定义分析与 CSV 导入。
 *
 * <p>口径：PV=页面浏览事件数；UV=去重访问者；访问次数=去重会话；
 * 跳出=只浏览了一个页面的会话；新访客=该业务源首次出现。</p>
 *
 * @author smartdock
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalyticsService {

    private static final Set<String> SESSION_DIMENSIONS = Set.of(
        "channel", "device", "browser", "os", "geo", "entry", "exit", "campaign");
    private static final Set<String> EVENT_DIMENSIONS = Set.of("page", "search", "event");
    private static final Set<String> METRICS = Set.of("pv", "uv", "visits", "events");
    private static final int MAX_CSV_ROWS = 5000;

    private final AnalyticsEventMapper eventMapper;
    private final AnalyticsSessionMapper sessionMapper;
    private final AnalyticsDailyMapper dailyMapper;
    private final AnalyticsFunnelMapper funnelMapper;
    private final com.smartdock.analytics.mapper.AnalyticsRebuildLogMapper rebuildLogMapper;
    private final com.smartdock.analytics.mapper.AnalyticsVisitorFirstSeenMapper firstSeenMapper;
    private final com.smartdock.analytics.mapper.AnalyticsCustomReportMapper reportMapper;
    private final com.smartdock.profile.engine.ProfilePiiService piiService;
    private final org.redisson.api.RedissonClient redisson;
    private final AnalyticsSessionizer sessionizer;
    private final com.smartdock.analytics.mapper.AnalyticsUserLookupMapper userLookupMapper;
    /** ObjectProvider 打破 AnalyticsService → 事件发布器 → 自动汇总触发器 的构造环 */
    private final ObjectProvider<ProfileEventPublisher> eventPublisherProvider;
    /** 批4A 规模护栏: 大窗口(漏斗/路径/流失)载入前的前置信号 */
    private final ProfileScaleGuard scaleGuard;
    /** R2-5 项11: 保留期水位拦截要读每源 eventRetentionDays 覆盖值 */
    private final ProfileEngineConfigMapper engineConfigMapper;
    /** R2-5 项10: 导出审计(复用画像侧 profile_export_log) */
    private final ProfileExportLogMapper exportLogMapper;

    /** 画像模块闸: 跨租户补数只重算「画像开着」的租户(手工触发与凌晨兜底同一口径) */
    private final ModuleGate moduleGate;

    /** 事件保留期全局默认(R2-5 项11 水位口径, 与 ProfileRetentionJob 同键; 0=不清理无水位) */
    @org.springframework.beans.factory.annotation.Value("${profile.event.retention-days:730}")
    private int defaultEventRetentionDays;

    /** 报表级 CSV 导出行数上限(学 Mixpanel 限流姿态; 原始事件全量导出走异步任务候补)。
     *  分群成员导出复用同一口径(批12 D6-Q5)，避免两处上限打架。 */
    public static final int EXPORT_MAX_ROWS = 50_000;

    /**
     * 事务模板: 锁必须包住事务的提交边界。@Transactional 代理是"先开事务再进方法体拿锁",
     * unlock 早于 commit, 两个重建仍可能在提交阶段撞唯一键; 显式模板让 lock() 在 BEGIN 之前。
     */
    private final org.springframework.transaction.support.TransactionTemplate txTemplate;

    /**
     * 同一 (租户,业务源) 的重建互斥: 手动重建与自动汇总并发时会互相删插对方的会话。
     * 批10 Q1: ReentrantLock(单 JVM) 换 Redisson 分布式锁——两实例部署时
     * 同一源同一时间只有一个重建者(单实例行为不变)。显式租期不用 watchdog,
     * 持锁进程崩溃后锁最迟在租期内自动过期, 另一实例可接管。
     */

    // ---------------------------------------------------------------- 重建 / 汇总

    public Map<String, Object> rebuild(String source, int days) {
        requireSource(source);
        int clampedDays = Math.min(Math.max(days, 1), 365);
        String tenantId = currentTenant();
        Map<String, Object> out = rebuildRange(tenantId, source,
            startOfDaysAgo(clampedDays), startOfTomorrow(), true, "MANUAL");
        out.put("source", source);
        out.put("days", clampedDays);
        return out;
    }

    /**
     * 窗口重建(批10 Q3): 回放/身份拆分与手动重建共用的执行入口——持分布式锁,
     * 会话(可选)+日汇总一个事务, 完成后留一行耗时(健康页原料, 失败不阻断)。
     */
    public Map<String, Object> rebuildRange(String tenantId, String source, Date from, Date to,
                                            boolean rebuildSessions, String kind) {
        // R2-5 项11: 窗口起点早于该源归档水位直接拒绝——按现存事件 deleteRange 后重算
        // 会把已归档窗口的会话/日汇总清零且无法从归档恢复(不可逆抹零, 手滑 rebuild 也进不来)
        guardRebuildWatermark(tenantId, source, from);
        org.redisson.api.RLock lock = redisson.getLock(
            com.smartdock.profile.engine.ProfileLocks.rebuild(tenantId, source));
        lock.lock(com.smartdock.profile.engine.ProfileLocks.REBUILD_LEASE_MINUTES, TimeUnit.MINUTES);
        try {
            long startedAt = System.currentTimeMillis();
            int[] sessionsHolder = new int[1];
            int[] dailyHolder = new int[1];
            txTemplate.execute(status -> {
                if (rebuildSessions) {
                    sessionsHolder[0] = sessionizer.rebuild(tenantId, source, from, to);
                }
                dailyHolder[0] = rollup(tenantId, source, from, to);
                return null;
            });
            int sessions = sessionsHolder[0];
            int dailyRows = dailyHolder[0];
            writeRebuildLog(tenantId, source, kind, System.currentTimeMillis() - startedAt, sessions, null);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("from", from);
            out.put("to", to);
            out.put("sessions", sessions);
            out.put("dailyRows", dailyRows);
            return out;
        } finally {
            unlockQuietly(lock);
        }
    }

    /** 回放对账口径: 窗口内会话数/浏览量/跳出数 + 日汇总行数(fromDay/toDay 均为自然日零点)。 */
    public Map<String, Object> replayWindowStats(String tenantId, String source, Date fromDay, Date toDay) {
        Date from = fromDay;
        Date to = new Date(toDay.getTime() + 24L * 3600_000L);
        Map<String, Object> sessions = sessionMapper.selectReplayStats(tenantId, source, from, to);
        Long dailyRows = dailyMapper.selectCount(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AnalyticsDaily>()
                .eq(AnalyticsDaily::getTenantId, tenantId)
                .eq(AnalyticsDaily::getSource, source)
                .ge(AnalyticsDaily::getStatDate, new java.sql.Date(fromDay.getTime()))
                .le(AnalyticsDaily::getStatDate, new java.sql.Date(toDay.getTime())));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessions", sessions == null ? 0L : sessions.get("sessions"));
        out.put("pageViews", sessions == null ? 0L : sessions.get("pageViews"));
        out.put("bounces", sessions == null ? 0L : sessions.get("bounces"));
        out.put("dailyRows", dailyRows == null ? 0L : dailyRows);
        return out;
    }

    /**
     * 批5B 日汇总兜底: 为指定自然日(空=昨日)跨租户重跑会话+日汇总。
     *
     * <p>根因(板批5B运行时实锤): 日汇总唯一写入链=事件落库触发的 rebuildRecent,
     * 链路断档的天不会再有人补行, 四个既有定时任务无一兜底。每日凌晨的
     * {@code AnalyticsDailyBackfillJob} 与手工触发(AnalyticsController /analytics/backfill-daily)
     * 走本方法同一入口, 幂等性由 rebuildRange 保证(deleteRange 后重算, 会话边界锚点前的旧行跳过保留)。</p>
     */
    public Map<String, Object> backfillDaily(String day) {
        LocalDate target = parseBackfillDay(day);
        Set<String> open;
        try {
            open = new HashSet<>(moduleGate.openTenantIds(ModuleKeys.PROFILE));
        } catch (ModuleGateException e) {
            log.warn("[MODULE_SKIP] daily backfill skipped: module state unavailable", e);
            return backfillSkipped(target);
        }
        if (open.isEmpty()) {
            log.info("[MODULE_SKIP] daily backfill skipped: no tenant has profile enabled");
            return backfillSkipped(target);
        }
        Date from = Date.from(target.atStartOfDay(ZoneId.systemDefault()).toInstant());
        // 三审 P1-2 回修: 右界多放宽一天(封顶明天零点)——只到 D+1 零点会读不到跨零点会话
        // 落在次日的事件, 重插的会话行被截断、昨天的 PV/跳出/时长跟着改坏; 放宽后与
        // rebuildRecent「最近两天」同窗, 跨零点会话完整重算, 顺带把今天的行也幂等刷一遍。
        Date twoDaysLater = Date.from(target.plusDays(2).atStartOfDay(ZoneId.systemDefault()).toInstant());
        Date tomorrow = startOfTomorrow();
        Date to = twoDaysLater.after(tomorrow) ? tomorrow : twoDaysLater;
        // 候选(租户,源): 目标日前一天起有事件——与 rebuildRecent"最近两天"口径一致
        Date pairsSince = new Date(from.getTime() - 24L * 3600_000L);
        List<Map<String, Object>> allPairs = TenantHelper.ignore(() ->
            eventMapper.selectActivePairsSince(pairsSince));
        List<Map<String, Object>> pairs = new ArrayList<>();
        for (Map<String, Object> pair : allPairs) {
            if (open.contains(String.valueOf(pair.get("tenantId")))) {
                pairs.add(pair);
            }
        }
        // 手工触发可能来自已切换租户的超管线程: dynamic 尾部 clearDynamic 会删全局切换态, 先存后还
        String prevDynamic = TenantHelper.getDynamic();
        int ok = 0;
        List<String> failed = new ArrayList<>();
        try {
            for (Map<String, Object> pair : pairs) {
                String tenantId = String.valueOf(pair.get("tenantId"));
                String source = String.valueOf(pair.get("source"));
                try {
                    TenantHelper.dynamic(tenantId, () -> {
                        rebuildRange(tenantId, source, from, to, true, "BACKFILL");
                        return null;
                    });
                    ok++;
                } catch (Exception e) {
                    // 单源失败不拖垮整轮(如 R2-5 水位拦截=窗口已归档, 属预期跳过)
                    log.warn("[Analytics] daily backfill skipped tenant={} source={} day={} err={}",
                        tenantId, source, target, e.getMessage());
                    // 三审 P2: 失败名单带租户前缀——多租户轮里只有源名分不清是谁家的
                    failed.add(tenantId + ":" + source);
                }
            }
        } finally {
            if (prevDynamic != null) {
                TenantHelper.setDynamic(prevDynamic, true);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("day", target.toString());
        out.put("pairs", pairs.size());
        out.put("ok", ok);
        out.put("failed", failed);
        return out;
    }

    /** 批5B: 兜底目标日解析——空=昨日; 非法格式/未来日拒绝(单测锁口径)。 */
    static LocalDate parseBackfillDay(String day) {
        LocalDate target;
        if (StringUtils.isBlank(day)) {
            target = LocalDate.now().minusDays(1);
        } else {
            try {
                target = LocalDate.parse(day.trim());
            } catch (Exception e) {
                throw new ServiceException("日期格式应为 YYYY-MM-DD: " + day);
            }
            if (target.isAfter(LocalDate.now())) {
                throw new ServiceException("补数日期不能是未来: " + day);
            }
        }
        return target;
    }

    /** 模块关 / 状态读不出来时的补数结果：结构与正常返回一致，只是没有任何租户被处理。 */
    private Map<String, Object> backfillSkipped(LocalDate target) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("day", target.toString());
        out.put("pairs", 0);
        out.put("ok", 0);
        out.put("failed", List.of());
        return out;
    }

    private void writeRebuildLog(String tenantId, String source, String kind, long durationMs, int sessions,
                                 Date readWatermark) {
        try {
            com.smartdock.analytics.domain.AnalyticsRebuildLog logRow = new com.smartdock.analytics.domain.AnalyticsRebuildLog();
            logRow.setTenantId(tenantId);
            logRow.setSource(source);
            logRow.setKind(kind);
            logRow.setDurationMs(durationMs);
            logRow.setSessions(sessions);
            logRow.setFinishedAt(new Date());
            logRow.setReadWatermark(readWatermark);
            rebuildLogMapper.insert(logRow);
        } catch (Exception e) {
            log.warn("[Analytics] rebuild log persist failed (non-fatal) source={} : {}", source, e.getMessage());
        }
    }

    /**
     * 事件写入后重建最近两天：会话与日汇总一起刷新。
     *
     * <p>批10 顺手修(遗留清零表): 窗口起点改事件时间驱动——迟到事件(occurredAt 落在
     * 更早的天)会把窗口拉宽到它所在的自然日, 不再因固定"最近两天"而漏建。</p>
     *
     * @return 是否真正执行; false = 手动重建持锁中被跳过, 调用方应保留脏标记等下一个事件补
     */
    public boolean rebuildRecent(String tenantId, String source, Date occurredAt) {
        org.redisson.api.RLock lock = redisson.getLock(
            com.smartdock.profile.engine.ProfileLocks.rebuild(tenantId, source));
        boolean acquired;
        try {
            acquired = lock.tryLock(0, com.smartdock.profile.engine.ProfileLocks.REBUILD_LEASE_MINUTES,
                TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (!acquired) {
            return false;
        }
        try {
            // 双实例去重: 比较"读取水位"而非完成时刻——上一轮重建已读到全部现存事件时才跳过,
            // 重建执行期间写入的事件不会被误判为已覆盖(它们仍在账本, 但会话贡献要等下一轮)
            Date watermark = rebuildLogMapper.selectLastReadWatermark(tenantId, source);
            Date latestEvent = eventMapper.selectMaxCreateTime(tenantId, source);
            if (watermark != null && (latestEvent == null || !latestEvent.after(watermark))) {
                return true;
            }
            long startedAt = System.currentTimeMillis();
            Date[] readThrough = new Date[1];
            int sessions = txTemplate.execute(status -> {
                Date from = startOfDaysAgo(2);
                if (occurredAt != null) {
                    Date occurredDay = startOfDay(occurredAt);
                    if (occurredDay.before(from)) {
                        // 批11 Q7: 迟到事件拉宽窗口设 7 天上限——更久远的离线缓存回传
                        // 会触发锁内全量重建, 性能放大; 超限只修最近 7 天, 历史缺口走回放
                        Date oldest = startOfDaysAgo(7);
                        if (occurredDay.before(oldest)) {
                            log.warn("[Analytics] late event beyond 7d cap, use replay for history: occurredAt={}", occurredAt);
                            from = oldest;
                        } else {
                            from = occurredDay;
                        }
                    }
                }
                Date to = startOfTomorrow();
                int rebuilt = sessionizer.rebuild(tenantId, source, from, to);
                rollup(tenantId, source, from, to);
                // 水位=本次重建实际读到的最大落库时间, 不再留安全边际——边际会让紧接着的
                // 顺序触发(双实例去重)永远判不覆盖; 残余风险仅剩"insert 事务滞留超过水位差"的毫秒级竞态
                readThrough[0] = eventMapper.selectMaxCreateTime(tenantId, source);
                return rebuilt;
            });
            writeRebuildLog(tenantId, source, "RECENT", System.currentTimeMillis() - startedAt,
                sessions, readThrough[0]);
            return true;
        } finally {
            unlockQuietly(lock);
        }
    }

    /** 租期已过被别人持有时 unlock 会抛 IllegalMonitorStateException, 降级为日志。 */
    private void unlockQuietly(org.redisson.api.RLock lock) {
        try {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            } else {
                log.warn("[Analytics] rebuild lock lease expired before unlock, another holder may have taken over");
            }
        } catch (Exception e) {
            log.warn("[Analytics] rebuild lock unlock failed: {}", e.getMessage());
        }
    }

    private int rollup(String tenantId, String source, Date from, Date to) {
        dailyMapper.deleteRange(tenantId, source, new java.sql.Date(from.getTime()),
            new java.sql.Date(to.getTime()));
        int rows = 0;
        for (LocalDate day : datesBetween(from, to)) {
            Date dayStart = Date.from(day.atStartOfDay(ZoneId.systemDefault()).toInstant());
            Date dayEnd = Date.from(day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant());
            Map<String, Object> ov = sessionMapper.selectOverview(tenantId, source, dayStart, dayEnd);
            AnalyticsDaily daily = new AnalyticsDaily();
            daily.setDailyId(IdWorker.getId());
            daily.setTenantId(tenantId);
            daily.setSource(source);
            daily.setStatDate(java.sql.Date.valueOf(day));
            daily.setPv(longValue(ov.get("pv")));
            daily.setUv(longValue(ov.get("uv")));
            daily.setVisits(longValue(ov.get("visits")));
            daily.setEvents(longValue(ov.get("events")));
            daily.setNewVisitors(longValue(ov.get("newVisitors")));
            daily.setReturningVisitors(longValue(ov.get("returningVisitors")));
            daily.setBounces(longValue(ov.get("bounces")));
            daily.setDurationSeconds(longValue(ov.get("durationSeconds")));
            dailyMapper.upsert(daily);
            rows++;
        }
        return rows;
    }

    // ---------------------------------------------------------------- 查询面

    /**
     * E 片上手指标(题2·第一眼): 周活/本周新同事/首周激活 + 两步上手漏斗(登录→首次核心动作)。
     * 窗口口径: 周活固定看最近 7 天; 漏斗两步随所选窗口(days)。
     * 三席回修: 动作名单换 ACTED_OPERATIONS(本人主动, 不含被动记账的审核结果);
     * days 上限与 overview/rebuild 对齐 365(原来静默截到 90, 同屏两套窗口)。
     */
    public Map<String, Object> adoption(String source, int days) {
        requireSource(source);
        int clampedDays = Math.min(Math.max(days, 1), 365);
        String tenantId = currentTenant();
        Date from = startOfDaysAgo(clampedDays);
        Date to = startOfTomorrow();
        Date weekFrom = startOfDaysAgo(7);
        // 首周激活的上探边界: 首见最晚接近 to, 其激活窗最长到 to+7d(钉死固定参数利于走索引范围扫)
        Date activationEnd = new Date(to.getTime() + 7L * 24 * 3600_000L);
        Map<String, Object> row = eventMapper.selectAdoption(tenantId, source, from, to, weekFrom, activationEnd,
            com.smartdock.profile.monitor.SelfMonitorEvents.LOGIN,
            List.copyOf(com.smartdock.profile.monitor.SelfMonitorEvents.ACTED_OPERATIONS));
        Map<String, Object> out = new LinkedHashMap<>(row);
        long newUsers = longValue(row.get("newUsers"));
        long activated = longValue(row.get("activated"));
        // 小修包件6: 激活率只判已定性的人——观察期未满且还没做核心动作的(pendingObservers)不进分母,
        // 前端单列「仍在首周观察期」。纯函数 maturedActivationRate 另配单测。
        long observing = longValue(row.get("pendingObservers"));
        out.put("activationRate", maturedActivationRate(activated, newUsers, observing));
        out.put("observing", observing);
        out.put("source", source);
        out.put("days", clampedDays);
        return out;
    }

    public Map<String, Object> overview(String source, int days) {
        requireSource(source);
        String tenantId = currentTenant();
        Date from = startOfDaysAgo(days);
        Date to = startOfTomorrow();
        long span = to.getTime() - from.getTime();
        Map<String, Object> current = normalizeOverview(sessionMapper.selectOverview(tenantId, source, from, to));
        Map<String, Object> previous = normalizeOverview(sessionMapper.selectOverview(tenantId, source,
            new Date(from.getTime() - span), from));
        Map<String, Object> delta = new LinkedHashMap<>();
        for (String key : List.of("pv", "uv", "visits", "events", "newVisitors", "returningVisitors")) {
            delta.put(key, change(longValue(current.get(key)), longValue(previous.get(key))));
        }
        for (String key : List.of("bounceRate", "avgDuration", "pagesPerVisit")) {
            delta.put(key, change(decimal(current.get(key)).doubleValue(), decimal(previous.get(key)).doubleValue()));
        }
        current.put("newRate", rate(longValue(current.get("newVisitors")), longValue(current.get("visits"))));
        previous.put("newRate", rate(longValue(previous.get("newVisitors")), longValue(previous.get("visits"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source", source);
        out.put("days", days);
        out.put("from", from);
        out.put("to", to);
        out.put("current", current);
        out.put("previous", previous);
        out.put("delta", delta);
        return out;
    }

    public List<Map<String, Object>> trend(String source, int days) {
        requireSource(source);
        String tenantId = currentTenant();
        Date from = startOfDaysAgo(days);
        Date to = startOfTomorrow();
        List<Map<String, Object>> rows = dailyMapper.selectTrend(tenantId, source,
            new java.sql.Date(from.getTime()), new java.sql.Date(to.getTime()));
        Map<String, Map<String, Object>> byDay = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            byDay.put(String.valueOf(row.get("statDate")), row);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (LocalDate day : datesBetween(from, to)) {
            String key = day.toString();
            Map<String, Object> row = byDay.get(key);
            if (row == null) {
                row = new LinkedHashMap<>();
                row.put("statDate", key);
                row.put("pv", 0);
                row.put("uv", 0);
                row.put("visits", 0);
                row.put("events", 0);
                row.put("newVisitors", 0);
                row.put("returningVisitors", 0);
                row.put("bounces", 0);
                row.put("durationSeconds", 0);
            }
            row.put("bounceRate", rate(longValue(row.get("bounces")), longValue(row.get("visits"))));
            row.put("avgDuration", avg(longValue(row.get("durationSeconds")), longValue(row.get("visits"))));
            out.add(row);
        }
        return out;
    }

    public Map<String, Object> breakdown(String source, int days, String type, int limit) {
        requireSource(source);
        String dim = StringUtils.isBlank(type) ? "channel" : type.trim().toLowerCase();
        int size = Math.min(Math.max(limit, 1), 100);
        String tenantId = currentTenant();
        Date from = startOfDaysAgo(days);
        Date to = startOfTomorrow();
        List<AnalyticsBreakdownRow> rows;
        long shareBase;
        if (SESSION_DIMENSIONS.contains(dim)) {
            rows = sessionMapper.selectBreakdown(tenantId, source, from, to, sessionColumn(dim), size);
            shareBase = rows.stream().mapToLong(row -> longValue(row.getVisits())).sum();
        } else if ("page".equals(dim)) {
            rows = eventMapper.selectPageBreakdown(tenantId, source, from, to, size);
            shareBase = rows.stream().mapToLong(row -> longValue(row.getPv())).sum();
        } else if ("search".equals(dim)) {
            rows = eventMapper.selectSearchBreakdown(tenantId, source, from, to, size);
            // 批11 回修(终审 P1): 搜索词聚合口与会话行同权——无 contact 权限按 TERM 规则打码
            for (AnalyticsBreakdownRow row : rows) {
                row.setLabel(piiService.maskValueForKey("search_term", row.getLabel()));
            }
            shareBase = rows.stream().mapToLong(row -> longValue(row.getPv())).sum();
        } else if ("event".equals(dim)) {
            rows = eventMapper.selectEventBreakdown(tenantId, source, from, to, size);
            shareBase = rows.stream().mapToLong(row -> longValue(row.getEvents())).sum();
        } else {
            throw new ServiceException("不支持的分析维度: " + type);
        }
        for (AnalyticsBreakdownRow row : rows) {
            long base = "event".equals(dim) ? longValue(row.getEvents())
                : ("page".equals(dim) || "search".equals(dim)) ? longValue(row.getPv())
                : longValue(row.getVisits());
            row.setShare(percent(base, shareBase));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source", source);
        out.put("type", dim);
        out.put("days", days);
        out.put("from", from);
        out.put("to", to);
        out.put("rows", rows);
        return out;
    }

    public IPage<AnalyticsSession> sessionPage(AnalyticsSessionQuery query) {
        requireSource(query.getSource());
        escapeLikeKeyword(query);
        Date[] range = resolveRange(query.getDays(), query.getFromDate(), query.getToDate());
        int pageNum = query.getPageNum() == null ? 1 : Math.max(1, query.getPageNum());
        int pageSize = query.getPageSize() == null ? 20 : Math.min(Math.max(1, query.getPageSize()), 200);
        Page<AnalyticsSession> page = new Page<>(pageNum, pageSize);
        page.setOptimizeCountSql(false);
        IPage<AnalyticsSession> rows = sessionMapper.selectSessionPage(page, currentTenant(), query.getSource(),
            range[0], range[1], query);
        // 批11 Q1: 会话行的搜索词按清单打码
        rows.getRecords().forEach(r -> r.setSearchTerm(piiService.maskValueForKey("search_term", r.getSearchTerm())));
        // 2026-10-30 题10：用户列要能读懂——登录取昵称，匿名给「访客 #尾4位」
        fillSessionDisplayNames(rows.getRecords());
        return rows;
    }

    /** 会话行的显示名/身份类型（只对本页数据回填，批量查一次 sys_user）。 */
    private void fillSessionDisplayNames(List<AnalyticsSession> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        Set<Long> userIds = new LinkedHashSet<>();
        for (AnalyticsSession r : records) {
            Long uid = loggedInUserId(r);
            if (uid != null) {
                userIds.add(uid);
            }
        }
        Map<Long, String> names = new HashMap<>();
        if (!userIds.isEmpty()) {
            try {
                for (Map<String, Object> row : userLookupMapper.selectBriefsByIds(userIds)) {
                    Object id = row.get("user_id");
                    Object nick = row.get("nick_name");
                    Object account = row.get("user_name");
                    String name = nick == null ? null : String.valueOf(nick);
                    if (StringUtils.isBlank(name) && account != null) {
                        name = String.valueOf(account);
                    }
                    if (id != null && StringUtils.isNotBlank(name)) {
                        names.put(((Number) id).longValue(), name);
                    }
                }
            } catch (Exception e) {
                // 名称只是展示元数据，取不到不影响列表；但要留痕，否则整列静默降级成「访客」没人知道
                log.warn("[Analytics] session display name lookup failed", e);
            }
        }
        for (AnalyticsSession r : records) {
            Long uid = loggedInUserId(r);
            // 身份看「主体是不是登录用户」，不看名字查没查到：成员被注销/查询失败时不能反过来标成访客（批3 三审 P2）
            boolean member = uid != null;
            String name = member ? names.get(uid) : null;
            if (StringUtils.isBlank(name)) {
                // 认得出是成员但查无名字 → 「已注销用户」；真匿名才给访客短标签
                r.setDisplayName(member ? "已注销用户" : SessionLabels.visitorLabel(r.getAnonymousId(), r.getVisitorId()));
            } else {
                r.setDisplayName(name);
            }
            r.setIdentityType(member ? "user" : "visitor");
        }
    }

    /** 登录主体判定（纯函数见 SessionLabels，2026-10-30 题10）。 */
    private Long loggedInUserId(AnalyticsSession r) {
        return r == null ? null : SessionLabels.loggedInUserId(r.getSubjectType(), r.getSubjectId());
    }

    public Map<String, Object> sessionDetail(Long sessionId) {
        AnalyticsSession session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw new ServiceException("访问记录不存在");
        }
        // 2026-10-30 题10：抽屉标题也不该是裸 ID
        fillSessionDisplayNames(List.of(session));
        Date from = new Date(session.getStartedAt().getTime() - 60_000L);
        Date to = new Date(session.getLastEventAt().getTime() + 60_000L);
        boolean explicit = session.getSessionKey() != null && session.getSessionKey().startsWith("s:");
        String externalSession = explicit ? session.getSessionKey().substring(2) : null;
        // 显式会话按 sessionId 查: 登录前(匿名 ID)与登录后(用户 ID)的事件都能进时间线;
        // 按 visitorId 查会把匿名期事件过滤掉
        List<AnalyticsEventRow> events = explicit
            ? eventMapper.selectSessionEvents(session.getTenantId(), session.getSource(), externalSession, from, to)
            : eventMapper.selectVisitorEvents(session.getTenantId(), session.getSource(), session.getVisitorId(), from, to);
        List<Map<String, Object>> timeline = new ArrayList<>();
        for (AnalyticsEventRow event : events) {
            boolean same = explicit
                ? externalSession.equals(event.getSessionId())
                : StringUtils.isBlank(event.getSessionId());
            if (!same) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("eventId", event.getEventId());
            item.put("eventName", event.getEventName());
            item.put("occurredTime", event.getOccurredTime());
            Map<String, Object> context = piiService.maskOut(parse(event.getContext()));
            Map<String, Object> props = piiService.maskOut(parse(event.getProps()));
            item.put("pageUrl", firstString(context, "pageUrl", "url"));
            item.put("title", firstString(context, "title", "pageTitle"));
            item.put("referrer", firstString(context, "referrer", "referer"));
            item.put("props", props);
            item.put("context", context);
            timeline.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        // 批11 Q1: 无行为明细权限的角色只给会话元信息, 时间线不给(页面提示无权)
        if (!piiService.canViewBehavior()) {
            session.setSearchTerm(piiService.maskValueForKey("search_term", session.getSearchTerm()));
            out.put("session", session);
            out.put("timeline", List.of());
            out.put("pages", List.of());
            out.put("behaviorBlocked", true);
            return out;
        }
        out.put("session", session);
        out.put("timeline", timeline);
        out.put("pages", distinctPages(timeline));
        return out;
    }

    public List<AnalyticsFunnel> funnels(String source) {
        requireSource(source);
        return funnelMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AnalyticsFunnel>()
            .eq(AnalyticsFunnel::getTenantId, currentTenant())
            .eq(AnalyticsFunnel::getSource, source)
            .orderByDesc(AnalyticsFunnel::getBuiltin)
            .orderByAsc(AnalyticsFunnel::getCreateTime));
    }

    @Transactional(rollbackFor = Exception.class)
    public AnalyticsFunnel saveFunnel(AnalyticsFunnelBo bo) {
        if (bo == null) {
            throw new ServiceException("漏斗参数不能为空");
        }
        if (bo.getFunnelId() != null) {
            AnalyticsFunnel existing = funnelMapper.selectById(bo.getFunnelId());
            if (existing == null) {
                throw new ServiceException("漏斗不存在");
            }
            validateFunnel(bo.getFunnelName(), bo.getSteps());
            existing.setFunnelName(bo.getFunnelName().trim());
            existing.setSteps(JsonUtils.toJsonString(bo.getSteps()));
            existing.setWindowDays(clampWindow(bo.getWindowDays()));
            existing.setEnabled("0".equals(bo.getEnabled()) ? "0" : "1");
            existing.setRemark(StringUtils.substring(bo.getRemark(), 0, 500));
            existing.setUpdateBy(currentUser());
            funnelMapper.updateJsonb(existing);
            return existing;
        }
        if (StringUtils.isBlank(bo.getSource())) {
            throw new ServiceException("source 不能为空");
        }
        // 批末回修(dsflash): 单源口径下漏斗只挂在统一源——API 直调传旧源会造出
        // UI 永远查不到的孤儿配置, 建档一律归一(编辑路径不改源)
        bo.setSource(com.smartdock.profile.event.ProfileSources.UNIFIED);
        if (StringUtils.isBlank(bo.getFunnelCode())) {
            throw new ServiceException("漏斗编码不能为空");
        }
        validateFunnel(bo.getFunnelName(), bo.getSteps());
        AnalyticsFunnel funnel = new AnalyticsFunnel();
        funnel.setFunnelId(IdWorker.getId());
        funnel.setTenantId(currentTenant());
        funnel.setSource(bo.getSource());
        funnel.setFunnelCode(bo.getFunnelCode().trim());
        funnel.setFunnelName(bo.getFunnelName().trim());
        funnel.setSteps(JsonUtils.toJsonString(bo.getSteps()));
        funnel.setWindowDays(clampWindow(bo.getWindowDays()));
        funnel.setEnabled("0".equals(bo.getEnabled()) ? "0" : "1");
        funnel.setBuiltin("0");
        funnel.setRemark(StringUtils.substring(bo.getRemark(), 0, 500));
        funnel.setCreateBy(currentUser());
        funnelMapper.insertJsonb(funnel);
        return funnel;
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean deleteFunnel(Long funnelId) {
        AnalyticsFunnel funnel = funnelMapper.selectById(funnelId);
        if (funnel == null) {
            return false;
        }
        if ("1".equals(funnel.getBuiltin())) {
            throw new ServiceException("内置漏斗不可删除, 可停用或另建");
        }
        return funnelMapper.deleteById(funnelId) > 0;
    }

    public Map<String, Object> funnelAnalysis(AnalyticsFunnelBo bo) {
        AnalyticsFunnel funnel = null;
        List<Map<String, Object>> steps = bo == null ? null : bo.getSteps();
        String source = bo == null ? null : bo.getSource();
        int windowDays = bo == null || bo.getWindowDays() == null ? 7 : clampWindow(bo.getWindowDays());
        if (bo != null && bo.getFunnelId() != null) {
            funnel = funnelMapper.selectById(bo.getFunnelId());
            if (funnel == null) {
                throw new ServiceException("漏斗不存在");
            }
            source = funnel.getSource();
            steps = parseSteps(funnel.getSteps());
            windowDays = clampWindow(funnel.getWindowDays());
        }
        requireSource(source);
        validateFunnel("临时漏斗", steps);
        int days = bo == null || bo.getDays() == null ? 30 : Math.min(Math.max(bo.getDays(), 1), 365);
        Date from = startOfDaysAgo(days);
        Date to = startOfTomorrow();
        List<String> names = new ArrayList<>();
        for (Map<String, Object> step : steps) {
            names.add(String.valueOf(step.get("eventName")));
        }
        // 批4A 护栏: 载入前轻量 COUNT, 超阈值(默认 10 万)明确报错不进堆
        scaleGuard.checkAnalysisWindow(currentTenant(), source, from, to, names);
        // 批10 Q7: 事件名过滤下推——只拉步进相关行, 口径与全量载入后 Java 过滤完全等价
        List<AnalyticsEventRow> events = eventMapper.selectEventsByNames(currentTenant(), source, from, to, names);
        Map<String, List<AnalyticsEventRow>> byVisitor = new LinkedHashMap<>();
        for (AnalyticsEventRow event : events) {
            byVisitor.computeIfAbsent(event.getVisitorKey(), key -> new ArrayList<>()).add(event);
        }
        // R2-3: 每访客先各自走一遍漏斗(整体与拆解组共用, 不重复遍历)
        long windowMs = windowDays * 24L * 3600L * 1000L;
        Map<String, FunnelWalk> walks = new LinkedHashMap<>();
        for (Map.Entry<String, List<AnalyticsEventRow>> entry : byVisitor.entrySet()) {
            walks.put(entry.getKey(), walkFunnel(entry.getValue(), names, windowMs));
        }
        long[] counts = new long[names.size()];
        double[] seconds = new double[names.size()];
        for (FunnelWalk walk : walks.values()) {
            for (int i = 0; i < counts.length; i++) {
                counts[i] += walk.counts()[i];
                seconds[i] += walk.seconds()[i];
            }
        }
        List<Map<String, Object>> outSteps = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("eventName", names.get(i));
            item.put("name", steps.get(i).get("name") == null ? names.get(i) : steps.get(i).get("name"));
            item.put("count", counts[i]);
            item.put("rate", percent(counts[i], counts[0]));
            item.put("stepRate", i == 0 ? BigDecimal.valueOf(100) : percent(counts[i], counts[i - 1]));
            item.put("avgSeconds", i == 0 || counts[i] == 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(seconds[i] / counts[i]).setScale(1, RoundingMode.HALF_UP));
            outSteps.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("funnelId", funnel == null ? null : funnel.getFunnelId());
        out.put("source", source);
        out.put("days", days);
        out.put("windowDays", windowDays);
        out.put("visitors", byVisitor.size());
        out.put("steps", outSteps);
        out.put("overallRate", percent(counts.length == 0 ? 0 : counts[counts.length - 1], counts.length == 0 ? 0 : counts[0]));
        // R2-3 拆解维度: 按访客首步事件 context 分组再各走漏斗, Top10 之外并「其他」;
        // 各组参与访客之和恒等于整体参与访客(每访客归属唯一组), 非法维度直接拒绝
        String breakdownDim = normalizeBreakdown(bo == null ? null : bo.getBreakdown());
        if (breakdownDim != null && !byVisitor.isEmpty()) {
            String[] contextKeys = BREAKDOWN_CONTEXT_KEYS.get(breakdownDim);
            record GroupRow(String label, long[] gc, int visitors) {
            }
            Map<String, GroupRow> groupIndex = new LinkedHashMap<>();
            for (Map.Entry<String, List<AnalyticsEventRow>> entry : byVisitor.entrySet()) {
                String label = firstStepContextValue(entry.getValue(), names.get(0), contextKeys);
                long[] walkCounts = walks.get(entry.getKey()).counts();
                GroupRow row = groupIndex.get(label);
                if (row == null) {
                    long[] gc = new long[names.size()];
                    for (int i = 0; i < names.size(); i++) {
                        gc[i] = walkCounts[i];
                    }
                    groupIndex.put(label, new GroupRow(label, gc, 1));
                } else {
                    for (int i = 0; i < names.size(); i++) {
                        row.gc()[i] += walkCounts[i];
                    }
                    groupIndex.put(label, new GroupRow(label, row.gc(), row.visitors() + 1));
                }
            }
            List<GroupRow> groupRows = new ArrayList<>(groupIndex.values());
            groupRows.sort(Comparator.comparingLong((GroupRow row) -> row.gc()[0]).reversed()
                .thenComparing(GroupRow::label));
            List<Map<String, Object>> groups = new ArrayList<>();
            int kept = Math.min(10, groupRows.size());
            long[] othersCounts = new long[names.size()];
            int othersVisitors = 0;
            for (int i = 0; i < groupRows.size(); i++) {
                GroupRow row = groupRows.get(i);
                if (i < kept) {
                    groups.add(breakdownGroupItem(row.label(), row.gc(), row.visitors(), steps, names));
                } else {
                    for (int j = 0; j < names.size(); j++) {
                        othersCounts[j] += row.gc()[j];
                    }
                    othersVisitors += row.visitors();
                }
            }
            if (othersVisitors > 0) {
                groups.add(breakdownGroupItem("其他", othersCounts, othersVisitors, steps, names));
            }
            out.put("breakdown", breakdownDim);
            out.put("breakdownGroups", groups);
        }
        return out;
    }

    /** R2-3 拆解维度 → 首步事件 context 键链(渠道/设备/系统/浏览器)。
     * 五审回修: 单键是会话归因链的严格子集, 按 context.channel/utmSource 接入的源拆解全落 (未知)——
     * 与 AnalyticsSessionizer 的取值链对齐(仅 context 层, 不含 referrer 兜底, 保留 (未知) 语义)。 */
    private static final Map<String, String[]> BREAKDOWN_CONTEXT_KEYS = Map.of(
        "channel", new String[]{"sourceChannel", "channel", "utmSource", "utm.source"},
        "device", new String[]{"deviceType", "device"},
        "os", new String[]{"os", "osName"},
        "browser", new String[]{"browser", "browserName"});

    private static String normalizeBreakdown(String breakdown) {
        if (StringUtils.isBlank(breakdown)) {
            return null;
        }
        String dim = breakdown.trim().toLowerCase();
        if (!BREAKDOWN_CONTEXT_KEYS.containsKey(dim)) {
            throw new ServiceException("拆解维度只支持 channel / device / os / browser");
        }
        return dim;
    }

    /** 访客首步事件(最早命中的第 1 步事件)的 context 取值(按键链回退, utm.source 为两级); 缺键/解析失败 → "(未知)"。入参须已按时间排序。
     * 解析用裸 Jackson(静态), 不走 JsonUtils——后者依赖 Spring 容器, 纯函数单测进不来。 */
    static String firstStepContextValue(List<AnalyticsEventRow> sorted, String stepOneName, String[] contextKeys) {
        for (AnalyticsEventRow event : sorted) {
            if (!stepOneName.equals(event.getEventName())) {
                continue;
            }
            try {
                com.fasterxml.jackson.databind.JsonNode ctx = BREAKDOWN_JSON.readTree(event.getContext());
                if (ctx != null && ctx.isObject()) {
                    for (String key : contextKeys) {
                        com.fasterxml.jackson.databind.JsonNode value;
                        if (key.startsWith("utm.")) {
                            com.fasterxml.jackson.databind.JsonNode utm = ctx.get("utm");
                            value = utm != null && utm.isObject() ? utm.get(key.substring(4)) : null;
                        } else {
                            value = ctx.get(key);
                        }
                        if (value != null && !value.isNull() && StringUtils.isNotBlank(value.asText())) {
                            return value.asText();
                        }
                    }
                }
            } catch (Exception ignored) {
                // context 非法 JSON 归入 (未知)
            }
            return "(未知)";
        }
        return "(未知)";
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper BREAKDOWN_JSON =
        new com.fasterxml.jackson.databind.ObjectMapper();

    private Map<String, Object> breakdownGroupItem(String label, long[] gc, int visitors,
                                                   List<Map<String, Object>> steps, List<String> names) {
        List<Map<String, Object>> groupSteps = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("eventName", names.get(i));
            item.put("name", steps.get(i).get("name") == null ? names.get(i) : steps.get(i).get("name"));
            item.put("count", gc[i]);
            item.put("rate", percent(gc[i], gc[0]));
            groupSteps.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("label", label);
        out.put("visitors", visitors);
        out.put("steps", groupSteps);
        out.put("overallRate", percent(names.isEmpty() ? 0 : gc[names.size() - 1], names.isEmpty() ? 0 : gc[0]));
        return out;
    }

    /** 单访客漏斗推进结果: counts=到达各步人数, seconds=步间耗时秒累计。 */
    record FunnelWalk(long[] counts, double[] seconds) {
    }

    /** 单访客事件序列按「首满足顺序」推进漏斗步(纯函数); 超窗不累计, 跨会话回访不超过窗口天数。 */
    static FunnelWalk walkFunnel(List<AnalyticsEventRow> list, List<String> names, long windowMs) {
        long[] counts = new long[names.size()];
        double[] seconds = new double[names.size()];
        // 遗漏审查回修: 入参是调用方的分组集合, 就地 sort 会改写外部状态——拷贝后排序才是真"纯函数"
        List<AnalyticsEventRow> ordered = new ArrayList<>(list);
        ordered.sort(Comparator.comparing(AnalyticsEventRow::getOccurredTime).thenComparing(AnalyticsEventRow::getEventId));
        int step = 0;
        Date prev = null;
        for (AnalyticsEventRow event : ordered) {
            if (step >= names.size()) {
                break;
            }
            if (!names.get(step).equals(event.getEventName())) {
                continue;
            }
            if (step == 0) {
                counts[0]++;
                prev = event.getOccurredTime();
                step = 1;
            } else if (event.getOccurredTime().getTime() - prev.getTime() <= windowMs) {
                counts[step]++;
                seconds[step] += (event.getOccurredTime().getTime() - prev.getTime()) / 1000.0;
                prev = event.getOccurredTime();
                step++;
            }
        }
        return new FunnelWalk(counts, seconds);
    }

    public Map<String, Object> retention(String source, int days, int window, String granularity, boolean cumulative) {
        requireSource(source);
        // R2-3: 粒度白名单 day/week/month, 周期=date_trunc 自然对齐(ISO 周/自然月, 不做滚动 30 天)
        String gran = "week".equals(granularity) || "month".equals(granularity) ? granularity : "day";
        // 三审 P2(dsflash): span 上限对齐前端 1-365 天档——原 180 静默截断,
        // 用户选 365 天留存拿到 180 天还不自知; 月粒度 12 周期窗口也依赖 365 天
        int span = Math.min(Math.max(days, 1), 365);
        int maxWin = switch (gran) {
            case "week" -> 26;
            case "month" -> 24;
            default -> 30;
        };
        int win = Math.min(Math.max(window, 1), maxWin);
        Date from = startOfDaysAgo(span);
        Date to = startOfTomorrow();
        List<Map<String, Object>> rows = sessionMapper.selectRetention(currentTenant(), source,
            new java.sql.Date(from.getTime()), new java.sql.Date(to.getTime()), gran);
        List<RetentionPeriodCalculator.VisitorPeriod> periods = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object cohort = row.get("cohortDate");
            Object visitor = row.get("visitorId");
            Object period = row.get("periodDate");
            if (cohort instanceof java.sql.Date c && period instanceof java.sql.Date p && visitor != null) {
                periods.add(new RetentionPeriodCalculator.VisitorPeriod(
                    c.toLocalDate(), String.valueOf(visitor), p.toLocalDate()));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source", source);
        out.put("days", span);
        out.put("window", win);
        out.put("granularity", gran);
        out.put("cumulative", cumulative);
        out.put("cohorts", RetentionPeriodCalculator.compute(periods, win, gran, cumulative));
        return out;
    }

    public Map<String, Object> custom(AnalyticsCustomBo bo) {
        if (bo == null) {
            throw new ServiceException("自定义分析参数不能为空");
        }
        requireSource(bo.getSource());
        String dim = StringUtils.isBlank(bo.getDimension()) ? "day" : bo.getDimension().trim().toLowerCase();
        String metric = StringUtils.isBlank(bo.getMetric()) ? "pv" : bo.getMetric().trim().toLowerCase();
        if (!METRICS.contains(metric)) {
            throw new ServiceException("指标只支持 pv / uv / visits / events");
        }
        int days = bo.getDays() == null ? 30 : Math.min(Math.max(bo.getDays(), 1), 365);
        int limit = bo.getLimit() == null ? 20 : Math.min(Math.max(bo.getLimit(), 1), 100);
        List<Map<String, Object>> points = new ArrayList<>();
        if ("day".equals(dim)) {
            for (Map<String, Object> row : trend(bo.getSource(), days)) {
                Map<String, Object> point = new LinkedHashMap<>();
                point.put("label", row.get("statDate"));
                point.put("value", row.get(metric));
                points.add(point);
            }
        } else {
            Map<String, Object> result = breakdown(bo.getSource(), days, dim, limit);
            @SuppressWarnings("unchecked")
            List<AnalyticsBreakdownRow> rows = (List<AnalyticsBreakdownRow>) result.get("rows");
            for (AnalyticsBreakdownRow row : rows) {
                Map<String, Object> point = new LinkedHashMap<>();
                point.put("label", row.getLabel());
                point.put("value", metricValue(row, metric));
                points.add(point);
            }
            // 下钻接口固定按 PV 排序；自定义分析要按用户所选指标重排
            points.sort(Comparator.comparingLong(
                (Map<String, Object> point) -> longValue(point.get("value"))).reversed());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dimension", dim);
        out.put("metric", metric);
        out.put("days", days);
        out.put("points", points);
        return out;
    }

    // ---------------------------------------------------------------- R2-4 自定义分析视图

    /** 我的视图列表(租户+创建人隔离)。 */
    public List<AnalyticsCustomReport> listReports() {
        Long userId = LoginHelper.getUserId();
        return reportMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AnalyticsCustomReport>()
            .eq(AnalyticsCustomReport::getTenantId, currentTenant())
            .eq(AnalyticsCustomReport::getCreateBy, userId)
            .orderByDesc(AnalyticsCustomReport::getCreateTime)
            .last("LIMIT 100"));
    }

    /** 保存视图: reportId 或同名命中=覆盖更新, 否则新建。返回视图 id。 */
    public Long saveReport(AnalyticsReportSaveBo bo) {
        if (bo == null || StringUtils.isBlank(bo.getSource())) {
            throw new ServiceException("source 不能为空");
        }
        // 批末回修(dsflash): 自定义视图同漏斗口径, 建档归一统一源
        bo.setSource(com.smartdock.profile.event.ProfileSources.UNIFIED);
        requireSource(bo.getSource());
        String name = AnalyticsReportValidator.normalizeName(bo.getReportName());
        String dimension = AnalyticsReportValidator.normalizeDimension(bo.getDimension());
        String metric = AnalyticsReportValidator.normalizeMetric(bo.getMetric());
        int days = AnalyticsReportValidator.clampDays(bo.getDays());
        int limit = AnalyticsReportValidator.clampLimit(bo.getLimitRows());
        Long userId = LoginHelper.getUserId();
        String tenantId = currentTenant();
        AnalyticsCustomReport target = null;
        boolean update;
        if (bo.getReportId() != null) {
            AnalyticsCustomReport exist = reportMapper.selectById(bo.getReportId());
            if (exist == null || !userId.equals(exist.getCreateBy()) || !tenantId.equals(exist.getTenantId())) {
                throw new ServiceException("视图不存在或不属于当前用户");
            }
            target = exist;
            update = true;
        } else {
            // 同名保存=覆盖(uk 租户+人+名)
            target = reportMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AnalyticsCustomReport>()
                    .eq(AnalyticsCustomReport::getTenantId, tenantId)
                    .eq(AnalyticsCustomReport::getCreateBy, userId)
                    .eq(AnalyticsCustomReport::getReportName, name)
                    .last("LIMIT 1"))
                .stream().findFirst().orElse(null);
            update = target != null;
        }
        if (target == null) {
            target = new AnalyticsCustomReport();
            target.setReportId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
            target.setTenantId(tenantId);
            target.setCreateBy(userId);
        }
        Date now = new Date();
        target.setReportName(name);
        target.setSource(bo.getSource());
        target.setDimension(dimension);
        target.setMetric(metric);
        target.setDays(days);
        target.setLimitRows(limit);
        target.setUpdateBy(userId);
        target.setUpdateTime(now);
        target.setCreateTime(target.getCreateTime() == null ? now : target.getCreateTime());
        if (update) {
            // 三审 P2: 更新 0 行=并发期被删, 静默假成功比报错更误导
            try {
                if (reportMapper.updateById(target) == 0) {
                    throw new ServiceException("视图已被删除, 请刷新后重试");
                }
            } catch (DuplicateKeyException e) {
                // 五审回修: reportId 路径改名撞上自己另一视图的名(uk 租户+人+名)
                throw new ServiceException("已有同名视图, 请换个名字保存");
            }
        } else {
            try {
                reportMapper.insert(target);
            } catch (DuplicateKeyException e) {
                // 三审 P2: 双开窗口同名并发保存撞 uk(租户+人+名)——重查命中行转覆盖更新
                AnalyticsCustomReport winner = reportMapper.selectList(
                        new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AnalyticsCustomReport>()
                            .eq(AnalyticsCustomReport::getTenantId, tenantId)
                            .eq(AnalyticsCustomReport::getCreateBy, userId)
                            .eq(AnalyticsCustomReport::getReportName, name)
                            .last("LIMIT 1"))
                    .stream().findFirst().orElse(null);
                if (winner == null) {
                    throw new ServiceException("保存冲突, 请重试");
                }
                target.setReportId(winner.getReportId());
                target.setCreateTime(winner.getCreateTime());
                // 五审回修: 该分支同样防 0 行(winner 又被并发删除时不静默假成功)
                if (reportMapper.updateById(target) == 0) {
                    throw new ServiceException("视图已被删除, 请刷新后重试");
                }
            }
        }
        return target.getReportId();
    }

    /** 删除自己的视图。 */
    public void removeReport(Long reportId) {
        Long userId = LoginHelper.getUserId();
        AnalyticsCustomReport exist = reportMapper.selectById(reportId);
        if (exist == null || !userId.equals(exist.getCreateBy()) || !currentTenant().equals(exist.getTenantId())) {
            throw new ServiceException("视图不存在或不属于当前用户");
        }
        reportMapper.deleteById(reportId);
    }

    // ---------------------------------------------------------------- CSV 导入

    public Map<String, Object> importCsv(AnalyticsImportBo bo) {
        if (bo == null || StringUtils.isBlank(bo.getSource())) {
            throw new ServiceException("source 不能为空");
        }
        if (StringUtils.isBlank(bo.getCsv())) {
            throw new ServiceException("CSV 内容不能为空");
        }
        // 内存防线: 5000 行限制要在解析前拦住超大输入, 否则先全量解析已把内存吃满
        // 三审 P2(dsflash): 按 UTF-8 字节数判——length() 数的是 UTF-16 字符, 中文 CSV 能放行到约 15MB
        if (bo.getCsv().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 5 * 1024 * 1024) {
            throw new ServiceException("CSV 内容过大(>5MB), 请分批导入");
        }
        List<List<String>> rows = parseCsv(bo.getCsv());
        if (rows.size() < 2) {
            throw new ServiceException("CSV 至少需要表头和一行数据");
        }
        List<String> header = rows.get(0);
        // Excel/Windows 导出的 CSV 首列常带 BOM, 不剥掉会导致 eventName/eventUid 列名匹配失败
        if (!header.isEmpty() && header.get(0) != null && header.get(0).startsWith("\uFEFF")) {
            header.set(0, header.get(0).substring(1));
        }
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            index.put(header.get(i).trim().toLowerCase(), i);
        }
        if (!index.containsKey("eventname") && !index.containsKey("event_name")) {
            throw new ServiceException("CSV 缺少 eventName 列");
        }
        int limit = Math.min(rows.size() - 1, MAX_CSV_ROWS);
        int invalidTime = 0;
        List<ProfileEventBo> events = new ArrayList<>();
        for (int i = 1; i <= limit; i++) {
            List<String> line = rows.get(i);
            String eventName = cell(line, index, "eventname", "event_name");
            if (StringUtils.isBlank(eventName)) {
                continue;
            }
            ProfileEventBo event = new ProfileEventBo();
            event.setSource(bo.getSource());
            event.setEventName(eventName.trim());
            event.setEventType(eventName.trim());
            // 尊重 CSV 里的 eventUid 列: 同一份文件重复导入时幂等键才一致, 不会重复计数
            String csvUid = cell(line, index, "eventuid", "event_uid");
            event.setEventUid(StringUtils.isNotBlank(csvUid) ? csvUid.trim() : "csv-" + UUID.randomUUID());
            event.setSubjectType(defaultIfBlank(cell(line, index, "subjecttype", "subject_type"), "user"));
            event.setSubjectId(defaultIfBlank(cell(line, index, "subjectid", "subject_id"),
                defaultIfBlank(cell(line, index, "anonymousid", "anonymous_id"), "csv-unknown")));
            event.setAnonymousId(cell(line, index, "anonymousid", "anonymous_id"));
            event.setSessionId(cell(line, index, "sessionid", "session_id"));
            event.setSubjectName(cell(line, index, "subjectname", "subject_name"));
            String occurred = cell(line, index, "occurredtime", "occurred_time", "time");
            if (StringUtils.isNotBlank(occurred)) {
                Date occurredAt = parseTime(occurred);
                if (occurredAt == null) {
                    // 非法时间静默取当前时间会把脏数据混进历史统计, 整行拒绝并计数
                    invalidTime++;
                    continue;
                }
                event.setOccurredTime(occurredAt);
            }
            Map<String, Object> props = parseJsonObject(cell(line, index, "props", "properties"));
            String pageUrl = cell(line, index, "pageurl", "page_url", "url");
            if (StringUtils.isNotBlank(pageUrl)) {
                props.put("pageUrl", pageUrl);
            }
            String keyword = cell(line, index, "keyword", "searchterm");
            if (StringUtils.isNotBlank(keyword)) {
                props.put("keyword", keyword);
            }
            event.setProps(props);
            Map<String, Object> context = parseJsonObject(cell(line, index, "context"));
            if (StringUtils.isNotBlank(pageUrl)) {
                context.putIfAbsent("pageUrl", pageUrl);
            }
            if (StringUtils.isNotBlank(keyword)) {
                context.putIfAbsent("searchTerm", keyword);
            }
            copyIfPresent(context, cell(line, index, "referrer"), "referrer");
            copyIfPresent(context, cell(line, index, "channel", "sourcechannel"), "sourceChannel");
            copyIfPresent(context, cell(line, index, "campaign"), "campaign");
            copyIfPresent(context, cell(line, index, "devicetype", "device"), "deviceType");
            copyIfPresent(context, cell(line, index, "os"), "os");
            copyIfPresent(context, cell(line, index, "browser"), "browser");
            copyIfPresent(context, cell(line, index, "country"), "country");
            copyIfPresent(context, cell(line, index, "province"), "province");
            copyIfPresent(context, cell(line, index, "city"), "city");
            event.setContext(context);
            events.add(event);
        }
        int written = eventPublisherProvider.getObject().publishBatch(events);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("received", events.size());
        out.put("written", written);
        out.put("skipped", events.size() - written);
        out.put("dropped", Math.max(0, rows.size() - 1 - limit));
        out.put("invalidTime", invalidTime);
        return out;
    }

    // ---------------------------------------------------------------- 批8 分析深度

    /**
     * 路径分析（拍板 Q1-A）：页面桑基，口径与漏斗一致（每访客首次顺序，连续重复页折叠）。
     */
    public Map<String, Object> paths(String source, int days, String startPage) {
        requireSource(source);
        int clampedDays = Math.min(Math.max(days, 1), 90);
        Date from = startOfDaysAgo(clampedDays);
        Date to = startOfTomorrow();
        // 批4A 护栏: 载入前轻量 COUNT(同页面浏览事件口径)
        scaleGuard.checkAnalysisWindow(currentTenant(), source, from, to, List.of("page_view", "pageview", "pv"));
        // 批10 Q7: 只拉页面浏览事件(路径只用得上它们), 口径不变
        List<AnalyticsEventRow> events = eventMapper.selectEventsByNames(
            currentTenant(), source, from, to, List.of("page_view", "pageview", "pv"));
        List<AnalyticsPathBuilder.PathEvent> pageEvents = new ArrayList<>();
        for (AnalyticsEventRow event : events) {
            if (!isPageView(event.getEventName())) {
                continue;
            }
            String page = firstString(parse(event.getContext()), "pageUrl", "url");
            if (page == null) {
                page = firstString(parse(event.getProps()), "pageUrl");
            }
            if (page == null || page.isBlank()) {
                continue;
            }
            pageEvents.add(new AnalyticsPathBuilder.PathEvent(
                event.getVisitorKey(), event.getOccurredTime().getTime(), page));
        }
        Map<String, Object> graph = AnalyticsPathBuilder.build(pageEvents, startPage, 3, 30);
        graph.put("source", source);
        graph.put("days", clampedDays);
        graph.put("start", StringUtils.isBlank(startPage) ? null : startPage.trim());
        return graph;
    }

    /**
     * 漏斗流失下钻（拍板 Q2-A）：每步流失访客"接下来去了哪"Top5。
     * 步进算法与 funnelAnalysis 完全一致（同窗口语义），保证两边计数可交叉对账。
     */
    public Map<String, Object> funnelLoss(AnalyticsFunnelBo bo) {
        AnalyticsFunnel funnel = null;
        List<Map<String, Object>> steps = bo == null ? null : bo.getSteps();
        String source = bo == null ? null : bo.getSource();
        int windowDays = bo == null || bo.getWindowDays() == null ? 7 : clampWindow(bo.getWindowDays());
        if (bo != null && bo.getFunnelId() != null) {
            funnel = funnelMapper.selectById(bo.getFunnelId());
            if (funnel == null) {
                throw new ServiceException("漏斗不存在");
            }
            source = funnel.getSource();
            steps = parseSteps(funnel.getSteps());
            windowDays = clampWindow(funnel.getWindowDays());
        }
        requireSource(source);
        validateFunnel("临时漏斗", steps);
        int days = bo == null || bo.getDays() == null ? 30 : Math.min(Math.max(bo.getDays(), 1), 365);
        Date from = startOfDaysAgo(days);
        Date to = startOfTomorrow();
        List<String> names = new ArrayList<>();
        for (Map<String, Object> step : steps) {
            names.add(String.valueOf(step.get("eventName")));
        }
        // 批4A 护栏: 与漏斗预览同一计数口径——预览被拦则下钻同拦, 不出现"预览过、下钻炸"
        scaleGuard.checkAnalysisWindow(currentTenant(), source, from, to, names);
        // 批10 Q7: 下钻只需要"碰过第一步"的访客(没碰过的本就不进任何步进统计),
        // 半连接收敛后大窗口不再全量载入内存
        List<AnalyticsEventRow> events = eventMapper.selectEventsForVisitors(
            currentTenant(), source, from, to, names.get(0));
        Map<String, List<AnalyticsEventRow>> all = new LinkedHashMap<>();
        for (AnalyticsEventRow event : events) {
            all.computeIfAbsent(event.getVisitorKey(), k -> new ArrayList<>()).add(event);
        }
        all.values().forEach(list -> list.sort(Comparator.comparing(AnalyticsEventRow::getOccurredTime)));
        long windowMs = windowDays * 24L * 3600L * 1000L;
        long[] counts = new long[names.size()];
        Map<String, Integer> reached = new LinkedHashMap<>();
        Map<String, Long> lastStepTime = new LinkedHashMap<>();
        for (Map.Entry<String, List<AnalyticsEventRow>> entry : all.entrySet()) {
            String visitor = entry.getKey();
            int step = 0;
            Date prev = null;
            for (AnalyticsEventRow event : entry.getValue()) {
                if (step >= names.size()) {
                    break;
                }
                if (!names.get(step).equals(event.getEventName())) {
                    continue;
                }
                if (step == 0) {
                    counts[0]++;
                    prev = event.getOccurredTime();
                    step = 1;
                } else if (event.getOccurredTime().getTime() - prev.getTime() <= windowMs) {
                    counts[step]++;
                    prev = event.getOccurredTime();
                    step++;
                }
            }
            int finalStep = step - 1;
            reached.put(visitor, finalStep);
            if (prev != null) {
                lastStepTime.put(visitor, prev.getTime());
            }
        }
        List<Map<String, Object>> outSteps = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("eventName", names.get(i));
            item.put("count", counts[i]);
            item.put("lost", i + 1 < names.size() ? counts[i] - counts[i + 1] : 0L);
            if (i + 1 < names.size()) {
                Map<String, Long> nextCount = new LinkedHashMap<>();
                for (Map.Entry<String, Integer> r : reached.entrySet()) {
                    if (r.getValue() != i) {
                        continue;
                    }
                    Long anchor = lastStepTime.get(r.getKey());
                    if (anchor == null) {
                        continue;
                    }
                    String next = "(离开)";
                    for (AnalyticsEventRow event : all.get(r.getKey())) {
                        if (event.getOccurredTime().getTime() > anchor) {
                            next = labelOf(event);
                            break;
                        }
                    }
                    nextCount.merge(next, 1L, Long::sum);
                }
                List<Map<String, Object>> top = new ArrayList<>();
                nextCount.entrySet().stream()
                    .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                    .limit(5)
                    .forEach(e -> {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("label", e.getKey());
                        row.put("count", e.getValue());
                        top.add(row);
                    });
                item.put("next", top);
            }
            outSteps.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("funnelId", funnel == null ? null : funnel.getFunnelId());
        out.put("source", source);
        out.put("days", days);
        out.put("windowDays", windowDays);
        out.put("steps", outSteps);
        return out;
    }

    /**
     * 活跃口径（拍板 Q4-A）：DAU/WAU/MAU 滚动 + 粘性 + 最新日新老构成。
     */
    public Map<String, Object> activity(String source, int days) {
        requireSource(source);
        int clampedDays = Math.min(Math.max(days, 1), 90);
        int monthDays = 30;
        LocalDate displayTo = LocalDate.now();
        LocalDate displayFrom = displayTo.minusDays(clampedDays - 1L);
        // 以同一天为锚点。首个展示日也要能回看完整月活窗口。
        ZoneId zone = ZoneId.systemDefault();
        Date from = Date.from(displayFrom.minusDays(monthDays - 1L).atStartOfDay(zone).toInstant());
        Date to = Date.from(displayTo.plusDays(1).atStartOfDay(zone).toInstant());
        String tenantId = currentTenant();
        List<ActivityCalculator.ActiveDay> activeDays = new ArrayList<>();
        for (Map<String, Object> row : eventMapper.selectDailyActiveVisitors(tenantId, source, from, to)) {
            activeDays.add(new ActivityCalculator.ActiveDay(
                String.valueOf(row.get("day")), String.valueOf(row.get("visitorKey"))));
        }
        Map<String, Object> out = ActivityCalculator.compute(activeDays, monthDays, displayFrom, displayTo);
        // 日汇总按日期用 BETWEEN，包含结束日。事件时间则截止到次日零点之前。
        List<Map<String, Object>> trend = dailyMapper.selectTrend(tenantId, source,
            valueOf(displayFrom), valueOf(displayTo));
        out.put("newVsReturning", lastActiveMix(trend));
        out.put("source", source);
        out.put("days", clampedDays);
        out.put("from", displayFrom.toString());
        out.put("to", displayTo.toString());
        return out;
    }

    /**
     * R2-1: 最新日新老构成与 DAU 同锚——DAU 卡取事件表最后有数据天, 构成卡原取趋势尾行,
     * 会被 rebuild 补写的全 0 行顶位(0/0 观感缺陷)。跳过尾部全 0 行, 取最后一个有会话的天。
     */
    static Map<String, Object> lastActiveMix(List<Map<String, Object>> trend) {
        Map<String, Object> mix = new LinkedHashMap<>();
        for (int i = trend.size() - 1; i >= 0; i--) {
            Map<String, Object> row = trend.get(i);
            if (toLong(row.get("newVisitors")) + toLong(row.get("returningVisitors")) <= 0) {
                continue;
            }
            mix.put("statDate", row.get("statDate"));
            mix.put("newVisitors", toLong(row.get("newVisitors")));
            mix.put("returningVisitors", toLong(row.get("returningVisitors")));
            break;
        }
        return mix;
    }

    private static long toLong(Object v) {
        return v instanceof Number n ? n.longValue() : 0L;
    }

    /**
     * 实时看板（拍板 Q5-A）：近 5 分钟直查事件账本，不经会话重建，最坏延迟≈轮询间隔。
     */
    public Map<String, Object> realtime(String source) {
        requireSource(source);
        String tenantId = currentTenant();
        Date now = new Date();
        Date from = new Date(now.getTime() - 5 * 60_000L);
        long events = 0;
        long pv = 0;
        List<Map<String, Object>> minutes = eventMapper.selectRealtimeBuckets(tenantId, source, from, now);
        for (Map<String, Object> bucket : minutes) {
            events += longValue(bucket.get("events"));
            pv += longValue(bucket.get("pv"));
        }
        long visitors = eventMapper.countWindowVisitors(tenantId, source, from, now);
        // 批10 Q7: 新访客直查首见物化表(只数窗口内首见的行), 不再全表行进 Java 过滤
        long newVisitors = firstSeenMapper.countSince(tenantId, source, from);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("visitors", visitors);
        summary.put("pv", pv);
        summary.put("events", events);
        summary.put("newVisitors", newVisitors);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source", source);
        out.put("now", now);
        out.put("windowMinutes", 5);
        out.put("summary", summary);
        out.put("minutes", minutes);
        return out;
    }

    /**
     * 全域总览（拍板 Q6-A）：跨业务源事件量/访客数/最近写入（直查账本，无需逐源重建）。
     */
    public Map<String, Object> crossSource(int days) {
        int clampedDays = Math.min(Math.max(days, 1), 90);
        Date from = startOfDaysAgo(clampedDays);
        List<Map<String, Object>> rows = eventMapper.selectCrossSourceSummary(currentTenant(), from);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", clampedDays);
        out.put("sources", rows);
        return out;
    }

    private static boolean isPageView(String eventName) {
        return "page_view".equals(eventName) || "pageview".equals(eventName) || "pv".equals(eventName);
    }

    /**
     * 下钻标签：页面浏览事件显示页面路径，其余显示事件名。
     */
    private String labelOf(AnalyticsEventRow event) {
        if (isPageView(event.getEventName())) {
            String page = firstString(parse(event.getContext()), "pageUrl", "url");
            if (page == null) {
                page = firstString(parse(event.getProps()), "pageUrl");
            }
            if (page != null && !page.isBlank()) {
                return page;
            }
        }
        return event.getEventName();
    }

    // ---------------------------------------------------------------- R2-5: 保留期水位 + 报表导出

    /** R2-5 项11: 该源事件保留期天数(源配置覆盖全局默认; ≤0 = 不清理, 无水位限制)。 */
    private int eventRetentionDaysOf(String tenantId, String source) {
        return TenantHelper.ignore(() -> {
            ProfileEngineConfig config = engineConfigMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ProfileEngineConfig>()
                    .eq(ProfileEngineConfig::getTenantId, tenantId)
                    .eq(ProfileEngineConfig::getSource, source)
                    .last("LIMIT 1"))
                .stream().findFirst().orElse(null);
            return config == null || config.getEventRetentionDays() == null
                ? defaultEventRetentionDays : config.getEventRetentionDays();
        });
    }

    /**
     * 【条件性 P0】任一源 event_retention_days <= 365 时, 本水位与 rebuild 可达窗口(days<=365)重叠;
     * 一旦放宽/绕过本拦截, deleteRange 后重算会把已归档窗口的会话/日汇总不可逆抹零(归档表无法回填)。
     */
    private void guardRebuildWatermark(String tenantId, String source, Date from) {
        int days = eventRetentionDaysOf(tenantId, source);
        if (days <= 0) {
            return;
        }
        Date watermark = new Date(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(days));
        if (from.before(watermark)) {
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("yyyy-MM-dd");
            throw new ServiceException("重建窗口起点 " + fmt.format(from) + " 早于该源事件保留期水位 "
                + fmt.format(watermark) + "（保留 " + days + " 天）：该窗口事件已出账，重建会把派生表清零且无法恢复，"
                + "请缩小重建窗口或调整该源保留期配置");
        }
    }

    /**
     * R2-5 项10: 访问明细 CSV 导出(默认脱敏; 搜索词始终按 PII 规则打码, 与页面同口径)。
     * 行数上限 5 万, 超限明确报错引导缩窗——报表级导出不做全量事件导出。
     */
    public byte[] exportSessions(AnalyticsSessionQuery query, boolean plain) {
        requireSource(query.getSource());
        escapeLikeKeyword(query);
        Date[] range = resolveRange(query.getDays(), query.getFromDate(), query.getToDate());
        Page<AnalyticsSession> page = new Page<>(1, EXPORT_MAX_ROWS + 1);
        page.setOptimizeCountSql(false);
        IPage<AnalyticsSession> rows = sessionMapper.selectSessionPage(
            page, currentTenant(), query.getSource(), range[0], range[1], query);
        if (rows.getRecords().size() > EXPORT_MAX_ROWS) {
            throw new ServiceException("匹配会话 " + rows.getTotal() + " 条超过导出上限 "
                + EXPORT_MAX_ROWS + "，请缩小时间范围或筛选条件后再导出");
        }
        StringBuilder csv = new StringBuilder("\uFEFF"); // Excel 兼容 BOM
        csv.append("会话ID,访客ID,主体类型,主体ID,新访客,开始时间,最后事件,时长秒,页面浏览,事件数,跳出,")
            .append("进入页,退出页,来源渠道,活动,设备,系统,浏览器,地域,搜索词\r\n");
        for (AnalyticsSession s : rows.getRecords()) {
            csv.append(csvCell(string(s.getSessionId()))).append(',')
                .append(csvCell(plain ? string(s.getVisitorId()) : mask(string(s.getVisitorId())))).append(',')
                .append(csvCell(nullSafe(s.getSubjectType()))).append(',')
                .append(csvCell(plain ? nullSafe(s.getSubjectId()) : mask(nullSafe(s.getSubjectId())))).append(',')
                .append(csvCell("1".equals(s.getIsNewVisitor()) ? "是" : "否")).append(',')
                .append(csvCell(string(s.getStartedAt()))).append(',')
                .append(csvCell(string(s.getLastEventAt()))).append(',')
                .append(csvCell(string(s.getDurationSeconds()))).append(',')
                .append(csvCell(string(s.getPageViews()))).append(',')
                .append(csvCell(string(s.getEventCount()))).append(',')
                .append(csvCell("1".equals(s.getIsBounce()) ? "是" : "否")).append(',')
                .append(csvCell(nullSafe(s.getEntryPage()))).append(',')
                .append(csvCell(nullSafe(s.getExitPage()))).append(',')
                .append(csvCell(nullSafe(s.getSourceChannel()))).append(',')
                .append(csvCell(nullSafe(s.getCampaign()))).append(',')
                .append(csvCell(nullSafe(s.getDeviceType()))).append(',')
                .append(csvCell(nullSafe(s.getOs()))).append(',')
                .append(csvCell(nullSafe(s.getBrowser()))).append(',')
                .append(csvCell(geoOf(s))).append(',')
                .append(csvCell(piiService.maskValueForKey("search_term", s.getSearchTerm()))).append("\r\n");
        }
        byte[] bytes = csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        writeExportAudit(query.getSource(), "分析中心-访问明细导出", rows.getRecords().size(), !plain, bytes);
        return bytes;
    }

    /** R2-5 项10: 自定义分析结果 CSV 导出(聚合值, 无主体级 PII)。 */
    public byte[] exportCustom(AnalyticsCustomBo bo) {
        Map<String, Object> result = custom(bo);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> points = (List<Map<String, Object>>) result.get("points");
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("排名,标签,数值\r\n");
        int rank = 1;
        for (Map<String, Object> point : points) {
            csv.append(rank++).append(',')
                .append(csvCell(String.valueOf(point.get("label")))).append(',')
                .append(csvCell(String.valueOf(point.get("value")))).append("\r\n");
        }
        byte[] bytes = csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        writeExportAudit(bo.getSource(), "分析中心-自定义分析导出", points.size(), true, bytes);
        return bytes;
    }

    /** 导出审计行(复用画像侧 profile_export_log, 合规页可见); 写失败即失败——审计不许静默丢。 */
    private void writeExportAudit(String source, String title, int rowCount, boolean masked, byte[] bytes) {
        ProfileExportLog logRow = new ProfileExportLog();
        logRow.setTenantId(currentTenant());
        logRow.setSource(source);
        // 表列 NOT NULL 且无默认; 分析中心导出不挂分群, 0=全源/非分群哨兵
        logRow.setSegmentId(0L);
        logRow.setSegmentName(title);
        logRow.setRowCount((long) rowCount);
        logRow.setMasked(masked ? "1" : "0");
        logRow.setFileHash(cn.hutool.crypto.digest.DigestUtil.sha256Hex(bytes).substring(0, 16));
        logRow.setExportBy(currentUser());
        logRow.setExportAt(new Date());
        exportLogMapper.insert(logRow);
    }

    private String geoOf(AnalyticsSession s) {
        String geo = java.util.stream.Stream.of(s.getCountry(), s.getProvince(), s.getCity())
            .filter(StringUtils::isNotBlank).collect(java.util.stream.Collectors.joining(" / "));
        return geo.isEmpty() ? "" : geo;
    }

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private String mask(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        if (value.length() <= 4) {
            return value.charAt(0) + "***";
        }
        return value.substring(0, 3) + "***" + value.substring(value.length() - 2);
    }

    private String csvCell(String value) {
        String v = value == null ? "" : value;
        // CSV 公式注入防御(对齐画像侧批11 口径): =/+/-/@/TAB/CR 开头前置单引号
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        if (v.contains(",") || v.contains("\"") || v.contains("\n")) {
            return '"' + v.replace("\"", "\"\"") + '"';
        }
        return v;
    }

    // ---------------------------------------------------------------- 内部工具

    private Map<String, Object> normalizeOverview(Map<String, Object> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (raw == null) {
            raw = Map.of();
        }
        long visits = longValue(raw.get("visits"));
        long pv = longValue(raw.get("pv"));
        long duration = longValue(raw.get("durationSeconds"));
        out.put("pv", pv);
        out.put("uv", longValue(raw.get("uv")));
        out.put("visits", visits);
        out.put("events", longValue(raw.get("events")));
        out.put("newVisitors", longValue(raw.get("newVisitors")));
        out.put("returningVisitors", longValue(raw.get("returningVisitors")));
        out.put("bounces", longValue(raw.get("bounces")));
        out.put("durationSeconds", duration);
        out.put("bounceRate", rate(longValue(raw.get("bounces")), visits));
        out.put("avgDuration", avg(duration, visits));
        out.put("pagesPerVisit", visits == 0 ? BigDecimal.ZERO
            : BigDecimal.valueOf(pv).divide(BigDecimal.valueOf(visits), 2, RoundingMode.HALF_UP));
        return out;
    }

    private String sessionColumn(String dim) {
        return switch (dim) {
            case "channel" -> "source_channel";
            case "device" -> "device_type";
            case "browser" -> "browser";
            case "os" -> "os";
            case "geo" -> "concat_ws(' / ', nullif(country, ''), nullif(province, ''), nullif(city, ''))";
            case "entry" -> "entry_page";
            case "exit" -> "exit_page";
            case "campaign" -> "campaign";
            default -> throw new ServiceException("不支持的分析维度: " + dim);
        };
    }

    private Object metricValue(AnalyticsBreakdownRow row, String metric) {
        return switch (metric) {
            case "pv" -> row.getPv();
            case "uv" -> row.getUv();
            case "visits" -> row.getVisits();
            default -> row.getEvents();
        };
    }

    /** 五审回修: 会话关键词按字面匹配——%/_ 是用户输入的一部分不是通配符(PG LIKE 默认转义符为反斜杠)。 */
    private static void escapeLikeKeyword(AnalyticsSessionQuery query) {
        String kw = query.getKeyword();
        if (StringUtils.isNotBlank(kw)) {
            query.setKeyword(kw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_"));
        }
    }

    private Date[] resolveRange(Integer days, String fromDate, String toDate) {
        if (StringUtils.isNotBlank(fromDate) && StringUtils.isNotBlank(toDate)) {
            Date from;
            Date to;
            try {
                from = Date.from(LocalDate.parse(fromDate).atStartOfDay(ZoneId.systemDefault()).toInstant());
                to = Date.from(LocalDate.parse(toDate).plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant());
            } catch (java.time.format.DateTimeParseException e) {
                // 五审回修: 非法日期不裸 500
                throw new ServiceException("日期格式非法, 应为 YYYY-MM-DD");
            }
            return new Date[]{from, to};
        }
        return new Date[]{startOfDaysAgo(days == null ? 30 : days), startOfTomorrow()};
    }

    private List<Map<String, Object>> distinctPages(List<Map<String, Object>> timeline) {
        Map<String, Map<String, Object>> pages = new LinkedHashMap<>();
        for (Map<String, Object> item : timeline) {
            Object page = item.get("pageUrl");
            if (page == null || StringUtils.isBlank(String.valueOf(page))) {
                continue;
            }
            String key = String.valueOf(page);
            Map<String, Object> pageItem = pages.computeIfAbsent(key, k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("pageUrl", k);
                m.put("title", item.get("title"));
                m.put("views", 0);
                m.put("firstSeen", item.get("occurredTime"));
                m.put("lastSeen", item.get("occurredTime"));
                return m;
            });
            pageItem.put("views", (Integer) pageItem.get("views") + 1);
            pageItem.put("lastSeen", item.get("occurredTime"));
        }
        return new ArrayList<>(pages.values());
    }

    private void validateFunnel(String name, List<Map<String, Object>> steps) {
        if (StringUtils.isBlank(name)) {
            throw new ServiceException("漏斗名称不能为空");
        }
        if (steps == null || steps.size() < 2) {
            throw new ServiceException("漏斗至少需要两个步骤");
        }
        if (steps.size() > 10) {
            throw new ServiceException("漏斗最多十个步骤");
        }
        for (Map<String, Object> step : steps) {
            if (step == null || StringUtils.isBlank(String.valueOf(step.get("eventName")))) {
                throw new ServiceException("每个步骤都必须填写 eventName");
            }
        }
    }

    private int clampWindow(Integer window) {
        return Math.min(Math.max(window == null ? 7 : window, 1), 90);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> parseSteps(String json) {
        if (StringUtils.isBlank(json)) {
            return List.of();
        }
        try {
            Object list = JsonUtils.parseObject(json, List.class);
            return list instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    private Date startOfDaysAgo(int days) {
        // 统一 clamp 1..365: 防止恶意/误传超大 days 逐日循环拖垮数据源
        LocalDate day = LocalDate.now().minusDays(Math.min(Math.max(days, 1), 365) - 1L);
        return Date.from(day.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    private Date startOfTomorrow() {
        return Date.from(LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    /** 迟到事件窗口起点: 落到事件发生的自然日零点(rebuildRecent 拉宽窗口用)。 */
    private Date startOfDay(Date time) {
        return Date.from(time.toInstant().atZone(ZoneId.systemDefault())
            .toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    private List<LocalDate> datesBetween(Date from, Date to) {
        LocalDate start = from.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
        LocalDate end = to.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate day = start; day.isBefore(end); day = day.plusDays(1)) {
            out.add(day);
        }
        return out;
    }

    private Map<String, Object> parse(String json) {
        if (StringUtils.isBlank(json)) {
            return Map.of();
        }
        try {
            Map<String, Object> parsed = JsonUtils.parseMap(json);
            return parsed == null ? Map.of() : parsed;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String firstString(Map<String, Object> map, String... keys) {
        for (String key : keys) {
            Object value = map.get(key);
            if (value != null && StringUtils.isNotBlank(String.valueOf(value))) {
                return String.valueOf(value);
            }
        }
        return null;
    }

    private long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return 0L;
        }
        try {
            return new BigDecimal(String.valueOf(value)).longValue();
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private BigDecimal decimal(Object value) {
        if (value instanceof BigDecimal b) {
            return b;
        }
        if (value instanceof Number n) {
            return BigDecimal.valueOf(n.doubleValue());
        }
        try {
            return new BigDecimal(String.valueOf(value));
        } catch (Exception e) {
            return BigDecimal.ZERO;
        }
    }

    private BigDecimal rate(long part, long total) {
        return percent(part, total);
    }

    /**
     * 小修包件6 纯函数: 首周激活率分母只含已定性者——观察期未满且未激活的(observing)剔除;
     * 全员观察中时返回 null(前端显「—」, 不造 0%); max 兜底防病理边界下率&gt;100%。
     */
    static BigDecimal maturedActivationRate(long activated, long newUsers, long observing) {
        long judged = Math.max(newUsers - observing, activated);
        return judged > 0 ? BigDecimal.valueOf(activated * 100)
            .divide(BigDecimal.valueOf(judged), 2, RoundingMode.HALF_UP) : null;
    }

    private BigDecimal avg(long sum, long count) {
        return count == 0 ? BigDecimal.ZERO
            : BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
    }

    private BigDecimal percent(long part, long total) {
        return total == 0 ? BigDecimal.ZERO
            : BigDecimal.valueOf(part * 100.0 / total).setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal change(double current, double previous) {
        if (previous == 0) {
            // 没有上一周期基线时不能谎报 +100%，返回 null 由前端显示“无对比数据”
            return current == 0 ? BigDecimal.ZERO : null;
        }
        return BigDecimal.valueOf((current - previous) * 100.0 / previous).setScale(2, RoundingMode.HALF_UP);
    }

    private List<List<String>> parseCsv(String csv) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        String text = csv.replace("\r\n", "\n").replace('\r', '\n');
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(ch);
                }
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (ch == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                if (!row.isEmpty() && row.stream().anyMatch(StringUtils::isNotBlank)) {
                    rows.add(row);
                }
                row = new ArrayList<>();
            } else {
                cell.append(ch);
            }
        }
        row.add(cell.toString());
        if (!row.isEmpty() && row.stream().anyMatch(StringUtils::isNotBlank)) {
            rows.add(row);
        }
        return rows;
    }

    private String cell(List<String> line, Map<String, Integer> index, String... keys) {
        for (String key : keys) {
            Integer i = index.get(key);
            if (i != null && i < line.size() && StringUtils.isNotBlank(line.get(i))) {
                return line.get(i).trim();
            }
        }
        return null;
    }

    private String defaultIfBlank(String value, String fallback) {
        return StringUtils.isBlank(value) ? fallback : value;
    }

    private void copyIfPresent(Map<String, Object> map, String value, String key) {
        if (StringUtils.isNotBlank(value)) {
            map.putIfAbsent(key, value);
        }
    }

    private Map<String, Object> parseJsonObject(String raw) {
        if (StringUtils.isBlank(raw)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> parsed = JsonUtils.parseMap(raw);
            return parsed == null ? new LinkedHashMap<>() : new LinkedHashMap<>(parsed);
        } catch (Exception e) {
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("value", raw);
            return fallback;
        }
    }

    /** @return 解析失败返回 null, 由调用方决定拒绝策略 */
    private Date parseTime(String raw) {
        try {
            return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").parse(raw);
        } catch (Exception ignored) {
            try {
                return new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss").parse(raw);
            } catch (Exception e) {
                return null;
            }
        }
    }

    private void requireSource(String source) {
        if (StringUtils.isBlank(source)) {
            throw new ServiceException("source 不能为空");
        }
    }

    private Long currentUser() {
        try {
            return LoginHelper.getUserId();
        } catch (Exception e) {
            return null;
        }
    }

    private String currentTenant() {
        try {
            String tenant = TenantHelper.getTenantId();
            if (StringUtils.isNotBlank(tenant)) {
                return tenant;
            }
        } catch (Exception ignored) {
            // 无租户上下文
        }
        try {
            String tenant = LoginHelper.getTenantId();
            if (StringUtils.isNotBlank(tenant)) {
                return tenant;
            }
        } catch (Exception ignored) {
            // 非登录上下文
        }
        return com.smartdock.profile.engine.ProfileTenantContext.require();
    }
}

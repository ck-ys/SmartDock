package com.smartdock.service.support;

import com.smartdock.aibilling.support.BoostGrantAllocator;
import com.baomidou.lock.annotation.Lock4j;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.smartdock.domain.AiCreditLedger;
import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.aibilling.domain.vo.TankDeductionVo;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiCreditSubscriptionMapper;
import com.smartdock.service.IAiCreditService;
import com.smartdock.shared.module.domain.ModuleEntry;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.dromara.common.tenant.helper.TenantHelper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 积分套餐到期提醒 + 周池/加油包余量预警（AI 缺口批 Q1/Q2，拍板全A，2026-10-14）。
 *
 * <p>与 {@link WalletAlertScheduler} 同班车错峰：钱包 09:00 / 积分 09:10，同一套
 * WalletAlertEvent → outbox(dedupKey 幂等) 通知管道，<b>不建告警状态表</b>——判重全靠
 * businessDedupKey（对账告警同款），键设计即告警频次：</p>
 * <ul>
 *   <li>到期提醒（Q1-1，2026-12-31）：status=1 且剩余 14/7/1 天各一次 → 键
 *       creditSubExpiring:{subId}:{endEpochMs}:{daysLeft}（按天去重，不每日重复）；到/过期 → 键
 *       creditSubExpired:{subId}:{endEpochMs}（同档续费原地顺延会改 end_time，带周期戳后新一期才可再提醒）；</li>
 *   <li>加油包临期（Q4-1，2026-12-31）：未过期、剩余 ≤30 天且批次余额 &gt; 0 → 键
 *       creditBoostExpiring:{tenantId}:{batchId}（每批次一次），与可用余额共用
 *       {@link BoostGrantAllocator} FIFO 分配结果；</li>
 *   <li>周池用完（Q2）：键 creditWeekExhausted:{tenantId}:{weekStart} —— 每周最多一条，
 *       不逐日轰炸；仅 weeklyUsed&gt;0（真用过而非空池）才告（只看有无生效订阅，
 *       不再看 consume_mode——两层并存后二选一已废）；</li>
 *   <li>加油包将罄（Q2）：键 creditTankLow:{tenantId}:{yyyyMM} —— 每月最多一条。
 *       加油包无总量分母，拍板页「&lt;10%」口径落地为绝对阈值 {@link #TANK_LOW_THRESHOLD}
 *       =10 积分（1 积分=1 分钱）。</li>
 * </ul>
 *
 * <p>到期 = 套餐结束（停止套餐积分，续费或开启「自动扣余额」）；额度用尽 = 本周额度 /
 * 加油包用完（等下一周期或用加油包）。两套文案分开，不再说「到期后自动切换钱包」。</p>
 *
 * <p>启动补跑复用钱包侧 shouldCatchUpNow 纯函数（同包）；per-订阅/per-租户异常只记堆栈
 * 不断当日扫描。@Lock4j 与启动补跑同键跨节点互斥。</p>
 *
 * <p><b>平台转向（2026-12-14）</b>：本入口属计费模块——只扫「计费开着」的租户
 * （{@link ModuleGate#openTenantIds}）；调度线程进租户上下文用 {@link TenantHelper#dynamic}。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CreditAlertScheduler {

    /** 告警判重时区(与启动参数 -Duser.timezone=GMT+8 同口径) */
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    /** 到期前提醒窗口上界(天)：14/7/1 天各提醒一次（2026-12-31 Q1-1，替代旧「≤3 天一次」） */
    static final int EXPIRING_WINDOW_DAYS = 14;

    /** 到期前触发提醒的天数档位（命中才发，避免每日重复） */
    private static final Set<Long> EXPIRING_REMINDER_DAYS = Set.of(14L, 7L, 1L);

    /** 加油包将罄绝对阈值(积分)：无总量分母，10% 口径落地取 10 积分 */
    static final long TANK_LOW_THRESHOLD = 10L;

    /** 套餐周池低额度提醒下限（Q10=1：默认 10% 或 1,000 积分取大者） */
    static final long WEEKLY_LOW_FLOOR = 1000L;

    /** 积分套餐管理页(通知跳转) */
    private static final String REF_URL = "/tenant/ai-credit";

    private static final DateTimeFormatter DAY_KEY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter MONTH_KEY = DateTimeFormatter.ofPattern("yyyyMM");
    private static final DateTimeFormatter CN_DATE = DateTimeFormatter.ofPattern("M月d日");
    private static final DateTimeFormatter CN_DATETIME = DateTimeFormatter.ofPattern("M月d日 HH:mm");

    private final AiCreditSubscriptionMapper subscriptionMapper;
    private final IAiCreditService creditService;
    private final WalletAlertService walletAlertService;
    /** 计费批 Q10：余额兜底开关（决定低额度文案：会不会自动扣余额） */
    private final AiBillingResolver billingResolver;
    /** 业务模块闸：只扫「计费开着」的租户（平台转向 §4） */
    private final ModuleGate moduleGate;
    /** 2026-12-31 Q4：加油包批次（到期时间/余额）来源，与可用余额共用同一分配口径 */
    private final AiCreditLedgerMapper ledgerMapper;

    /** 自身代理(@Lazy 破循环依赖)：启动补跑与 09:10 tick 共用同一把 @Lock4j，与钱包侧同配方 */
    @Lazy
    @Autowired(required = false)
    private CreditAlertScheduler self;

    /** 每日 09:10 扫描(与钱包 09:00 错峰)；只扫计费模块开着的租户 */
    @Scheduled(cron = "0 10 9 * * ?")
    @Lock4j(keys = {"'credit-alert-daily-scan'"})
    @ModuleEntry("billing")
    public void scanCreditState() {
        List<String> openTenants;
        try {
            openTenants = moduleGate.openTenantIds(ModuleKeys.BILLING);
        } catch (ModuleGateException e) {
            // 状态读不出来：本轮跳过（fail-soft），不中断主流程
            log.warn("[CreditAlert] 计费模块状态读取失败，跳过本轮(每日定时): {}", e.getMessage());
            return;
        }
        if (openTenants.isEmpty()) {
            log.info("[CreditAlert] 计费模块全关，跳过本轮(每日定时)");
            return;
        }
        scanAll(openTenants, "每日定时");
    }

    /** 启动补跑：已过扫描时刻则补扫一次(键幂等，与当日 tick 重叠不双发)；同样只扫计费开着的租户 */
    @EventListener(ApplicationReadyEvent.class)
    @ModuleEntry("billing")
    public void catchUpOnStartup() {
        if (!WalletAlertScheduler.shouldCatchUpNow(LocalDateTime.now(BEIJING))) {
            return;
        }
        List<String> openTenants;
        try {
            openTenants = moduleGate.openTenantIds(ModuleKeys.BILLING);
        } catch (ModuleGateException e) {
            log.warn("[CreditAlert] 计费模块状态读取失败，跳过本轮(启动补跑): {}", e.getMessage());
            return;
        }
        if (openTenants.isEmpty()) {
            return;
        }
        if (self != null) {
            self.scanNow(openTenants, "启动补跑");
        } else {
            scanAll(openTenants, "启动补跑");
        }
    }

    /** 扫描入口：与 09:10 tick 同键 @Lock4j 互斥 */
    @Lock4j(keys = {"'credit-alert-daily-scan'"})
    public void scanNow(List<String> openTenants, String trigger) {
        scanAll(openTenants, trigger);
    }

    private void scanAll(List<String> openTenants, String trigger) {
        int alerted = alertExpiringSubscriptions(openTenants);
        alerted += alertCreditPools(openTenants);
        alerted += alertExpiringBoosts(openTenants);
        if (alerted > 0) {
            log.info("[CreditAlert] 扫描完成({}), 发送 {} 条积分侧告警", trigger, alerted);
        }
    }

    /**
     * Q1 到期提醒：status=1 且 end_time 在窗口内(剩余 14/7/1 天或已过期未切换)。
     * 订阅成功/续订翻旧行为 status=0，故 status=1 且过期 = 尚无人触发懒切换，照告(兜底)。
     */
    private int alertExpiringSubscriptions(List<String> openTenants) {
        // 窗口上界多留 1 天余量(按日历天判 daysLeft, 时间部分不参与)，覆盖 14 天档
        Date windowEnd = Date.from(LocalDate.now(BEIJING).plusDays(EXPIRING_WINDOW_DAYS + 1)
            .atStartOfDay(BEIJING).toInstant());
        List<AiCreditSubscription> subs = subscriptionMapper.selectList(
            new LambdaQueryWrapper<AiCreditSubscription>()
                .eq(AiCreditSubscription::getStatus, "1")
                .le(AiCreditSubscription::getEndTime, windowEnd));
        int alerted = 0;
        LocalDate today = LocalDate.now(BEIJING);
        for (AiCreditSubscription sub : subs) {
            if (!openTenants.contains(sub.getTenantId())) {
                continue;
            }
            try {
                LocalDate endDate = LocalDate.ofInstant(sub.getEndTime().toInstant(), BEIJING);
                long daysLeft = java.time.temporal.ChronoUnit.DAYS.between(today, endDate);
                String phase = classifyExpiry(daysLeft);
                if (phase == null) {
                    continue;
                }
                // 调度线程无登录态：显式落到订阅所属租户（通知收件人 / 租户名查询同口径）
                TenantHelper.dynamic(sub.getTenantId(), () -> publishExpiryAlert(sub, phase, daysLeft, endDate));
                alerted++;
            } catch (Exception e) {
                log.error("[CreditAlert] 订阅 {} 到期告警处理失败, 跳过继续", sub.getId(), e);
            }
        }
        return alerted;
    }

    /** 纯函数(可测)：剩余天数 → EXPIRING(命中 14/7/1 天档) / EXPIRED(≤0) / null(其余天数不告) */
    static String classifyExpiry(long daysLeft) {
        if (daysLeft <= 0) {
            return "EXPIRED";
        }
        if (EXPIRING_REMINDER_DAYS.contains(daysLeft)) {
            return "EXPIRING";
        }
        return null;
    }

    /**
     * 纯函数(可测)：当前周周期起点 + 7 天 → 下一次额度恢复时间文案（Asia/Shanghai）。
     * 周池按订阅开始时刻滚动 7 天切周期，恢复时刻与 {@code weekStart} 同刻下一周。
     */
    static String weeklyRecoveryText(Date weekStart) {
        if (weekStart == null) {
            return "下一个 7 天周期";
        }
        Date next = Date.from(weekStart.toInstant().plus(7, ChronoUnit.DAYS));
        return LocalDateTime.ofInstant(next.toInstant(), BEIJING).format(CN_DATETIME);
    }

    /** 纯函数(可测)：周池低额度提醒线 = max(周上限 10%, 1,000 积分)（Q10=1 默认值） */
    static long weeklyLowLine(long weeklyCap) {
        return Math.max(WEEKLY_LOW_FLOOR, Math.max(0, weeklyCap) / 10);
    }

    /** 纯函数(可测)：到期提醒的去重周期戳（end_time 毫秒；同档续费原地顺延会改 end_time，新一期才可再提醒） */
    static long expiryCycleStamp(Date endTime) {
        return endTime == null ? 0L : endTime.getTime();
    }

    /** 纯函数(可测)：即将到期提醒键（含周期戳，防止同档续费后旧键永久占位） */
    static String expiringDedupKey(Long subId, Date endTime, long daysLeft) {
        return "creditSubExpiring:" + subId + ":" + expiryCycleStamp(endTime) + ":" + daysLeft;
    }

    /** 纯函数(可测)：今日/已到期提醒键（含周期戳，防止同档续费后旧键永久占位） */
    static String expiredDedupKey(Long subId, Date endTime) {
        return "creditSubExpired:" + subId + ":" + expiryCycleStamp(endTime);
    }

    private void publishExpiryAlert(AiCreditSubscription sub, String phase, long daysLeft, LocalDate endDate) {
        String endCn = endDate.format(CN_DATE);
        String title;
        String content;
        String dedupKey;
        if ("EXPIRING".equals(phase)) {
            title = "AI 套餐即将到期";
            content = "您订阅的「" + sub.getPlanName() + "」套餐将于 " + endCn + "（" + daysLeft
                + " 天后）到期。到期即停止套餐积分，如需继续使用请续费，或自行开启「自动扣余额」。";
            dedupKey = expiringDedupKey(sub.getId(), sub.getEndTime(), daysLeft);
        } else if (daysLeft == 0) {
            title = "AI 套餐今日到期";
            content = "「" + sub.getPlanName() + "」套餐今日（" + endCn
                + "）到期。到期即停止套餐积分，如需继续使用请续费，或自行开启「自动扣余额」。";
            dedupKey = expiredDedupKey(sub.getId(), sub.getEndTime());
        } else {
            title = "AI 套餐已到期";
            content = "「" + sub.getPlanName() + "」套餐已于 " + endCn
                + " 到期，已停止套餐积分。如需继续使用请续费，或自行开启「自动扣余额」。";
            dedupKey = expiredDedupKey(sub.getId(), sub.getEndTime());
        }
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("subscriptionId", sub.getId());
        extra.put("planCode", sub.getPlanCode());
        extra.put("planName", sub.getPlanName());
        extra.put("endTime", sub.getEndTime());
        extra.put("daysLeft", daysLeft);
        walletAlertService.publishCreditAlert(sub.getTenantId(), "CREDIT_SUBSCRIPTION_EXPIRING",
            title, content, REF_URL, extra, dedupKey);
    }

    /**
     * Q2/Q10 周池/加油包余量预警：只扫活跃订阅租户。
     *
     * <p>计费批 Q10=1 起不再看 {@code consume_mode}（旧二选一已废，只看有没有生效订阅），
     * 并按余额兜底开关分文案：开关关 = 用完后暂停、不动余额；开关开 = 自动扣余额。
     * 四类告警：周池低额度（提前预警）/ 周池用完 / 加油包将罄 / 两层都空（即将停用）。</p>
     */
    private int alertCreditPools(List<String> openTenants) {
        Date now = new Date();
        List<AiCreditSubscription> active = subscriptionMapper.selectList(
            new LambdaQueryWrapper<AiCreditSubscription>()
                .eq(AiCreditSubscription::getStatus, "1")
                .gt(AiCreditSubscription::getEndTime, now));
        int alerted = 0;
        for (AiCreditSubscription sub : active) {
            String tenantId = sub.getTenantId();
            if (!openTenants.contains(tenantId)) {
                continue;
            }
            try {
                // 调度线程无登录态：显式落到租户上下文（ledger 现算 / 收件人解析同口径）
                Integer count = TenantHelper.dynamic(tenantId, () -> collectPoolAlert(tenantId));
                alerted += count == null ? 0 : count;
            } catch (Exception e) {
                // per-tenant 兜底：summary 走 ledger 现算，单租户失败(如库抖动)不拦其余租户
                log.error("[CreditAlert] 租户 {} 积分余量告警处理失败, 跳过继续", tenantId, e);
            }
        }
        return alerted;
    }

    /**
     * 单租户的周池/加油包余量判定与告警（在租户上下文里执行；每租户最多一条）。
     *
     * @return 本次发出的告警条数
     */
    private int collectPoolAlert(String tenantId) {
        IAiCreditService.CreditSummary s = creditService.summary(tenantId);
        if (s == null || !s.subscribed()) {
            return 0;
        }
        int alerted = 0;
        boolean fallback = billingResolver.walletFallbackEnabled(tenantId);
        String weekKey = LocalDate.ofInstant(s.weekStart().toInstant(), BEIJING).format(DAY_KEY);
        String recovery = weeklyRecoveryText(s.weekStart());
        String afterUse = fallback
            ? "用完后会自动扣钱包余额（自动扣余额已开启）。"
            : "用完后将暂停调用，不会自动扣余额（自动扣余额未开启）。";
        // 周池低额度（Q10）：余量 >0 且 ≤ max(10%, 1,000) —— 提前预警，每周一条
        long lowLine = weeklyLowLine(s.weeklyCap());
        if (s.weeklyRemaining() > 0 && s.weeklyRemaining() <= lowLine) {
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("weeklyRemaining", s.weeklyRemaining());
            extra.put("weeklyCap", s.weeklyCap());
            extra.put("threshold", lowLine);
            extra.put("walletFallback", fallback);
            walletAlertService.publishCreditAlert(tenantId, "CREDIT_WEEK_LOW",
                "AI 本周套餐额度快用完了",
                "本周套餐额度还剩 " + s.weeklyRemaining() + " / 上限 " + s.weeklyCap() + " 积分（低于 "
                    + lowLine + " 即提醒），" + afterUse,
                REF_URL, extra, "creditWeekLow:" + tenantId + ":" + weekKey);
            alerted++;
        }
        // 周池用完：真用过(weeklyUsed>0)且余 0 —— 每周一告(键含 weekStart)，文案与「到期」区分
        if (s.weeklyRemaining() <= 0 && s.weeklyUsed() > 0) {
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("weeklyUsed", s.weeklyUsed());
            extra.put("weeklyCap", s.weeklyCap());
            extra.put("tankBalance", s.tankBalance());
            extra.put("weeklyRecoveryAt", s.weekStart() == null ? null : weeklyRecoveryText(s.weekStart()));
            extra.put("walletFallback", fallback);
            walletAlertService.publishCreditAlert(tenantId, "CREDIT_WEEK_EXHAUSTED",
                "AI 本周套餐额度已用尽",
                "本周额度用尽，将于 " + recovery + " 恢复（从订阅开始时刻起算，每 7 天一个周期；已用 "
                    + s.weeklyUsed() + " / 上限 " + s.weeklyCap()
                    + " 积分）；加油包余额不受窗口限制仍可继续使用。" + afterUse,
                REF_URL, extra, "creditWeekExhausted:" + tenantId + ":" + weekKey);
            alerted++;
        }
        // 加油包将罄：0 < 余额 < 阈值 —— 每月一告(键含月份)
        if (s.tankBalance() > 0 && s.tankBalance() < TANK_LOW_THRESHOLD) {
            String monthKey = LocalDate.now(BEIJING).format(MONTH_KEY);
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("tankBalance", s.tankBalance());
            extra.put("threshold", TANK_LOW_THRESHOLD);
            extra.put("walletFallback", fallback);
            walletAlertService.publishCreditAlert(tenantId, "CREDIT_TANK_LOW",
                "AI 加油包余额将罄",
                "加油包余额仅剩 " + s.tankBalance()
                    + " 积分（每笔加油包自发放起 12 个月有效，过期未用将失效），" + afterUse
                    + "请及时补充加油包。",
                REF_URL, extra, "creditTankLow:" + tenantId + ":" + monthKey);
            alerted++;
        }
        // 两层都空（Q10）：即将停用——每周一条
        if (s.weeklyRemaining() <= 0 && s.tankBalance() <= 0) {
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("weeklyCap", s.weeklyCap());
            extra.put("walletFallback", fallback);
            walletAlertService.publishCreditAlert(tenantId, "CREDIT_BOTH_ZERO",
                "AI 本周额度与加油包均已用尽",
                "本周套餐额度与加油包都已用完。" + (fallback
                    ? "自动扣余额已开启：接下来的对话会扣钱包余额，余额不足时会暂停。"
                    : "自动扣余额未开启：接下来的对话会被拦截。请补充加油包 / 续订套餐，或到账户页开启自动扣余额。"),
                REF_URL, extra, "creditBothZero:" + tenantId + ":" + weekKey);
            alerted++;
        }
        return alerted;
    }

    /**
     * 2026-12-31 定价优化 Q4：加油包临期 30 天提醒（按租户扫描，独立于是否有生效订阅）。
     * 批次余额按 {@link BoostGrantAllocator} FIFO 分配计算，剩余 ≤30 天且未过期且余额 &gt; 0 时
     * 每批次提醒一次（键 creditBoostExpiring:{tenantId}:{batchId}）。
     */
    private int alertExpiringBoosts(List<String> openTenants) {
        if (openTenants == null || openTenants.isEmpty()) {
            return 0;
        }
        int alerted = 0;
        Date now = new Date();
        for (String tenantId : openTenants) {
            try {
                Integer count = TenantHelper.dynamic(tenantId, () -> collectExpiringBoostAlerts(tenantId, now));
                alerted += count == null ? 0 : count;
            } catch (Exception e) {
                log.error("[CreditAlert] 租户 {} 加油包过期提醒处理失败, 跳过继续", tenantId, e);
            }
        }
        return alerted;
    }

    private int collectExpiringBoostAlerts(String tenantId, Date now) {
        List<AiCreditLedger> grants = ledgerMapper.selectBoostGrants(tenantId);
        if (grants == null || grants.isEmpty()) {
            return 0;
        }
        List<TankDeductionVo> deductions = ledgerMapper.selectTankDeductions(tenantId);
        BoostGrantAllocator.Available available = BoostGrantAllocator.replay(
            BoostGrantAllocator.grantsFrom(grants),
            BoostGrantAllocator.deductionsFrom(deductions), now);
        int alerted = 0;
        for (BoostGrantAllocator.BatchState batch : available.expiringBatches()) {
            if (batch.expiresAt() == null) {
                continue;
            }
            String expireCn = LocalDate.ofInstant(batch.expiresAt().toInstant(), BEIJING).format(CN_DATE);
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("batchId", batch.batchId());
            extra.put("remaining", batch.remaining());
            extra.put("expiresAt", batch.expiresAt());
            walletAlertService.publishCreditAlert(tenantId, "CREDIT_BOOST_EXPIRING",
                "AI 加油包即将过期",
                "您有一笔加油包积分将于 " + expireCn + " 到期（剩余 " + batch.remaining()
                    + " 积分）。加油包自发放起 12 个月有效，过期未用将失效；无生效套餐期间加油包会冻结，续费后恢复未过期部分。",
                REF_URL, extra, "creditBoostExpiring:" + tenantId + ":" + batch.batchId());
            alerted++;
        }
        return alerted;
    }
}

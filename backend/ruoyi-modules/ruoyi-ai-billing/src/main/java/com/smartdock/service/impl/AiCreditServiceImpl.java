package com.smartdock.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.ConfigService;
import org.dromara.common.tenant.helper.TenantHelper;
import com.smartdock.aibilling.domain.vo.PlanProfitVo;
import com.smartdock.aibilling.domain.vo.ProviderPricingVo;
import com.smartdock.aibilling.service.PricingConfigStore;
import com.smartdock.aibilling.support.AiCreditPricing;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiCreditLedger;
import com.smartdock.domain.AiCreditPlan;
import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.domain.AiModelPrice;
import com.smartdock.domain.bo.AiCreditPlanBo;
import com.smartdock.aibilling.domain.vo.TankDeductionVo;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiCreditPlanMapper;
import com.smartdock.mapper.AiCreditSubscriptionMapper;
import com.smartdock.mapper.TenantBillingModeMapper;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.aibilling.support.BoostGrantAllocator;
import com.smartdock.service.support.TenantWalletService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * AI 积分套餐服务实现（五需求批 R5）。表均为跨租户管理表（@InterceptorIgnore），
 * 全部谓词显式 tenantId；本实现自身也不依赖登录上下文（反应式线程可调）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiCreditServiceImpl implements IAiCreditService {

    private final AiCreditPlanMapper planMapper;
    private final AiCreditSubscriptionMapper subscriptionMapper;
    private final AiCreditLedgerMapper ledgerMapper;
    private final TenantBillingModeMapper billingModeMapper;
    /** 业务批8 Q2：模型积分倍率表数据源 */
    private final AiConfigMapper aiConfigMapper;
    /** 业务批8 Q4：订阅/加油包从租户钱包扣款（同事务条件扣减，余额不足人话 409） */
    private final TenantWalletService tenantWalletService;
    /** 额度三级管控批（Q13=1 + Q22=1）：倍率表要按官方价现算——价目行查询走这个服务 */
    private final IAiModelPriceService priceService;
    /** 额度三级管控批（Q22=1）：平台加价系数存 sys_config（键见 PLATFORM_FACTOR_KEY） */
    private final ConfigService configService;
    /** 2026-12-30 定价中心 Q3/Q4：套餐双利润与保底护栏（默认 K / 最低生效倍率） */
    private final PricingConfigStore pricingConfigStore;

    /** Q22=1：平台加价系数键——扣分 = 一轮成本 × 100 × 平台系数 × 手工系数；缺省 1.0 */
    public static final String PLATFORM_FACTOR_KEY = "ai.credit.platform-factor";

    /** 2026-12-30 深审：升档剩余价值按周期折算，一周毫秒数 */
    private static final long WEEK_MS = 7L * 24 * 3600 * 1000;

    /** 2026-12-31 定价优化 Q4：加油包自发放起有效期（月） */
    static final int BOOST_VALID_MONTHS = 12;

    /** 加油包有效期按北京时间墙上时间顺延（与全站 GMT+8 口径一致，不随后端启动参数漂移） */
    private static final ZoneId BOOST_ZONE = ZoneId.of("Asia/Shanghai");

    /**
     * 2026-12-31 Q4：加油包到期时间 = 发放时刻 + 12 个月（Asia/Shanghai 日历月）。
     * 纯函数便于单测；发放时与 BOOST 账本行 create_time 用同一时刻计算。
     */
    static Date boostExpiresAt(Date grantedAt) {
        if (grantedAt == null) {
            return null;
        }
        return Date.from(grantedAt.toInstant().atZone(BOOST_ZONE)
            .plusMonths(BOOST_VALID_MONTHS).toInstant());
    }

    /** 套餐周期周数（存量缺失按旧套餐默认 12 周） */
    private static int planWeeksOf(AiCreditPlan plan) {
        return plan != null && plan.getDurationWeeks() != null && plan.getDurationWeeks() > 0
            ? plan.getDurationWeeks() : 12;
    }

    /** 两层账本批 Q14=1：余额兜底平台级总闸（默认开；false/0/off=全平台强制关） */
    public static final String WALLET_FALLBACK_GLOBAL_KEY = "ai.billing.wallet-fallback-global-enabled";

    @Override
    public List<AiCreditPlan> plans() {
        return TenantHelper.ignore(() -> planMapper.selectList(
            new LambdaQueryWrapper<AiCreditPlan>()
                .eq(AiCreditPlan::getEnabled, "1")
                .orderByAsc(AiCreditPlan::getId)));
    }

    @Override
    public List<AiCreditPlan> plansAll() {
        return TenantHelper.ignore(() -> planMapper.selectList(
            new LambdaQueryWrapper<AiCreditPlan>()
                .orderByAsc(AiCreditPlan::getId)));
    }

    @Override
    public AiCreditPlan planById(Long planId) {
        if (planId == null) {
            return null;
        }
        return TenantHelper.ignore(() -> planMapper.selectById(planId));
    }

    @Override
    public Optional<AiCreditSubscription> activeSubscription(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return Optional.empty();
        }
        return TenantHelper.ignore(() -> {
            AiCreditSubscription sub = subscriptionMapper.selectOne(
                new LambdaQueryWrapper<AiCreditSubscription>()
                    .eq(AiCreditSubscription::getTenantId, tenantId)
                    .eq(AiCreditSubscription::getStatus, "1")
                    .gt(AiCreditSubscription::getEndTime, new Date())
                    .orderByDesc(AiCreditSubscription::getId)
                    .last("LIMIT 1"));
            return Optional.ofNullable(sub);
        });
    }

    @Override
    public CreditSummary summary(String tenantId) {
        Optional<AiCreditSubscription> subOpt = activeSubscription(tenantId);
        // 业务批8 Q3：流水汇总条数据源——本周/本月消耗（DEDUCT 周池+加油包合计），
        // 未订阅也给值（订阅到期后的历史消耗仍要对账），与三本账同源现算
        // 两层账本批（Q6=1）：周池按「订阅开始时刻起算的滚动 7 天」切周期，
        // 不再按自然周（周一 0 点）——新订阅从周三开始就周三换池，避免首周被截短。
        Date weekStart = subOpt.map(s -> weekStartOf(s.getStartTime())).orElseGet(AiCreditServiceImpl::weekStart);
        Map<String, Object> weekSum = ledgerMapper.sumDeductSince(tenantId, weekStart);
        Map<String, Object> monthSum = ledgerMapper.sumDeductSince(tenantId, monthStart());
        long weekSpent = toLong(weekSum.get("weekly")) + toLong(weekSum.get("tank"));
        long monthSpent = toLong(monthSum.get("weekly")) + toLong(monthSum.get("tank"));
        if (subOpt.isEmpty()) {
            return new CreditSummary(false, null, null, null, 0, 0, 0, 0, 5, 0, weekStart, null,
                weekSpent, monthSpent, 0, 0);
        }
        AiCreditSubscription sub = subOpt.get();
        AiCreditPlan plan = TenantHelper.ignore(() -> planMapper.selectById(sub.getPlanId()));
        long weeklyCap = plan == null || plan.getWeeklyCredits() == null ? 0 : plan.getWeeklyCredits();
        int windowHours = plan == null || plan.getWindowHours() == null || plan.getWindowHours() <= 0
            ? 5 : plan.getWindowHours();
        long windowCap = plan == null || plan.getWindowCredits() == null ? 0 : plan.getWindowCredits();
        Map<String, Object> winSum = ledgerMapper.sumDeductSince(tenantId, windowStart(windowHours));
        long tankBalance = tankBalance(tenantId);
        // 业务反馈批1015b Q12：整周期总额口径——总量=显式 total_credits ?? 每周×周数；
        // 期内已用=订阅起算以来周池类消耗（加油包是独立池不掺和）。先软后硬：仅展示+预警
        int weeks = plan == null || plan.getDurationWeeks() == null || plan.getDurationWeeks() <= 0
            ? 12 : plan.getDurationWeeks();
        long baseQuota = plan != null && plan.getTotalCredits() != null && plan.getTotalCredits() > 0
            ? plan.getTotalCredits() : weeklyCap * weeks;
        // 2026-12-30 深审 P2-2：同档续费原地顺延后 end_time 跨多期，整周期总量应乘以期数，
        // 否则 termUsed 从最初 start_time 累计会提前超过一期总量，客户页误显示耗尽。
        long termCount = 1L;
        if (sub.getStartTime() != null && sub.getEndTime() != null) {
            long span = sub.getEndTime().getTime() - sub.getStartTime().getTime();
            termCount = Math.max(1L, Math.round(span / (double) (weeks * WEEK_MS)));
        }
        long totalQuota = baseQuota * termCount;
        long termUsed = toLong(ledgerMapper.sumDeductSince(tenantId, sub.getStartTime()).get("weekly"));
        return new CreditSummary(true, sub.getPlanCode(), sub.getPlanName(), sub.getEndTime(),
            toLong(weekSum.get("weekly")), weeklyCap,
            toLong(winSum.get("weekly")), windowCap, windowHours, tankBalance, weekStart,
            toDate(winSum.get("oldest")),
            weekSpent, monthSpent, totalQuota, termUsed);
    }

    @Override
    public GateResult preGate(String tenantId, long estimateCredits) {
        CreditSummary s = summary(tenantId);
        if (!s.subscribed()) {
            return GateResult.pass();
        }
        long weeklyRemaining = s.weeklyRemaining();
        long windowRoom = Math.max(0, s.windowCap() - s.windowUsed());
        boolean weeklyUsable = weeklyRemaining > 0 && windowRoom > 0;
        if (!weeklyUsable && s.tankBalance() >= estimateCredits) {
            return GateResult.pass();
        }
        if (!weeklyUsable && s.tankBalance() < estimateCredits) {
            if (weeklyRemaining <= 0) {
                // 两层账本批（Q6=1）：周期从订阅开始时刻滚动 7 天，恢复时长按当前周期起点算
                Date nextCycle = Date.from(s.weekStart().toInstant().plus(7, java.time.temporal.ChronoUnit.DAYS));
                long days = Math.max(1, Duration.between(LocalDateTime.now(),
                    LocalDateTime.ofInstant(nextCycle.toInstant(), ZoneId.systemDefault())).toDays() + 1);
                return new GateResult(true, "本周期积分已用完（" + s.weeklyCap() + " 积分/周，约 "
                    + days + " 天后恢复）。三个立即可用的出口：购买加油包、开启「自动扣余额」（开启后才扣钱包），"
                    + "或联系管理员充值。");
            }
            // 三审回修（dspro P1-2）：恢复时长=窗口内最早一笔扣减老化出窗的时刻——
            // 原 minutesIntoWindow(now-windowStart) 恒等 windowHours*60，话术永远"约 5 分"
            long mins = Math.max(1, s.windowHours() * 60 - minutesSince(s.windowOldestAt()));
            String recover = mins >= 60
                ? "约 " + (mins / 60) + " 小时 " + (mins % 60) + " 分后自动恢复"
                : "约 " + mins + " 分后自动恢复";
            return new GateResult(true, "连续使用达到 " + s.windowHours() + " 小时窗口上限（"
                + s.windowCap() + " 积分），" + recover + "；购买加油包可立即继续（加油包不受窗口限制）。");
        }
        return GateResult.pass();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deduct(String tenantId, long credits, String scene, String idempotencyKey, Long operatorId) {
        deductTwoLayer(tenantId, credits, scene, idempotencyKey, operatorId, null, null, null, null, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deduct(String tenantId, long credits, String scene, String idempotencyKey, Long operatorId,
                       String modelName, BigDecimal multiplier, BigDecimal unitPrice) {
        deductTwoLayer(tenantId, credits, scene, idempotencyKey, operatorId, modelName, multiplier, unitPrice, null, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public CreditDeduction deductTwoLayer(String tenantId, long credits, String scene, String idempotencyKey,
                                          Long operatorId, String modelName, BigDecimal multiplier,
                                          BigDecimal unitPrice, String requestId, Long automationRunId) {
        if (credits <= 0 || tenantId == null) {
            return CreditDeduction.none(0);
        }
        // 两层账本批 dspro P1-1：同租户结算串行化——余量读取与 DEDUCT 插入是
        // check-then-act，并发窗口会各自全额扣成功（账本随后显示已超上限）
        ledgerMapper.lockTenantCredit(tenantId);
        CreditSummary s = summary(tenantId);
        if (!s.subscribed()) {
            // 六审回修（dspro P0-1/k3 P1-2）：闸时订阅、落账时已失效/被退订——usage 单据按
            // credits 口径照记（钱包不动账），本笔两不扣。留 WARN 供对账巡检（登记权衡：
            // 不追补扣钱包，避免同笔双路径计费）
            log.warn("[AiCredit] 落账时订阅已失效, 预付层不扣: tenant={} credits={} key={}",
                tenantId, credits, idempotencyKey);
            return CreditDeduction.none(credits);
        }
        long weeklyRoom = Math.min(s.weeklyRemaining(), Math.max(0, s.windowCap() - s.windowUsed()));
        long fromWeekly = Math.min(credits, Math.max(0, weeklyRoom));
        long fromTank = Math.min(credits - fromWeekly, s.tankBalance());
        AiCreditLedger row = new AiCreditLedger();
        row.setId(IdWorker.getId());
        row.setTenantId(tenantId);
        row.setBizType("DEDUCT");
        row.setCredits((int) (fromWeekly + fromTank));
        row.setWeeklyCredits((int) fromWeekly);
        row.setTankCredits((int) fromTank);
        row.setScene(scene);
        // 六审回修（dspro P1-1/k3 P1-1）：余量不足被夹逼时差额此前静默免单——remark 留缺口
        // 供管理页/对账巡检（无行锁权衡下并发窗口也会放大缺口，至少可见）
        long gap = Math.max(0, credits - fromWeekly - fromTank);
        if (gap > 0) {
            row.setRemark("缺口 " + gap + " 积分（请求 " + credits + "，余量仅 "
                + (fromWeekly + fromTank) + "）");
            log.warn("[AiCredit] 积分余量不足部分扣减: tenant={} 请求={} 实扣={} key={}",
                tenantId, credits, fromWeekly + fromTank, idempotencyKey);
        }
        row.setIdempotencyKey(idempotencyKey);
        // 业务批8 Q6（dspro P1-1 回修）：消耗人落 create_by——双视角流水三件套的数据源；
        // 自定义 @Insert 不吃 MP 自动填充，列清单与实体必须显式带（operatorId 由计费
        // 装饰器从会话用户传入；侧车/无登录上下文时为 null，展示「--」）
        row.setCreateBy(operatorId);
        // 三审回修（dspro P2-3）：DEDUCT 行时间显式取 App 时钟与窗口/周界判定同源——
        // 原 DB 默认时钟与 JVM 实测差 ~39s，JVM/DB 时区漂移时窗口会被拉长/平移
        row.setCreateTime(new Date());
        // 额度三级管控批（Q17=1）：快照三列——结算这一刻的模型 / 倍率 / 一轮成本。
        // 改倍率后旧流水这三个数不变（板上验收：两笔都能解释）；历史行为 NULL，不追填
        row.setModelName(modelName);
        row.setCreditMultiplier(multiplier);
        row.setUnitPrice(unitPrice);
        // 两层账本批：同一轮若再扣钱包，两本账用同一个 request_id（历史行 NULL）
        row.setRequestId(requestId);
        // 自动化预算/导出：同一轮自动化多次模型调用共享 run_id（非自动化 NULL）
        row.setAutomationRunId(automationRunId);
        // 六审回修（dspro P0-1 方案A）：本方法已并入 usage 落账同一事务（经 AiBillingService
        // recordTransactionalCredits 调入），插入改 ON CONFLICT 消化重放——同事务内再
        // catch(DuplicateKeyException) 会把 PG 事务置 aborted 连累 usage 一起回滚
        int inserted = TenantHelper.ignore(() -> ledgerMapper.insertIgnoreIdem(row));
        if (inserted == 0) {
            log.info("[AiCredit] 幂等键重放跳过(ON CONFLICT 吸收): key={}", idempotencyKey);
            return new CreditDeduction(0, 0, 0, true);
        }
        return new CreditDeduction(fromWeekly, fromTank, gap, false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiCreditSubscription subscribe(String tenantId, String planCode, Long operatorId, boolean grant) {
        // 同租户订阅/升配/结算共用一把锁（2026-12-13 多审 P1 回修）：订阅也是
        // 「翻旧 active → 插新 → 扣款」的 check-then-act，不拿锁会与 changePlan 交错，
        // 出现两份套餐都付钱、后提交者把对方刚生效的套餐翻掉。
        ledgerMapper.lockTenantCredit(tenantId);
        AiCreditPlan plan = requirePlan(planCode, "SUBSCRIBE");
        int weeks = plan.getDurationWeeks() == null || plan.getDurationWeeks() <= 0 ? 12 : plan.getDurationWeeks();
        Date now = new Date();
        // 2026-12-30 定价中心 Q5：同档续费原地顺延——不翻旧行、不插新行，保留 start_time（周池起算日不变），
        // end_time = max(now, 当前到期日) + 周期。
        Optional<AiCreditSubscription> currentOpt = activeSubscription(tenantId);
        if (currentOpt.isPresent() && plan.getPlanCode().equals(currentOpt.get().getPlanCode())) {
            AiCreditSubscription current = currentOpt.get();
            Date base = current.getEndTime() != null && current.getEndTime().after(now) ? current.getEndTime() : now;
            Date newEnd = Date.from(base.toInstant().atZone(ZoneId.systemDefault())
                .toLocalDateTime().plusWeeks(weeks).atZone(ZoneId.systemDefault()).toInstant());
            TenantHelper.ignore(() -> subscriptionMapper.update(null,
                new LambdaUpdateWrapper<AiCreditSubscription>()
                    .eq(AiCreditSubscription::getId, current.getId())
                    .eq(AiCreditSubscription::getTenantId, tenantId)
                    .set(AiCreditSubscription::getPlanId, plan.getId())
                    .set(AiCreditSubscription::getPlanName, plan.getPlanName())
                    .set(AiCreditSubscription::getEndTime, newEnd)));
            current.setPlanId(plan.getId());
            current.setPlanName(plan.getPlanName());
            current.setEndTime(newEnd);
            // P0 回修（2026-12-30 预审）：续费钱包扣款幂等 bizId 不能用订阅行 ID——首次订阅已用它
            // 生成过幂等键，沿用会命中旧流水跳过扣款。先落续费账本行，再用本次账本行 ID 作为 bizId。
            Long renewalLedgerId = ledgerRow(tenantId, "SUBSCRIBE", 0, "续费顺延 " + plan.getPlanName()
                + "（" + plan.getWeeklyCredits() + " 积分/周 × " + weeks + " 周，到期 "
                + new java.text.SimpleDateFormat("yyyy-MM-dd").format(newEnd) + "）"
                + (grant ? "【赠送续费】" : "【已扣钱包 " + plan.getPriceYuan().stripTrailingZeros().toPlainString() + " 元】"), operatorId);
            if (grant) {
                log.info("[AiCredit] 赠送续费顺延(不扣钱包): tenant={} plan={} operator={}", tenantId, planCode, operatorId);
            } else {
                chargeWallet(tenantId, plan, "AI_CREDIT_SUBSCRIBE", renewalLedgerId, "续费 " + plan.getPlanName());
            }
            return current;
        }
        // 2026-12-30 深审 P2-3：已有生效套餐时不能「购买」其他档——旧实现会立刻翻掉当前订阅、
        // 按全价从今天重开周期，把剩余未用时长直接作废。同档续费走上面的顺延，升档走 changePlan。
        if (currentOpt.isPresent()) {
            throw new ServiceException("当前已有生效套餐，不能直接改买其他套餐（剩余时长会作废）："
                + "同档续费请选当前套餐，升级请走升档补差价；到期后再切换。", 409);
        }
        // 三审回修（m3 P0/dspro P1-1/glm53 P2 三席合议）：旧 active 行批量翻 0（UPDATE 而非
        // selectOne+updateById——双 active 残留时 selectOne 抛 TooManyResults 使订阅永久 500）；
        // 并发第二条由部分唯一索引 uk_credit_sub_active 兜底撞键，翻友好话术
        TenantHelper.ignore(() -> subscriptionMapper.update(null,
            new LambdaUpdateWrapper<AiCreditSubscription>()
                .eq(AiCreditSubscription::getTenantId, tenantId)
                .eq(AiCreditSubscription::getStatus, "1")
                .set(AiCreditSubscription::getStatus, "0")));
        AiCreditSubscription sub = new AiCreditSubscription();
        sub.setId(IdWorker.getId());
        sub.setTenantId(tenantId);
        sub.setPlanId(plan.getId());
        sub.setPlanCode(plan.getPlanCode());
        sub.setPlanName(plan.getPlanName());
        sub.setStartTime(now);
        sub.setEndTime(Date.from(now.toInstant().atZone(ZoneId.systemDefault())
            .toLocalDateTime().plusWeeks(weeks).atZone(ZoneId.systemDefault()).toInstant()));
        sub.setStatus("1");
        sub.setCreateBy(operatorId);
        sub.setCreateTime(now);
        try {
            TenantHelper.ignore(() -> subscriptionMapper.insert(sub));
        } catch (org.springframework.dao.DuplicateKeyException e) {
            log.warn("[AiCredit] 并发订阅撞唯一索引(另一订阅刚生效): tenant={} plan={}", tenantId, planCode);
            throw new ServiceException("已有订阅刚刚生效（可能是其他管理员同时操作），请刷新后查看当前订阅。", 409);
        }
        // 业务批8 Q7 丁：先切积分开关再扣款（m3 P1-3 回修）——续订与到期回写并发时，
        // 若扣款后才 upsert，中间窗口装饰器可能读到 WALLET 走钱包路径扣钱；同事务内
        // 顺序对调后任一并发时刻读到的开关都与最终态一致，扣款失败整体回滚无副作用
        // 两层账本批（2026-12-11）：<b>删除</b> upsertMode(CREDIT)——订阅只增加预付层，
        // 不再把租户锁进「积分/钱包二选一」；钱包兜底由 wallet_fallback_enabled 单独控制
        // 业务批8 Q4：订阅从租户钱包扣款（grant=true 赠送开通不扣，仅超管可用——Controller 侧拦）
        if (grant) {
            log.info("[AiCredit] 赠送开通(不扣钱包): tenant={} plan={} operator={}", tenantId, planCode, operatorId);
        } else {
            chargeWallet(tenantId, plan, "AI_CREDIT_SUBSCRIBE", sub.getId(), "订阅 " + plan.getPlanName());
        }
        ledgerRow(tenantId, "SUBSCRIBE", 0, "订阅 " + plan.getPlanName()
            + "（" + plan.getWeeklyCredits() + " 积分/周 × " + weeks + " 周）"
            + (grant ? "【赠送开通】" : "【已扣钱包 " + plan.getPriceYuan().stripTrailingZeros().toPlainString() + " 元】"), operatorId);
        return sub;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiCreditSubscription changePlan(String tenantId, String newPlanCode, Long operatorId, boolean grant) {
        // 同租户升配串行化：读当前订阅 → 翻旧 → 插新 → 扣差价是 check-then-act，
        // 两个管理员并发升级会各扣一次差价、后提交者覆盖前者。与结算共用同一把租户锁。
        ledgerMapper.lockTenantCredit(tenantId);
        AiCreditSubscription current = activeSubscription(tenantId)
            .orElseThrow(() -> new ServiceException("当前没有生效的套餐，请先订阅；降配/新购请走订阅入口。", 409));
        AiCreditPlan newPlan = requirePlan(newPlanCode, "SUBSCRIBE");
        AiCreditPlan oldPlan = TenantHelper.ignore(() -> planMapper.selectById(current.getPlanId()));
        BigDecimal oldPrice = oldPlan == null || oldPlan.getPriceYuan() == null
            ? BigDecimal.ZERO : oldPlan.getPriceYuan();
        BigDecimal newPrice = newPlan.getPriceYuan() == null ? BigDecimal.ZERO : newPlan.getPriceYuan();
        // OCR 回修：同套餐 / 同价 / 降配都不是「升配」。周池按订阅开始时刻滚动 7 天，
        // 同套餐调用会把 start_time 改成 now = 免费重置本周额度；必须在入口拒绝。
        if (newPlan.getPlanCode().equals(current.getPlanCode())) {
            throw new ServiceException("当前已在该套餐，无需升配；续订请走订阅入口（按完整周期收费）。", 409);
        }
        // 2026-12-30 深审 P1-3：跨周期套餐（旧 12 周档 → 新 4 周档）按「每周单价」比较高低，
        // 不能直接比整期总价，否则旧 PRO/MAX（899/3599 每 12 周）永远升不到新档。
        BigDecimal oldWeeklyPrice = oldPrice.divide(BigDecimal.valueOf(planWeeksOf(oldPlan)), 4, RoundingMode.HALF_UP);
        BigDecimal newWeeklyPrice = newPrice.divide(BigDecimal.valueOf(planWeeksOf(newPlan)), 4, RoundingMode.HALF_UP);
        if (newWeeklyPrice.compareTo(oldWeeklyPrice) <= 0) {
            throw new ServiceException("只能升配到更高档：目标套餐每周单价需高于当前套餐（同价不算升配）。"
                + "当前周期（到期 " + new java.text.SimpleDateFormat("yyyy-MM-dd").format(current.getEndTime())
                + "）继续用原套餐，到期后重新选择；已购套餐不按比例退款。", 409);
        }
        Date now = new Date();
        long remainMs = Math.max(0L, current.getEndTime().getTime() - now.getTime());
        // 2026-12-30 深审 P1-1：剩余价值按「周期数」算，不能用 end-start 当分母——
        // 同档续费保留 start_time、累加 end_time 后会跨多期，旧分母会把续费时长摊薄导致差价失真；
        // 跨周期升档同时按各自周期长度折算新旧剩余价值（多期续费也按实际剩余期数计费）。
        BigDecimal oldRemainTerms = BigDecimal.valueOf(remainMs)
            .divide(BigDecimal.valueOf(planWeeksOf(oldPlan) * WEEK_MS), 6, RoundingMode.HALF_UP);
        BigDecimal newRemainTerms = BigDecimal.valueOf(remainMs)
            .divide(BigDecimal.valueOf(planWeeksOf(newPlan) * WEEK_MS), 6, RoundingMode.HALF_UP);
        BigDecimal remainingValue = oldPrice.multiply(oldRemainTerms).setScale(4, RoundingMode.HALF_UP);
        BigDecimal newRemainingValue = newPrice.multiply(newRemainTerms).setScale(4, RoundingMode.HALF_UP);
        BigDecimal difference = newRemainingValue.subtract(remainingValue).max(BigDecimal.ZERO)
            .setScale(4, RoundingMode.HALF_UP);
        // 切订阅：旧生效行翻 0，新行沿用原到期时间（升配即时生效，不重开完整周期）
        TenantHelper.ignore(() -> subscriptionMapper.update(null,
            new LambdaUpdateWrapper<AiCreditSubscription>()
                .eq(AiCreditSubscription::getTenantId, tenantId)
                .eq(AiCreditSubscription::getStatus, "1")
                .set(AiCreditSubscription::getStatus, "0")));
        AiCreditSubscription sub = new AiCreditSubscription();
        sub.setId(IdWorker.getId());
        sub.setTenantId(tenantId);
        sub.setPlanId(newPlan.getId());
        sub.setPlanCode(newPlan.getPlanCode());
        sub.setPlanName(newPlan.getPlanName());
        // 2026-12-30 定价中心 Q5：升档新行沿用原订阅 start_time（周池起算日不变），到期时间也不变
        sub.setStartTime(current.getStartTime());
        sub.setEndTime(current.getEndTime());
        sub.setStatus("1");
        sub.setCreateBy(operatorId);
        sub.setCreateTime(now);
        try {
            TenantHelper.ignore(() -> subscriptionMapper.insert(sub));
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new ServiceException("套餐刚刚被其他管理员改动，请刷新后重试。", 409);
        }
        if (grant) {
            log.info("[AiCredit] 赠送升配(不扣钱包): tenant={} {} -> {} operator={}",
                tenantId, current.getPlanCode(), newPlanCode, operatorId);
        } else if (difference.signum() > 0) {
            chargeWalletAmount(tenantId, difference, "AI_CREDIT_UPGRADE", sub.getId(),
                "升配 " + current.getPlanName() + " → " + newPlan.getPlanName());
        }
        ledgerRow(tenantId, "ADJUST", 0, "套餐升配 " + current.getPlanName() + " → " + newPlan.getPlanName()
            + "（剩余价值 " + remainingValue.toPlainString() + " 元，补差价 " + difference.toPlainString() + " 元"
            + (grant ? "，赠送升配" : "") + "）", operatorId);
        return sub;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void boost(String tenantId, String planCode, Long operatorId, boolean grant) {
        // 2026-12-30 定价中心 Q5：与订阅/结算共用同一把租户锁，串行化加油包入账
        ledgerMapper.lockTenantCredit(tenantId);
        AiCreditPlan plan = requirePlan(planCode, "BOOST");
        if (plan.getWeeklyCredits() != null && plan.getWeeklyCredits() > 0) {
            // BOOST 档的积分量借用 weekly_credits 列——语义在 remark 里说人话
        }
        long credits = plan.getWeeklyCredits() == null ? 0 : plan.getWeeklyCredits();
        if (credits <= 0) {
            throw new ServiceException("该加油包未配置积分量", 400);
        }
        // dspro P2-1：先落 BOOST 入账行、钱包扣款 biz_id 指向该行 id——对账④可按 biz_id
        // 关联「扣了钱」与「入了账」（此前临时雪花号全库无对应单据）；扣款失败同事务整笔回滚
        // 2026-12-31 Q4：每笔加油包发放带 12 个月有效期（createTime 与 expiresAt 同一时刻）
        Date now = new Date();
        Long boostLedgerId = ledgerRow(tenantId, "BOOST", credits, "购买加油包 " + plan.getPlanName()
            + (grant ? "【赠送】" : "【已扣钱包 " + plan.getPriceYuan().stripTrailingZeros().toPlainString() + " 元】"),
            operatorId, now, boostExpiresAt(now));
        if (grant) {
            log.info("[AiCredit] 赠送加油包(不扣钱包): tenant={} plan={} operator={}", tenantId, planCode, operatorId);
        } else {
            chargeWallet(tenantId, plan, "AI_CREDIT_BOOST", boostLedgerId, "购买加油包 " + plan.getPlanName());
        }
    }

    /** 订阅/加油包购买扣款（业务批8 Q4）：同事务条件扣减，余额不足整笔回滚 + 人话 409 */
    private void chargeWallet(String tenantId, AiCreditPlan plan, String serviceCode, Long bizId, String action) {
        BigDecimal price = plan.getPriceYuan() == null ? BigDecimal.ZERO : plan.getPriceYuan();
        chargeWalletAmount(tenantId, price, serviceCode, bizId, action);
    }

    /** 任意金额扣钱包（升配补差价与整笔购买共用同一事务/话术/幂等口径） */
    private void chargeWalletAmount(String tenantId, BigDecimal price, String serviceCode, Long bizId, String action) {
        if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        try {
            tenantWalletService.deductForAiUsageJoinTx(tenantId, price.setScale(4, RoundingMode.HALF_UP),
                serviceCode, bizId, "credit-plan:" + tenantId + ":" + bizId);
        } catch (ServiceException e) {
            BigDecimal avail = tenantWalletService.availableBalanceOf(tenantId);
            // m3 P2-3 回修：warn 带原异常栈（底层条件扣减路径可追溯），用户侧只看人话 409
            log.warn("[AiCredit] 钱包余额不足: tenant={} service={} need={} avail={}",
                tenantId, serviceCode, price, avail, e);
            throw new ServiceException(action + "需 " + price.stripTrailingZeros().toPlainString()
                + " 元，租户钱包当前可用 " + avail + " 元——请先充值，或由超级管理员赠送开通。", 409);
        }
    }

    @Override
    public Optional<Integer> subscriberWebsearchLimit(String tenantId) {
        return activeSubscription(tenantId).map(sub -> {
            AiCreditPlan plan = TenantHelper.ignore(() -> planMapper.selectById(sub.getPlanId()));
            Integer limit = plan == null ? null : plan.getWebsearchLimitPerUserDaily();
            return (limit != null && limit > 0) ? limit : null;
        });
    }

    @Override
    public Optional<Integer> subscriberSuggestedDailyCredit(String tenantId) {
        return activeSubscription(tenantId).map(sub -> {
            AiCreditPlan plan = TenantHelper.ignore(() -> planMapper.selectById(sub.getPlanId()));
            Integer suggested = plan == null ? null : plan.getSuggestedDailyCreditPerUser();
            // 0 与 null 同义：套餐页填 0 = 没给建议（Q18=1），落到平台兜底数
            return (suggested != null && suggested > 0) ? suggested : null;
        });
    }

    @Override
    public org.dromara.common.mybatis.core.page.TableDataInfo<AiCreditLedger> ledgerPage(
        String tenantId, String bizType, String beginTime, String endTime, Long filterUserId,
        org.dromara.common.mybatis.core.page.PageQuery pageQuery) {
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<AiCreditLedger> page =
            TenantHelper.ignore(() -> ledgerMapper.selectPage(pageQuery.build(),
                ledgerWrapper(tenantId, bizType, beginTime, endTime, filterUserId)));
        fillOperatorNames(page.getRecords());
        return org.dromara.common.mybatis.core.page.TableDataInfo.build(page);
    }

    /**
     * AI 缺口批 Q7（2026-10-14）：流水导出列表（与 ledgerPage 同构，无分页，上限 1 万行）。
     */
    @Override
    public List<AiCreditLedger> ledgerList(String tenantId, String bizType,
                                              String beginTime, String endTime, Long filterUserId) {
        List<AiCreditLedger> rows = TenantHelper.ignore(() ->
            ledgerMapper.selectList(ledgerWrapper(tenantId, bizType, beginTime, endTime, filterUserId)
                .last("LIMIT 10000")));
        fillOperatorNames(rows);
        return rows;
    }

    /**
     * 流水查询公共包装器（ledgerPage/ledgerList 同口径）。
     * dspro P0-1 回修：PG 不做 varchar 与 timestamp 隐式比较（连接串无 stringtype=
     * unspecified，String 绑定 100% 42883）——边界统一转 Date；上界用次日 00:00 半开
     * 区间（23:59:59 闭区间会漏 .001~.999 的行），与 NoticeServiceImpl:288 既有纪律同口径。
     */
    private LambdaQueryWrapper<AiCreditLedger> ledgerWrapper(String tenantId, String bizType,
                                                                String beginTime, String endTime,
                                                                Long filterUserId) {
        java.util.Date begin = parseDay(beginTime, false);
        java.util.Date endExcl = parseDay(endTime, true);
        return new LambdaQueryWrapper<AiCreditLedger>()
            .eq(AiCreditLedger::getTenantId, tenantId)
            .eq(bizType != null && !bizType.isBlank(), AiCreditLedger::getBizType, bizType)
            .eq(filterUserId != null, AiCreditLedger::getCreateBy, filterUserId)
            .ge(begin != null, AiCreditLedger::getCreateTime, begin)
            .lt(endExcl != null, AiCreditLedger::getCreateTime, endExcl)
            // 六审回修（glm53flash 视觉）：按业务时间倒序（id 仅次序稳定器）——
            // 补数据/时钟修正场景 create_time 与落库雪花序脱节，对账视图会跳行
            .orderByDesc(AiCreditLedger::getCreateTime)
            .orderByDesc(AiCreditLedger::getId);
    }

    @Override
    public List<Map<String, Object>> ledgerOperators(String tenantId) {
        // 近 90 天有流水的操作人（下拉数据源；90 天外的旧人靠筛选不影响主流程）
        Date since = Date.from(java.time.LocalDateTime.now().minusDays(90)
            .atZone(ZoneId.systemDefault()).toInstant());
        List<Long> ids = ledgerMapper.distinctOperators(tenantId, since);
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, String> names = nickNameMap(ids);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Long id : ids) {
            Map<String, Object> m = new HashMap<>();
            m.put("userId", id);
            m.put("nickName", names.getOrDefault(id, "用户 " + id));
            out.add(m);
        }
        return out;
    }

    /**
     * 额度三级管控批（Q13=1 + Q22=1）：模型倍率表——把「相对价」和「扣分」拆成两个数。
     *
     * <p><b>两个数不是一回事</b>（板上原话）：</p>
     * <ul>
     *   <li><b>相对价</b>（给人看）= 该模型一轮官方成本 ÷ 基准模型一轮官方成本。
     *       基准 = 平台默认模型（CHAT 里 isDefault=1；没有默认时取第一个）。
     *       它回答「这个模型比基准贵多少倍」，不参与扣分。</li>
     *   <li><b>扣分</b>（真扣）= 一轮官方成本（元）× 100 × 平台系数 × 该模型手工系数。
     *       平台系数先落 sys_config 键 {@code ai.credit.platform-factor}（缺省 1.0）；
     *       手工系数 = ai_config.credit_multiplier（缺省/非正 = 1）。</li>
     * </ul>
     *
     * <p><b>一轮的形状</b>（写进表头，免得两个数对不上）：输入 2 万 token + 输出 800 token，
     * <b>缓存折扣不计</b>——与真实扣费 {@code BillingModelDecorator#priceOf} 同口径
     * （它也只算 prompt×入价 + completion×出价）。板上的 0.2016 元 / 8.69× 就是按这个形状算的。</p>
     */
    @Override
    public List<Map<String, Object>> modelRates(String tenantId) {
        List<AiConfig> configs = TenantHelper.ignore(() ->
            aiConfigMapper.selectList(new LambdaQueryWrapper<AiConfig>()
                .eq(AiConfig::getTenantId, tenantId)
                .eq(AiConfig::getUseType, "CHAT")
                .eq(AiConfig::getEnabled, "1")));
        if (configs.isEmpty()) {
            return new ArrayList<>();
        }
        // 基准模型：平台默认（isDefault=1）优先，没有就取第一个——分母不能空
        AiConfig baseline = configs.stream()
            .filter(c -> "1".equals(c.getIsDefault()))
            .findFirst().orElse(configs.get(0));
        BigDecimal baselineCost = roundCostOf(baseline);
        BigDecimal platformFactor = platformFactor();
        long baselinePerRound = perRoundFor(baseline, baselineCost, platformFactor,
            resolveManualFactor(baseline.getCreditMultiplier()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (AiConfig c : configs) {
            Map<String, Object> m = new HashMap<>();
            m.put("configId", c.getConfigId());
            m.put("provider", c.getProvider());
            m.put("modelName", c.getModelName());
            m.put("isDefault", "1".equals(c.getIsDefault()));
            m.put("isBaseline", c.getConfigId() != null && c.getConfigId().equals(baseline.getConfigId()));
            boolean free = AiCreditPricing.isFree(c.getCreditPricingMode(), c.getBillingMode(),
                c.getUnitPricePerCall());
            boolean explicitCredit = AiCreditPricing.hasExplicitPricing(c);
            m.put("free", free);
            BigDecimal cost = roundCostOf(c);
            // 成本算不出来（价目表缺行、且没填独立积分价）时不能显示 0——那是「免费」，会被读成「随便用」
            m.put("costKnown", free || explicitCredit || cost != null);
            // 显式积分价即最终价：不提供手工倍率；缺价目也无倍率可调；旧人民币换算行照旧
            boolean manualAdjustable = !explicitCredit && cost != null;
            BigDecimal manual = manualAdjustable ? resolveManualFactor(c.getCreditMultiplier()) : null;
            // 相对价（只给人看）：积分价模型按积分/轮对比，旧模型按人民币成本对比；算不出时 null
            Double relativePrice = relativePriceOf(cost, baselineCost);
            if (explicitCredit && !free) {
                relativePrice = relativePerRoundOf(
                    perRoundFor(c, cost, platformFactor, manual), baselinePerRound);
            }
            m.put("relativePrice", relativePrice);
            m.put("manualFactor", manual);
            m.put("manualAdjustable", manualAdjustable);
            // 扣分（真扣）：显式积分价按积分价（即最终价）；旧模型一轮人民币成本 × 100 × 平台系数 × 手工系数；免费档 0
            long perRound = perRoundFor(c, cost, platformFactor, manual);
            m.put("perRound", perRound);
            m.put("pricingSource", free ? AiCreditPricing.SOURCE_FREE
                : explicitCredit ? AiCreditPricing.SOURCE_CREDIT_PRICE
                : cost != null ? AiCreditPricing.SOURCE_CNY_FALLBACK
                : AiCreditPricing.SOURCE_MISSING);
            m.put("source", manualAdjustable ? (manual != null ? "manual" : "auto") : "fixed");
            out.add(m);
        }
        return out;
    }

    /** 一轮扣分：显式积分价按积分价算，旧模型按人民币成本换算，免费档 0 */
    private static long perRoundFor(AiConfig c, BigDecimal cost, BigDecimal platformFactor,
                                    BigDecimal manualFactor) {
        if (AiCreditPricing.isFree(c.getCreditPricingMode(), c.getBillingMode(), c.getUnitPricePerCall())) {
            return 0L;
        }
        if (AiCreditPricing.hasExplicitPricing(c)) {
            return AiCreditPricing.perRoundCredits(c.getCreditPricingMode(),
                c.getCreditInputPerMillion(), c.getCreditCachedInputPerMillion(),
                c.getCreditOutputPerMillion(), c.getCreditPerCall());
        }
        return perRoundOf(cost, platformFactor, manualFactor, false);
    }

    /** 积分价模型的相对价（只给人看）：该模型约积分/轮 ÷ 基准模型约积分/轮；不可比返回 null */
    static Double relativePerRoundOf(long perRound, long baselinePerRound) {
        if (perRound <= 0 || baselinePerRound <= 0) {
            return null;
        }
        return BigDecimal.valueOf(perRound).divide(BigDecimal.valueOf(baselinePerRound), 2,
            RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * 一轮成本（元）：输入 2 万 token + 输出 800 token，缓存折扣不计
     * （与 {@code BillingModelDecorator#priceOf} 同口径）。查不到价目行时返回 null。
     */
    private BigDecimal roundCostOf(AiConfig c) {
        try {
            AiModelPrice p = priceService.findEffectivePrice(
                c.getTenantId(), c.getProvider(), c.getModelName());
            if (p == null) {
                return null;
            }
            return roundCostOfPrices(p.getInputPricePerMillion(), p.getOutputPricePerMillion());
        } catch (Exception e) {
            log.warn("[AiCredit] 价目行查询失败，倍率表该行按「—」展示 model={}", c.getModelName(), e);
            return null;
        }
    }

    /** 一轮 token 形状（写进倍率表头，免得两个数对不上）：输入 2 万 + 输出 800，缓存折扣不计 */
    static final long ROUND_INPUT_TOKENS = 20_000L;
    static final long ROUND_OUTPUT_TOKENS = 800L;

    /**
     * 一轮成本纯算术（元）：价目缺项当 0，两位价都缺 = 0 成本（不是 null——
     * null 只表示「连价目行都没有」，两者在界面上说法不同）。
     * 抽成静态是为了让倍率换算能单测（板 07「② 倍率换算」）。
     */
    static BigDecimal roundCostOfPrices(BigDecimal inputPricePerMillion, BigDecimal outputPricePerMillion) {
        BigDecimal in = inputPricePerMillion == null ? BigDecimal.ZERO : inputPricePerMillion;
        BigDecimal outP = outputPricePerMillion == null ? BigDecimal.ZERO : outputPricePerMillion;
        return BigDecimal.valueOf(ROUND_INPUT_TOKENS).multiply(in)
            .add(BigDecimal.valueOf(ROUND_OUTPUT_TOKENS).multiply(outP))
            .divide(BigDecimal.valueOf(1_000_000), 6, RoundingMode.HALF_UP);
    }

    /**
     * 相对价（只给人看，不参与扣分）= 该模型一轮成本 ÷ 基准模型一轮成本，两位小数。
     * 任一侧算不出来就返回 null——界面显示「—」，<b>不许编个数</b>（编 0 会被读成免费）。
     */
    static Double relativePriceOf(BigDecimal cost, BigDecimal baselineCost) {
        if (cost == null || baselineCost == null || baselineCost.signum() <= 0) {
            return null;
        }
        return cost.divide(baselineCost, 2, RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * 手工系数归一：null / ≤0 / 恰好 1 都算「没设」（= 自动，返回 null）。
     * 之所以把 1 也当没设：库里存 1 和存 NULL 在界面上都是「自动」，
     * 留着 1 会让「来源」列显示 manual，与用户理解相反。
     */
    static BigDecimal resolveManualFactor(BigDecimal raw) {
        if (raw == null || raw.signum() <= 0 || raw.compareTo(BigDecimal.ONE) == 0) {
            return null;
        }
        return raw;
    }

    /**
     * 扣分（真扣）= 一轮成本（元）× 100 × 平台系数 × 手工系数，四舍五入到整数。
     *
     * <p>成本算不出来（价目表缺行）时返回 0 而不是抛——倍率表要能整表渲染，
     * 界面上该行同时带 {@code costKnown=false}，会显示「—」。</p>
     */
    static long perRoundOf(BigDecimal cost, BigDecimal platformFactor, BigDecimal manualFactor, boolean free) {
        if (free || cost == null) {
            return 0L;
        }
        BigDecimal pf = platformFactor == null || platformFactor.signum() <= 0 ? BigDecimal.ONE : platformFactor;
        BigDecimal mf = manualFactor == null ? BigDecimal.ONE : manualFactor;
        return cost.movePointRight(2).multiply(pf).multiply(mf)
            .setScale(0, RoundingMode.HALF_UP).longValue();
    }

    /**
     * 平台加价系数（Q22=1）：扣分 = 一轮成本 × 100 × 平台系数 × 手工系数。
     * 先落 sys_config 键 {@code ai.credit.platform-factor}，缺省 1.0（= 老口径，行为不变）。
     * 值非法（≤0 / 解析不出）一律回落 1.0——这个数写错会影响所有租户的扣分。
     */
    @Override
    public BigDecimal platformFactor() {
        try {
            String raw = TenantHelper.ignore(() -> configService.getConfigValue(PLATFORM_FACTOR_KEY));
            return parsePlatformFactor(raw);
        } catch (Exception e) {
            log.warn("[AiCredit] 平台系数读取失败，按 1.0 兜底", e);
            return BigDecimal.ONE;
        }
    }

    /**
     * 平台系数解析（纯函数，单测直调）：空 / 非数字 / ≤0 一律回落 1.0。
     * 这个数写错会影响全平台扣分，所以宁可按原价也不按 0 或负数扣。
     */
    static BigDecimal parsePlatformFactor(String raw) {
        if (raw == null || raw.isBlank()) {
            return BigDecimal.ONE;
        }
        try {
            BigDecimal v = new BigDecimal(raw.trim());
            return v.signum() > 0 ? v : BigDecimal.ONE;
        } catch (NumberFormatException e) {
            return BigDecimal.ONE;
        }
    }

    /**
     * 手工系数写入口径（纯函数，单测直调）：null / 1 = 「自动」→ <b>落 1，不落 NULL</b>。
     *
     * <p>2026-11-26 活体实测缺陷：{@code ai_config.credit_multiplier} 是
     * {@code NOT NULL DEFAULT 1}（业务批8 就有的列），原实现「恢复自动」写 NULL
     * 直接撞约束抛 500。读侧 {@link #resolveManualFactor} 把 1 当「没设」，
     * 所以落 1 与落 NULL 语义等价，且不撞约束。</p>
     */
    static BigDecimal normalizeMultiplierForWrite(BigDecimal multiplier) {
        return multiplier == null || multiplier.compareTo(BigDecimal.ONE) == 0
            ? BigDecimal.ONE : multiplier;
    }

    /**
     * 手工系数写入（Q13=1「倍率表改可编辑」）：multiplier 为 null/1 = 恢复自动。
     *
     * <p><b>「自动」在库里落 1，不是 NULL</b>——2026-11-26 活体实测发现
     * {@code ai_config.credit_multiplier} 是 {@code NOT NULL DEFAULT 1}（业务批8 就有的列），
     * 写 NULL 会直接撞约束抛 500（「恢复自动」按钮点了报未知异常）。
     * 读侧 {@link #resolveManualFactor} 本来就把 1 当「没设」，所以落 1 与落 NULL 语义等价。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateModelMultiplier(String tenantId, Long configId, BigDecimal multiplier) {
        if (configId == null) {
            throw new ServiceException("模型配置 ID 不能为空", 400);
        }
        BigDecimal value = normalizeMultiplierForWrite(multiplier);
        if (value.signum() <= 0 || value.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new ServiceException("手工系数须在 0~100 之间（1 = 按成本价，等于「自动」）", 400);
        }
        TenantHelper.ignore(() -> {
            AiConfig origin = aiConfigMapper.selectById(configId);
            if (origin == null || !tenantId.equals(origin.getTenantId())) {
                throw new ServiceException("模型配置不存在或不属于本租户", 404);
            }
            ensureManualMultiplierAllowed(origin);
            int written = aiConfigMapper.update(null, PricingConfigStore.priceWrite(tenantId, origin, false)
                .set(AiConfig::getCreditMultiplier, value));
            if (written != 1) {
                throw new ServiceException("模型价格已发生冲突，请刷新后重试", 409);
            }
            return null;
        });
    }

    /** 显式积分价即最终价：有显式积分价的模型不允许再改手工倍率（接口兜底，页面已隐藏入口） */
    static void ensureManualMultiplierAllowed(AiConfig origin) {
        if (origin != null && AiCreditPricing.hasExplicitPricing(origin)) {
            throw new ServiceException("该模型已填积分价，积分价就是最终扣分；要调价请直接修改积分价，不再乘手工系数", 400);
        }
    }

    /** 行内回填消耗人昵称（一次批量查，空行跳过） */
    private void fillOperatorNames(List<AiCreditLedger> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        List<Long> ids = rows.stream().map(AiCreditLedger::getCreateBy)
            .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        Map<Long, String> names = nickNameMap(ids);
        for (AiCreditLedger row : rows) {
            if (row.getCreateBy() != null) {
                row.setOperatorName(names.getOrDefault(row.getCreateBy(), "用户 " + row.getCreateBy()));
            }
        }
    }

    private Map<Long, String> nickNameMap(Collection<Long> ids) {
        List<Map<String, Object>> rows = ledgerMapper.selectNickNames(ids);
        Map<Long, String> out = new HashMap<>();
        if (rows != null) {
            for (Map<String, Object> r : rows) {
                if (r.get("userId") instanceof Number n && r.get("nickName") instanceof String s) {
                    out.put(n.longValue(), s);
                }
            }
        }
        return out;
    }

    /** yyyy-MM-dd → 当日 00:00（next=true 时次日 00:00，半开区间上界）；非法格式给 400 人话而非 PG 500。
     * 日界钉 Asia/Shanghai（与 AssistantDailyQuota 同口径，不随启动参数漂移——dsflash P2-5）。 */
    private static java.util.Date parseDay(String day, boolean next) {
        if (day == null || day.isBlank()) {
            return null;
        }
        try {
            java.time.LocalDate d = java.time.LocalDate.parse(day.trim());
            java.time.LocalDateTime t = next ? d.plusDays(1).atStartOfDay() : d.atStartOfDay();
            return java.util.Date.from(t.atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant());
        } catch (java.time.format.DateTimeParseException e) {
            throw new org.dromara.common.core.exception.ServiceException("时间格式须为 yyyy-MM-dd", 400);
        }
    }

    @Override
    public List<AiCreditLedger> recent(String tenantId, int limit) {
        return ledgerMapper.recentOf(tenantId, Math.min(Math.max(limit, 1), 50));
    }

    /**
     * 兼容旧调用方：两层账本批起派生自「有没有生效订阅」，不再读（也不再回写）
     * tenant_billing_mode.consume_mode。计费路径已全部改走订阅 + 兜底开关。
     */
    @Override
    @Deprecated
    public String consumeMode(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return "WALLET";
        }
        return activeSubscription(tenantId).isPresent() ? "CREDIT" : "WALLET";
    }

    /**
     * 已停用：两层并存后不存在 WALLET / CREDIT 二选一。保留方法签名只为旧调用方编译兼容，
     * 调用直接 410，防止旧界面静默把计费口径改坏。
     */
    @Override
    @Deprecated
    public void setConsumeMode(String tenantId, String mode, Long operatorId) {
        throw new ServiceException("消费方式二选一已取消：套餐额度与钱包余额分层并存，"
            + "请用「自动扣余额」开关控制预付费额度用完后是否扣钱包。", 410);
    }

    @Override
    public boolean walletFallbackGloballyEnabled() {
        try {
            String raw = TenantHelper.ignore(() -> configService.getConfigValue(WALLET_FALLBACK_GLOBAL_KEY));
            return parseGlobalSwitch(raw);
        } catch (Exception e) {
            // 读不到配置按开处理：全局总闸是事故止损用的，缺配置不能把正常兜底全关掉
            log.warn("[AiCredit] 余额兜底全局开关读取失败，按开启兜底", e);
            return true;
        }
    }

    @Override
    public boolean walletFallbackEnabled(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return false;
        }
        if (!walletFallbackGloballyEnabled()) {
            return false;
        }
        return billingModeMapper.selectWalletFallbackEnabled(tenantId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void setWalletFallback(String tenantId, boolean enabled, Long operatorId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("租户不能为空", 400);
        }
        if (enabled && !walletFallbackGloballyEnabled()) {
            throw new ServiceException("平台已全局关闭自动扣余额，暂时不能开启；请联系平台管理员。", 409);
        }
        // 读旧值→写新值→写审计是一条 check-then-act；与结算共用租户锁，防两个管理员并发切换
        // 产生重复/丢失审计（2026-12-13 多审 P2 回修）。
        ledgerMapper.lockTenantCredit(tenantId);
        boolean old = billingModeMapper.selectWalletFallbackEnabled(tenantId);
        if (old == enabled) {
            // 幂等：重复点击不写重复审计（板上验收：重复点击只生效一次）
            return;
        }
        billingModeMapper.upsertWalletFallback(tenantId, enabled, operatorId, new Date());
        ledgerRow(tenantId, "ADJUST", 0,
            "自动扣余额开关 " + (old ? "开" : "关") + " → " + (enabled ? "开" : "关"), operatorId);
        log.info("[AiCredit] 余额兜底开关变更: tenant={} {} -> {} operator={}",
            tenantId, old, enabled, operatorId);
    }

    /** 全局总闸解析（纯函数，单测直调）：空/缺省=开；false/0/off=关 */
    static boolean parseGlobalSwitch(String raw) {
        if (raw == null || raw.isBlank()) {
            return true;
        }
        String v = raw.trim();
        return !("false".equalsIgnoreCase(v) || "0".equals(v) || "off".equalsIgnoreCase(v));
    }

    @Override
    public Map<String, Long> activeTenantCountByPlan() {
        List<Map<String, Object>> rows = TenantHelper.ignore(() -> subscriptionMapper.selectMaps(
            new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AiCreditSubscription>()
                .select("plan_code", "COUNT(DISTINCT tenant_id) AS cnt")
                .eq("status", "1")
                .gt("end_time", new Date())
                .groupBy("plan_code")));
        Map<String, Long> out = new HashMap<>();
        if (rows != null) {
            for (Map<String, Object> r : rows) {
                Object code = r.get("plan_code");
                Object cnt = r.get("cnt");
                if (code instanceof String s && cnt instanceof Number n) {
                    out.put(s, n.longValue());
                }
            }
        }
        return out;
    }

    @Override
    public boolean subscriptionExpired(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return false;
        }
        if (activeSubscription(tenantId).isPresent()) {
            return false;
        }
        // P2-1 回修（2026-12-30 预审）：只看 status='1' 的订阅行——切换/升档留下的旧行
        // status=0 可能 end_time 仍在未来，混入会掩盖已经到期的状态
        AiCreditSubscription latest = TenantHelper.ignore(() -> subscriptionMapper.selectOne(
            new LambdaQueryWrapper<AiCreditSubscription>()
                .eq(AiCreditSubscription::getTenantId, tenantId)
                .eq(AiCreditSubscription::getStatus, "1")
                .orderByDesc(AiCreditSubscription::getEndTime)
                .orderByDesc(AiCreditSubscription::getId)
                .last("LIMIT 1")));
        return latest != null && latest.getEndTime() != null && !latest.getEndTime().after(new Date());
    }

    @Override
    public BigDecimal walletAvailable(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return BigDecimal.ZERO;
        }
        return tenantWalletService.availableBalanceOf(tenantId);
    }

    @Override
    public long activeSubscriberCount(Long planId) {
        if (planId == null) {
            return 0L;
        }
        Long count = TenantHelper.ignore(() -> subscriptionMapper.selectCount(
            new LambdaQueryWrapper<AiCreditSubscription>()
                .eq(AiCreditSubscription::getPlanId, planId)
                .eq(AiCreditSubscription::getStatus, "1")
                .gt(AiCreditSubscription::getEndTime, new Date())));
        return count == null ? 0L : count;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiCreditPlan savePlan(AiCreditPlanBo bo, Long operatorId) {
        if (bo.getId() == null) {
            boolean exists = TenantHelper.ignore(() -> planMapper.selectCount(
                new LambdaQueryWrapper<AiCreditPlan>().eq(AiCreditPlan::getPlanCode, bo.getPlanCode()))) > 0;
            if (exists) {
                throw new ServiceException("套餐编码已存在: " + bo.getPlanCode(), 409);
            }
            AiCreditPlan plan = new AiCreditPlan();
            plan.setId(IdWorker.getId());
            applyPlanFields(plan, bo, true);
            plan.setEnabled("1");
            if ("SUBSCRIBE".equals(plan.getKind())) {
                enforcePlanProfitGuard(plan, evaluatePlanProfit(plan, "1"),
                    Boolean.TRUE.equals(bo.getConfirmLowMargin()));
            }
            TenantHelper.ignore(() -> planMapper.insert(plan));
            log.info("[AiCredit] 新增套餐: code={} name={} operator={}", bo.getPlanCode(), bo.getPlanName(), operatorId);
            return plan;
        }
        AiCreditPlan plan = TenantHelper.ignore(() -> planMapper.selectById(bo.getId()));
        if (plan == null) {
            throw new ServiceException("套餐不存在: " + bo.getId(), 404);
        }
        BigDecimal oldPrice = plan.getPriceYuan();
        Integer oldWeekly = plan.getWeeklyCredits();
        Integer oldWindow = plan.getWindowCredits();
        Integer oldHours = plan.getWindowHours();
        Integer oldWeeks = plan.getDurationWeeks();
        Long oldTotal = plan.getTotalCredits();
        // P2-3 回修（2026-12-30 预审）：旧行 totalCredits/window/hours 为空时按派生有效值比较，
        // 否则仅改名称也会被误判为条款变更、前端又没有确认框可用（老套餐永久 409）
        Long oldTotalEffective = oldTotal != null ? oldTotal
            : (oldWeekly == null ? null : (long) oldWeekly * Math.max(1, oldWeeks == null ? 4 : oldWeeks));
        Integer oldWindowEffective = oldWindow != null ? oldWindow
            : (oldWeekly == null ? null : (int) Math.ceil(oldWeekly * 0.20d));
        Integer oldHoursEffective = oldHours != null ? oldHours : 5;
        applyPlanFields(plan, bo, false);
        boolean termsChanged = !sameMoney(oldPrice, plan.getPriceYuan())
            || !Objects.equals(oldWeekly, plan.getWeeklyCredits())
            || !Objects.equals(oldWindowEffective, plan.getWindowCredits())
            || !Objects.equals(oldHoursEffective, plan.getWindowHours())
            || !Objects.equals(oldWeeks, plan.getDurationWeeks())
            || !Objects.equals(oldTotalEffective, plan.getTotalCredits());
        if ("SUBSCRIBE".equals(plan.getKind())) {
            PlanProfitVo profit = evaluatePlanProfit(plan, plan.getEnabled());
            long subscribers = profit.getActiveSubscribers() == null ? 0L : profit.getActiveSubscribers();
            if (termsChanged && subscribers > 0 && !Boolean.TRUE.equals(bo.getConfirmExistingSubscribers())) {
                throw new ServiceException("套餐「" + plan.getPlanName() + "」条款有变化，当前有 " + subscribers
                    + " 个租户正在订阅；确认继续保存请勾选二次确认后重试。", 409);
            }
            enforcePlanProfitGuard(plan, profit, Boolean.TRUE.equals(bo.getConfirmLowMargin()));
        }
        TenantHelper.ignore(() -> planMapper.updateById(plan));
        log.info("[AiCredit] 编辑套餐: code={} name={} operator={}", plan.getPlanCode(), bo.getPlanName(), operatorId);
        return plan;
    }

    /**
     * BO 字段落实体。planCode/kind 是技术键：新增按 BO 落；编辑忽略（改 code 会让存量
     * 订阅行的 plan_code 断链、改 kind 会漂移扣费语义——前端编辑表单两字段只读）。
     * 2026-12-30 定价中心 Q3：totalCredits（一期积分）为主入参，weekly/window 缺省自动派生：
     * 每周 = ceil(一期积分 ÷ 周期)，5h 窗口上限 = ceil(每周 × 20%)；周期缺省 SUBSCRIBE=4 周、BOOST=0。
     */
    private void applyPlanFields(AiCreditPlan plan, AiCreditPlanBo bo, boolean isNew) {
        if (isNew) {
            plan.setPlanCode(bo.getPlanCode());
            plan.setKind(bo.getKind());
        }
        plan.setPlanName(bo.getPlanName());
        plan.setPriceYuan(bo.getPriceYuan());
        int weeks;
        if (bo.getDurationWeeks() != null) {
            weeks = bo.getDurationWeeks();
        } else if (isNew) {
            weeks = "BOOST".equals(plan.getKind()) ? 0 : 4;
        } else {
            weeks = plan.getDurationWeeks() == null ? 4 : plan.getDurationWeeks();
        }
        plan.setDurationWeeks(weeks);
        if ("SUBSCRIBE".equals(plan.getKind()) && weeks <= 0) {
            throw new ServiceException("订阅周期至少 1 周", 400);
        }
        Long total = bo.getTotalCredits();
        if (total == null) {
            if (bo.getWeeklyCredits() != null) {
                total = (long) bo.getWeeklyCredits() * Math.max(1, weeks);
            } else if (!isNew && plan.getTotalCredits() != null) {
                total = plan.getTotalCredits();
            } else if (!isNew && plan.getWeeklyCredits() != null) {
                total = (long) plan.getWeeklyCredits() * Math.max(1, weeks);
            }
        }
        if ("SUBSCRIBE".equals(plan.getKind()) && (total == null || total <= 0)) {
            throw new ServiceException("一期积分必须大于 0", 400);
        }
        plan.setTotalCredits(total);
        int weekly;
        if (bo.getWeeklyCredits() != null) {
            // 2026-12-30 深审 P2-6：显式 weeklyCredits=0 会做出永远不可用的订阅套餐
            if (!"BOOST".equals(plan.getKind()) && bo.getWeeklyCredits() <= 0) {
                throw new ServiceException("每周上限必须大于 0", 400);
            }
            if (bo.getWeeklyCredits() < 0) {
                throw new ServiceException("每周上限不能为负数", 400);
            }
            weekly = bo.getWeeklyCredits();
        } else if (total != null && weeks > 0) {
            weekly = (int) Math.ceil((double) total / weeks);
        } else if (!isNew && plan.getWeeklyCredits() != null) {
            weekly = plan.getWeeklyCredits();
        } else {
            throw new ServiceException("一期积分与每周积分不能同时为空", 400);
        }
        plan.setWeeklyCredits(weekly);
        int derivedWindow = (int) Math.ceil(weekly * 0.20d);
        if ("BOOST".equals(plan.getKind())) {
            // 加油包不受 5h 窗口限制：窗口上限固定 0（除非显式传入）
            plan.setWindowCredits(bo.getWindowCredits() != null ? bo.getWindowCredits()
                : (isNew || plan.getWindowCredits() == null ? 0 : plan.getWindowCredits()));
        } else if (bo.getWindowCredits() != null) {
            if (bo.getWindowCredits() < 0) {
                throw new ServiceException("5h 窗口上限不能为负数", 400);
            }
            plan.setWindowCredits(bo.getWindowCredits());
        } else if (isNew || bo.getWeeklyCredits() != null || bo.getTotalCredits() != null
            || plan.getWindowCredits() == null) {
            plan.setWindowCredits(derivedWindow);
        }
        Integer hours = bo.getWindowHours();
        if (hours == null) {
            hours = isNew ? 5 : (plan.getWindowHours() == null ? 5 : plan.getWindowHours());
        }
        plan.setWindowHours(hours);
        Integer wsLimit = bo.getWebsearchLimitPerUserDaily();
        if (wsLimit == null) {
            wsLimit = isNew ? Integer.valueOf(0) : plan.getWebsearchLimitPerUserDaily();
        }
        plan.setWebsearchLimitPerUserDaily(wsLimit);
        // 额度三级管控批（Q18=1）：建议值同口径——没传=保旧值（新增落 NULL=没建议）
        plan.setSuggestedDailyCreditPerUser(bo.getSuggestedDailyCreditPerUser() != null
            ? bo.getSuggestedDailyCreditPerUser() : (isNew ? null : plan.getSuggestedDailyCreditPerUser()));
        // 2026-12-30 深审 P2-1：编辑弹窗不传 description 时保留原说明，不静默清空
        if (bo.getDescription() != null) {
            plan.setDescription(bo.getDescription());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changePlanStatus(Long planId, String enabled, Long operatorId) {
        changePlanStatus(planId, enabled, operatorId, false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changePlanStatus(Long planId, String enabled, Long operatorId, Boolean confirmLowMargin) {
        if (!"0".equals(enabled) && !"1".equals(enabled)) {
            throw new ServiceException("状态只能是 0（下架）或 1（在售）", 400);
        }
        AiCreditPlan plan = TenantHelper.ignore(() -> planMapper.selectById(planId));
        if (plan == null) {
            throw new ServiceException("套餐不存在: " + planId, 404);
        }
        if ("1".equals(enabled) && "SUBSCRIBE".equals(plan.getKind())) {
            enforcePlanProfitGuard(plan, evaluatePlanProfit(plan, "1"),
                Boolean.TRUE.equals(confirmLowMargin));
        }
        plan.setEnabled(enabled);
        TenantHelper.ignore(() -> planMapper.updateById(plan));
        log.info("[AiCredit] 套餐{}: code={} operator={}", "1".equals(enabled) ? "上架" : "下架", plan.getPlanCode(), operatorId);
    }

    /** 2026-12-30 定价中心 Q3/Q4：按平台当前配置算套餐双利润（含所有租户已配置模型参与 minM） */
    private PlanProfitVo evaluatePlanProfit(AiCreditPlan plan, String enabledOverride) {
        PricingConfigStore.Snapshot snap = pricingConfigStore.snapshot();
        List<ProviderPricingVo> providers = pricingConfigStore.buildProviders(snap,
            pricingConfigStore.listAllConfigs());
        PricingConfigStore.MinResult min = pricingConfigStore.computeMin(providers, snap.defaultMultiplier());
        PlanProfitVo vo = pricingConfigStore.toPlanProfitVo(plan, snap.defaultMultiplier(),
            min.minMultiplier(), pricingConfigStore.activeSubscriberCounts());
        if (enabledOverride != null) {
            vo.setEnabled(enabledOverride);
            vo.setBlocking("1".equals(enabledOverride) && "RED".equals(vo.getProfitLevel()));
        }
        return vo;
    }

    /** 保底利润护栏：<0 拒绝；0–20% 需 confirmLowMargin=true */
    private static void enforcePlanProfitGuard(AiCreditPlan plan, PlanProfitVo profit, boolean confirmed) {
        if (profit == null || profit.getFloorProfit() == null) {
            return;
        }
        BigDecimal floor = profit.getFloorProfit();
        if (floor.signum() < 0) {
            throw new ServiceException("套餐「" + plan.getPlanName() + "」按当前最低生效倍率计算保底利润为 "
                + percent(floor) + "，低于 0，不能保存或上架；请提高售价、减少一期积分或调高最低生效倍率。", 409);
        }
        if (floor.compareTo(new BigDecimal("0.20")) < 0 && !confirmed) {
            throw new ServiceException("套餐「" + plan.getPlanName() + "」保底利润仅 " + percent(floor)
                + "（低于 20%），请确认后重试。", 409);
        }
    }

    private static String percent(BigDecimal ratio) {
        return ratio.multiply(new BigDecimal("100")).setScale(1, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    private static boolean sameMoney(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.compareTo(b) == 0;
    }

    /* ================= 内部 ================= */

    /** @return 行 id（dspro P2-1：钱包流水 biz_id 溯源锚——boost 扣款与本行共用同一 id） */
    private Long ledgerRow(String tenantId, String bizType, long credits, String remark, Long operatorId) {
        return ledgerRow(tenantId, bizType, credits, remark, operatorId, null, null);
    }

    /**
     * 2026-12-31 定价优化 Q4：BOOST 行需要带 12 个月有效期（createTime/expiresAt 同一时刻，
     * 避免毫秒差导致「发放时间 + 12 个月」对不上）；其余 bizType 的 expiresAt 恒 NULL。
     */
    private Long ledgerRow(String tenantId, String bizType, long credits, String remark, Long operatorId,
                           Date createTime, Date expiresAt) {
        AiCreditLedger row = new AiCreditLedger();
        row.setId(IdWorker.getId());
        row.setTenantId(tenantId);
        row.setBizType(bizType);
        row.setCredits((int) credits);
        row.setWeeklyCredits(0);
        row.setTankCredits(0);
        row.setRemark(remark);
        row.setCreateBy(operatorId);
        row.setCreateTime(createTime == null ? new Date() : createTime);
        row.setExpiresAt(expiresAt);
        TenantHelper.ignore(() -> ledgerMapper.insert(row));
        return row.getId();
    }

    private AiCreditPlan requirePlan(String planCode, String kind) {
        AiCreditPlan plan = TenantHelper.ignore(() -> planMapper.selectOne(
            new LambdaQueryWrapper<AiCreditPlan>()
                .eq(AiCreditPlan::getPlanCode, planCode)
                .eq(AiCreditPlan::getEnabled, "1")));
        if (plan == null) {
            throw new ServiceException("套餐不存在或已下架: " + planCode, 404);
        }
        if (!kind.equals(plan.getKind())) {
            throw new ServiceException("该操作只接受 " + ("SUBSCRIBE".equals(kind) ? "订阅档" : "加油包") + ": " + planCode, 400);
        }
        return plan;
    }

    /**
     * 2026-12-31 定价优化 Q4：加油包可用余额 = 批次时间线重放的未过期剩余（过期批次作废、不计入）。
     * 扣费只吃「发放后、到期前」的可用批次（按发放时间 FIFO），口径收口在纯函数
     * {@link BoostGrantAllocator}（与 30 天临期提醒同源同口径）。
     */
    private long tankBalance(String tenantId) {
        List<AiCreditLedger> boosts = TenantHelper.ignore(() -> ledgerMapper.selectBoostGrants(tenantId));
        List<TankDeductionVo> deductions = TenantHelper.ignore(() -> ledgerMapper.selectTankDeductions(tenantId));
        return BoostGrantAllocator.replay(BoostGrantAllocator.grantsFrom(boosts),
            BoostGrantAllocator.deductionsFrom(deductions), new Date()).total();
    }

    private static long toLong(Object v) {
        return v instanceof Number n ? n.longValue() : 0L;
    }

    private static Date toDate(Object v) {
        return v instanceof java.sql.Timestamp t ? new Date(t.getTime()) : (v instanceof Date d ? d : null);
    }

    /** 自 from 起经过的分钟数（null 视为刚发生=0） */
    private static long minutesSince(Date from) {
        if (from == null) {
            return 0;
        }
        return Math.max(0, Duration.between(from.toInstant(), java.time.Instant.now()).toMinutes());
    }

    /**
     * 订阅起算的滚动 7 天周期起点（Q6=1）：从订阅开始那一刻起每 7 天一个周期。
     * 例：周三 14:30 订阅 → 本周周期起点=周三 14:30，下周同一时刻换池；
     * 不再按自然周（周一 0 点）切，避免首周只剩 1 天。
     */
    static Date weekStartOf(Date subscriptionStart) {
        if (subscriptionStart == null) {
            return weekStart();
        }
        long elapsedDays = Duration.between(subscriptionStart.toInstant(), java.time.Instant.now()).toDays();
        long cycles = Math.floorDiv(elapsedDays, 7);
        return Date.from(subscriptionStart.toInstant()
            .plus(cycles * 7L, java.time.temporal.ChronoUnit.DAYS));
    }

    /** 自然周周一 00:00（未订阅租户的展示口径兜底；计费周期以订阅起点为准） */
    static Date weekStart() {
        LocalDateTime now = LocalDateTime.now();
        return Date.from(now.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    /** 本月 1 日 00:00（业务批8 Q3：流水汇总条「本月消耗」口径） */
    static Date monthStart() {
        return Date.from(LocalDateTime.now().withDayOfMonth(1).toLocalDate()
            .atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    /** 下周一 00:00 */
    static Date nextWeekStart() {
        return Date.from(nextWeekStartLdt().atZone(ZoneId.systemDefault()).toInstant());
    }

    static LocalDateTime nextWeekStartLdt() {
        return LocalDateTime.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY)).toLocalDate().atStartOfDay();
    }

    static Date windowStart(int hours) {
        return Date.from(LocalDateTime.now().minusHours(hours)
            .atZone(ZoneId.systemDefault()).toInstant());
    }
}

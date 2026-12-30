package com.smartdock.service;

import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import com.smartdock.domain.AiCreditLedger;
import com.smartdock.domain.AiCreditPlan;
import com.smartdock.domain.AiCreditSubscription;

import java.util.Date;
import java.util.List;
import java.util.Optional;

/**
 * AI 积分套餐服务（五需求批 R5 / Q8-Q12 拍板A，2026-10-13）。
 *
 * <p>口径：1 积分=1 分钱；订阅租户优先走预付层（周池+加油包），两层账本并存后
 * 余额兜底开关打开时、预付层用尽可继续扣钱包（默认关=直接拦，不偷偷动现金）；
 * 周池按订阅起算的滚动 7 天周期恢复（Q6=1，不再按自然周），5 小时滚动窗口防刷（窗口只限周池扣减，加油包余额不受限）；
 * 池尽且兜底关=拦截 + 人话话术。周池/窗口用量=ledger 现算 SUM（唯一真源，无 Redis 漂移/重建逻辑）。</p>
 *
 * <p>并发口径（与钱包条件扣减的差异，有意取舍）：gate 判定与 deduct 落账之间存在
 * 窗口期，并发回合可能小幅超扣周池——下回合闸立即拦住，不做行锁串行（对话 QPS 低、
 * 超扣上限=单回合成本，风险可承受；钱包资损路径不受本服务影响）。</p>
 */
public interface IAiCreditService {

    /** 在售档位（SUBSCRIBE + BOOST，enabled=1） */
    List<AiCreditPlan> plans();

    /** 全量档位（含下架行，超管管理视角——下架后仍可见可再上架；step5 P2-5） */
    List<AiCreditPlan> plansAll();

    /** 按主键取档位（含已下架行；P1-6：旧套餐停售后在订租户仍需当前档计算升配差价） */
    AiCreditPlan planById(Long planId);

    /** 生效订阅（status=1 且 end_time>now）；无=Optional.empty（走钱包计费） */
    Optional<AiCreditSubscription> activeSubscription(String tenantId);

    /**
     * 用量与余额快照（周池/窗口/加油包三本账 + 生效订阅信息）。
     * summary.subscribed=false 时三本账无意义（不订阅不扣积分）。
     */
    CreditSummary summary(String tenantId);

    /**
     * 前置闸（模型调用前）：可消耗=通过；池尽或窗口顶格且无加油包余额=拦截。
     * estimateCredits=本回合估算积分（≥1），只用于判断门槛不预留。
     */
    GateResult preGate(String tenantId, long estimateCredits);

    /**
     * 落账一笔消耗：优先周池（受窗口余量约束），溢出走加油包余额；幂等键防重放
     * 双扣。闸后竞态导致的少量缺口照实落（下回合闸兜底）。失败抛异常由调用方决定
     * 是否吞（计费装饰器只记日志不吞会话）。
     * 业务批8 Q6（dspro P1-1 回修）：operatorId=消耗人，落 create_by——
     * 「只看我的/消耗人列/按人筛选」三件套的数据源；自定义 @Insert 不吃 MP 自动填充，
     * 必须显式传。存量历史 DEDUCT 行无 create_by（无法回填，usage 侧无关联键），
     * 展示为「--」如实保留。
     *
     * <p>两层账本批（2026-12-11）起本方法只做「预付层」扣减；完整顺序
     * （周池 → 加油包 → 余额兜底 → 拦）由 {@link #deductTwoLayer} 编排。</p>
     */
    void deduct(String tenantId, long credits, String scene, String idempotencyKey, Long operatorId);

    /**
     * 两层账本批（Q2=1 / Q14=1）：预付层扣减并返回拆分——周池 / 加油包 / 缺口。
     * 缺口由调用方（{@code AiBillingResolver}）按钱包兜底开关决定是否扣现金。
     *
     * <p>与 {@link #deduct} 的差异：返回拆分结果而不是 void；{@code requestId} 写进
     * 流水，同一轮若再扣钱包，两本账用同一个请求号关联。重放（ON CONFLICT 吸收）
     * 返回 {@code replayed=true}，调用方<b>不得</b>再扣钱包。</p>
     *
     * <p>无生效订阅时返回 {@code fromWeekly=0/fromTank=0/gap=credits}，不落积分流水
     * （纯钱包租户由钱包路径整笔结算），由调用方继续按钱包口径处理。</p>
     */
    CreditDeduction deductTwoLayer(String tenantId, long credits, String scene, String idempotencyKey,
                                   Long operatorId, String modelName, java.math.BigDecimal multiplier,
                                   java.math.BigDecimal unitPrice, String requestId, Long automationRunId);

    /**
     * 租户钱包余额兜底开关（Q14=1）：无行 / NULL 一律 false。
     * 只控制「预付层用完后是否允许动现金」，不影响纯钱包租户的既有消费。
     */
    boolean walletFallbackEnabled(String tenantId);

    /**
     * 平台级余额兜底总闸（Q14 案 1）：默认开；sys_config 配 false/0/off 时全平台一律
     * 按「关」处理，供事故一键止损。租户开关不能覆盖总闸。
     */
    boolean walletFallbackGloballyEnabled();

    /**
     * 改租户钱包余额兜底开关（租户管理员自助；平台超管只能强制关不能强制开，
     * Controller 侧校验）。变更写一条 ADJUST 审计流水（谁 / 旧值 / 新值）。
     */
    void setWalletFallback(String tenantId, boolean enabled, Long operatorId);

    /**
     * 额度三级管控批（Q17=1）：带<b>快照</b>的落账重载——modelName / multiplier / unitPrice
     * 是结算这一刻的值，写进流水三列；改倍率或换模型后旧行一个字不动。
     * 传 null 的字段落 NULL（历史行同形态：不追填，避免编数）。
     */
    void deduct(String tenantId, long credits, String scene, String idempotencyKey, Long operatorId,
                String modelName, java.math.BigDecimal multiplier, java.math.BigDecimal unitPrice);

    /**
     * 管理端订阅/续订某档位（旧生效行翻 0，新行 start=now，end=now+duration 周）。
     * 业务批8 Q4：grant=false 从租户钱包扣款（余额不足 409 人话整笔回滚）；grant=true
     * 赠送开通不扣钱（仅超管可用，Controller 侧拦截）。
     *
     * <p>两层账本批（2026-12-11）：订阅只负责「有没有预付层」，<b>不再</b>自动把
     * {@code consume_mode} 切成 CREDIT——两层并存后不存在消费方式二选一。</p>
     */
    AiCreditSubscription subscribe(String tenantId, String planCode, Long operatorId, boolean grant);

    /**
     * 两层账本批 Q13=1：套餐升配（即时生效，按剩余周期补差价）。
     *
     * <p>规则：旧套餐剩余价值 = 旧价 × 剩余时长 ÷ 总时长；补差价 = 新价 − 剩余价值，
     * 最低 0。新套餐沿用原订阅的到期时间（不重开完整周期）。降配（新价低于旧价）
     * 直接 409：当前周期继续用原套餐，到期后再重新选低档，本批不做预约降配。</p>
     */
    AiCreditSubscription changePlan(String tenantId, String newPlanCode, Long operatorId, boolean grant);

    /** 管理端购买加油包（BOOST 档，credits 入余额）；grant 口径同 subscribe */
    void boost(String tenantId, String planCode, Long operatorId, boolean grant);

    /**
     * 业务批7 Q1：订阅租户的联网次数档位（ai_credit_plan.websearch_limit_per_user_daily）。
     * 空=未订阅或套餐未配档位（调用方沿用租户默认口径）。
     */
    Optional<Integer> subscriberWebsearchLimit(String tenantId);

    /**
     * 额度三级管控批（2026-11-26 / Q4=3 + Q18=1）：订阅套餐的「每人每天建议积分上限」
     * （ai_credit_plan.suggested_daily_credit_per_user）。
     * 空=未订阅、或套餐没给建议（列 0/NULL）——调用方据此落到平台兜底数。
     */
    Optional<Integer> subscriberSuggestedDailyCredit(String tenantId);

    /**
     * 流水真分页（业务批7 Q4）：bizType/beginTime/endTime(yyyy-MM-dd) 可选过滤，
     * 时间按当天 00:00:00~23:59:59 闭区间展开。
     * 业务批8 Q6：filterUserId 非空=按人筛选/只看我的（create_by=该用户），行回填 operatorName 昵称。
     */
    TableDataInfo<AiCreditLedger> ledgerPage(String tenantId, String bizType,
                                                String beginTime, String endTime, Long filterUserId,
                                                PageQuery pageQuery);

    /**
     * AI 缺口批 Q7（2026-10-14）：流水导出列表——与 ledgerPage 同筛选同排序，无分页，
     * 上限 1 万行防呆；行回填 operatorName 昵称。
     */
    List<AiCreditLedger> ledgerList(String tenantId, String bizType,
                                       String beginTime, String endTime, Long filterUserId);

    /** 业务批8 Q6：近 90 天该租户有流水的操作人（userId+昵称，按人筛选下拉） */
    List<java.util.Map<String, Object>> ledgerOperators(String tenantId);

    /**
     * 业务批8 Q2 / 额度三级管控批 Q13=1 + Q22=1：当前租户在用 CHAT 模型的倍率表。
     * 每行两个不同的数：<b>relativePrice</b>=相对基准模型的官方价倍数（只给人看，不参与扣分）；
     * <b>perRound</b>=真实扣分（一轮成本 × 100 × 平台系数 × 手工系数）。
     */
    List<java.util.Map<String, Object>> modelRates(String tenantId);

    /**
     * Q22=1：平台加价系数（sys_config 键 {@code ai.credit.platform-factor}，缺省 1.0）。
     * 扣分 = 一轮成本（元）× 100 × 平台系数 × 该模型手工系数。
     */
    java.math.BigDecimal platformFactor();

    /**
     * Q13=1：改某个模型的手工系数（ai_config.credit_multiplier）。
     * null 或 1 = 恢复自动（列写回 NULL，等价「没设过」）；正数 0~100。
     */
    void updateModelMultiplier(String tenantId, Long configId, java.math.BigDecimal multiplier);

    /** 用户侧近 N 条（明细弹层） */
    List<AiCreditLedger> recent(String tenantId, int limit);

    /**
     * 租户消费方式（兼容旧调用方；<b>不再参与计费</b>）。
     * 两层账本批起派生自「有没有生效订阅」：有=CREDIT、无=WALLET。新代码请直接查
     * {@link #activeSubscription} / {@link #walletFallbackEnabled}，不要再拿这个字符串
     * 决定走哪条扣费路径。
     *
     * @deprecated 2026-12-11 两层账本批：消费方式二选一已取消，保留仅为旧调用方编译兼容。
     */
    @Deprecated
    String consumeMode(String tenantId);

    /**
     * 显式切换消费方式（<b>已停用</b>）。两层账本并存后不再需要二选一，
     * 调用直接返回 410 人话，防止旧界面静默改坏计费口径。
     *
     * @deprecated 2026-12-11 两层账本批：请改用订阅 / 钱包兜底开关。
     */
    @Deprecated
    void setConsumeMode(String tenantId, String mode, Long operatorId);

    /** 各档位当前生效订阅租户数（管理页改价影响提示：planCode → count） */
    java.util.Map<String, Long> activeTenantCountByPlan();

    /**
     * 2026-12-30 定价中心 Q5：套餐是否已到期（从未订阅=false；无 active 且最近一条订阅 end_time<=now=true）。
     * 只由 AiBillingResolver.gate/gateBackground 在 hasPrepaidLayer 前调用，不改变结算分支。
     */
    boolean subscriptionExpired(String tenantId);

    /** 2026-12-30 定价中心 Q5：当前租户钱包可用余额（客户页「套餐与加油包」展示） */
    java.math.BigDecimal walletAvailable(String tenantId);

    /** 2026-12-30 定价中心 Q3：某套餐当前生效订阅人数（编辑条款二次确认用） */
    long activeSubscriberCount(Long planId);

    /** 档位新增/编辑（业务批8 Q4：任何参数可改；id 空=新增） */
    AiCreditPlan savePlan(com.smartdock.domain.bo.AiCreditPlanBo bo, Long operatorId);

    /** 档位上下架（enabled 1/0） */
    void changePlanStatus(Long planId, String enabled, Long operatorId);

    /** 档位上下架（带 2026-12-30 定价中心保底利润 0–20% 二次确认） */
    void changePlanStatus(Long planId, String enabled, Long operatorId, Boolean confirmLowMargin);

    record CreditSummary(boolean subscribed, String planCode, String planName, Date endTime,
                         long weeklyUsed, long weeklyCap, long windowUsed, long windowCap,
                         int windowHours, long tankBalance, Date weekStart, Date windowOldestAt,
                         long weekSpent, long monthSpent,
                         long totalQuota, long termUsed) {

        public long weeklyRemaining() {
            return Math.max(0, weeklyCap - weeklyUsed);
        }

        /**
         * 预付层当前可动用积分（两层账本批 Q2）：周池受 5 小时窗口约束，
         * 窗口顶格时周池不可用；加油包不受窗口限制。两者相加即「不碰钱包能扣多少」。
         */
        public long prepaidRoom() {
            long windowRoom = Math.max(0, windowCap - windowUsed);
            long weeklyUsable = Math.min(weeklyRemaining(), windowRoom);
            return weeklyUsable + Math.max(0, tankBalance);
        }

        /** 业务反馈批1015b Q12：整周期总额剩余（先软后硬——只展示/预警，不参与扣费闸） */
        public long totalRemaining() {
            return Math.max(0, totalQuota - termUsed);
        }
    }

    record GateResult(boolean blocked, String message) {

        public static GateResult pass() {
            return new GateResult(false, null);
        }
    }

    /**
     * 预付层扣减拆分（两层账本批）。
     *
     * @param fromWeekly 周池扣减
     * @param fromTank   加油包扣减
     * @param gap        预付层没盖住的缺口（积分；1 积分=1 分钱）
     * @param replayed   幂等键重放（已落过账，调用方不得再扣钱包）
     */
    record CreditDeduction(long fromWeekly, long fromTank, long gap, boolean replayed) {

        public static CreditDeduction none(long gap) {
            return new CreditDeduction(0, 0, gap, false);
        }
    }
}

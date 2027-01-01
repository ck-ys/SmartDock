package com.smartdock.assistant.infrastructure;

import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.service.AutomationBillingContext;

import com.smartdock.aibilling.support.AiCreditPricing;
import com.smartdock.assistant.service.AssistantCostLedger;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.redis.utils.RedisUtils;
import com.smartdock.common.text.HumanText;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiModelPrice;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.AiBillingResolver;
import com.smartdock.service.support.AiBillingService;
import com.smartdock.service.support.AiTokenUsageSnapshot;
import com.smartdock.service.support.TenantWalletService;
import com.smartdock.assistant.service.RunLedgerService;
import com.smartdock.assistant.support.AssistantRunIssues;
import com.smartdock.assistant.support.DailyQuotaDetector;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 助手会话计费装饰器(批D D1-①): 包装 AgentScope Model, 每次调用记 usage + 钱包扣费。
 *
 * <p>设计要点:</p>
 * <ul>
 *   <li><b>不缓冲流</b>: doOnNext 只聚合 usage 与回显字符数, 响应 token 逐个透传;
 *       doFinally 同步落账(计费三写事务化, 见 AiBillingService#recordTransactional)。</li>
 *   <li><b>服务端序号</b>: 本装饰器实例(=一个会话 agent)AtomicLong 自增, 幂等键
 *       "ai-smartdock:assistant:{tenant}:{configId}:{seq}"。六审勘误(dspro P1-3): 键含 instanceId
 *       ⇒ 实际防的是「同一订阅内重复触发 doFinally」; 跨订阅/agent 重建会生成新键,
 *       重放将双记——known limitation, 勿再把本注释当跨订阅幂等保障读。</li>
 *   <li><b>前置余额闸</b>: 每次调用前查可用余额, 低于单回合门槛直接 Flux.error 友好话术,
 *       不产生任何模型费用; 事后余额不足由 recordTransactional 留痕免扣。</li>
 *   <li><b>usage 缺失三件套</b>(D1-⑤): 模型未回传 usage 时——断言(检测到缺失)→ 告警(WARN 日志)
 *       → 兜底按字符数估算 token(估算偏保守多计, 防免费用), scene 打 "est" 标记可筛查。</li>
 * </ul>
 *
 * <p>计费失败不吞会话: recordTransactional 抛出的非预期异常在 doFinally 捕获只记 ERROR,
 * 本次回复已发完不受影响; 前置闸才是拦截点。</p>
 */
@Slf4j
public class BillingModelDecorator implements Model {

    /** 计费调用方标识(usage.caller, 对应钱包 service_code=AI_ASSISTANT_CHAT) */
    public static final String CALLER = "ASSISTANT_CHAT";

    /** 单回合最低可用余额(元): 低于即前置拦截。v4-flash 价位下一回合成本约 0.001~0.01 元 */
    private static final BigDecimal MIN_TURN_BALANCE = new BigDecimal("0.01");

    /** usage 缺失时的字符→token 估算系数(dsflash 复核: 中文≈1 token/字, 取 1.0 防少计; 英文多计=防免费用方向可接受) */
    private static final double CHARS_TO_TOKENS = 1.0;

    /** usage 缺失时输出 token 下限(模型隐性开销: 提示模板/推理前缀, 兜底多计) */
    private static final int EST_OUTPUT_FLOOR = 256;

    /** 欠费地板价 Redis 键前缀(glm53 P2-2: 事后不足免扣的租户, 下回合门槛抬到欠额×10, 余额充够自动放行) */
    private static final String FLOOR_KEY_PREFIX = "smartdock:assistant:billing:floor:";

    /** 地板价上限(元): 欠费抬门槛的封顶, 防异常大单把租户永久锁死 */
    private static final BigDecimal FLOOR_CAP = new BigDecimal("1.00");

    /** 地板价 TTL: 兜底自动过期, 充值路径之外的保险丝 */
    private static final java.time.Duration FLOOR_TTL = java.time.Duration.ofDays(7);

    private final Model delegate;
    private final AiConfig config;
    private final Long userId;
    private final AiBillingService billingService;
    private final TenantWalletService walletService;
    /** 模型价格服务(前置闸动态门槛: 按当前价估算本回合成本) */
    private final IAiModelPriceService priceService;
    /**
     * 平台转向 §3.4.4：实例创建时取一次的计费模块状态快照——本 run 的全部用量都按它记账，
     * run 中途关模块不改变本次 run 的计费语义，也不会去碰空账本报错。
     */
    private final boolean billingOpenAtStart;
    /** 装饰器实例雪花号(每会话 agent 一个): 幂等键的实例段——seq 只在本实例内递增,
     * 没有实例段时新会话首笔(seq=1)会撞历史会话同键被重放短路=免费(坑73, E2E 实证) */
    private final long instanceId = com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
    private final AtomicLong serverSeq = new AtomicLong();
    /** 回合成本累加器(批E E4): 逐笔累计, enricher 在 RUN_FINISHED 前取走发 cost_meta 帧 */
    private final AssistantCostLedger costLedger;

    /** 批6-#2：在飞收割判别键（会话 threadId；null=不参与判别——侧车） */
    private final String threadKey;
    /** Q8 钥匙池上报（可空：侧车/单测不注入） */
    private com.smartdock.service.support.ProviderKeyPool keyPool;
    /** goal 加固 H5：scene 场景后缀（空=主链零变化；侧车传 "|sidecar:followup"/"|sidecar:title"，
     *  对账④的「助手计费不平」检查与成本报表据此拆分主链/侧车） */
    private String sceneTag = "";

    /** R5 积分模式（2026-10-13）：null=钱包计费（原路径零改动）；主链注入后订阅租户走积分前置闸+积分落账 */
    private IAiCreditService creditService;

    /**
     * 两层账本批（2026-12-11）：预付层 / 余额兜底解析器。null=旧钱包口径（侧车/单测零行为变化）。
     */
    private AiBillingResolver billingResolver;

    /**
     * 额度三级管控批（2026-11-26 / Q9=2）：个人积分上限闸。null=不判（侧车/单测零行为变化）。
     * 挂在企业池 preGate <b>之前</b>——先判「这个人今天还有没有额度」，再判「公司池还有没有」。
     */
    private AssistantUserQuotaService quotaService;

    /** 2026-11-11 Q2-2 补丁：模型失败侧落问题行用（null=侧车/单测，不落） */
    private RunLedgerService runLedgerService;

    /** 2026-12-31 Q4：模型失败同步终局化回调（null=旧路径，仅落问题行不终局化） */
    private ModelFailureFinalizer failureFinalizer;

    /** 2026-12-31 Q4 审查回修：本实例模型流订阅代次——只有最新一次订阅的迟到错误才允许终局化，
     *  旧轮迟到 doOnError 不许把同 thread 新一轮正常 RUNNING 误判 FAILED */
    private final AtomicLong streamGeneration = new AtomicLong();

    /** 两层账本批 glm54 P1：自动化运行号（构造时捕获；null=非自动化调用） */
    private Long automationRunId;

    /**
     * 子智能体后台线程隔离（执行计划 §5.1）：true=本装饰器只负责把账落到父用户账上，
     * 不碰父会话的 costLedger 在飞计数 / 回合成本累计——子体线程可能残留/换乘父 run ThreadLocal，
     * 不能把子体消耗记到父 run 角标里。默认 false=主链零变化。
     */
    private boolean isolatedFromRunCost;

    /** 子体用量旁路回调：每次 record（含估算兜底）回调 (rawUsage, estimated)，供 SubagentUsageCollector 汇总 */
    private BiConsumer<ChatUsage, Boolean> usageObserver;

    /** 子体隔离开关（链式；默认 false 保持主链/侧车行为不变） */
    public BillingModelDecorator isolatedFromRunCost(boolean isolated) {
        this.isolatedFromRunCost = isolated;
        return this;
    }

    /** 用量旁路回调（链式；空=不回调；回调异常不影响落账主流） */
    public BillingModelDecorator usageObserver(BiConsumer<ChatUsage, Boolean> observer) {
        this.usageObserver = observer;
        return this;
    }

    /** goal 加固 H5：链式设置场景后缀（构造器保持七参不动，主链调用零改动） */
    /**
     * AI 缺口批 Q8（2026-10-14）：注入厂商钥匙池——流失败按错误分类冷却「本回合用的那把
     * 钥匙」、成功清冷却（归因口径见 ProviderKeyPool 类头：内存记最后 pick，低 QPS 并发
     * 窗口极小+自愈）。null=不上报（侧车/单测路径零行为变化）。
     */
    public BillingModelDecorator keyPool(com.smartdock.service.support.ProviderKeyPool pool) {
        this.keyPool = pool;
        return this;
    }

    /** 两层账本批 glm54 P1 回修：自动化运行号在「建 agent 那一刻」显式带入装饰器。
     *  ThreadLocal 只在 run 线程有值，后续模型调用在 boundedElastic 订阅时读到 null，
     *  预算/导出会少算自动化消耗；构造时捕获一次、每条流都用同一个值。 */
    public BillingModelDecorator automationRunId(Long runId) {
        this.automationRunId = runId;
        return this;
    }

    public BillingModelDecorator sceneTag(String tag) {
        this.sceneTag = tag == null ? "" : tag;
        return this;
    }

    /** R5：链式注入积分服务（AssistantAgentFactory 主链；侧车/单测不传=钱包计费） */
    public BillingModelDecorator creditService(IAiCreditService svc) {
        this.creditService = svc;
        return this;
    }

    /** 两层账本批：链式注入统一解析器（主链注入；不传=旧钱包口径，零行为变化） */
    public BillingModelDecorator billingResolver(AiBillingResolver resolver) {
        this.billingResolver = resolver;
        return this;
    }

    /** 额度三级管控批：链式注入个人额度服务（主链注入；不传=不判个人上限） */
    public BillingModelDecorator quotaService(AssistantUserQuotaService svc) {
        this.quotaService = svc;
        return this;
    }

    /**
     * 2026-11-11 拍板 Q2-2 补丁：链式注入会话服务——模型失败侧落「这轮为什么没回答」
     * 问题行。背景（活体实证，SSE 抓帧+日志）：AgentScope 2.1.0-BETA1 的 ReActAgent
     * 把模型错误吞成无终态收流（RUN_ERROR 帧对服务商故障永远不出，流里只有
     * RUN_STARTED），记录器的 RUN_ERROR 分支对这类故障不可达——装饰器是错误必经之
     * 路，改在这里捕获。null=不落（侧车/单测）。
     */
    public BillingModelDecorator issueRecorder(RunLedgerService svc) {
        this.runLedgerService = svc;
        return this;
    }

    /** 模型失败同步终局化回调：把 run 迁到 FAILED 并落问题行、退回合（主链注入） */
    @FunctionalInterface
    public interface ModelFailureFinalizer {
        void finalizeFailure(String runId, String code, String detail);
    }

    /**
     * 2026-12-31 Q4：注入模型失败同步终局化回调。AgentScope 对服务商错误只发 RUN_STARTED 就
     * 收流，run 行会挂到 60s 收割前一直 RUNNING，用户点「再问一次」被 409「上一轮回答还在
     * 生成中」挡住；装饰器是错误必经之路，在此同步把 run 终局化并落问题行。null=旧行为。
     */
    public BillingModelDecorator failureFinalizer(ModelFailureFinalizer finalizer) {
        this.failureFinalizer = finalizer;
        return this;
    }

    public BillingModelDecorator(Model delegate, AiConfig config, Long userId,
                                 AiBillingService billingService, TenantWalletService walletService,
                                 IAiModelPriceService priceService, AssistantCostLedger costLedger) {
        this(delegate, config, userId, billingService, walletService, priceService, costLedger, null);
    }

    /** 批6-#2 扩参：threadKey=会话 threadId（在飞收割判别键，主链注入；侧车/单测走七参
     *  重载传 null=跳过标记——侧车不登记 run，不在收割判别域内） */
    public BillingModelDecorator(Model delegate, AiConfig config, Long userId,
                                 AiBillingService billingService, TenantWalletService walletService,
                                 IAiModelPriceService priceService, AssistantCostLedger costLedger,
                                 String threadKey) {
        this.delegate = delegate;
        this.config = config;
        this.userId = userId;
        this.billingService = billingService;
        this.walletService = walletService;
        this.priceService = priceService;
        this.costLedger = costLedger;
        this.threadKey = threadKey;
        // 平台转向：计费闸只在这里读一次（主链/侧车同一口径；侧车也在实例创建时定快照）
        this.billingOpenAtStart = billingService.isBillingOpen(config.getTenantId());
    }

    /**
     * 模型失败侧落问题行（挂在 doOnError、人话映射之前——映射后的文案不含状态码，
     * 判因抓不到）。runId 按 thread 最新 RUNNING 反查；侧车（threadKey null）与无
     * 在途 run 不落。走带闸门入口（终审 P2-1）：反查与落库之间 run 若已终局化/换发
     * 新轮，服务端回查状态后丢弃，防幽灵问题行。异常全吞：问题行绝不连坐计费主流。
     */
    private void recordModelFailureIssue(Throwable err, long generation) {
        if (runLedgerService == null || threadKey == null || threadKey.isBlank()) {
            return;
        }
        try {
            if (failureFinalizer != null && generation != streamGeneration.get()) {
                // 旧订阅迟到错误（取消/中断后延迟到达）：当前已有更新的模型流订阅，
                // 不能按 thread 最新 RUNNING 反查去终局化新一轮的 run
                return;
            }
            String runId = runLedgerService.latestRunningRunIdOfThread(config.getTenantId(), userId, threadKey);
            if (runId == null) {
                return;
            }
            // 重试耗尽/包装异常都要剥链——RetryExhaustedException 的 "Retries
            // exhausted" 不含特征词，根因（401/429/超时）才判得出码；suppressed
            // 也纳入（429 常埋在 suppressed，见 isQuotaLike 同款口径）
            String signature = failureSignature(err);
            // 2026-12-31 Q4：当天免费额度用完单独成码（直接扫完整异常链，避免 600 字签名截断漏判）
            String code = DailyQuotaDetector.isDailyQuota(err)
                ? AssistantRunIssues.QUOTA_DAILY
                : AssistantRunIssues.classify(null, signature);
            if (failureFinalizer != null) {
                // 2026-12-31 Q4：同步终局化（FAILED + 问题行 + 退款），避免 run 一直 RUNNING
                // 挡住用户立刻点「再问一次」；走回调而不是再落一条问题行，防同 run 双行
                failureFinalizer.finalizeFailure(runId, code, signature);
            } else {
                runLedgerService.recordRunIssueForRunningRun(runId, code, signature);
            }
        } catch (Exception e) {
            log.warn("[AssistantBilling] 模型失败问题行落库跳过(不影响主流): {}", e.getMessage());
        }
    }

    /** 错误链签名：类名+消息逐层拼接（含 suppressed 消息）；限深 8 层+自引用防环 */
    private static String failureSignature(Throwable err) {
        StringBuilder sb = new StringBuilder();
        Throwable t = err;
        int hops = 0;
        while (t != null && hops < 8) {
            if (sb.length() > 0) {
                sb.append(" <- ");
            }
            sb.append(t.getClass().getSimpleName());
            if (t.getMessage() != null) {
                sb.append(": ").append(t.getMessage());
            }
            for (Throwable s : t.getSuppressed()) {
                if (s != null && s.getMessage() != null) {
                    sb.append(" | ").append(s.getMessage());
                }
            }
            t = t.getCause() == t ? null : t.getCause();
            hops++;
        }
        return sb.length() > 600 ? sb.substring(0, 600) : sb.toString();
    }

    @Override
    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> toolSchemas, GenerateOptions options) {
        // 状态随订阅隔离(dspro P2-5): 聚合器/序号/前置闸全部下沉 defer——未来框架若冷流多订阅,
        // 各订阅独立聚合独立落账, 不再共享 lastUsage/replyChars 互相覆盖
        return Flux.defer(() -> doStream(messages, toolSchemas, options));
    }

    private Flux<ChatResponse> doStream(List<Msg> messages, List<ToolSchema> toolSchemas, GenerateOptions options) {
        int promptChars = countPromptChars(messages);
        // 平台转向 §3.4.4：计费关 = 额度不生效（租户自带 Key），钱包/积分门槛整段不算；
        // 用量照记（落 PAUSED），快照语义见 billingOpenAtStart
        // 03C P0 #6：计费开启时先过钱包状态闸，再判零成本/无价档——冻结/停用钱包连
        // 免费模型也不能调用（原先 zeroCostTier 直接跳过整段余额闸，绕过冻结/停用）
        if (billingOpenAtStart && walletService != null) {
            String blockedMessage = walletService.walletBlockedMessage(config.getTenantId());
            if (blockedMessage != null) {
                log.warn("[AssistantBilling] 钱包状态拦截: 租户 {} 状态异常（零成本档同样拒绝）: {}",
                    config.getTenantId(), blockedMessage);
                return Flux.error(new ServiceException(blockedMessage, TenantWalletService.CODE_WALLET_LOCKED));
            }
        }
        // 三元门槛: 静态最低 0.01 + 欠费地板价 + 本回合估算成本(glm53 P2-2: 低余额免费敞口闭环)
        BigDecimal turnFloor = billingOpenAtStart ? currentFloor() : BigDecimal.ZERO;
        BigDecimal estimate = billingOpenAtStart ? estimateTurnCost(promptChars) : BigDecimal.ZERO;
        // 积分优先（2026-12-29 拍板方案 A）：显式积分价租户按积分估算，不再拿人民币估值判门槛
        boolean explicitCreditPrice = AiCreditPricing.hasExplicitPricing(config);
        boolean explicitFreeTier = AiCreditPricing.isExplicitFree(config.getCreditPricingMode());
        // 两层账本批（2026-12-11，Q2=1/Q14=1）：有生效订阅=预付层优先；没有=纯钱包。
        // 不再读 consumeMode 的 WALLET/CREDIT 二选一——订阅与钱包分层并存，
        // 预付费额度用完后是否动钱包由租户「余额兜底开关」单独决定（默认关）。
        // 平台转向 §3.4.4：计费模块关闭时限额整段旁路（prepaidMode 也必须为 false）。
        boolean prepaidLayer = billingOpenAtStart && billingResolver != null
            && billingResolver.hasPrepaidLayer(config.getTenantId());
        // 自动化运行号在订阅时刻捕获（doFinally 可能换线程，不能到落账时再读 ThreadLocal）
        // 两层账本批 glm54 P1：优先用建 agent 时带入的实例字段——第二次及以后的模型调用
        // 在 boundedElastic 订阅，run 线程的 ThreadLocal 已读不到。
        final Long automationRunId = this.automationRunId != null
            ? this.automationRunId
            : AutomationBillingContext.currentRunId();
        /**
         * 额度三级管控批（Q17=1）：<b>进门预检这一刻</b>就把倍率快照取好——结算写快照值。
         * 取的是「平台系数 × 手工系数」，与扣分公式同源；取不到（异常）就 null，
         * 流水三列落 NULL 并在下面 WARN，绝不拿一个编出来的数充快照。
         */
        java.math.BigDecimal snap = null;
        if (prepaidLayer) {
            if (explicitCreditPrice) {
                // 显式积分价即最终价：不再乘平台系数 / 手工倍率，流水快照记 1
                snap = BigDecimal.ONE;
            } else {
                try {
                    snap = creditService.platformFactor().multiply(creditMultiplier(config));
                } catch (Exception e) {
                    log.warn("[AssistantBilling] 倍率快照取失败, 本笔流水快照列留空 tenant={} model={}",
                        config.getTenantId(), config.getModelName(), e);
                }
            }
        }
        // lambda 里只能引 effectively-final——这里定成常量
        final java.math.BigDecimal multiplierSnapshot = snap;
        // 本回合显式积分估算（-1=不走显式积分轨）
        long explicitTurnCredits = -1L;
        if (prepaidLayer && explicitCreditPrice) {
            explicitTurnCredits = estimateExplicitTurnCredits(promptChars);
        }
        // 免费档(dspro 三审 P2): 无价行且按次单价 0(如 OPENCODE free 模型)——实扣恒 0 元,
        // 0.01 静态门槛会把零余额租户挡在免费模型外且话术误导「额度不足」; 欠费地板价同理不惩罚
        boolean zeroCostTier = explicitFreeTier
            || (prepaidLayer && explicitCreditPrice
                ? explicitTurnCredits <= 0 : estimate.signum() == 0);
        // 显式积分价 + 预付订阅：即使估分为 0 也走积分轨（不能落到钱包扣人民币）
        boolean prepaidMode = prepaidLayer && (!zeroCostTier || explicitCreditPrice);
        // 2026-12-30 定价中心 Q5 回修（深审 P0-1）：到期即停——到期后 hasPrepaidLayer=false，
        // 主链不会进 prepaidMode 分支，必须在这里显式拦，否则会直接走纯钱包扣费；
        // 到期且余额兜底关 → 阻断提示续费；兜底开 → 继续走下面既有的纯钱包门槛与扣费逻辑。
        if (billingOpenAtStart && billingResolver != null && !prepaidLayer
            && billingResolver.subscriptionExpiredBlocked(config.getTenantId())) {
            log.warn("[AssistantBilling] 套餐到期拦截: 租户 {} 已到期且余额兜底关闭", config.getTenantId());
            return Flux.error(new ServiceException(AiBillingResolver.SUBSCRIPTION_EXPIRED_MESSAGE));
        }
        if (!billingOpenAtStart) {
            // Q21：计费关闭不再字面免限额——平台管理员可给关闭单位设每日调用次数兜底上限
            try {
                billingService.assertClosedBillingCallAllowed(config.getTenantId());
            } catch (ServiceException e) {
                log.warn("[AssistantBilling] 计费关闭租户日调用上限拦截: 租户 {} {}",
                    config.getTenantId(), e.getMessage());
                return Flux.error(e);
            }
            // 计费模块关闭：不是「余额检查失败」，是限额明确旁路（plan §3.4.4）
            log.info("[BILLING_BYPASS] tenant={} user={} reason=module_disabled",
                config.getTenantId(), userId);
        } else if (!zeroCostTier) {
            if (prepaidMode) {
                // 额度三级管控批（Q9=2）：调模型前再直查一次个人额度（进门那次可能已过很久，
                // 或这一轮多调几次模型）。放在企业池闸之前——先判「这个人」，再判「公司池」
                if (quotaService != null) {
                    quotaService.assertPersonalCredits(config.getTenantId(), userId, "调模型前");
                }
                // 1 积分=1 分钱：回合门槛=估算元值×100 向上取整，只判门槛不预留；
                // 业务批8 Q2 / Q22=1：乘「平台系数 × 手工系数」——与落账同一份快照，
                // 两处口径必须一致（否则闸按 A 算、账按 B 扣）。显式积分价直接按积分估算。
                long estCredits;
                if (explicitCreditPrice) {
                    estCredits = Math.max(1L, explicitTurnCredits);
                } else {
                    estCredits = Math.max(1, estimate.movePointRight(2)
                        .multiply(multiplierSnapshot != null ? multiplierSnapshot : creditMultiplier(config))
                        .setScale(0, RoundingMode.CEILING).longValue());
                }
                // 只有积分价、没有人民币价的模型，预付不够时不能拿钱包兜底
                boolean allowWalletFallback = !explicitCreditPrice || hasCnyPrice();
                AiBillingResolver.Gate gate =
                    billingResolver.gate(config.getTenantId(), estCredits, allowWalletFallback);
                if (gate.blocked()) {
                    log.warn("[AssistantBilling] 两层前置拦截: 租户 {} 估算 {} 积分 source={}",
                        config.getTenantId(), estCredits, gate.source());
                    return Flux.error(new ServiceException(gate.message()));
                }
            } else {
                BigDecimal threshold = MIN_TURN_BALANCE.max(turnFloor).max(estimate);
                BigDecimal available = walletService.availableBalanceOf(config.getTenantId());
                if (available.compareTo(threshold) < 0) {
                    log.warn("[AssistantBilling] 前置拦截: 租户 {} 可用余额 {} 低于回合门槛 {}(floor={} est={})",
                        config.getTenantId(), available.toPlainString(), threshold.toPlainString(),
                        turnFloor.toPlainString(), estimate.toPlainString());
                    return Flux.error(new ServiceException("AI 助手额度不足（当前可用 " + HumanText.money(available)
                        + " 元），请联系管理员充值后再试"));
                }
            }
        }
        long seq = serverSeq.incrementAndGet();
        final long generation = streamGeneration.incrementAndGet();
        long startAt = System.currentTimeMillis();
        AtomicReference<ChatUsage> lastUsage = new AtomicReference<>();
        AtomicLong replyChars = new AtomicLong();
        // 同一流多次订阅也只按一次调用落账(同订阅内; 跨订阅=新键新记, 见类头六审勘误)
        AtomicBoolean recorded = new AtomicBoolean(false);
        // 批6-#2：模型调用在飞标记（键=构造注入的 threadId——RunContext ThreadLocal 在
        // 首调订阅时刻尚未刷新（首批事件先于订阅是时序巧合不可依赖），静态键零时序依赖。
        // 侧车（标题/追问）传 null 跳过——它们不登记 run，不在收割判别域内）。
        // doFinally 里清——包括断连拆链的 CANCEL：清零后收割器才会放行
        final String inflightKey = isolatedFromRunCost ? null : threadKey;
        if (inflightKey != null && !inflightKey.isBlank()) {
            costLedger.markInFlight(inflightKey);
        }
        // R2-F1/ISSUE-001 修（2026-10-14）：delegate.stream(...) 若同步抛出（PII/思考档/
        // 记忆等装饰器装配期异常），doFinally 不建链——在飞计数永久留 1，该 thread 的
        // 60s 收割永久失能（退化为 15min 兜底）+ inFlights 队首钉死。装配期同步抛出在
        // 此显式清零后再原样上抛（Flux.error 走不到订阅者订阅前的 doFinally，这是
        // Reactor 语义缺口，只能手工补偿）。
        reactor.core.publisher.Flux<ChatResponse> stream;
        try {
            stream = delegate.stream(messages, toolSchemas, options);
        } catch (RuntimeException e) {
            if (inflightKey != null && !inflightKey.isBlank()) {
                costLedger.clearInFlight(inflightKey);
            }
            throw e;
        }
        return stream
            // Q8 钥匙池上报：失败按错误分类冷却（429=10min / 401·402·403=30min）、
            // 成功清冷却。必须挂在 onErrorMap 之前——映射后的 ServiceException 人话
            // 文案不含状态码，classify 就抓不到了
            .doOnError(err -> {
                if (keyPool != null) {
                    keyPool.reportFailure(config.getTenantId(), config.getProvider(), err);
                }
                // 2026-11-11 Q2-2 补丁：服务商故障侧的问题行捕获（须在下方 onErrorMap
                // 之前——doOnError 天然在映射前，拿到的还是原始错误）
                recordModelFailureIssue(err, generation);
            })
            .doOnComplete(() -> {
                if (keyPool != null) {
                    keyPool.reportSuccess(config.getTenantId(), config.getProvider());
                }
            })
            // 2026-11-11 STEP03（下一步批 Q2-1）：额度/限流必须先于「重试用尽」判——
            // 429 会被框架重试到耗尽，用户看到的原话是「可能正忙或网络不稳」，于是去查网络；
            // 真实原因是额度或频率封顶，唯一有效出路是换模型/充值。这里按错误链（含 cause
            // 与 suppressed）找 429 特征，命中就给一条带出路的文案。
            .onErrorMap(
                ex -> {
                    Throwable root = reactor.core.Exceptions.unwrap(ex);
                    // 2026-12-31 Q4：当天免费额度用完（如 free-models-per-day）即使原文不带
                    // 429/rate/quota 字样也必须进分流；未命中保持旧判定完全不变
                    return DailyQuotaDetector.isDailyQuota(root) || isQuotaLike(root);
                },
                ex -> {
                    Throwable root = reactor.core.Exceptions.unwrap(ex);
                    if (DailyQuotaDetector.isDailyQuota(root)) {
                        // 独立原因码 quota_daily：HTTP 语义码保持 429，不写「约 N 秒后可再试」
                        // （等重试窗口不会恢复），服务商原文由 doOnError 侧落 issue.detail
                        return new ServiceException(DailyQuotaDetector.MESSAGE, 429);
                    }
                    return new ServiceException(
                        "模型额度或频率已到上限（服务商回了 429），约 "
                            + retryAfterSeconds(root)
                            + " 秒后可再试。也可以在输入框敲「/模型」换一个模型", 429);
                })
            // 业务批7 Q13：agentscope 框架模型重试耗尽抛 RetryExhaustedException（英文
            // "Retries exhausted: 2/2" 原样直出界面）——此处统一映射人话；侧车链自身
            // 吞异常不受影响，正常失败原因（非重试耗尽）原样透传不遮蔽。
            // 类位实证（jar -tf reactor-core-3.7.18）：该异常是 reactor.core.Exceptions 的
            // 包级私有内部类，外部无法引用类字面量——改谓词式匹配（类名精确+消息前缀兜底）
            .onErrorMap(
                // dspro P2-5：Exceptions.unwrap 先剥 reactor 包装（CompletionException 等），
                // 否则被包一层的重试耗尽英文原文仍会漏到界面
                ex -> {
                    Throwable t = reactor.core.Exceptions.unwrap(ex);
                    return "reactor.core.Exceptions$RetryExhaustedException".equals(t.getClass().getName())
                        || (t.getMessage() != null && t.getMessage().startsWith("Retries exhausted"));
                },
                ex -> new ServiceException("模型连续重试后仍没有应答（可能正忙或网络不稳），请稍后再试，或先换个模型"))
            .doOnNext(response -> {
                if (response.getUsage() != null) {
                    lastUsage.set(response.getUsage());
                }
                if (response.getContent() != null) {
                    response.getContent().forEach(block -> {
                        if (block instanceof TextBlock text) {
                            replyChars.addAndGet(text.getText() == null ? 0 : text.getText().length());
                        }
                    });
                }
            })
            .doFinally(signal -> {
                // 批6-#2：在飞清零必须先于 recorded 早退——否则断连 CANCEL 路径（recorded
                // 已置位前的重入保护）会漏清，活 run 被永久豁免收割
                if (inflightKey != null && !inflightKey.isBlank()) {
                    costLedger.clearInFlight(inflightKey);
                }
                if (!recorded.compareAndSet(false, true)) {
                    return;
                }
                record(seq, promptChars, replyChars.get(), lastUsage.get(),
                    System.currentTimeMillis() - startAt, signal == reactor.core.publisher.SignalType.ON_ERROR,
                    prepaidMode, multiplierSnapshot, automationRunId);
            });
    }

    /**
     * 落账一次调用: 有 usage 用真实值; 缺失走估算兜底三件套(断言+告警+估算标记)。
     *
     * @param multiplierSnapshot 额度三级管控批（Q17=1）：进门预检那一刻取好的倍率
     *                           （平台系数 × 手工系数）；null=取失败，落账按当前值算、快照列留空
     */
    private void record(long seq, int promptChars, long replyChars, ChatUsage usage,
                        long latencyMs, boolean failed, boolean prepaidMode,
                        java.math.BigDecimal multiplierSnapshot, Long automationRunId) {
        boolean estimated = usage == null;
        if (usageObserver != null) {
            try {
                usageObserver.accept(usage, estimated);
            } catch (Exception e) {
                log.warn("[AssistantBilling] 子体用量旁路回调失败(不影响落账): {}", e.getMessage());
            }
        }
        AiTokenUsageSnapshot snapshot;
        if (usage == null) {
            int promptTokens = Math.max(1, ceil(promptChars * CHARS_TO_TOKENS));
            int completionTokens = Math.max(EST_OUTPUT_FLOOR, ceil(replyChars * CHARS_TO_TOKENS));
            snapshot = new AiTokenUsageSnapshot(promptTokens, 0, completionTokens,
                promptTokens + completionTokens);
            // D1-⑤ 告警面: 未回传 usage 的模型调用(流被取消/无 include_usage)按估算计费
            log.warn("[AssistantBilling] 模型未回传 usage, 按字符估算计费: tenant={} seq={} promptChars={} replyChars={}",
                config.getTenantId(), seq, promptChars, replyChars);
        } else {
            snapshot = new AiTokenUsageSnapshot(usage.getInputTokens(), usage.getCachedTokens(),
                usage.getOutputTokens(), usage.getTotalTokens());
        }
        String scene = "assist:chat:seq" + seq + sceneTag
            // Q9（2026-10-15 拍板A）：scene 尾部带 8 位会话标识——纯留痕（不加列不聚合），
            // 将来按会话排错可查库；侧车（threadKey=null）不带
            + (threadKey != null && threadKey.length() >= 8
                ? ":th" + threadKey.substring(threadKey.length() - 8) : "")
            + (estimated ? "|est" : "");
        String idempotencyKey = "ai-smartdock:assistant:" + config.getTenantId() + ":" + config.getConfigId()
            + ":" + instanceId + ":" + seq;
        // 显式积分价即最终价（倍率记 1）；旧人民币模型乘「平台系数 × 手工系数」
        final java.math.BigDecimal effectiveMultiplier = AiCreditPricing.hasExplicitPricing(config)
            ? BigDecimal.ONE
            : (multiplierSnapshot != null ? multiplierSnapshot : creditMultiplier(config));
        // 两层账本批：请求号交给计费服务在生成 usageId 后统一派生「req-<usageId>」——
        // 预付层与钱包兜底两条流水同值，两层覆盖巡检才能把 usage 与流水对上
        // （计费运营闭环 Q4，2026-12-13；此前独立雪花号永远对不上 usageId）
        // Q9（2026-10-15 拍板A，ZCode 同构）：主链真实回传才进会话级命中聚合——估算/侧车/
        // 失败行不计（与状态卡口径一致）；口径=缓存读÷总输入（input 已含 cached，不重复加）
        if (!isolatedFromRunCost && !estimated && !failed && threadKey != null && !threadKey.isBlank()) {
            com.smartdock.assistant.engine.core.AssistantCacheHitHolder.record(threadKey,
                snapshot.promptTokens(), snapshot.cachedPromptTokens());
        }
        final AiBillingService.Settlement[] settlementRef = new
            AiBillingService.Settlement[1];
        try {
            // 租户上下文钉死(dspro P2-6): 落账跑在 boundedElastic 无请求上下文,
            // TenantLineHandler 在租户为空时整表放行——显式 dynamic 防未来新增查询静默跨租户
            org.dromara.common.tenant.helper.TenantHelper.dynamic(config.getTenantId(), () -> {
                // 两层账本批：统一入口——预付层优先，缺口按兜底开关决定是否扣钱包；
                // usage / 积分流水 / 钱包流水同一事务（失败整体回滚，不留单边账）
                // 计费批 Q5：拿回本次两层明细（积分/钱包），供回合角标展示扣费来源
                settlementRef[0] = billingService.recordTransactionalUnifiedDetail(config, CALLER, scene, snapshot,
                    latencyMs, !failed, failed ? "model stream error" : null, userId, idempotencyKey,
                    effectiveMultiplier, prepaidMode, null,
                    prepaidMode ? priceOf(snapshot) : null, automationRunId, billingOpenAtStart);
                return null;
            });
            if (billingOpenAtStart && !prepaidMode && !failed
                && !AiCreditPricing.isExplicitFree(config.getCreditPricingMode())
                && estimateTurnCost(promptChars).signum() != 0) {
                // AU-04: 地板价只针对「正常完成但没扣到钱」(真欠费/非本币)——上游故障
                // (timeout/5xx/流中断, failed=true)同样无 ledger, 但不是租户欠钱,
                // 抬门槛=一次模型商故障惩罚全租户 7 天(话术还会误导「额度不足」);
                // 免费档(实扣恒 0, 如 OPENCODE free 模型)无 ledger 是常态而非欠费, 同样不写(dspro 三审 P2)
                raiseFloorIfUnpaid(idempotencyKey, promptChars);
            }
            if (log.isDebugEnabled()) {
                log.debug("[AssistantBilling] 落账 tenant={} seq={} est={} prepaid={} latencyMs={}",
                    config.getTenantId(), seq, estimated, prepaidMode, latencyMs);
            }
        } catch (Exception e) {
            // 计费异常不吞会话(回复已完成); 钱包侧差异由对账 job(检查④)兜住——两层流水
            // 同事务, 不再产生单边提交(同事务整体回滚=两侧一致地都无)
            log.error("[AssistantBilling] 落账失败 tenant={} seq={} idem={}",
                config.getTenantId(), seq, idempotencyKey, e);
        }
        // 批E E4: 本笔折算金额累计进回合账(enricher RUN_FINISHED 前取走发 cost_meta)。
        // runId 来自流线程 ThreadLocal——record 落在非流线程时为 null, 角标缺省无害降级
        // 子体隔离：不写父 run 的 costLedger（子体用量走 usageObserver → run.usage_json）
        if (isolatedFromRunCost) {
            return;
        }
        try {
            String runId = com.smartdock.assistant.engine.core.AssistantRunContext.currentRunId();
            if (runId != null && !runId.isBlank()) {
                long totalTokens = snapshot.totalTokens() == null ? 0L : snapshot.totalTokens();
                costLedger.accumulate(runId,
                    snapshot.promptTokens() == null ? null : snapshot.promptTokens().longValue(),
                    snapshot.completionTokens() == null ? null : snapshot.completionTokens().longValue(),
                    totalTokens, priceOf(snapshot), estimated);
                // 计费批 Q5：两层明细同回合累计（预付层积分 + 钱包金额）
                if (settlementRef[0] != null) {
                    costLedger.accumulateLayers(runId, settlementRef[0].credits(),
                        settlementRef[0].walletYuan());
                }
                // 批B B1（glm53 P1-1 回修）：末次调用快照（覆写 last-wins）供消息表
                // total_tokens——上下文占用=最后子调用 usage.totalTokens()=input+output。
                // ⚠️ input(OpenAI prompt_tokens)已含 cached，再叠加会虚高近 2 倍；
                // 禁累计求和（多子调用各重发全量历史，cline 公式）。
                // 仅真实 usage 记（估算值不算上下文真值，宁缺毋假）
                if (!estimated) {
                    costLedger.recordLastUsage(runId, totalTokens);
                }
            }
        } catch (Exception e) {
            log.debug("[AssistantBilling] 成本累计跳过: {}", e.getMessage());
        }
    }

    /**
     * snapshot 按当前生效价折算元值(E4 显示口径): input×入价 + output×出价,
     * cached 折扣忽略(显示值保守偏高, 账本流水仍是唯一真源)。
     * AU-43(1008)：无价格行/按次计费时走 fixedUnitPrice——与实扣(AiBillingCalculator#fixed)
     * 同口径, 消灭「预估 ¥0.0000 → 实扣 ¥0.0100」跳变观感。
     */
    private BigDecimal priceOf(AiTokenUsageSnapshot snapshot) {
        if (AiCreditPricing.isExplicitFree(config.getCreditPricingMode())) {
            return BigDecimal.ZERO;
        }
        try {
            AiModelPrice price = priceService.findEffectivePrice(
                config.getTenantId(), config.getProvider(), config.getModelName());
            // 业务批4 Q4-A：官方价＋服务费模式=官方折算＋每次服务费（镜像 AiBillingCalculator#officialPlusFee）
            if (isOfficialPlusFee()) {
                return tokenCostOf(price, snapshot).add(fixedUnitPrice());
            }
            if (!officialPricing(price) || snapshot == null || !snapshot.hasTokenUsage()) {
                return fixedUnitPrice();
            }
            return tokenCostOf(price, snapshot);
        } catch (Exception e) {
            return fixedUnitPrice();
        }
    }

    /** 官方 token 折算（输入+输出，cached 折扣忽略）：入参不全时返回 0，由调用方决定兜底口径 */
    private BigDecimal tokenCostOf(AiModelPrice price, AiTokenUsageSnapshot snapshot) {
        if (price == null || snapshot == null || !snapshot.hasTokenUsage()) {
            return BigDecimal.ZERO;
        }
        BigDecimal in = BigDecimal.valueOf(snapshot.promptTokens())
            .multiply(nvl(price.getInputPricePerMillion()))
            .divide(BigDecimal.valueOf(1_000_000), 6, RoundingMode.HALF_UP);
        BigDecimal out = BigDecimal.valueOf(snapshot.completionTokens())
            .multiply(nvl(price.getOutputPricePerMillion()))
            .divide(BigDecimal.valueOf(1_000_000), 6, RoundingMode.HALF_UP);
        return in.add(out).setScale(6, RoundingMode.HALF_UP);
    }

    /** 业务批4 Q4-A：官方价＋服务费模式判定（与 AiBillingCalculator#isOfficialPlusFee 同源） */
    private boolean isOfficialPlusFee() {
        return com.smartdock.service.support.AiBillingCalculator.BILLING_MODE_OFFICIAL_PLUS_FEE
            .equals(config.getBillingMode());
    }

    /** 官方 token 计费模式 ∧ 有价行（与 AiBillingCalculator#shouldUseOfficial 的前两判同源；
     *  usage 判定属调用后真值, 估算路径（事前）按有 usage 假设走 token 口径） */
    private boolean officialPricing(AiModelPrice price) {
        String mode = config.getBillingMode();
        if (mode == null || mode.isBlank()) {
            mode = "OFFICIAL_TOKEN";
        }
        return "OFFICIAL_TOKEN".equals(mode) && price != null;
    }

    /** AU-43：按次计费口径（镜像 AiBillingCalculator#resolveUnitPrice：config 单价 ≥0 优先, 缺省 0.01） */
    private BigDecimal fixedUnitPrice() {
        if (config.getUnitPricePerCall() != null && config.getUnitPricePerCall().compareTo(BigDecimal.ZERO) >= 0) {
            return config.getUnitPricePerCall();
        }
        return new BigDecimal("0.0100");
    }

    /**
     * 本笔未扣到钱(余额不足/非本币/零成本)时抬高该租户下回合门槛: 欠额≈估算成本×10、
     * 上限 1 元、TTL 7 天——余额充到门槛之上自动放行, 无需显式清除(glm53 P2-2 免费敞口闭环)。
     */
    private void raiseFloorIfUnpaid(String idempotencyKey, int promptChars) {
        try {
            if (walletService.deductedBizIdByIdempotency(idempotencyKey) != null) {
                return;
            }
            BigDecimal floor = estimateTurnCost(promptChars).multiply(BigDecimal.TEN).min(FLOOR_CAP)
                .max(MIN_TURN_BALANCE);
            RedisUtils.setCacheObject(FLOOR_KEY_PREFIX + config.getTenantId(), floor, FLOOR_TTL);
            log.warn("[AssistantBilling] 本笔未扣到钱, 抬高租户 {} 回合门槛至 {} 元(充值后自动恢复)",
                config.getTenantId(), floor.toPlainString());
        } catch (Exception e) {
            log.warn("[AssistantBilling] 地板价写入失败(不影响本轮): {}", e.getMessage());
        }
    }

    /**
     * 当前租户欠费地板价(无记录按 0 计)。
     */
    private BigDecimal currentFloor() {
        try {
            BigDecimal floor = RedisUtils.getCacheObject(FLOOR_KEY_PREFIX + config.getTenantId());
            return floor == null ? BigDecimal.ZERO : floor;
        } catch (Exception e) {
            return BigDecimal.ZERO;
        }
    }

    /**
     * 业务批8 Q2：模型积分倍率（前置闸与落账两处共用，口径必须一致；NULL/非正数=1）。
     * 种子：免费×1 / flash×2 / 中档×2~3 / 旗舰×4~6。
     */
    private BigDecimal creditMultiplier(AiConfig cfg) {
        BigDecimal m = cfg.getCreditMultiplier();
        return (m == null || m.signum() <= 0) ? BigDecimal.ONE : m;
    }

    /**
     * 按当前生效价估算本回合成本(prompt 字符×系数 + 输出下限 256)。
     * AU-43(1008)：无价行/按次模式同走保底价口径（与实扣一致），不再返回 0——
     * 「预估 0 实收 1 分」的坐地起价观感由此消除。
     */
    private BigDecimal estimateTurnCost(int promptChars) {
        try {
            AiModelPrice price = priceService.findEffectivePrice(
                config.getTenantId(), config.getProvider(), config.getModelName());
            // 业务批4 Q4-A：官方价＋服务费——门槛估算也要含每次服务费（防「估 0 实收服务费」跳变；
            // 价格行缺失时官方部分为 0、只剩服务费，与实扣的 fee-only 兜底同口径）
            if (isOfficialPlusFee()) {
                return estimateTokenCost(price, promptChars).add(fixedUnitPrice());
            }
            if (!officialPricing(price)) {
                return fixedUnitPrice();
            }
            return estimateTokenCost(price, promptChars);
        } catch (Exception e) {
            return fixedUnitPrice();
        }
    }

    /** 显式积分价的回合估算（与结算 usageCredits 同口径：promptTokens + EST_OUTPUT_FLOOR，无倍率） */
    private long estimateExplicitTurnCredits(int promptChars) {
        int promptTokens = Math.max(1, ceil(promptChars * CHARS_TO_TOKENS));
        return AiCreditPricing.usageCredits(config, promptTokens, 0, EST_OUTPUT_FLOOR);
    }

    /** 模型是否有生效人民币价（显式积分价模型判断能否用钱包补缺口） */
    private boolean hasCnyPrice() {
        try {
            AiModelPrice price = priceService.findEffectivePrice(
                config.getTenantId(), config.getProvider(), config.getModelName());
            return price != null && "CNY".equalsIgnoreCase(price.getCurrency());
        } catch (Exception e) {
            return false;
        }
    }

    /** 按价行估算回合官方成本（prompt 字符×系数 + 输出下限 256）；无价行返回 0 */
    private BigDecimal estimateTokenCost(AiModelPrice price, int promptChars) {
        if (price == null) {
            return BigDecimal.ZERO;
        }
        int promptTokens = Math.max(1, ceil(promptChars * CHARS_TO_TOKENS));
        BigDecimal in = BigDecimal.valueOf(promptTokens)
            .multiply(nvl(price.getInputPricePerMillion()))
            .divide(BigDecimal.valueOf(1_000_000), 6, RoundingMode.HALF_UP);
        BigDecimal out = BigDecimal.valueOf(EST_OUTPUT_FLOOR)
            .multiply(nvl(price.getOutputPricePerMillion()))
            .divide(BigDecimal.valueOf(1_000_000), 6, RoundingMode.HALF_UP);
        return in.add(out).setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal nvl(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    /**
     * 错误链里是否带「额度/限流」特征（2026-11-11 STEP03，纯函数可测）。
     *
     * <p>为什么要走整条链：429 在框架重试后被包成「Retries exhausted」上抛，
     * 原始状态码可能落在 cause 或 suppressed 里，只在最外层 message 上找会漏。
     * 命中判定保守（只认明确的 429 / rate limit / quota / 用量上限），
     * 抓不到就不改文案——宁可泛泛而谈，也不要把网络故障误报成额度问题。</p>
     */
    /**
     * 从服务商错误链里找 Retry-After 秒数(批12 D6-Q2)：有真值用真值，找不到默认 30 秒；
     * 夹到 1~300 秒——超过 5 分钟的重试窗口对聊天没有意义，到点再撞一次会比干等更诚实。
     */
    static int retryAfterSeconds(Throwable error) {
        if (error == null) {
            return 30;
        }
        Pattern after = Pattern.compile("(?i)retry[-_ ]?after\\s*[:=]?\\s*([^\\s,;]+)");
        Pattern afterDate = Pattern.compile(
            "(?i)retry[-_ ]?after\\s*[:=]?\\s*(?:[a-z]{3,9},?\\s*)?\\d{1,2}\\s+"
                + "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\s+\\d{4}");
        Pattern seconds = Pattern.compile("(?i)(\\d{1,4})\\s*(?:seconds?|secs?|秒)");
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Throwable> queue = new ArrayDeque<>();
        queue.add(error);
        while (!queue.isEmpty() && seen.size() < 16) {
            Throwable cur = queue.poll();
            if (cur == null || !seen.add(cur)) {
                continue;
            }
            String msg = cur.getMessage();
            if (msg != null && !afterDate.matcher(msg).find()) {
                Matcher afterM = after.matcher(msg);
                if (afterM.find()) {
                    // 只认纯数字秒；HTTP-date / 负数等无效形式回落默认，不从日期里抠数字
                    String token = afterM.group(1);
                    if (token.matches("\\d{1,4}")) {
                        return Math.max(1, Math.min(300, Integer.parseInt(token)));
                    }
                } else {
                    Matcher sec = seconds.matcher(msg);
                    if (sec.find()) {
                        return Math.max(1, Math.min(300, Integer.parseInt(sec.group(1))));
                    }
                }
            }
            if (cur.getCause() != null && cur.getCause() != cur) {
                queue.add(cur.getCause());
            }
            for (Throwable sup : cur.getSuppressed()) {
                queue.add(sup);
            }
        }
        return 30;
    }

    static boolean isQuotaLike(Throwable error) {
        if (error == null) {
            return false;
        }
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        java.util.ArrayDeque<Throwable> queue = new java.util.ArrayDeque<>();
        queue.add(error);
        while (!queue.isEmpty() && seen.size() < 32) {
            Throwable cur = queue.poll();
            if (cur == null || !seen.add(cur)) {
                continue;
            }
            String msg = cur.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase();
                if (msg.contains("429") || lower.contains("rate limit") || lower.contains("quota")
                    || lower.contains("token plan") || msg.contains("用量上限")) {
                    return true;
                }
            }
            if (cur.getCause() != null) {
                queue.add(cur.getCause());
            }
            for (Throwable sup : cur.getSuppressed()) {
                queue.add(sup);
            }
        }
        return false;
    }

    /**
     * 统计输入消息的文本字符数(估算 prompt token 用, 工具 schema 不计——模型侧另有系统开销已被兜底下限覆盖)。
     */
    private static int countPromptChars(List<Msg> messages) {
        if (messages == null) {
            return 0;
        }
        int chars = 0;
        for (Msg msg : messages) {
            for (TextBlock block : msg.getContentBlocks(TextBlock.class)) {
                chars += block.getText() == null ? 0 : block.getText().length();
            }
        }
        return chars;
    }

    private static int ceil(double v) {
        return BigDecimal.valueOf(v).setScale(0, RoundingMode.CEILING).intValueExact();
    }

    @Override
    public String getModelName() {
        return delegate.getModelName();
    }

    @Override
    public boolean supportsNativeStructuredOutput() {
        return delegate.supportsNativeStructuredOutput();
    }

    @Override
    public boolean supportsNativeStructuredOutputWithTools() {
        return delegate.supportsNativeStructuredOutputWithTools();
    }

    @Override
    public int getContextWindowSize() {
        return delegate.getContextWindowSize();
    }
}

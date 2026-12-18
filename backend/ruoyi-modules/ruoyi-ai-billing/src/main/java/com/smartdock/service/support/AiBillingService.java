package com.smartdock.service.support;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.satoken.utils.LoginHelper;
import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.aibilling.service.UsageRecorder;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiUsage;
import com.smartdock.domain.bo.AiUsageQueryBo;
import com.smartdock.domain.vo.AiUsageVo;
import com.smartdock.mapper.AiUsageMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 调用计费服务: 按调用次数 × 固定单价记录每次 AI 调用的消耗。
 *
 * <p>单价取自 {@link AiConfig#getUnitPricePerCall()}, 默认 0.01 元。
 * MQ 线程无登录上下文时 tenantId 从 config 取, operatorId 为 null。</p>
 *
 * <p><b>平台转向（2026-12-14）</b>：写入路径（{@code record*}）全部委托
 * {@link UsageRecorder}——它是写 {@code ai_usage} 的唯一门面，计费模块关闭时用量照记
 * 但落 {@code billing_state=PAUSED} 且不碰钱包 / 积分。本类保留签名（调用点零改动）
 * 与查询 / 统计读口。</p>
 *
 * <p><b>两层账本批（2026-12-11）</b>：助手主链统一落账走
 * {@link #recordTransactionalUnifiedDetail}——预付层（周池 → 加油包）优先，缺口是否扣钱包
 * 由租户「余额兜底开关」决定；本类同时把实际扣费明细（来源 / 积分 / 钱包金额）回给装饰器
 * 供回合角标展示。</p>
 *
 * @author smartdock
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiBillingService {

    /** AI 用量流水 Mapper(读口: 台账分页/导出/统计) */
    private final AiUsageMapper usageMapper;
    /** 用量记账唯一门面（所有写 ai_usage 的路径都在它里面） */
    private final UsageRecorder usageRecorder;
    /** 计费模块闸（给装饰器取 run 起点快照用） */
    private final BillingGate billingGate;

    /**
     * 计费模块对该租户是否开着（装饰器在实例创建时取一次，本 run 沿用这份快照）。
     */
    public boolean isBillingOpen(String tenantId) {
        return billingGate.isOpen(tenantId);
    }

    /**
     * Q21：计费关闭租户的每日调用次数兜底拦截（调用方先确认计费关闭）。
     */
    public void assertClosedBillingCallAllowed(String tenantId) {
        billingGate.assertClosedBillingCallAllowed(tenantId);
    }

    /**
     * 记录一次 AI 调用消耗。
     *
     * @param config    AI 配置(含单价)
     * @param caller    调用方标识(PROFILE_DIAGNOSE/FIELD_GENERATE/...)
     * @param scene     场景(可为 null)
     * @param latencyMs 耗时毫秒
     * @param success   是否成功
     * @param errorMsg  失败信息(成功为 null)
     */
    public void record(AiConfig config, String caller, String scene, long latencyMs,
                       boolean success, String errorMsg) {
        usageRecorder.record(config, caller, scene, latencyMs, success, errorMsg);
    }

    /**
     * 记录一次 AI 调用消耗。
     *
     * @param usageSnapshot Spring AI usage 元数据快照, 取不到时自动回退固定单价
     */
    public void record(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot, long latencyMs,
                       boolean success, String errorMsg) {
        usageRecorder.record(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg);
    }

    /**
     * 记录一次 AI 调用消耗(事务化+幂等键参数化)，计费状态按当前闸状态实时判定。
     *
     * @param operatorId     操作人(会话登录用户; 反应式线程无登录上下文, 由装饰器显式传入)
     * @param idempotencyKey 幂等键(调用方生成, 同键重放不重复扣)
     * @return usage 单据 ID(事务提交后供对账)
     */
    public Long recordTransactional(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                                    long latencyMs, boolean success, String errorMsg,
                                    Long operatorId, String idempotencyKey) {
        return usageRecorder.recordTransactional(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg,
            operatorId, idempotencyKey);
    }

    /**
     * 记录一次 AI 调用消耗(事务化+幂等键参数化)，计费状态用本 run 起点的闸快照
     * （在途 run 中途关模块不改变本次 run 的计费语义）。
     */
    public Long recordTransactional(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                                    long latencyMs, boolean success, String errorMsg,
                                    Long operatorId, String idempotencyKey, boolean billingOpen) {
        return usageRecorder.recordTransactional(config, caller, scene, usageSnapshot, latencyMs, success, errorMsg,
            operatorId, idempotencyKey, billingOpen);
    }

    /**
     * 两层账本批（2026-12-11）：助手主链统一落账——有生效订阅则先扣周池/加油包，
     * 缺口且余额兜底开关开着才扣钱包；纯钱包租户照旧整笔扣钱包。usage 与两层流水
     * 仍在同一事务内（重放/异常口径与既有 {@link #recordTransactional} 一致）。
     *
     * @param multiplier  进门预检时取好的倍率快照（平台系数 × 手工系数），两处共用
     * @param prepaidMode 进门时是否有预付层（true=按积分口径结算；false=纯钱包）
     * @param requestId   本轮关联请求号（<b>不是幂等键</b>：幂等仍由 idempotencyKey 决定）；
     *                    空则由 usageId 派生 req-&lt;usageId&gt;，两层流水同值，供对账按单据回查
     */
    public Long recordTransactionalUnified(AiConfig config, String caller, String scene,
                                           AiTokenUsageSnapshot usageSnapshot, long latencyMs,
                                           boolean success, String errorMsg, Long operatorId,
                                           String idempotencyKey, BigDecimal multiplier,
                                           boolean prepaidMode, String requestId,
                                           BigDecimal unitPriceSnapshot, Long automationRunId) {
        return usageRecorder.recordTransactionalUnified(config, caller, scene, usageSnapshot, latencyMs, success,
            errorMsg, operatorId, idempotencyKey, multiplier, prepaidMode, requestId, unitPriceSnapshot,
            automationRunId);
    }

    /**
     * 两层账本统一落账（计费状态用本 run 起点的闸快照）。
     */
    public Long recordTransactionalUnified(AiConfig config, String caller, String scene,
                                           AiTokenUsageSnapshot usageSnapshot, long latencyMs,
                                           boolean success, String errorMsg, Long operatorId,
                                           String idempotencyKey, BigDecimal multiplier,
                                           boolean prepaidMode, String requestId,
                                           BigDecimal unitPriceSnapshot, Long automationRunId,
                                           boolean billingOpen) {
        return usageRecorder.recordTransactionalUnified(config, caller, scene, usageSnapshot, latencyMs, success,
            errorMsg, operatorId, idempotencyKey, multiplier, prepaidMode, requestId, unitPriceSnapshot,
            automationRunId, billingOpen);
    }

    /**
     * 计费批 Q5=1：同 {@link #recordTransactionalUnified}，但把「这次实际从哪层扣了多少」
     * 一并返回——回合角标用它展示扣费来源/积分/钱包金额（账本流水仍是唯一真源）。
     */
    public Settlement recordTransactionalUnifiedDetail(AiConfig config, String caller, String scene,
                                                      AiTokenUsageSnapshot usageSnapshot, long latencyMs,
                                                      boolean success, String errorMsg, Long operatorId,
                                                      String idempotencyKey, BigDecimal multiplier,
                                                      boolean prepaidMode, String requestId,
                                                      BigDecimal unitPriceSnapshot, Long automationRunId) {
        return mapSettlement(usageRecorder.recordTransactionalUnifiedDetail(config, caller, scene, usageSnapshot,
            latencyMs, success, errorMsg, operatorId, idempotencyKey, multiplier, prepaidMode, requestId,
            unitPriceSnapshot, automationRunId));
    }

    /**
     * 两层账本统一落账 + 明细（计费状态用本 run 起点的闸快照）。
     */
    public Settlement recordTransactionalUnifiedDetail(AiConfig config, String caller, String scene,
                                                      AiTokenUsageSnapshot usageSnapshot, long latencyMs,
                                                      boolean success, String errorMsg, Long operatorId,
                                                      String idempotencyKey, BigDecimal multiplier,
                                                      boolean prepaidMode, String requestId,
                                                      BigDecimal unitPriceSnapshot, Long automationRunId,
                                                      boolean billingOpen) {
        return mapSettlement(usageRecorder.recordTransactionalUnifiedDetail(config, caller, scene, usageSnapshot,
            latencyMs, success, errorMsg, operatorId, idempotencyKey, multiplier, prepaidMode, requestId,
            unitPriceSnapshot, automationRunId, billingOpen));
    }

    private static Settlement mapSettlement(UsageRecorder.SettlementResult r) {
        if (r == null) {
            return new Settlement(null, null, 0, null);
        }
        return new Settlement(r.usageId(), r.source(), r.credits(), r.walletYuan());
    }

    /**
     * 计费批 Q5=1：一次落账的两层明细（供回合角标展示「扣费来源 / 积分 / 钱包金额」）。
     * source=WALLET / PREPAID / PREPAID+WALLET / NONE。
     */
    public record Settlement(Long usageId, String source, long credits, BigDecimal walletYuan) {
    }

    /**
     * 记录一次 AI 调用消耗——积分模式重载：订阅积分的租户助手对话走积分池，
     * 本方法只记 usage 单据<b>不动钱包</b>，pricing_snapshot 打
     * {@code walletDeducted:false/credits} 标记（对账 job 与 USD 分支区分）。
     */
    public Long recordTransactionalCredits(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                                           long latencyMs, boolean success, String errorMsg,
                                           Long operatorId, String idempotencyKey, Long creditsToCharge) {
        return usageRecorder.recordTransactionalCredits(config, caller, scene, usageSnapshot, latencyMs, success,
            errorMsg, operatorId, idempotencyKey, creditsToCharge);
    }

    /**
     * 带<b>快照</b>的积分模式重载——modelName / multiplier / unitPrice
     * 由装饰器在<b>进门预检那一刻</b>取好传进来，结算写这三个值。
     */
    public Long recordTransactionalCredits(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                                           long latencyMs, boolean success, String errorMsg,
                                           Long operatorId, String idempotencyKey, Long creditsToCharge,
                                           String modelName, BigDecimal multiplier,
                                           BigDecimal unitPrice) {
        return usageRecorder.recordTransactionalCredits(config, caller, scene, usageSnapshot, latencyMs, success,
            errorMsg, operatorId, idempotencyKey, creditsToCharge, modelName, multiplier, unitPrice);
    }

    /**
     * 积分模式重载（计费状态用本 run 起点的闸快照）：计费关时不扣积分。
     */
    public Long recordTransactionalCredits(AiConfig config, String caller, String scene, AiTokenUsageSnapshot usageSnapshot,
                                           long latencyMs, boolean success, String errorMsg,
                                           Long operatorId, String idempotencyKey, Long creditsToCharge,
                                           String modelName, BigDecimal multiplier,
                                           BigDecimal unitPrice, boolean billingOpen) {
        return usageRecorder.recordTransactionalCredits(config, caller, scene, usageSnapshot, latencyMs, success,
            errorMsg, operatorId, idempotencyKey, creditsToCharge, modelName, multiplier, unitPrice, billingOpen);
    }

    /**
     * 查询当前租户 AI 消耗台账(分页)。
     */
    public TableDataInfo<AiUsageVo> usagePage(AiUsageQueryBo bo, PageQuery pageQuery) {
        String tenantId = LoginHelper.getTenantId();
        LambdaQueryWrapper<AiUsage> lqw = usageWrapper(bo, tenantId);
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<AiUsageVo> page = usageMapper.selectVoPage(pageQuery.build(), lqw);
        return TableDataInfo.build(page);
    }

    /**
     * AI 缺口批 Q7（2026-10-14）：按当前筛选导出全量明细（与 usagePage 同构，无分页；
     * 上限 1 万行防呆——超限导出前 1 万行，管理台对账场景足够）。
     */
    public java.util.List<AiUsage> usageExportList(AiUsageQueryBo bo) {
        return usageMapper.selectList(usageWrapper(bo, LoginHelper.getTenantId()).last("LIMIT 10000"));
    }

    /** 2026-10-30 题15：GET 查询串里的时间按 DateUtils 的宽松格式解析；
     *  解析失败不炸列表，但要留日志——静默丢条件会变成「筛了却像没筛」。 */
    private java.util.Date parseTime(String field, String text) {
        if (StrUtil.isBlank(text)) {
            return null;
        }
        java.util.Date parsed = org.dromara.common.core.utils.DateUtils.parseDate(text);
        if (parsed == null) {
            log.warn("AI 用量查询时间参数无法解析，已忽略该条件: {}={}", field, text);
        }
        return parsed;
    }

    private LambdaQueryWrapper<AiUsage> usageWrapper(AiUsageQueryBo bo, String tenantId) {
        LambdaQueryWrapper<AiUsage> lqw = new LambdaQueryWrapper<AiUsage>()
            .eq(AiUsage::getTenantId, tenantId)
            .orderByDesc(AiUsage::getCreateTime);
        if (bo != null) {
            if (StrUtil.isNotBlank(bo.getCaller())) lqw.eq(AiUsage::getCaller, bo.getCaller());
            // 2026-10-31 题6：scene 是拼接串（如 assist:chat:seq1|sidecar:title），等值几乎筛不到；
            // 改成包含匹配，输入 sidecar 即可同时命中标题生成与追问建议。
            if (StrUtil.isNotBlank(bo.getScene())) lqw.like(AiUsage::getScene, bo.getScene());
            if (bo.getConfigId() != null) lqw.eq(AiUsage::getConfigId, bo.getConfigId());
            // 2026-10-30 题15：状态与时间范围（页面承诺「定位失败请求」，靠这两个条件才筛得出来）
            if (StrUtil.isNotBlank(bo.getSuccess())) lqw.eq(AiUsage::getSuccess, bo.getSuccess());
            java.util.Date begin = parseTime("beginTime", bo.getBeginTime());
            java.util.Date end = parseTime("endTime", bo.getEndTime());
            if (begin != null) lqw.ge(AiUsage::getCreateTime, begin);
            // create_time 是带毫秒的 timestamp：按「秒」边界的 23:59:59 要补到 .999，否则漏掉最后一秒
            if (end != null) lqw.le(AiUsage::getCreateTime, new java.util.Date(end.getTime() + 999));
        }
        return lqw;
    }

    /**
     * 当前租户 AI 消耗统计(总量/总金额/成功率/各调用方分布)。
     */
    public Map<String, Object> usageSummary() {
        String tenantId = LoginHelper.getTenantId();
        java.util.List<AiUsage> all = usageMapper.selectList(
            new LambdaQueryWrapper<AiUsage>().eq(AiUsage::getTenantId, tenantId));
        long totalCalls = all.size();
        long successCalls = all.stream().filter(u -> "1".equals(u.getSuccess())).count();
        BigDecimal totalCost = all.stream()
            .map(AiUsage::getCostAmount)
            .filter(java.util.Objects::nonNull)
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .setScale(4, RoundingMode.HALF_UP);
        // 按调用方分组
        Map<String, Long> byCaller = new LinkedHashMap<>();
        Map<String, BigDecimal> costByCaller = new LinkedHashMap<>();
        for (AiUsage u : all) {
            String key = StrUtil.blankToDefault(u.getCaller(), "UNKNOWN");
            byCaller.merge(key, 1L, Long::sum);
            BigDecimal c = u.getCostAmount() == null ? BigDecimal.ZERO : u.getCostAmount();
            costByCaller.merge(key, c, BigDecimal::add);
        }
        // 最近 7 天每日消耗
        Map<String, BigDecimal> dailyCost = new LinkedHashMap<>();
        Date now = new Date();
        long sevenDaysAgo = now.getTime() - 7L * 24 * 3600 * 1000;
        for (AiUsage u : all) {
            if (u.getCreateTime() != null && u.getCreateTime().getTime() >= sevenDaysAgo) {
                String day = u.getCreateTime().toInstant().toString().substring(0, 10);
                BigDecimal c = u.getCostAmount() == null ? BigDecimal.ZERO : u.getCostAmount();
                dailyCost.merge(day, c, BigDecimal::add);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalCalls", totalCalls);
        result.put("successCalls", successCalls);
        result.put("totalCost", totalCost);
        result.put("successRate", totalCalls == 0 ? 0 : Math.round((double) successCalls / totalCalls * 10000) / 100.0);
        result.put("byCaller", byCaller);
        result.put("costByCaller", costByCaller);
        result.put("dailyCost", dailyCost);
        return result;
    }

    /**
     * 业务批7 Q7：今日 AI 助手缓存命中率（LiteLLM 口径 cached/prompt）。只算真实 usage
     * 行——排除 |est 估算行（cached 恒 0 会把命中率打成假 0，New API 同坑实证）与失败行。
     * 样本 &lt; 3 时 rate=null（前端显示占位，不瞎算）。
     * <p>Q1 护栏（2026-10-15 拍板A）：单笔 prompt &gt; 100 万 token 的行不进统计——真实对话
     * 单笔最多 2~3 万，超限行只可能是测试种子/哨兵值（1008 实锤：d1:poor 测试行单笔 1 亿
     * token、cached 恒 0，两笔混进 assist: 前缀即把命中打到 0.3%）。存量脏行不删，
     * 本条件天然排除。</p>
     */
    public Map<String, Object> assistantCacheHitToday(String tenantId, Long userId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rate", null);
        out.put("samples", 0);
        try {
            Date dayStart = cn.hutool.core.date.DateUtil.beginOfDay(new Date());
            List<Map<String, Object>> rows = usageMapper.selectMaps(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AiUsage>()
                    .select("COALESCE(SUM(cached_prompt_tokens),0) AS cached",
                        "COALESCE(SUM(prompt_tokens),0) AS prompt",
                        "COUNT(*) AS samples")
                    .eq("tenant_id", tenantId)
                    .eq("operator_id", userId)
                    .eq("success", "1")
                    .likeRight("scene", "assist:")
                    .notLike("scene", "%|est")
                    // dspro P2-6：排除侧车调用（|sidecar:followup/title）——状态卡口径=
                    // 用户主链对话命中率，系统内部代问不计入（侧车 token 结构与主链不同，混入失真）
                    .notLike("scene", "%|sidecar%")
                    // Q1 护栏：单笔超 100 万 token=测试种子/哨兵值，不进命中率统计
                    .le("prompt_tokens", 1_000_000)
                    .ge("create_time", dayStart));
            if (rows == null || rows.isEmpty()) {
                return out;
            }
            long cached = rows.get(0).get("cached") instanceof Number n0 ? n0.longValue() : 0L;
            long prompt = rows.get(0).get("prompt") instanceof Number n1 ? n1.longValue() : 0L;
            long samples = rows.get(0).get("samples") instanceof Number n2 ? n2.longValue() : 0L;
            out.put("samples", samples);
            if (prompt > 0 && samples >= 3) {
                out.put("rate", Math.round(cached * 100.0 / prompt));
            }
        } catch (Exception e) {
            log.warn("[AiBilling] 缓存命中率聚合失败(降级空值) tenant={} user={}", tenantId, userId, e);
        }
        return out;
    }
}

package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 账户总览「本周钱花在哪」四张卡（计费运营闭环 Q2，2026-12-13）。
 *
 * <p>口径：自然周，周一 00:00（GMT+8）起；只读聚合，不新增埋点。
 * 套餐消耗来自 ai_credit_ledger DEDUCT；钱包兜底只认「挂在 AI 调用单据上、且快照标了
 * walletFallback:true」的 DEDUCT（套餐购买/纯钱包主扣费不算）；充值来自 RECHARGE（排除
 * ADMIN_GIFT 赠送）；调用量来自 ai_usage 成功单（排除巡检）。</p>
 */
@Data
public class AiOverviewMetricsVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 本周起点（yyyy-MM-dd），前端标注「自然周」用 */
    private String weekStart;

    /** 本周套餐消耗（积分） */
    private long weekCreditsUsed;

    /** 本周钱包兜底扣费（元） */
    private BigDecimal weekWalletFallbackYuan;

    /** 本周钱包兜底笔数 */
    private long weekWalletFallbackCount;

    /** 本周充值（元） */
    private BigDecimal weekRechargeYuan;

    /** 本周充值笔数 */
    private long weekRechargeCount;

    /** 本周 AI 成功调用次数（排除 PATROL 巡检） */
    private long weekCalls;
}

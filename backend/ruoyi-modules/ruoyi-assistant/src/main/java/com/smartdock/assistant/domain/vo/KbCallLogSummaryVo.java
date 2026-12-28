package com.smartdock.assistant.domain.vo;

/**
 * 知识库检索汇总出参（Q4-1）：最近 30 天调用数与引用命中率（0–100 一位小数，
 * 分子 hit_count &gt; 0 的调用数 / 分母全部检索调用，分母为 0 时 0.0），
 * 以及 classpath 固定 10 题检索验收结果（不伪称真机通过）。
 */
public record KbCallLogSummaryVo(
    long totalCalls,
    long citationHitCount,
    double citationHitRate,
    Integer acceptancePassed,
    Integer acceptanceTotal,
    String acceptanceCheckedAt,
    String acceptanceMethod
) {
}

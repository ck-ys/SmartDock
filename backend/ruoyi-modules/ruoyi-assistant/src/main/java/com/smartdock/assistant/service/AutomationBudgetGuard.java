package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.Automation;
import com.smartdock.assistant.mapper.AutomationRunMapper;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.TenantWalletLedgerMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;

/**
 * 自动化子预算闸（计费批 Q8=1，2026-12-11 板）。
 *
 * <p>预算统一按积分计：预付层流水取 credits；钱包流水按 <b>1 元 = 100 积分</b>折算
 * （只用于预算控制，不改钱包余额）。周窗口 = 本周一 00:00（GMT+8）起。</p>
 *
 * <p>估算口径：拿「最近一次成功运行的实际消耗」估下一次；从未成功跑过=0（第一次放行，
 * 跑完有了账再拦第二次）——没有历史就不臆测，宁可让第一次跑完留下真实数字。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AutomationBudgetGuard {

    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final AutomationRunMapper runMapper;
    private final AiCreditLedgerMapper creditLedgerMapper;
    private final TenantWalletLedgerMapper walletLedgerMapper;

    /** 预算判定快照（全部按积分；0=该档不限） */
    public record State(long weeklyBudget, long perRunBudget, long usedCredits, long estimatedCredits) {

        public boolean overWeekly() {
            return weeklyBudget > 0 && usedCredits + estimatedCredits > weeklyBudget;
        }

        public boolean overPerRun() {
            return perRunBudget > 0 && estimatedCredits > perRunBudget;
        }

        public boolean overBudget() {
            return overWeekly() || overPerRun();
        }

        /** 给用户/审批人看的一句话原因（含折算口径） */
        public String reasonText() {
            StringBuilder sb = new StringBuilder("这次运行超出预算：");
            if (overPerRun()) {
                sb.append("单次预算 ").append(perRunBudget).append(" 积分，按上次实际消耗估 ").append(estimatedCredits).append(" 积分；");
            }
            if (overWeekly()) {
                sb.append("本周预算 ").append(weeklyBudget).append(" 积分，已用 ").append(usedCredits)
                    .append(" + 本次估 ").append(estimatedCredits).append(" 积分；");
            }
            sb.append("钱包扣费按 1 元 = 100 积分折算。");
            return sb.toString();
        }
    }

    /** 当前预算状态（试运行预演与执行前判定共用；列表卡片只用 {@link #weeklyUsed}） */
    public State state(String tenantId, Automation automation) {
        long weekly = automation.getBudgetWeeklyCredits() == null ? 0 : Math.max(0, automation.getBudgetWeeklyCredits());
        long perRun = automation.getBudgetPerRunCredits() == null ? 0 : Math.max(0, automation.getBudgetPerRunCredits());
        if (weekly <= 0 && perRun <= 0) {
            return new State(0, 0, 0, 0);
        }
        long used = spentCredits(tenantId, automation.getId(), weekStartDate());
        Long lastRunId = runMapper.lastSuccessRunId(tenantId, automation.getId());
        long estimate = lastRunId == null ? 0 : spentCreditsOfRun(tenantId, lastRunId);
        return new State(weekly, perRun, used, estimate);
    }

    /** 本周已用积分（列表卡片「已用 N」；无预算也照实返回，便于展示消耗） */
    public long weeklyUsed(String tenantId, Long automationId) {
        return spentCredits(tenantId, automationId, weekStartDate());
    }

    /** 某次运行的实际消耗（试运行弹窗：无预算时也要显示真实预估，不能写「约 0 积分」）。 */
    public long estimateOfRun(String tenantId, Long runId) {
        return spentCreditsOfRun(tenantId, runId);
    }

    // ---------------------------------------------------------------- 内部

    private long spentCredits(String tenantId, Long automationId, Date since) {
        List<Long> runIds = runMapper.selectIdsSince(tenantId, automationId, since);
        if (runIds == null || runIds.isEmpty()) {
            return 0;
        }
        long credits = creditLedgerMapper.sumCreditsByRunIds(tenantId, runIds);
        BigDecimal wallet = walletLedgerMapper.sumOutByRunIds(tenantId, runIds);
        return credits + toCredits(wallet);
    }

    private long spentCreditsOfRun(String tenantId, Long runId) {
        long credits = creditLedgerMapper.sumCreditsByRunId(tenantId, runId);
        BigDecimal wallet = walletLedgerMapper.sumOutByRunId(tenantId, runId);
        return credits + toCredits(wallet);
    }

    /** 1 元 = 100 积分（Q8 板；只做预算折算，不动钱包余额） */
    static long toCredits(BigDecimal yuan) {
        if (yuan == null || yuan.signum() <= 0) {
            return 0;
        }
        return yuan.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValue();
    }

    static Date weekStartDate() {
        LocalDateTime monday = LocalDateTime.now(ZONE).toLocalDate()
            .with(DayOfWeek.MONDAY).atStartOfDay();
        return Date.from(monday.atZone(ZONE).toInstant());
    }
}

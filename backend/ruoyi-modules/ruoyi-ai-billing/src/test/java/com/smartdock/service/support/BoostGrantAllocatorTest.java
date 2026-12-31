package com.smartdock.service.support;

import com.smartdock.aibilling.support.BoostGrantAllocator;
import com.smartdock.domain.AiCreditLedger;
import com.smartdock.aibilling.domain.vo.TankDeductionVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2026-12-31 定价优化 Q4：加油包批次时间线重放分配器单测。
 *
 * <p>覆盖：到期后扣费不能复活过期批次 / 到期前扣费正常 FIFO / 同刻先发放后扣费 /
 * 无可用批次承接的扣费忽略 / NULL 到期永不过期 / 临期 30 天 / 全部过期 / 空值兜底。</p>
 */
@Tag("local")
class BoostGrantAllocatorTest {

    /** 固定参考时刻（Asia/Shanghai 2026-12-31 10:00），避免用例随系统时钟漂移 */
    private static final Date NOW = Date.from(Instant.parse("2026-12-31T02:00:00Z"));

    private static Date plusDays(Date base, int days) {
        return new Date(base.getTime() + days * 24L * 3600 * 1000);
    }

    private static Date hoursAgo(int hours) {
        return new Date(NOW.getTime() - hours * 3600L * 1000);
    }

    private static BoostGrantAllocator.Grant grant(long id, long credits, int grantedDaysAgo, Integer expiresInDays) {
        return new BoostGrantAllocator.Grant(id, credits,
            plusDays(NOW, -grantedDaysAgo),
            expiresInDays == null ? null : plusDays(NOW, expiresInDays));
    }

    private static BoostGrantAllocator.TankDeduction deduction(Date at, long credits) {
        return new BoostGrantAllocator.TankDeduction(at, credits);
    }

    private static TankDeductionVo deductionRow(Date at, long credits) {
        TankDeductionVo row = new TankDeductionVo();
        row.setCreateTime(at);
        row.setCredits(credits);
        return row;
    }

    @Test
    void 缺陷复现_过期批次不能承接到期之后的扣费() {
        // A=100 已过期 1 天；B=100 未过期；扣费 50 发生在 A 到期之后、B 过期之前。
        // 正确语义：A 已作废不能承接扣费，50 必须从 B 扣 -> 可用 50（旧口径会扣 A，B 仍显示 100）
        List<BoostGrantAllocator.Grant> grants = List.of(
            grant(1L, 100, 400, -1),
            grant(2L, 100, 10, 300));
        List<BoostGrantAllocator.TankDeduction> deductions = List.of(
            deduction(hoursAgo(12), 50));

        BoostGrantAllocator.Available available = BoostGrantAllocator.replay(grants, deductions, NOW);

        assertThat(available.total()).isEqualTo(50);
        BoostGrantAllocator.BatchState a = available.batches().get(0);
        BoostGrantAllocator.BatchState b = available.batches().get(1);
        assertThat(a.expired()).isTrue();
        assertThat(a.used()).isZero();
        assertThat(a.remaining()).isEqualTo(100);
        assertThat(b.expired()).isFalse();
        assertThat(b.used()).isEqualTo(50);
        assertThat(b.remaining()).isEqualTo(50);
    }

    @Test
    void 到期前发生的扣费_正常按发放时间FIFO扣减() {
        List<BoostGrantAllocator.Grant> grants = List.of(
            grant(1L, 100, 400, -1),   // A：昨天到期
            grant(2L, 100, 10, 300));  // B：未过期
        List<BoostGrantAllocator.TankDeduction> deductions = List.of(
            deduction(plusDays(NOW, -2), 50)); // 扣费发生在 A 到期前

        BoostGrantAllocator.Available available = BoostGrantAllocator.replay(grants, deductions, NOW);

        assertThat(available.total()).isEqualTo(100); // B 完整保留；A 剩 50 已过期不计
        BoostGrantAllocator.BatchState a = available.batches().get(0);
        assertThat(a.used()).isEqualTo(50);
        assertThat(a.remaining()).isEqualTo(50);
        assertThat(a.expired()).isTrue();
        BoostGrantAllocator.BatchState b = available.batches().get(1);
        assertThat(b.used()).isZero();
        assertThat(b.remaining()).isEqualTo(100);
    }

    @Test
    void 到期边界_扣费时刻等于到期时刻不再承接() {
        Date expiry = plusDays(NOW, -1);
        List<BoostGrantAllocator.Grant> grants = List.of(
            new BoostGrantAllocator.Grant(1L, 100, plusDays(NOW, -400), expiry),
            grant(2L, 100, 10, 300));

        BoostGrantAllocator.Available available = BoostGrantAllocator.replay(
            grants, List.of(deduction(expiry, 50)), NOW);

        assertThat(available.total()).isEqualTo(50);
        assertThat(available.batches().get(0).used()).isZero();
        assertThat(available.batches().get(0).remaining()).isEqualTo(100);
        assertThat(available.batches().get(1).used()).isEqualTo(50);
        assertThat(available.batches().get(1).remaining()).isEqualTo(50);
    }

    @Test
    void 同刻事件_先处理发放再处理扣费() {
        Date sameTime = plusDays(NOW, -5);

        // 同刻发放的批次可以承接同刻扣费
        BoostGrantAllocator.Available sameOnly = BoostGrantAllocator.replay(
            List.of(new BoostGrantAllocator.Grant(3L, 100, sameTime, plusDays(NOW, 30))),
            List.of(deduction(sameTime, 40)), NOW);
        assertThat(sameOnly.total()).isEqualTo(60);

        // 多批次时仍按发放时间 FIFO（更早发放的批次先扣）
        List<BoostGrantAllocator.Grant> grants = List.of(
            new BoostGrantAllocator.Grant(1L, 100, sameTime, plusDays(NOW, 30)),
            new BoostGrantAllocator.Grant(2L, 100, plusDays(NOW, -10), plusDays(NOW, 30)));
        BoostGrantAllocator.Available available = BoostGrantAllocator.replay(
            grants, List.of(deduction(sameTime, 40)), NOW);

        assertThat(available.total()).isEqualTo(160);
        assertThat(available.batches()).extracting(BoostGrantAllocator.BatchState::batchId)
            .containsExactly(2L, 1L);
        assertThat(available.batches().get(0).used()).isEqualTo(40);
        assertThat(available.batches().get(1).used()).isZero();
    }

    @Test
    void NULL到期_按不过期处理且可被后续扣费() {
        List<BoostGrantAllocator.Grant> grants = List.of(
            grant(1L, 100, 400, null), // 存量 NULL：永不过期
            grant(2L, 100, 380, -1));  // 已过期
        List<BoostGrantAllocator.TankDeduction> deductions = List.of(
            deduction(hoursAgo(12), 30)); // 发生在第二批过期之后

        BoostGrantAllocator.Available available = BoostGrantAllocator.replay(grants, deductions, NOW);

        assertThat(available.total()).isEqualTo(70);
        assertThat(available.expiringSoon()).isZero();
        assertThat(available.batches().get(0).expired()).isFalse();
        assertThat(available.batches().get(0).remaining()).isEqualTo(70);
        assertThat(available.batches().get(1).expired()).isTrue();
        assertThat(available.batches().get(1).remaining()).isEqualTo(100);
    }

    @Test
    void 无可用批次承接的扣费_忽略不抛异常不记负数() {
        // 发放前扣费 30 无批次承接，发放后扣费 20 正常扣
        List<BoostGrantAllocator.Grant> grants = List.of(grant(1L, 100, 10, 300));
        List<BoostGrantAllocator.TankDeduction> deductions = List.of(
            deduction(plusDays(NOW, -20), 30),
            deduction(plusDays(NOW, -5), 20));

        BoostGrantAllocator.Available available = BoostGrantAllocator.replay(grants, deductions, NOW);

        assertThat(available.total()).isEqualTo(80);
        assertThat(available.batches().get(0).used()).isEqualTo(20);
        assertThat(available.batches().get(0).remaining()).isEqualTo(80);

        // 到期后扣费无可用批次承接：不扣过期批次、不记负数
        List<BoostGrantAllocator.Grant> expiredOnly = List.of(grant(2L, 100, 400, -1));
        BoostGrantAllocator.Available afterExpiry = BoostGrantAllocator.replay(
            expiredOnly, List.of(deduction(NOW, 50)), NOW);
        assertThat(afterExpiry.total()).isZero();
        assertThat(afterExpiry.batches().get(0).used()).isZero();
        assertThat(afterExpiry.batches().get(0).remaining()).isEqualTo(100);

        // 扣费超出窗口内总余额：最多扣到 0，剩余忽略
        BoostGrantAllocator.Available capped = BoostGrantAllocator.replay(
            List.of(grant(3L, 100, 10, 300)), List.of(deduction(plusDays(NOW, -1), 150)), NOW);
        assertThat(capped.total()).isZero();
        assertThat(capped.batches().get(0).remaining()).isZero();
        assertThat(capped.batches().get(0).used()).isEqualTo(100);
    }

    @Test
    void 临期30天内_只统计未过期且余额大于0的批次() {
        List<BoostGrantAllocator.Grant> grants = List.of(
            new BoostGrantAllocator.Grant(1L, 100, plusDays(NOW, -400), plusDays(NOW, 10)),
            new BoostGrantAllocator.Grant(2L, 200, plusDays(NOW, -390), plusDays(NOW, 30)),
            new BoostGrantAllocator.Grant(3L, 300, plusDays(NOW, -380), plusDays(NOW, 31)),
            new BoostGrantAllocator.Grant(4L, 50, plusDays(NOW, -300), plusDays(NOW, 5)));
        // 扣费发生在所有批次发放后、到期前
        List<BoostGrantAllocator.TankDeduction> deductions = List.of(
            deduction(plusDays(NOW, -10), 150));

        BoostGrantAllocator.Available available = BoostGrantAllocator.replay(grants, deductions, NOW);

        assertThat(available.total()).isEqualTo(0 + 150 + 300 + 50);
        assertThat(available.expiringSoon()).isEqualTo(150 + 50);
        assertThat(available.expiringBatches())
            .extracting(BoostGrantAllocator.BatchState::batchId)
            .containsExactly(2L, 4L);
    }

    @Test
    void 全部过期_可用余额为零且无临期提醒() {
        List<BoostGrantAllocator.Grant> grants = List.of(
            grant(1L, 100, 400, -10),
            grant(2L, 200, 380, 0)); // 到期时刻 <= now 即过期

        BoostGrantAllocator.Available available = BoostGrantAllocator.replay(grants, List.of(), NOW);

        assertThat(available.total()).isZero();
        assertThat(available.expiringSoon()).isZero();
        assertThat(available.expiringBatches()).isEmpty();
        assertThat(available.batches()).allMatch(BoostGrantAllocator.BatchState::expired);
    }

    @Test
    void 入参乱序_仍按发放时间FIFO扣减() {
        // 入参故意乱序：分配器必须按发放时间（而非入参顺序）做 FIFO
        List<BoostGrantAllocator.Grant> grants = List.of(
            grant(2L, 200, 1, 300),
            grant(1L, 100, 5, 200));

        BoostGrantAllocator.Available available = BoostGrantAllocator.replay(
            grants, List.of(deduction(NOW, 150)), NOW);

        assertThat(available.total()).isEqualTo(150);
        assertThat(available.expiringSoon()).isZero();
        assertThat(available.batches()).extracting(BoostGrantAllocator.BatchState::batchId)
            .containsExactly(1L, 2L);
        BoostGrantAllocator.BatchState first = available.batches().get(0);
        assertThat(first.used()).isEqualTo(100);
        assertThat(first.remaining()).isZero();
        assertThat(first.expired()).isFalse();
        BoostGrantAllocator.BatchState second = available.batches().get(1);
        assertThat(second.used()).isEqualTo(50);
        assertThat(second.remaining()).isEqualTo(150);
    }

    @Test
    void 账单与事件行适配_空列表与空值兜底() {
        assertThat(BoostGrantAllocator.grantsFrom(null)).isEmpty();
        assertThat(BoostGrantAllocator.grantsFrom(new ArrayList<>())).isEmpty();
        assertThat(BoostGrantAllocator.deductionsFrom(null)).isEmpty();
        assertThat(BoostGrantAllocator.deductionsFrom(new ArrayList<>())).isEmpty();

        AiCreditLedger row = new AiCreditLedger();
        row.setId(9L);
        row.setCredits(120);
        row.setCreateTime(plusDays(NOW, -10));
        row.setExpiresAt(plusDays(NOW, 355));

        List<BoostGrantAllocator.Grant> grants = BoostGrantAllocator.grantsFrom(List.of(row));
        assertThat(grants).hasSize(1);
        assertThat(grants.get(0).batchId()).isEqualTo(9L);
        assertThat(grants.get(0).credits()).isEqualTo(120);
        assertThat(grants.get(0).grantedAt()).isEqualTo(row.getCreateTime());
        assertThat(grants.get(0).expiresAt()).isEqualTo(row.getExpiresAt());

        List<BoostGrantAllocator.TankDeduction> deductions =
            BoostGrantAllocator.deductionsFrom(List.of(deductionRow(plusDays(NOW, -3), 45)));
        assertThat(deductions).hasSize(1);
        assertThat(deductions.get(0).createTime()).isEqualTo(plusDays(NOW, -3));
        assertThat(deductions.get(0).credits()).isEqualTo(45);

        // 空入参/负扣费/负发放量：不抛异常，不产生负数余额
        assertThat(BoostGrantAllocator.replay(null, null, NOW).total()).isZero();
        assertThat(BoostGrantAllocator.replay(
            List.of(grant(1L, 100, 1, 300)), null, NOW).total()).isEqualTo(100);
        assertThat(BoostGrantAllocator.replay(
            List.of(grant(1L, 100, 1, 300)), List.of(deduction(NOW, -5)), NOW).total()).isEqualTo(100);
        assertThat(BoostGrantAllocator.replay(
            List.of(new BoostGrantAllocator.Grant(2L, -10, plusDays(NOW, -1), null)),
            List.of(), NOW).total()).isZero();
    }
}

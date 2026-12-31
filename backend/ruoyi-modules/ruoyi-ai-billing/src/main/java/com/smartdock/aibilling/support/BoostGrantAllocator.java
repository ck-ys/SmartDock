package com.smartdock.aibilling.support;

import com.smartdock.aibilling.domain.vo.TankDeductionVo;
import com.smartdock.domain.AiCreditLedger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;

/**
 * 2026-12-31 定价优化 Q4：加油包批次时间线重放 FIFO 分配器（纯函数，无 Spring/DB 依赖）。
 *
 * <p>口径：发放批次与 tank 扣费事件按时间升序重放，同一时刻先处理发放再处理扣费；
 * 每笔扣费只从「发放时间 &lt;= 扣费时刻 且 尚未过期（expiresAt 为空或扣费时刻 &lt;
 * expiresAt）且 remaining &gt; 0」的批次中按发放时间（同刻按 batchId）FIFO 扣减。
 * 找不到可用批次承接的扣费直接忽略（回填窗口期或早期账本不含 tank 分列），不抛异常、
 * 不记负数。{@code expiresAt == null} 的存量 BOOST 行按「不过期」处理；{@code expiresAt <= now}
 * 视为过期，过期批次剩余作废且不计入可用余额。</p>
 *
 * <p>时间由调用方注入 {@code now}，单测可固定时刻；30 天临期窗口与可用余额同源同一次
 * 重放结果，避免提醒和余额两条口径漂移。</p>
 */
public final class BoostGrantAllocator {

    /** 加油包临期提醒窗口（天）：剩余 ≤30 天且未过期且余额 > 0 时提醒一次 */
    public static final int EXPIRING_SOON_DAYS = 30;

    private static final long DAY_MS = 24L * 3600 * 1000;

    private BoostGrantAllocator() {
    }

    /** 发放批次输入：batchId=BOOST 账本行 id，credits=发放量，grantedAt=发放时刻，expiresAt 可空（NULL=不过期） */
    public record Grant(long batchId, long credits, Date grantedAt, Date expiresAt) {
    }

    /** 单笔 tank 扣费事件：createTime=发生时刻，credits=当笔从加油包扣掉的积分 */
    public record TankDeduction(Date createTime, long credits) {
    }

    /** 单批次分配结果：used=时间线重放归到该批次的累计用量，remaining=扣完剩余（过期批次不计入 total） */
    public record BatchState(long batchId, long credits, long used, long remaining,
                             Date expiresAt, boolean expired, boolean expiringSoon) {
    }

    /** 分配结果：total=可用余额（仅未过期批次），expiringSoon=30 天内到期且仍有余额的批次剩余之和 */
    public record Available(long total, long expiringSoon, List<BatchState> batches) {

        public Available {
            batches = batches == null ? List.of() : List.copyOf(batches);
        }

        /** 需要发「即将过期」提醒的批次（未过期、剩余 > 0、到期日在窗口内） */
        public List<BatchState> expiringBatches() {
            return batches.stream().filter(BatchState::expiringSoon).toList();
        }
    }

    /**
     * 按时间线重放发放批次与 tank 扣费事件，计算此刻（now）的可用余额与临期余额。
     *
     * @param grants     发放批次（可为 null/空；内部按发放时间升序、batchId 升序稳定排序）
     * @param deductions tank 扣费事件（可为 null/空；createTime 为空或 credits &lt;= 0 的异常行忽略）
     * @param now        判定过期与临期窗口的参考时刻（null 取当前时刻）
     */
    public static Available replay(List<Grant> grants, List<TankDeduction> deductions, Date now) {
        Date at = now == null ? new Date() : now;
        if (grants == null || grants.isEmpty()) {
            return new Available(0L, 0L, List.of());
        }
        List<Grant> ordered = new ArrayList<>();
        for (Grant g : grants) {
            if (g != null) {
                ordered.add(g);
            }
        }
        ordered.sort(Comparator
            .comparing(Grant::grantedAt, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparingLong(Grant::batchId));

        List<MutableBatch> batches = new ArrayList<>(ordered.size());
        for (Grant g : ordered) {
            batches.add(new MutableBatch(g, Math.max(0L, g.credits())));
        }

        List<TankDeduction> events = new ArrayList<>();
        if (deductions != null) {
            for (TankDeduction d : deductions) {
                if (d != null && d.createTime() != null && d.credits() > 0) {
                    events.add(d);
                }
            }
        }
        events.sort(Comparator.comparing(TankDeduction::createTime));

        for (TankDeduction d : events) {
            long t = d.createTime().getTime();
            long toCharge = d.credits();
            for (MutableBatch b : batches) {
                if (toCharge <= 0) {
                    break;
                }
                if (b.remaining <= 0 || !b.availableAt(t)) {
                    continue;
                }
                long take = Math.min(b.remaining, toCharge);
                b.remaining -= take;
                b.used += take;
                toCharge -= take;
            }
            // toCharge > 0：没有可用批次承接，直接忽略（不抛异常、不记负数）
        }

        long soonCutoff = at.getTime() + EXPIRING_SOON_DAYS * DAY_MS;
        long total = 0L;
        long expiringSoonTotal = 0L;
        List<BatchState> states = new ArrayList<>(batches.size());
        for (MutableBatch b : batches) {
            Date expiresAt = b.grant.expiresAt();
            boolean expired = expiresAt != null && !expiresAt.after(at);
            boolean expiringSoon = !expired && expiresAt != null && b.remaining > 0
                && expiresAt.getTime() <= soonCutoff;
            if (!expired) {
                total += b.remaining;
                if (expiringSoon) {
                    expiringSoonTotal += b.remaining;
                }
            }
            states.add(new BatchState(
                b.grant.batchId(), b.credits, b.used, b.remaining, expiresAt, expired, expiringSoon));
        }
        return new Available(total, expiringSoonTotal, states);
    }

    /** 账本事件行 → 扣费事件（空列表/空值兜底为 0 分） */
    public static List<TankDeduction> deductionsFrom(List<TankDeductionVo> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<TankDeduction> out = new ArrayList<>();
        for (TankDeductionVo row : rows) {
            if (row == null) {
                continue;
            }
            out.add(new TankDeduction(
                copy(row.getCreateTime()),
                row.getCredits() == null ? 0L : row.getCredits()));
        }
        return out;
    }

    /** 账本行 → 分配输入（只取分配需要的列；空值兜底为 0/不过期） */
    public static List<Grant> grantsFrom(List<AiCreditLedger> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<Grant> out = new ArrayList<>();
        for (AiCreditLedger row : rows) {
            if (row == null) {
                continue;
            }
            out.add(new Grant(
                row.getId() == null ? 0L : row.getId(),
                row.getCredits() == null ? 0L : row.getCredits(),
                copy(row.getCreateTime()),
                copy(row.getExpiresAt())));
        }
        return out;
    }

    private static Date copy(Date d) {
        return d == null ? null : new Date(d.getTime());
    }

    /** 重放过程中的可变批次状态：used/remaining 随扣费事件推进 */
    private static final class MutableBatch {
        private final Grant grant;
        private final long credits;
        private long remaining;
        private long used;

        private MutableBatch(Grant grant, long credits) {
            this.grant = grant;
            this.credits = credits;
            this.remaining = credits;
        }

        /** 该笔扣费时刻 t 是否可由本批次承接：发放时间 <= t 且未到期 */
        private boolean availableAt(long t) {
            if (grant.grantedAt() != null && grant.grantedAt().getTime() > t) {
                return false;
            }
            Date expiresAt = grant.expiresAt();
            return expiresAt == null || t < expiresAt.getTime();
        }
    }
}

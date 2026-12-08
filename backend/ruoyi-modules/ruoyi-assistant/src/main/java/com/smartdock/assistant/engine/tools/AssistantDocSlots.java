package com.smartdock.assistant.engine.tools;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 文档工具箱的「同时最多 3 个」（写文件总板 v1.2 Q11-1 第 ⑤ 条，2026-12-06）。
 *
 * <p>板上原文：「⑤ 同时最多 3 个任务，其余排队：排到了再做；排满了明说『前面还有几个』。」
 * 「3 个」是写死的数，不做成配置；<b>每个后端实例各算 3 个</b>（多实例部署时不合并——板 11 节已写明）。</p>
 *
 * <p>怎么工作：一个公平信号量，3 个名额。来的时候有空位就直接开工；满了就排队（先来先得，不插队），
 * 排队最多等一个限时的时间——等不到就回 null，由调用方明说「前面还有几个」。</p>
 *
 * <p>名额什么时候还：活真的干完才还（不是调用方拿到结论就还）。限时到了、调用方先走，后台那份活
 * 要等它在下一个检查点停下才还名额——「最多 3 个在算」说的是在算的那些，不是在等的那些。</p>
 */
public final class AssistantDocSlots {

    /** 板上写死：同时最多 3 个 */
    public static final int MAX_CONCURRENT = 3;

    /** 整个后端进程共用的一份（文档工具箱的每个实例都从这里拿名额） */
    private static final AssistantDocSlots SHARED = new AssistantDocSlots(MAX_CONCURRENT);

    private final int max;
    private final Semaphore slots;

    public AssistantDocSlots(int max) {
        if (max <= 0) {
            throw new IllegalArgumentException("max 必须为正数");
        }
        this.max = max;
        // 公平模式：排队的先来先得
        this.slots = new Semaphore(max, true);
    }

    public static AssistantDocSlots shared() {
        return SHARED;
    }

    /** 最多同时做几个 */
    public int max() {
        return max;
    }

    /** 此刻正在做的个数 */
    public int busy() {
        return max - slots.availablePermits();
    }

    /** 此刻在排队的个数（近似值：信号量只给得到估计） */
    public int queued() {
        return slots.getQueueLength();
    }

    /** 此刻是不是已经满员（来的时候要不要先说一句「排队中」） */
    public boolean saturated() {
        return slots.availablePermits() == 0;
    }

    /**
     * 拿名额：有空位立刻拿到；没有就排队，最多等 {@code maxWait}。
     *
     * @return 名额凭据（用完必须 {@link Ticket#close()}）；排队超时回 null
     * @throws InterruptedException 排队时线程被打断
     */
    public Ticket acquire(Duration maxWait) throws InterruptedException {
        boolean hadToQueue = saturated();
        int ahead = busy() + queued();
        long startedAt = System.nanoTime();
        if (!slots.tryAcquire(Math.max(0L, maxWait.toMillis()), TimeUnit.MILLISECONDS)) {
            return null;
        }
        return new Ticket(hadToQueue, ahead, (System.nanoTime() - startedAt) / 1_000_000L);
    }

    /** 拿到的名额：记录了排了多久、来的时候前面有几个；{@link #close()} 还名额，重复调用只还一次 */
    public final class Ticket implements AutoCloseable {

        private final boolean hadToQueue;
        private final int aheadAtArrival;
        private final long waitedMs;
        /** 还过没有。可能是两条线程各调一次 close()（限时到了主线程先兜底关，引擎线程在 finally 里再关）：
         *  必须是原子的「看过没还过才还」——普通 boolean 两边同时读到「没还过」就各还一次，名额永久多出一个 */
        private final AtomicBoolean released = new AtomicBoolean();

        private Ticket(boolean hadToQueue, int aheadAtArrival, long waitedMs) {
            this.hadToQueue = hadToQueue;
            this.aheadAtArrival = aheadAtArrival;
            this.waitedMs = waitedMs;
        }

        /** 来的时候是不是满员、排了队 */
        public boolean hadToQueue() {
            return hadToQueue;
        }

        /** 来的时候前面有几个任务（在做的 ＋ 在排队的） */
        public int aheadAtArrival() {
            return aheadAtArrival;
        }

        /** 排队等了多少毫秒 */
        public long waitedMs() {
            return waitedMs;
        }

        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                slots.release();
            }
        }
    }
}

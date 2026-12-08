package com.smartdock.assistant.engine.tools;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongConsumer;

/**
 * 给一段可能很慢的活加「到点就叫停」（写文件总板 v1.2 Q11-1 第 ③ 条「限时，默认 60 秒」，2026-12-06）。
 *
 * <p>为什么要这一层：文档引擎自己的限时靠「干一段看一眼表」，单个不可中断的大步骤里看不到表。
 * 这里在外面再套一道——到点先把结论交回去（调用方照「已停下，没有生成新文件」处理），同时叫停后台那份活，
 * 不让一次慢活把对话拖住。</p>
 *
 * <p>四条口径：</p>
 * <ol>
 *   <li>按时做完：原样返回结果；</li>
 *   <li>做不完：到点抛 {@link TimeoutException}，不等它；后台那份活被中断（引擎看到中断就在下一个检查点停下）；</li>
 *   <li>做的过程中每过一拍报一次「已经用了多久」（只报真实经过时间，不编步骤）；</li>
 *   <li>调用方线程自己被 {@link Thread#interrupt()} 打断（比如进程正在关停；用户点「停止」只是置协作式标记，
 *       不会打断这根线程，见 {@code RuntimeProbe.CmdResult} 的注释）：同样叫停后台，并把中断标记留给外面。</li>
 * </ol>
 *
 * <p>「做完了但已经过了限时」不算做完：到点之后拿回来的结果照超时处理——「到点就停」不留「差一点」的口子。
 * 落盘永远由调用方在本线程做，所以超时的那次一定一个字节都没写。</p>
 *
 * <p>线程池用 {@link ToolSupport#TOOL_POOL}（工具专用的有界池）：不新开线程池；
 * 池满时由调用线程自己干，这时没人能叫停它，但返回后照样按限时判。</p>
 */
final class AssistantDeadlineRunner {

    /** 多久报一次「还在做」：与业务工具的进度节拍一致（2 秒） */
    static final Duration DEFAULT_TICK = Duration.ofSeconds(2);

    private AssistantDeadlineRunner() {
    }

    /** 要限时跑的活：可以抛任何异常，原样包在 {@link ExecutionException} 里交回调用方 */
    @FunctionalInterface
    interface Work<T> {
        T run() throws Exception;
    }

    static <T> T call(Duration timeout, Work<T> work, LongConsumer onTick)
        throws TimeoutException, InterruptedException, ExecutionException {
        return call(timeout, DEFAULT_TICK, work, onTick);
    }

    /**
     * @param timeout 限时（从提交那一刻起算）
     * @param tick    多久报一次进度（报的是真实经过的毫秒数）
     * @throws TimeoutException     到点没做完（或做完时已经过了限时）
     * @throws InterruptedException 调用方线程被打断；标记会重新置上
     */
    static <T> T call(Duration timeout, Duration tick, Work<T> work, LongConsumer onTick)
        throws TimeoutException, InterruptedException, ExecutionException {
        long budget = timeout.toNanos();
        long tickNanos = Math.max(1L, Math.min(tick.toNanos(), budget));
        long startedAt = System.nanoTime();
        Future<T> future = ToolSupport.TOOL_POOL.submit(work::run);
        boolean done = false;
        try {
            while (true) {
                long left = budget - (System.nanoTime() - startedAt);
                if (left <= 0) {
                    throw expired();
                }
                T result;
                try {
                    result = future.get(Math.min(left, tickNanos), TimeUnit.NANOSECONDS);
                } catch (TimeoutException notYet) {
                    if (System.nanoTime() - startedAt >= budget) {
                        throw expired();
                    }
                    if (onTick != null) {
                        onTick.accept((System.nanoTime() - startedAt) / 1_000_000L);
                    }
                    continue;
                }
                if (System.nanoTime() - startedAt > budget) {
                    throw expired();
                }
                done = true;
                return result;
            }
        } catch (InterruptedException e) {
            // InterruptedException 抛出时标记已被清掉：置回去，外面才知道这次是「被打断」
            Thread.currentThread().interrupt();
            throw e;
        } finally {
            if (!done && !future.isDone()) {
                future.cancel(true);
            }
        }
    }

    private static TimeoutException expired() {
        return new TimeoutException("到点了");
    }
}

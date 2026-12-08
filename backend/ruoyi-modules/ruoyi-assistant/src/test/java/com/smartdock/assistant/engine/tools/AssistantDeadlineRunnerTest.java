package com.smartdock.assistant.engine.tools;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 写文件总板 v1.2（Q11-1 第 ③ 条「限时，默认 60 秒」）：给一段可能很慢的活加「到点就叫停」。
 *
 * <p>为什么要这一层：文档引擎自己的限时靠「干一段看一眼表」，单个不可中断的大步骤里看不到表；
 * 文档工具箱在外面再套一道——到点先把结论交给用户（「已停下，没有生成新文件」），后台那份活同时被叫停。
 * 要守的是：①按时做完的原样返回；②做不完的到点抛超时、不等它、并叫停后台；③做的过程中定时报「还在做」；
 * ④调用方线程被 Thread.interrupt() 打断时同样叫停后台、不吞中断标记。</p>
 */
@Tag("local")
class AssistantDeadlineRunnerTest {

    @Test
    void 按时做完的活_原样返回结果() throws Exception {
        String out = AssistantDeadlineRunner.call(Duration.ofSeconds(5), () -> "做完了", ms -> {
            throw new AssertionError("按时做完不该报进度");
        });
        assertThat(out).isEqualTo("做完了");
    }

    @Test
    void 做不完的活_到点抛超时并叫停后台() {
        CountDownLatch stopped = new CountDownLatch(1);
        long startedAt = System.currentTimeMillis();

        assertThatThrownBy(() -> AssistantDeadlineRunner.call(Duration.ofMillis(200), () -> {
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException e) {
                stopped.countDown();
                throw new IllegalStateException(e);
            }
            return "不该走到这";
        }, ms -> {
        })).isInstanceOf(TimeoutException.class);

        long took = System.currentTimeMillis() - startedAt;
        assertThat(took).isLessThan(3_000L).as("到点就走，不等那 10 秒（实际 %d ms）", took);
        assertThat(stoppedAwait(stopped)).as("后台那份活要被叫停").isTrue();
    }

    private static boolean stoppedAwait(CountDownLatch latch) {
        try {
            return latch.await(2, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Test
    void 做到一半抛的异常_原样交给调用方() {
        assertThatThrownBy(() -> AssistantDeadlineRunner.call(Duration.ofSeconds(5), () -> {
            throw new IllegalStateException("文件坏了");
        }, ms -> {
        })).isInstanceOf(ExecutionException.class)
            .hasCauseInstanceOf(IllegalStateException.class)
            .hasMessageContaining("文件坏了");
    }

    @Test
    void 做的过程中_按节拍报已经用了多久() throws Exception {
        List<Long> ticks = new ArrayList<>();

        String out = AssistantDeadlineRunner.call(Duration.ofSeconds(5), Duration.ofMillis(40), () -> {
            Thread.sleep(300);
            return "做完了";
        }, ticks::add);

        assertThat(out).isEqualTo("做完了");
        assertThat(ticks).as("300 ms 的活、40 ms 一拍，至少报 3 次").hasSizeGreaterThanOrEqualTo(3);
        assertThat(ticks).isSorted();
        assertThat(ticks.get(ticks.size() - 1)).isLessThanOrEqualTo(400L);
    }

    @Test
    void 调用方被打断_叫停后台且不吞中断标记() throws Exception {
        AtomicBoolean workStopped = new AtomicBoolean();
        AtomicBoolean flagKept = new AtomicBoolean();
        CountDownLatch callerInterrupted = new CountDownLatch(1);
        Thread caller = new Thread(() -> {
            try {
                AssistantDeadlineRunner.call(Duration.ofSeconds(20), () -> {
                    try {
                        Thread.sleep(20_000);
                    } catch (InterruptedException e) {
                        workStopped.set(true);
                        throw new IllegalStateException(e);
                    }
                    return "不该走到这";
                }, ms -> {
                });
            } catch (InterruptedException e) {
                flagKept.set(Thread.currentThread().isInterrupted());
            } catch (Exception e) {
                // 其它异常不算数：这条用例只验「被打断」这条路
            }
            callerInterrupted.countDown();
        });
        caller.start();
        Thread.sleep(150);
        caller.interrupt();
        assertThat(callerInterrupted.await(3, java.util.concurrent.TimeUnit.SECONDS)).as("调用方要能退出来").isTrue();
        assertThat(flagKept.get()).as("中断标记要留着给外面").isTrue();
        assertThat(stoppedLater(workStopped)).as("后台那份活要被叫停").isTrue();
    }

    private static boolean stoppedLater(AtomicBoolean flag) throws InterruptedException {
        long until = System.currentTimeMillis() + 2_000;
        while (!flag.get() && System.currentTimeMillis() < until) {
            Thread.sleep(10);
        }
        return flag.get();
    }
}

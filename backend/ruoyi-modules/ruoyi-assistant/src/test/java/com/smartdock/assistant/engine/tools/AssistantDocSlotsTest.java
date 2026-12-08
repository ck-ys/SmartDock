package com.smartdock.assistant.engine.tools;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 名额只还一次（第二轮多审代 m4 席 P2-12，2026-12-06）。
 *
 * <p>同一张凭据可能被两条线程各调一次 {@code close()}：限时到了、后台那份活还没起步时主线程先兜底关一次，
 * 引擎线程在 finally 里再关一次。原来「还过没有」是个普通 boolean，两条线程同时读到「没还过」就各还一次——
 * 名额永久多出一个，「同时最多 3 个」的门从此失效、重启才恢复。</p>
 *
 * <p>怎么把它撞出来：两条工作线程各自空转盯着同一个轮次号，主线程一改号，两边在同一瞬间去关同一张凭据。
 * （第一版用栅栏对齐起跑，两万轮一次没撞上——栅栏是按顺序唤醒的，先醒的那条早把 close() 跑完了，
 * 那种写法改前改后都绿，等于没验。）</p>
 */
@Tag("local")
class AssistantDocSlotsTest {

    @Test
    void closingTheSameTicketFromTwoThreadsGivesTheSlotBackOnlyOnce() throws Exception {
        AssistantDocSlots slots = new AssistantDocSlots(3);
        AtomicLong round = new AtomicLong();
        AtomicInteger finished = new AtomicInteger();
        AtomicReference<AssistantDocSlots.Ticket> ticket = new AtomicReference<>();
        AtomicBoolean stop = new AtomicBoolean();
        List<Throwable> workerFailures = new CopyOnWriteArrayList<>();
        Runnable worker = () -> {
            try {
                long seen = 0;
                while (!stop.get()) {
                    long now = round.get();
                    if (now == seen) {
                        Thread.onSpinWait();             // 盯着轮次号：一变就起跑
                        continue;
                    }
                    seen = now;
                    ticket.get().close();
                    finished.incrementAndGet();
                }
            } catch (Throwable t) {
                workerFailures.add(t);
            }
        };
        Thread left = new Thread(worker, "close-left");
        Thread right = new Thread(worker, "close-right");
        left.setDaemon(true);
        right.setDaemon(true);
        left.start();
        right.start();
        try {
            for (int r = 1; r <= 50_000; r++) {
                AssistantDocSlots.Ticket t = slots.acquire(Duration.ofSeconds(5));
                assertNotNull(t, "空池子拿不到名额，测试自身有问题");
                ticket.set(t);
                finished.set(0);
                round.incrementAndGet();             // 两边同时去关它
                while (finished.get() < 2) {
                    Thread.onSpinWait();
                }
                assertEquals(0, slots.busy(),
                    "第 " + r + " 轮：同一张凭据被还了两次，名额多出一个（busy 应为 0）");
            }
        } finally {
            stop.set(true);
            left.join(Duration.ofSeconds(5).toMillis());
            right.join(Duration.ofSeconds(5).toMillis());
        }
        assertTrue(workerFailures.isEmpty(), String.valueOf(workerFailures));
    }
}

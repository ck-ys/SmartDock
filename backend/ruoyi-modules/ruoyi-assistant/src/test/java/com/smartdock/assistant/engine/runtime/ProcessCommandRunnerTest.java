package com.smartdock.assistant.engine.runtime;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真起进程的执行器（第二轮多审 glm54 P2-3，2026-12-06）。
 *
 * <p>输出各截前 8192 字符。原来截了不说：脚本输出一长，模型只拿到前半截、末尾没有任何提示，
 * 报错常在最后几行，模型就以为脚本正常结束了。{@code RuntimeExecTool} 里那句「输出太长，已截断」
 * 要到 16 KB 才触发，而这个执行器永远给不出超过 8192 的输出——所以那句在生产上走不到。
 * 这里用真执行器起真子进程（本 JVM 的 java 跑 {@link SpewMain}），不拿替身测。</p>
 */
@Tag("local")
class ProcessCommandRunnerTest {

    private static final int CAP = 8192;

    @Test
    void outputIsCappedAndTheCutIsSaidOutLoud() throws Exception {
        RuntimeProbe.CmdResult r = spew(20000, 0);

        assertTrue(r.ok(), "子进程自己正常结束：" + r.stderr());
        assertTrue(r.stdout().startsWith("x".repeat(CAP)), "前面 8192 个字符原样交回");
        assertTrue(r.stdout().contains("已截断"), "截了要说，不能让模型以为脚本只有这么点输出：" + tail(r.stdout()));
        assertTrue(r.stdout().length() < CAP + 200, "标记只是一句话，后面的别再带上：" + r.stdout().length());
    }

    @Test
    void stderrGetsTheSameMarker() throws Exception {
        RuntimeProbe.CmdResult r = spew(10, 20000);

        assertEquals("xxxxxxxxxx", r.stdout());
        assertTrue(r.stderr().startsWith("e".repeat(CAP)), "前面 8192 个字符原样交回：" + tail(r.stderr()));
        assertTrue(r.stderr().contains("已截断"), tail(r.stderr()));
    }

    @Test
    void shortOutputComesBackVerbatimWithNoMarker() throws Exception {
        RuntimeProbe.CmdResult r = spew(CAP, CAP);

        assertEquals("x".repeat(CAP), r.stdout(), "正好到上限 = 没截，不许加标记");
        assertEquals("e".repeat(CAP), r.stderr());
    }

    /**
     * 第三轮多审 B3（2026-12-06）：等子进程跑完的那根线程被 Thread.interrupt() 打断时，子进程必须跟着被杀。
     * 修之前这个分支只回一句「执行被中断」——子进程（以及它拉起来的 docker 容器）留在机器上跑完为止。
     * 这里拿真执行器起一个睡 60 秒的真子进程，打断以后看它还活不活着。
     */
    @Test
    void anInterruptedWaitKillsTheChildAndSaysItWasInterrupted() throws Exception {
        Process[] started = new Process[1];
        ProcessCommandRunner runner = new ProcessCommandRunner() {
            @Override
            protected Process startProcess(ProcessBuilder pb) throws IOException {
                // 抓住「刚才起的那个子进程」，外面好验它有没有被杀
                return started[0] = super.startProcess(pb);
            }
        };
        AtomicReference<RuntimeProbe.CmdResult> got = new AtomicReference<>();
        // run 返回的那一刻，线程身上还带不带「被打断」的标记（第四轮多审 glm54 V-1：这一行以前没人守）
        AtomicBoolean flagHandedBack = new AtomicBoolean();
        Thread waiter = new Thread(() -> {
            got.set(runner.run(sleepy(60_000), Duration.ofSeconds(120)));
            flagHandedBack.set(Thread.currentThread().isInterrupted());
        }, "interrupted-wait-test");
        waiter.start();

        long until = System.currentTimeMillis() + 20_000;
        while (started[0] == null && System.currentTimeMillis() < until) {
            Thread.sleep(20);
        }
        assertNotNull(started[0], "子进程没起来");
        Thread.sleep(500);
        waiter.interrupt();
        waiter.join(15_000);

        assertFalse(waiter.isAlive(), "被打断以后 run 要马上返回，不能接着等子进程跑完");
        assertNotNull(got.get());
        assertTrue(got.get().interrupted(), "结果里要带「被打断」的标记：" + got.get());
        // 执行器为了杀子进程先把标记清了，杀完必须还回去：执行工具、线程池和框架都靠线程身上这个标记
        // 知道这一趟是被叫停的。工具层那条测试用的是替身，真执行器这一行只有这里守
        assertTrue(flagHandedBack.get(), "run 返回的时候，「被打断」的标记要还在线程身上——清了不还，外面就不知道这趟是被叫停的");
        until = System.currentTimeMillis() + 5_000;
        while (started[0].isAlive() && System.currentTimeMillis() < until) {
            Thread.sleep(50);
        }
        assertFalse(started[0].isAlive(), "子进程要跟着被杀，不能留在机器上跑：" + started[0]);
    }

    private static List<String> sleepy(long sleepMillis) {
        return spewArgv(0, 0, String.valueOf(sleepMillis));
    }

    // ------------------------------------------------------------------
    // W3b（附录 A.2 ①，2026-12-08）：真实退出码。以前只有 0 / 1，模型分不清
    // 「没跑成」和「跑完但失败」；进程正常结束时退出码要原样带回，超时 / 被打断则没有
    // ------------------------------------------------------------------

    /** 脚本以退出码 3 结束：exitCode()==3 且 ok()==false（不许压成 0 / 1） */
    @Test
    void theRealExitCodeComesBackWhenTheChildFailsWithThree() throws Exception {
        RuntimeProbe.CmdResult r = new ProcessCommandRunner().run(spewArgv(0, 0, "0", "3"), Duration.ofSeconds(60));

        assertFalse(r.ok(), "退出码 3 ＝ 没跑成");
        assertEquals(3, r.exitCode(), "退出码要原样带回，不许压成 0 / 1");
    }

    /** 退出码 0 还是 0 */
    @Test
    void exitZeroStillComesBackAsZero() throws Exception {
        RuntimeProbe.CmdResult r = spew(0, 0);

        assertTrue(r.ok());
        assertEquals(0, r.exitCode());
    }

    /** 到限时被我们强杀的：没有退出码（null） */
    @Test
    void aTimedOutChildHasNoExitCode() throws Exception {
        RuntimeProbe.CmdResult r = new ProcessCommandRunner().run(sleepy(60_000), Duration.ofSeconds(2));

        assertTrue(r.timedOut());
        assertNull(r.exitCode(), "被强杀的没有退出码：" + r);
    }

    /** 等它跑完的线程被打断、子进程跟着被杀：同样没有退出码 */
    @Test
    void anInterruptedWaitHasNoExitCodeEither() throws Exception {
        Process[] started = new Process[1];
        ProcessCommandRunner runner = new ProcessCommandRunner() {
            @Override
            protected Process startProcess(ProcessBuilder pb) throws IOException {
                return started[0] = super.startProcess(pb);
            }
        };
        AtomicReference<RuntimeProbe.CmdResult> got = new AtomicReference<>();
        Thread waiter = new Thread(() -> got.set(runner.run(sleepy(60_000), Duration.ofSeconds(120))),
            "interrupted-exit-code-test");
        waiter.start();

        long until = System.currentTimeMillis() + 20_000;
        while (started[0] == null && System.currentTimeMillis() < until) {
            Thread.sleep(20);
        }
        assertNotNull(started[0], "子进程没起来");
        Thread.sleep(500);
        waiter.interrupt();
        waiter.join(15_000);

        assertFalse(waiter.isAlive(), "被打断以后 run 要马上返回");
        assertNotNull(got.get());
        assertTrue(got.get().interrupted(), "结果里要带「被打断」的标记：" + got.get());
        assertNull(got.get().exitCode(), "被打断的没有退出码：" + got.get());
    }

    /**
     * 起一个子进程：标准输出打 out 个字符、标准错误打 err 个字符，再带上 extra 当余下的参数。
     * 类路径只带「测试类编译输出的那一个目录」——SpewMain 不依赖任何库；把整条 java.class.path 传过去
     * 在 Windows 上会超过命令行长度上限（CreateProcess error=206），起不来进程。
     */
    private static RuntimeProbe.CmdResult spew(int out, int err) throws Exception {
        return new ProcessCommandRunner().run(spewArgv(out, err), Duration.ofSeconds(60));
    }

    private static List<String> spewArgv(int out, int err, String... extra) {
        try {
            String exe = System.getProperty("os.name", "").toLowerCase().startsWith("win") ? "java.exe" : "java";
            String java = Path.of(System.getProperty("java.home"), "bin", exe).toString();
            String testClasses = Path.of(SpewMain.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
            List<String> argv = new ArrayList<>(List.of(java, "-Xmx64m", "-cp", testClasses, SpewMain.class.getName(),
                String.valueOf(out), String.valueOf(err)));
            argv.addAll(List.of(extra));
            return argv;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * 板 v2.3（2026-12-09，3B·B 层「输出是二进制」）：非 UTF-8 的字节不许原样塞给模型。
     * 以前按 UTF-8 读出来是一堆替换字符（U+FFFD），模型拿着乱码只能瞎猜。
     */
    @Test
    void binaryOutputIsMarkedInsteadOfPasted() throws Exception {
        RuntimeProbe.CmdResult r = new ProcessCommandRunner().run(binArgv(2000), Duration.ofSeconds(60));

        assertTrue(r.ok(), "子进程自己正常结束：" + r.stderr());
        assertTrue(r.stdout().contains("二进制"), "要说清这是二进制输出：" + tail(r.stdout()));
        assertFalse(r.stdout().contains("\uFFFD"), "乱码不许带回会话：" + tail(r.stdout()));
    }

    /**
     * 三层时钟（2026-12-09）：边跑边回流拿到的是<b>全文</b>，返回的头仍按 8192 截——两套口径互不干扰。
     * 空闲 300 秒「有没有输出」、超长输出落全文，都靠这条回流。
     */
    @Test
    void streamingDeliversEveryChunkWhileTheReturnedHeadStaysCapped() throws Exception {
        StringBuilder echoed = new StringBuilder();
        java.util.concurrent.atomic.AtomicLong lastAt = new java.util.concurrent.atomic.AtomicLong();
        RuntimeProbe.CmdResult r = new ProcessCommandRunner().runStreaming(
            spewArgv(20_000, 0), Duration.ofSeconds(60),
            new StreamingCommandRunner.OutputListener() {
                @Override
                public void stdout(String chunk) {
                    echoed.append(chunk);
                    lastAt.set(System.nanoTime());
                }

                @Override
                public void stderr(String chunk) {
                    // 这一趟不验标准错误
                }
            });

        assertTrue(r.stdout().startsWith("x".repeat(CAP)), "返回的头仍是前 8192：" + r.stdout().length());
        assertTrue(r.stdout().contains("已截断"), "头截了仍要说");
        assertEquals(20_000, echoed.length(), "回流拿到的是全文，不是 8192");
        assertTrue(lastAt.get() > 0, "每一片都要刷新活动时间（空闲判活靠它）");
    }

    /** 阈值边界（多审 P2）：7 个替换符不算、8 个才算；NUL 一个就够——三档都要钉住 */
    @Test
    void theBinaryBoundaryIsSevenVersusEightReplacementsAndAnyNul() throws Exception {
        RuntimeProbe.CmdResult seven = new ProcessCommandRunner().run(binArgv(7), Duration.ofSeconds(60));
        assertFalse(seven.stdout().contains("二进制"), "7 个坏字节是正常文本偶尔带坏字节，照常交回：" + tail(seven.stdout()));

        RuntimeProbe.CmdResult eight = new ProcessCommandRunner().run(binArgv(8), Duration.ofSeconds(60));
        assertTrue(eight.stdout().contains("二进制"), "8 个坏字节才按二进制处理：" + tail(eight.stdout()));

        RuntimeProbe.CmdResult nul = new ProcessCommandRunner().run(nulArgv(3), Duration.ofSeconds(60));
        assertTrue(nul.stdout().contains("二进制"), "出现 NUL 就是二进制：" + tail(nul.stdout()));
    }

    /**
     * 板 v2.3（3B·B 层「进程不肯退」）：超时后先 {@code destroy()}（请它自己退），
     * 宽限内退了就不许再强杀。用假进程验调用顺序——真子进程在 Windows 上没有 SIGTERM 语义，验不出「先礼」。
     */
    @Test
    void aTimeoutAsksTheChildToStopBeforeForcing() throws Exception {
        FakeProcess fake = new FakeProcess(true);
        RuntimeProbe.CmdResult r = new ProcessCommandRunner(Duration.ofMillis(20)) {
            @Override
            protected Process startProcess(ProcessBuilder pb) {
                return fake;
            }
        }.run(List.of("x"), Duration.ofMillis(5));

        assertTrue(r.timedOut());
        assertTrue(fake.destroyed.get(), "到点要先请它自己退");
        assertFalse(fake.forced.get(), "它自己退了就不许强杀");
        assertEquals(20L, fake.waitTimeoutsMs.get(1).longValue(),
            "宽限那一等要真按传入的宽限等（旧假进程忽略 timeout，把宽限改成 0 也全绿）");
    }

    /** 宽限到了还不退：这时才强杀（30 秒的默认宽限在单测里缩到毫秒） */
    @Test
    void aChildThatIgnoresTheRequestIsForcedAfterTheGrace() throws Exception {
        FakeProcess fake = new FakeProcess(false);
        RuntimeProbe.CmdResult r = new ProcessCommandRunner(Duration.ofMillis(20)) {
            @Override
            protected Process startProcess(ProcessBuilder pb) {
                return fake;
            }
        }.run(List.of("x"), Duration.ofMillis(5));

        assertTrue(r.timedOut());
        assertTrue(fake.destroyed.get(), "先礼：请它自己退");
        assertTrue(fake.forced.get(), "宽限过了还不退，才强杀");
        assertEquals(20L, fake.waitTimeoutsMs.get(1).longValue(), "强杀前必须真的等满宽限");
    }

    /** 默认宽限就是 30 秒（板 v2.3）：不传构造参数时走这个值，不许悄悄变短 */
    @Test
    void theDefaultTerminateGraceIsThirtySeconds() throws Exception {
        FakeProcess fake = new FakeProcess(false);
        RuntimeProbe.CmdResult r = new ProcessCommandRunner() {
            @Override
            protected Process startProcess(ProcessBuilder pb) {
                return fake;
            }
        }.run(List.of("x"), Duration.ofMillis(1));

        assertTrue(r.timedOut());
        assertEquals(30_000L, fake.waitTimeoutsMs.get(1).longValue(),
            "默认宽限 30 秒（对齐 K8s）：改小了 4 小时任务的日志就来不及写完");
    }

    /** 假进程：第一次等＝超时没结束；第二次等＝宽限那一等（看不看它退）；之后都算结束 */
    private static final class FakeProcess extends Process {
        private final java.util.concurrent.atomic.AtomicInteger waits = new java.util.concurrent.atomic.AtomicInteger();
        private final boolean exitsOnTerminate;
        final AtomicBoolean destroyed = new AtomicBoolean();
        final AtomicBoolean forced = new AtomicBoolean();
        /** 每次 waitFor 传进来的 timeout（毫秒）：宽限时长必须能被断言，不许被假进程吞掉 */
        final java.util.List<Long> waitTimeoutsMs = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

        FakeProcess(boolean exitsOnTerminate) {
            this.exitsOnTerminate = exitsOnTerminate;
        }

        @Override
        public java.io.OutputStream getOutputStream() {
            return new java.io.ByteArrayOutputStream();
        }

        @Override
        public java.io.InputStream getInputStream() {
            return new java.io.ByteArrayInputStream(new byte[0]);
        }

        @Override
        public java.io.InputStream getErrorStream() {
            return new java.io.ByteArrayInputStream(new byte[0]);
        }

        @Override
        public int waitFor() {
            return 0;
        }

        @Override
        public boolean waitFor(long timeout, java.util.concurrent.TimeUnit unit) {
            waitTimeoutsMs.add(unit.toMillis(timeout));
            int n = waits.incrementAndGet();
            if (n == 1) {
                return false;
            }
            return n != 2 || exitsOnTerminate;
        }

        @Override
        public int exitValue() {
            return 0;
        }

        @Override
        public void destroy() {
            destroyed.set(true);
        }

        @Override
        public Process destroyForcibly() {
            forced.set(true);
            return this;
        }

        @Override
        public boolean isAlive() {
            return false;
        }
    }

    private static List<String> binArgv(int bytes) {
        return spewArgv(String.valueOf(bytes));
    }

    private static List<String> nulArgv(int bytes) {
        return spewArgv(String.valueOf(bytes), "nul");
    }

    private static List<String> spewArgv(String... args) {
        try {
            String exe = System.getProperty("os.name", "").toLowerCase().startsWith("win") ? "java.exe" : "java";
            String java = Path.of(System.getProperty("java.home"), "bin", exe).toString();
            String testClasses = Path.of(BinSpewMain.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
            List<String> argv = new java.util.ArrayList<>(List.of(java, "-cp", testClasses, BinSpewMain.class.getName()));
            argv.addAll(List.of(args));
            return argv;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String tail(String s) {
        return s.length() <= 60 ? s : "…" + s.substring(s.length() - 60);
    }
}

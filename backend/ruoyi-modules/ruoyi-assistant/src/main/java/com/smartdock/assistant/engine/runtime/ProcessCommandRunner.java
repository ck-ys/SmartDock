package com.smartdock.assistant.engine.runtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 真起进程的命令执行器（{@link RuntimeProbe.CommandRunner} 的生产实现）。
 *
 * <p>只给体检和「跑脚本」共用：argv 形式（不经 shell），标准输出 / 错误分开收，
 * 超时就 {@code destroyForcibly()}，输出各截前 8 KB 并在截了的时候明说（体检只需要第一行，
 * 脚本结果另有截断口径）。等子进程的线程被 {@link Thread#interrupt()} 打断时，子进程同样被杀、结果带「被打断」的标记。</p>
 */
public class ProcessCommandRunner implements RuntimeProbe.CommandRunner {

    private static final Logger log = LoggerFactory.getLogger(ProcessCommandRunner.class);
    private static final int CAPTURE_BYTES = 8192;
    /** 输出被截断时接在末尾的一句（第二轮多审 glm54 P2-3）。不说的话，模型以为脚本只有这么点输出——报错常在最后几行 */
    static final String TRUNCATED_MARK = "\n…（输出超过 " + CAPTURE_BYTES + " 个字符，后面的没带回，已截断）";

    @Override
    public RuntimeProbe.CmdResult run(List<String> argv, Duration timeout) {
        ProcessBuilder pb = new ProcessBuilder(new ArrayList<>(argv));
        pb.redirectErrorStream(false);
        Process p = null;
        try {
            p = startProcess(pb);
            StringBuilder out = new StringBuilder();
            StringBuilder err = new StringBuilder();
            AtomicBoolean outCut = new AtomicBoolean();
            AtomicBoolean errCut = new AtomicBoolean();
            Thread tOut = reader(p.getInputStream(), out, outCut);
            Thread tErr = reader(p.getErrorStream(), err, errCut);
            boolean finished = p.waitFor(Math.max(1, timeout.toMillis()), TimeUnit.MILLISECONDS);
            if (!finished) {
                p.destroyForcibly();
                p.waitFor(2, TimeUnit.SECONDS);
                join(tOut);
                join(tErr);
                return RuntimeProbe.CmdResult.of(false, out.toString(), err.toString(), true);
            }
            join(tOut);
            join(tErr);
            // 进程正常结束：真实退出码原样带回（W3b 附录 A.2 ①）——脚本以非 0 失败时，模型要分得清是怎么败的，
            // 不许压成 0 / 1。超时 / 被打断 / 起不来拿不到退出码，走下面几条路（exitCode=null）
            return RuntimeProbe.CmdResult.of(p.exitValue() == 0, out.toString(), err.toString(), false, p.exitValue());
        } catch (IOException e) {
            // 命令不存在 / 没有执行权限：归到「这一步没通过」，不往外抛
            log.debug("[runtime] 命令起不来 {}: {}", argv.isEmpty() ? "" : argv.get(0), e.getMessage());
            return RuntimeProbe.CmdResult.of(false, "", e.getMessage(), false);
        } catch (InterruptedException e) {
            // 等子进程跑完的线程被打断了（Thread.interrupt()，比如进程正在关停；用户点「停止」不会走到这里，
            // 见 RuntimeProbe.CmdResult 的注释）。修之前这里只回一句「执行被中断」，子进程留在机器上
            // 跑完为止——是 docker 客户端的话，它拉起来的小房间也跟着留着（第三轮多审 B3）。
            // 子进程必须跟着被杀，结果里带上「被打断」的标记，调用方据此去拆小房间
            Thread.interrupted();
            if (p != null) {
                p.destroyForcibly();
                try {
                    p.waitFor(2, TimeUnit.SECONDS);
                } catch (InterruptedException again) {
                    // 等它退出的这会儿线程又被中断了一次：进程已经在被杀，不等了
                }
            }
            Thread.currentThread().interrupt();
            return RuntimeProbe.CmdResult.waitInterrupted();
        }
    }

    /** 真正起进程的那一句。单独成方法：单测要换掉它，好抓住「刚才起的那个子进程」验它有没有被杀 */
    protected Process startProcess(ProcessBuilder pb) throws IOException {
        return pb.start();
    }

    /**
     * 一路输出读到底（不读完，子进程会卡在写管道上），只留前 {@link #CAPTURE_BYTES} 个字符。
     * 真截掉了就在末尾接一句 {@link #TRUNCATED_MARK}：原来截了不说，而 {@code RuntimeExecTool} 那句
     * 「输出太长，已截断」要到 16 KB 才触发——这个执行器永远给不出超过 8192 的输出，那句在生产上走不到。
     */
    private static Thread reader(java.io.InputStream in, StringBuilder sink,
                                 AtomicBoolean truncated) {
        Thread t = new Thread(() -> {
            boolean cut = false;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                char[] buf = new char[1024];
                int n;
                while ((n = r.read(buf)) > 0) {
                    if (cut) {
                        continue;
                    }
                    int room = CAPTURE_BYTES - sink.length();
                    if (n > room) {
                        // 这一片放不下 = 后面还有内容。正好放满的不算截断（下一轮读到的是文件结束）
                        cut = true;
                        if (room > 0) {
                            synchronized (sink) {
                                sink.append(buf, 0, room);
                            }
                        }
                    } else {
                        synchronized (sink) {
                            sink.append(buf, 0, n);
                        }
                    }
                }
            } catch (IOException ignored) {
                // 进程被强杀时读流会断：结果已够判定（那一路带 timedOut 标记），不记错误
                cut = false;
            }
            if (cut) {
                truncated.set(true);
                synchronized (sink) {
                    sink.append(TRUNCATED_MARK);
                }
            }
        }, "runtime-cmd-reader");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void join(Thread t) {
        try {
            t.join(500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

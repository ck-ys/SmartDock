package com.smartdock.assistant.engine.runtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.stream.Stream;

/**
 * 跑脚本的写盘看门狗（运行环境与工具链板裁定 4，W3b 附录 A.2 ④，2026-12-08）。
 *
 * <p>病根：小房间的 {@code /work} 没有配额，一次跑飞的脚本最长 4 小时（14400 秒；2026-12-09 前是 600 秒）能把和数据库同盘的空闲空间写满——
 * Docker 只限内存 / CPU / 进程数，不限写盘。这里一趟脚本配一根守护线程，每 1 秒量一次房间里
 * 「普通文件」的大小之和（符号链接不跟、不计），比刚拷进去时（构造那一刻＝拷完会话文件、脚本还没跑）
 * 多出 {@code limitBytes} 以上就算超：只触发一次 {@code onExceed}（两条路线各自强拆——本地
 * {@code docker rm -f 容器名}，沙箱路线请服务端杀），线程自己收工。</p>
 *
 * <p>{@link #measureFinal()} 是「收尾再量一次」：脚本在两次采样之间写爆又自己退出了，靠它兜住。
 * {@link #close()} 停线程（最多等 1 秒）、不抛，停了以后不再量、不再回调。</p>
 *
 * <p><b>量的中途有文件被删了不算异常</b>：脚本边写边删时，「列目录」和「读这一项的属性」之间总有空档，
 * 空档里被删的那一项读不到——只跳过它，别的照量。一项读不到就整轮放弃的话，写得越欢、删得越勤的脚本越量不到
 *（主审审 W3b，2026-12-08）。</p>
 *
 * <p><b>为什么类是 public 而规格写「包内可见」</b>：要用它的两个调用方（跑脚本工具的本地路线与沙箱路线）
 * 都在 {@code engine.tools} 包里，包内可见够不着；构造与读口公开、别的字段全收在锁里，暴露面就这一个类。</p>
 */
public final class ScriptDiskWatchdog implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ScriptDiskWatchdog.class);

    /** 多久量一次 */
    private static final long SAMPLE_INTERVAL_MILLIS = 1000L;
    /** close() 最多等采样线程多久 */
    private static final long CLOSE_WAIT_MILLIS = 1000L;
    /** 轮询「要不要停」的小睡：close() 不用干等满一个采样间隔 */
    private static final long STOP_POLL_MILLIS = 50L;

    private final Path room;
    /** 基线（字节）：构造那一刻房间里的量＝刚拷进去的会话文件；超不限量，只看「多出来的」 */
    private final long baselineBytes;
    /** 上限（字节）；≤0 ＝ 不启用（调用方传上来的都是换算过的，这里兜一层防手滑） */
    private final long limitBytes;
    private final Runnable onExceed;
    /** 读一项的属性；生产＝真的读，单测摆「列完目录、读属性之前这一项被删了」的瞬间 */
    private final AttrReader reader;
    private final Thread sampler;

    private final Object lock = new Object();
    /** 下面四个都由 lock 保护：采样线程写、主线程读 */
    private boolean exceeded;
    private boolean fired;
    private boolean closed;
    private long peakBytes;

    /** 读一项的属性（不跟软链）。包内可见是为了让单测能摆出「读到一半这一项没了」的瞬间 */
    interface AttrReader {
        BasicFileAttributes read(Path p) throws IOException;
    }

    static BasicFileAttributes readAttrs(Path p) throws IOException {
        return Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    /**
     * @param room       跑脚本的小房间（本机可见的目录；沙箱路线是后端这边的房间，沙箱那边挂的就是它）
     * @param limitBytes 上限（字节）；量的是「比基线多出来的」
     * @param onExceed   超限时的强拆动作；只调一次
     */
    public ScriptDiskWatchdog(Path room, long limitBytes, Runnable onExceed) {
        this(room, limitBytes, onExceed, ScriptDiskWatchdog::readAttrs);
    }

    ScriptDiskWatchdog(Path room, long limitBytes, Runnable onExceed, AttrReader reader) {
        this.room = room;
        this.limitBytes = limitBytes;
        this.onExceed = onExceed;
        this.reader = reader;
        long measured = measure();
        // 房间此刻一定在（刚建好）；量不到（-1）按 0 起算，宁可贵一点也不把基线算负
        this.baselineBytes = Math.max(0, measured);
        this.sampler = new Thread(this::sampleLoop, "script-disk-watchdog");
        this.sampler.setDaemon(true);
        this.sampler.start();
    }

    /** 超限了没有（触发过一次就一直是真） */
    public boolean exceeded() {
        synchronized (lock) {
            return exceeded;
        }
    }

    /** 到目前为止量到的最大「比基线多出来的」量（字节） */
    public long peakBytes() {
        synchronized (lock) {
            return peakBytes;
        }
    }

    /** 构造时定下的上限（字节）：运行中的看门狗不随之后的配置保存变化 */
    public long limitBytes() {
        return limitBytes;
    }

    /** 收尾再量一次：脚本在两次采样之间写爆又自己退出了，靠它兜住；close() 之后是空操作 */
    public void measureFinal() {
        sample();
    }

    /** 停线程（最多等 1 秒）、不抛；停了以后不再量、不再回调 */
    @Override
    public void close() {
        synchronized (lock) {
            closed = true;
        }
        try {
            sampler.join(CLOSE_WAIT_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------
    // 采样线程
    // ------------------------------------------------------------------

    private void sampleLoop() {
        while (!waitOneInterval()) {
            sample();
            if (exceeded()) {
                return;   // 只触发一次：拆完收工
            }
        }
    }

    /** 睡一个采样间隔；期间每 50ms 看一眼要不要停。要停＝true */
    private boolean waitOneInterval() {
        long deadline = System.currentTimeMillis() + SAMPLE_INTERVAL_MILLIS;
        while (System.currentTimeMillis() < deadline) {
            if (stopRequested()) {
                return true;
            }
            try {
                Thread.sleep(STOP_POLL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return true;
            }
        }
        return stopRequested();
    }

    private boolean stopRequested() {
        synchronized (lock) {
            return closed;
        }
    }

    /**
     * 量一次；超了就记峰值、置标记，然后在<b>锁外</b>调一次 onExceed——强拆可能要等几秒，
     * 不能堵住主线程读 {@link #exceeded()}。
     */
    private void sample() {
        long sum = measure();
        if (sum < 0) {
            return;   // 房间被删 / 读不到：安静跳过这一轮，不抛
        }
        Runnable job = null;
        synchronized (lock) {
            if (closed || fired) {
                return;
            }
            long delta = sum - baselineBytes;
            if (delta > peakBytes) {
                peakBytes = delta;
            }
            if (limitBytes > 0 && delta >= limitBytes) {
                exceeded = true;
                fired = true;
                job = onExceed;
            }
        }
        if (job != null) {
            try {
                job.run();
            } catch (RuntimeException e) {
                // 强拆失败也不能把采样线程带崩（本地 rm -f 失败还有 --rm 和巡检兜底）；标记已置，不会触发第二次
                log.debug("[runtime] 写盘看门狗的强拆没成功（标记已置，不影响结论）: {}", e.toString());
            }
        }
    }

    /**
     * 量一次：房间里普通文件的大小之和（不跟符号链接、符号链接不计）；房间本身没了（收尾删了）＝ -1。
     *
     * <p>自己一层层列目录，不甩给 {@code Files.walk}（主审审 W3b，2026-12-08）：「列目录」和「读这一项的属性」之间有空档，
     * 边写边删的脚本会让空档里那一项读不到。以前一项读不到就整轮放弃（回 -1）——写得越欢、删得越勤的脚本越量不到，
     * 写盘上限这道闸等于能被绕过去。现在那一项跳过、别的照量。</p>
     */
    private long measure() {
        if (!Files.isDirectory(room)) {
            return -1;
        }
        long sum = 0;
        Deque<Path> pending = new ArrayDeque<>();
        pending.push(room);
        while (!pending.isEmpty()) {
            List<Path> children;
            try (Stream<Path> list = Files.list(pending.pop())) {
                children = list.toList();
            } catch (IOException | UncheckedIOException e) {
                continue;   // 这个目录在列之前被删了：跳过它
            }
            for (Path p : children) {
                BasicFileAttributes attrs;
                try {
                    attrs = reader.read(p);
                } catch (IOException e) {
                    continue;   // 这一项在列目录和读属性之间被删了 / 换名了：跳过它
                }
                // 属性是不跟链接读的：软链既不是目录也不是普通文件，走到不了下面两个分支
                if (attrs.isDirectory()) {
                    pending.push(p);
                } else if (attrs.isRegularFile()) {
                    sum += attrs.size();
                }
            }
        }
        return sum;
    }
}

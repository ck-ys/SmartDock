package com.smartdock.assistant.engine.runtime;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 跑脚本的写盘看门狗（W3b 附录 A.3 ④，2026-12-08）。
 *
 * <p>不起任何进程：真临时目录 ＋ 稀疏文件（{@code setLength} 只占「大小」不占盘，几 MB 的「写爆」瞬间造好）。
 * 看门狗的采样线程每 1 秒量一次，断言用的等待上限都给了 15 秒，慢机器也够。</p>
 */
@Tag("local")
class ScriptDiskWatchdogTest {

    private static final long MB = 1024L * 1024;
    /** 等采样线程抓到（或确认抓不到）的上限：采样间隔是 1 秒，15 秒足够慢机器跑几轮 */
    private static final long WAIT_MILLIS = 15_000;

    @TempDir
    Path tmp;

    private Path room(String name) throws IOException {
        return Files.createDirectories(tmp.resolve(name));
    }

    /** 稀疏文件：只占「大小」不占盘——测试里造几 MB 的「写爆」就是这么干的 */
    private static void sparse(Path file, long bytes) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(file.toFile(), "rw")) {
            f.setLength(bytes);
        }
    }

    /** 等到条件成立或超时；回「等到没有」 */
    private static boolean waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long until = System.currentTimeMillis() + WAIT_MILLIS;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < until) {
            Thread.sleep(50);
        }
        return condition.getAsBoolean();
    }

    /** ① 涨过上限：exceeded 变真、onExceed 恰好一次、峰值 ≥ 上限 */
    @Test
    void growingPastTheLimitTriggersExactlyOnce() throws Exception {
        Path room = room("exec-a");
        Files.writeString(room.resolve("in.txt"), "x");
        List<Integer> fired = new CopyOnWriteArrayList<>();
        try (ScriptDiskWatchdog w = new ScriptDiskWatchdog(room, 2 * MB, () -> fired.add(1))) {
            sparse(room.resolve("big.bin"), 3 * MB);
            assertTrue(waitFor(w::exceeded), "涨过上限要触发");
            assertTrue(w.peakBytes() >= 2 * MB, "峰值要 ≥ 上限：" + w.peakBytes());
            Thread.sleep(1500);
            assertEquals(1, fired.size(), "只触发一次：" + fired);
        }
        assertEquals(1, fired.size(), "close 之后也不许再多触发一次：" + fired);
    }

    /** ② 没过上限：不触发 */
    @Test
    void stayingUnderTheLimitDoesNotTrigger() throws Exception {
        Path room = room("exec-b");
        Files.writeString(room.resolve("in.txt"), "x");
        List<Integer> fired = new CopyOnWriteArrayList<>();
        try (ScriptDiskWatchdog w = new ScriptDiskWatchdog(room, 10 * MB, () -> fired.add(1))) {
            sparse(room.resolve("small.bin"), MB);
            Thread.sleep(2500);   // 至少量过两轮
            assertFalse(w.exceeded(), "没过上限不许触发");
            assertEquals(0, fired.size());
        }
    }

    /** ③ 指向房间外大文件的软链不计、不跟（建不了软链的机器跳过） */
    @Test
    void aSymlinkToABigFileOutsideTheRoomDoesNotCount() throws Exception {
        Path room = room("exec-c");
        Files.writeString(room.resolve("in.txt"), "x");
        Path outside = tmp.resolve("outside.bin");
        sparse(outside, 8 * MB);
        try {
            Files.createSymbolicLink(room.resolve("link.bin"), outside);
        } catch (FileSystemException | UnsupportedOperationException e) {
            Assumptions.abort("这台机器建不了符号链接，这条要到 Linux 上跑：" + e.getClass().getSimpleName());
        }
        List<Integer> fired = new CopyOnWriteArrayList<>();
        try (ScriptDiskWatchdog w = new ScriptDiskWatchdog(room, 2 * MB, () -> fired.add(1))) {
            Thread.sleep(2500);
            assertFalse(w.exceeded(), "软链指的大文件不许算进房间（峰值才 " + w.peakBytes() + "）");
            assertEquals(0, fired.size());
        }
    }

    /** ④ 房间中途被删：安静，不抛 */
    @Test
    void aDeletedRoomDoesNotThrow() throws Exception {
        Path room = room("exec-d");
        Files.writeString(room.resolve("in.txt"), "x");
        List<Integer> fired = new CopyOnWriteArrayList<>();
        ScriptDiskWatchdog w = new ScriptDiskWatchdog(room, MB, () -> fired.add(1));
        try {
            Thread.sleep(300);
            deleteTree(room);
            Thread.sleep(2000);
            assertEquals(0, fired.size(), "房间没了不该触发强拆：" + fired);
            w.measureFinal();   // 收尾那一下也不许抛
        } finally {
            w.close();
        }
    }

    /**
     * ⑤ 基线：拷进去的算基线，只看「多出来的」。拷进去的本身就比上限大（会话文件多的时候就是这样），
     * 也不该触发——量的从来不是「房间总量」（主审审 W3b 2026-12-08：原来这条摆的数太小，把基线去掉它也照样过）
     */
    @Test
    void onlyTheGrowthAboveTheCopiedInBaselineCounts() throws Exception {
        Path room = room("exec-e");
        sparse(room.resolve("copied-in.bin"), 3 * MB);   // 刚拷进去的 3 MB，已经比上限（2 MB）大
        List<Integer> fired = new CopyOnWriteArrayList<>();
        try (ScriptDiskWatchdog w = new ScriptDiskWatchdog(room, 2 * MB, () -> fired.add(1))) {
            Thread.sleep(2500);   // 至少量过两轮：房间总量比上限大，可那不是脚本写的
            assertFalse(w.exceeded(), "拷进去的不算写：房间总量比上限大也不该触发");
            assertEquals(0, fired.size());
            sparse(room.resolve("out.bin"), 2 * MB);    // 脚本多写了 2 MB：比基线多 2 MB——到了上限
            assertTrue(waitFor(w::exceeded), "多出来的量到了上限要触发");
        }
        assertEquals(1, fired.size());
    }

    /** 读属性的中途「被删了」的那一项：真机器上是脚本正好在列完目录、读属性之前删了它 */
    private static ScriptDiskWatchdog.AttrReader vanishOne(Path gone) {
        return p -> {
            if (gone.getFileName().equals(p.getFileName())) {
                throw new NoSuchFileException(p.toString());
            }
            return ScriptDiskWatchdog.readAttrs(p);
        };
    }

    /** ⑦ 边写边删：量的中途有一项读不到了——只跳过那一项，别的照量、照样触发（以前一项读不到就整轮放弃） */
    @Test
    void anEntryDeletedMidMeasureIsSkippedNotTheWholeSample() throws Exception {
        Path room = room("exec-g");
        Files.writeString(room.resolve("gone.txt"), "x");
        List<Integer> fired = new CopyOnWriteArrayList<>();
        ScriptDiskWatchdog w = new ScriptDiskWatchdog(room, 2 * MB, () -> fired.add(1), vanishOne(room.resolve("gone.txt")));
        try {
            sparse(room.resolve("out.bin"), 3 * MB);   // 脚本写出来的大文件
            w.measureFinal();
            assertTrue(w.exceeded(), "跳过被删的那一项之后，写出来的 3 MB 仍要被量到（上限 2 MB）");
            assertEquals(1, fired.size());
        } finally {
            w.close();
        }
    }

    /** ⑧ 子目录在量的中途整个没了（列它的内容会失败）：跳过它，房间根下的其他文件照量 */
    @Test
    void aSubdirectoryDeletedMidMeasureIsSkipped() throws Exception {
        Path room = room("exec-h");
        Path sub = Files.createDirectories(room.resolve("sub"));
        Files.writeString(sub.resolve("gone.txt"), "x");
        // 第一次读这个目录的属性是构造那会儿量基线；第二次（收尾那一量）读完就把它删掉——接下来列它的内容会失败
        AtomicInteger reads = new AtomicInteger();
        ScriptDiskWatchdog.AttrReader reader = p -> {
            BasicFileAttributes attrs = ScriptDiskWatchdog.readAttrs(p);
            if (p.equals(sub) && reads.incrementAndGet() == 2) {
                deleteTree(sub);
            }
            return attrs;
        };
        List<Integer> fired = new CopyOnWriteArrayList<>();
        ScriptDiskWatchdog w = new ScriptDiskWatchdog(room, 2 * MB, () -> fired.add(1), reader);
        try {
            sparse(room.resolve("out.bin"), 3 * MB);
            w.measureFinal();
            assertTrue(w.exceeded(), "子目录没了，房间根下的大文件照样要被量到：" + w.peakBytes());
            assertEquals(1, fired.size());
        } finally {
            w.close();
        }
    }

    /** ⑥ close() 之后不再回调、不再触发 */
    @Test
    void afterCloseThereAreNoMoreCallbacks() throws Exception {
        Path room = room("exec-f");
        Files.writeString(room.resolve("in.txt"), "x");
        List<Integer> fired = new CopyOnWriteArrayList<>();
        ScriptDiskWatchdog w = new ScriptDiskWatchdog(room, MB, () -> fired.add(1));
        w.close();
        sparse(room.resolve("big.bin"), 8 * MB);
        w.measureFinal();
        Thread.sleep(300);
        assertEquals(0, fired.size(), "close 之后不许再回调：" + fired);
        assertFalse(w.exceeded(), "close 之后不许再触发");
    }

    private static void deleteTree(Path root) throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 测试清理
                }
            });
        }
    }
}

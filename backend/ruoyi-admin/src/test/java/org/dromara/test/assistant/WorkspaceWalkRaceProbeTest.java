package org.dromara.test.assistant;

import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件落地二轮多审（2026-12-05）第 1 席 S1-4：清理任务删「同一个账号的另一个会话」的时候，
 * 正在写的会话不许跟着失败。
 *
 * <p>为什么会撞上：每次写入前要把这个账号的全部文件走一遍算配额（{@code WorkspaceStore.usageNow}），
 * 清理任务删别的会话只拿「那一个会话」的锁，两边互不排斥——算配额的那一遍正好翻到被删的目录，
 * Windows 回的是「拒绝访问」而不是「不存在」，原来的遍历把它当「盘上读不出来」抛出去，写入 500。</p>
 *
 * <p>这条是压力探针（不是确定性用例）：一个线程不停地建 / 删同账号下的另一个会话文件夹，
 * 主线程连续写几百次，任何一次写入失败都算红。修之前在本机（Windows / NTFS）第 2 次写入就撞上；
 * 别的文件系统上可能一次都撞不到——撞不到时这条是「绿但没测到」，结论档位按③（源码追踪）记。
 * 写入次数压到几百次是为了把它留在常规门禁里（每次写入都要走一遍目录树，写多了这条要跑好几分钟）。</p>
 *
 * @Tag("local")：只碰临时目录，不依赖 Spring 与数据库；不监听任何端口。
 */
@Tag("local")
class WorkspaceWalkRaceProbeTest {

    /** 建删线程每轮铺多少个子目录（每个里面一个文件）；越多越容易撞上，也越慢 */
    private static final int CHURN_DIRS = 10;
    /** 主线程连续写多少次 */
    private static final int WRITES = 400;

    @Test
    void deletingAnotherSessionOfTheSameUserMustNotFailAWrite(@TempDir Path base) throws Exception {
        WorkspaceStore writer = new WorkspaceStore(base, "000000", 7L, "th-probe-writer");
        writer.write("a.md", "x\n");
        AtomicReference<String> failure = new AtomicReference<>();
        AtomicBoolean running = new AtomicBoolean(true);
        CountDownLatch stopped = new CountDownLatch(1);
        Path churnDir = base.resolve("s").resolve("000000").resolve("7").resolve("th-probe-churn");
        Thread churn = new Thread(() -> {
            try {
                while (running.get()) {
                    try {
                        for (int i = 0; i < CHURN_DIRS; i++) {
                            Path d = churnDir.resolve("d" + i);
                            Files.createDirectories(d);
                            Files.writeString(d.resolve("f.txt"), "y\n");
                        }
                        deleteRecursively(churnDir);
                    } catch (IOException ignored) {
                        // 这一轮建 / 删到一半被对方撞了：接着来下一轮
                    }
                }
            } finally {
                stopped.countDown();
            }
        }, "workspace-walk-churn");
        churn.setDaemon(true);
        churn.start();
        try {
            for (int i = 0; i < WRITES && failure.get() == null; i++) {
                try {
                    writer.write("a.md", "v" + i + "\n");
                } catch (WorkspaceFileException e) {
                    failure.set("第 " + i + " 次写入失败: " + e.status() + " " + e.getMessage());
                }
            }
        } finally {
            running.set(false);
            assertTrue(stopped.await(30, TimeUnit.SECONDS), "建 / 删的那个线程要能停下来");
            churn.join(5000);
        }

        assertNull(failure.get(), "别的会话被清理不该让这个会话的写入失败（多审二轮第 1 席 S1-4）");
    }

    private static void deleteRecursively(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}

package org.dromara.test.assistant;

import com.smartdock.assistant.engine.core.AssistantRuntimeLimits;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.engine.tools.WorkspaceReadTools;
import com.smartdock.assistant.engine.tools.WorkspaceWriteTools;
import com.smartdock.assistant.engine.workspace.WorkspaceJanitor;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.engine.workspace.WorkspaceUsage;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 写文件拍板板（2026-12-04）STEP 1 的清理与占用用例。
 *
 * <p>守四件事——①「30 天没访问」的会话文件夹被删，连带它的留底目录；②30 天内的不动；
 * ③「访问」看的是文件夹里最新的那个修改时间（文件夹本身很旧、里面有新文件 = 还在用）；
 * ④占用统计给管理页「当前占用」那一行用（总字节数 / 会话文件夹数 / 最早一个的时间）。</p>
 *
 * <p>纯函数单测（@Tag("local")）：只碰临时目录，不依赖 Spring 与数据库。</p>
 */
@Tag("local")
class WorkspaceJanitorTest {

    private static final String TENANT = "000000";
    private static final Long USER = 1L;

    /** 造一个会话：一个会话文件 + 一份留底，然后把整棵树的修改时间拨到 ageAgo */
    private static void seedSession(Path base, String thread, String body, Duration ageAgo) throws Exception {
        WorkspaceStore store = new WorkspaceStore(base, TENANT, USER, thread);
        store.write("a.md", body + "-old\n");
        store.write("a.md", body + "\n");
        ageTree(store.sessionDir(), ageAgo);
        ageTree(store.backupDir(), ageAgo);
    }

    private static void ageTree(Path root, Duration ageAgo) throws Exception {
        FileTime t = FileTime.from(Instant.now().minus(ageAgo));
        // 先拨文件再拨目录（改文件会刷新所在目录的修改时间，反过来会被覆盖）
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.comparingInt(Path::getNameCount).reversed()).toList()) {
                Files.setLastModifiedTime(p, t);
            }
        }
        Files.setLastModifiedTime(root, t);
    }

    @Test
    void deletesSessionFoldersIdleOver30DaysTogetherWithTheirBackups(@TempDir Path base) throws Exception {
        // 板 STEP 1 验收原话：造一个「31 天前」的目录，手动触发清理，目录消失、30 天内的不动
        seedSession(base, "th-idle", "idle", Duration.ofDays(31));
        seedSession(base, "th-active", "active", Duration.ofDays(29));

        int deleted = new WorkspaceJanitor(base).sweepExpired(100);

        assertEquals(1, deleted, "只删了那一个 31 天没访问的会话");
        assertFalse(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, "th-idle")), "31 天前的会话文件夹消失");
        assertFalse(Files.exists(WorkspacePaths.backupDir(base, TENANT, USER, "th-idle")), "它的留底目录一起删");
        assertTrue(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, "th-active")), "30 天内的会话不动");
        assertTrue(Files.exists(WorkspacePaths.backupDir(base, TENANT, USER, "th-active")), "30 天内的留底不动");
        assertEquals("active\n", Files.readString(
            WorkspacePaths.sessionDir(base, TENANT, USER, "th-active").resolve("a.md"), StandardCharsets.UTF_8));
    }

    @Test
    void exactly30DaysIsStillKept(@TempDir Path base) throws Exception {
        seedSession(base, "th-edge", "edge", Duration.ofDays(30).minus(Duration.ofMinutes(5)));

        int deleted = new WorkspaceJanitor(base).sweepExpired(100);

        assertEquals(0, deleted, "刚满 30 天（差 5 分钟）的还在保留期内");
        assertTrue(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, "th-edge")));
    }

    @Test
    void aRecentlyTouchedFileKeepsAnOldFolderAlive(@TempDir Path base) throws Exception {
        // 会话文件夹本身 40 天没动，但里面有个驱逐归档 5 天前刚写 → 还算在用
        seedSession(base, "th-mixed", "mixed", Duration.ofDays(40));
        Path fresh = WorkspacePaths.sessionDir(base, TENANT, USER, "th-mixed").resolve("large_tool_results/x.json");
        Files.createDirectories(fresh.getParent());
        Files.writeString(fresh, "{}");
        Files.setLastModifiedTime(fresh, FileTime.from(Instant.now().minus(Duration.ofDays(5))));
        Files.setLastModifiedTime(fresh.getParent(),
            FileTime.from(Instant.now().minus(Duration.ofDays(40))));
        Files.setLastModifiedTime(WorkspacePaths.sessionDir(base, TENANT, USER, "th-mixed"),
            FileTime.from(Instant.now().minus(Duration.ofDays(40))));

        int deleted = new WorkspaceJanitor(base).sweepExpired(100);

        assertEquals(0, deleted, "文件夹里有 5 天前的文件 = 还在访问，不删");
        assertTrue(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, "th-mixed")));
    }

    @Test
    void sweepWorksInBatchesAndNeverRemovesTheWorkspaceRoot(@TempDir Path base) throws Exception {
        for (int i = 0; i < 5; i++) {
            seedSession(base, "th-old-" + i, "old" + i, Duration.ofDays(40));
        }

        WorkspaceJanitor janitor = new WorkspaceJanitor(base);
        int first = janitor.sweepExpired(2);
        assertEquals(2, first, "一批最多删 batch 个");
        int second = janitor.sweepExpired(2);
        assertEquals(2, second, "下一批接着删");
        int third = janitor.sweepExpired(2);
        assertEquals(1, third, "最后一批不足 batch 个，循环在这里停");
        int fourth = janitor.sweepExpired(2);
        assertEquals(0, fourth, "没有到期的了");
        assertTrue(Files.exists(base.resolve(WorkspacePaths.SESSION_DIR)), "工作区根目录本身不删");
    }

    @Test
    void usageReportsBytesSessionCountAndOldest(@TempDir Path base) throws Exception {
        WorkspaceStore a = new WorkspaceStore(base, TENANT, USER, "th-a");
        a.write("a.md", "12345\n");            // 6 字节
        a.write("a.md", "1234567\n");          // 当前 8 字节（7 个数字 + 换行）＋ 留底 6 字节
        WorkspaceStore b = new WorkspaceStore(base, TENANT, USER, "th-b");
        b.write("b.csv", "x,y\n");             // 4 字节
        // 会话 a 整棵树 3 天没动；会话 b 刚写过
        ageTree(a.sessionDir(), Duration.ofDays(3));
        ageTree(a.backupDir(), Duration.ofDays(3));

        WorkspaceUsage usage = new WorkspaceJanitor(base).usage();

        assertEquals(8 + 6 + 4, usage.totalBytes(), "会话文件 + 留底都算占用（当前 8 ＋ 留底 6 ＋ 另一个会话 4）");
        assertEquals(2, usage.sessionDirs(), "两个会话文件夹");
        long oldestAgeDays = Duration.between(Instant.ofEpochMilli(usage.oldestMillis()), Instant.now()).toDays();
        assertEquals(3, oldestAgeDays, "最久没访问的会话文件夹是 3 天前的那个");
    }

    @Test
    void usageOnAnEmptyWorkspaceIsAllZero(@TempDir Path base) {
        WorkspaceUsage usage = new WorkspaceJanitor(base).usage();

        assertEquals(0, usage.totalBytes());
        assertEquals(0, usage.sessionDirs());
        assertEquals(0, usage.oldestMillis());
    }

    // ---------------------------------------------------------------- 多审回修（2026-12-04，第 1 席）

    @Test
    void agentSideReadsCountAsAccess(@TempDir Path base) throws Exception {
        // 多审第 1 席 S1-01 / 第 2 席 S2-05：用户 30 天里一直让助手读这个文件、没点过文件栏，
        // 不能被当成「没访问」把文件和留底一起清掉
        seedSession(base, "th-agent-read", "agent", Duration.ofDays(31));

        String read = new WorkspaceReadTools(new WorkspaceStore(base, TENANT, USER, "th-agent-read"))
            .readFile("a.md", null, null);
        assertTrue(read.contains("agent"), "助手确实读到了内容: " + read);

        assertEquals(0, new WorkspaceJanitor(base).sweepExpired(100), "助手一直在读的会话不能清");
        Path session = WorkspacePaths.sessionDir(base, TENANT, USER, "th-agent-read");
        assertTrue(Files.exists(session.resolve("a.md")), "文件还在");
        assertTrue(Files.exists(WorkspacePaths.backupDir(base, TENANT, USER, "th-agent-read")), "留底也还在");
    }

    @Test
    void agentSideListingCountsAsAccess(@TempDir Path base) throws Exception {
        // 同上，走 list_files
        seedSession(base, "th-agent-list", "listed", Duration.ofDays(31));
        WorkspaceWriteTools tools = new WorkspaceWriteTools(
            new ToolIdentity(USER, TENANT, ToolIdentity.LEVEL_MEMBER, null),
            new WorkspaceStore(base, TENANT, USER, "th-agent-list"));

        String out = tools.listFiles();

        assertTrue(out.contains("a.md"), "助手确实列到了文件: " + out);
        assertEquals(0, new WorkspaceJanitor(base).sweepExpired(100), "助手一直在列的会话不能清");
        assertTrue(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, "th-agent-list").resolve("a.md")));
    }

    @Test
    void aCleanupThatFailsHalfwayStaysExpiredAndIsFinishedNextDay(@TempDir Path base) throws Exception {
        // 多审第 1 席 S1-09：删到一半失败（一个文件被别的程序占着删不掉）→ 会话文件夹的修改时间已经被
        // 删掉的那些项刷成「现在」，次日不再算过期，半删状态要再等 30 天
        seedSession(base, "th-stuck", "stuck", Duration.ofDays(31));
        Path session = WorkspacePaths.sessionDir(base, TENANT, USER, "th-stuck");
        Path backup = WorkspacePaths.backupDir(base, TENANT, USER, "th-stuck");
        Files.writeString(session.resolve("b.md"), "also old\n");
        ageTree(session, Duration.ofDays(31));
        Path undeletable = session.resolve("a.md");    // 这次删不掉的是它；b.md 会先被删掉（目录修改时间被刷新）
        WorkspaceJanitor failing = new WorkspaceJanitor(base) {
            @Override
            protected void deleteEntry(Path entry) throws IOException {
                if (entry.equals(undeletable)) {
                    throw new IOException("simulated: file held open");
                }
                super.deleteEntry(entry);
            }
        };

        assertEquals(0, failing.sweepExpired(100), "没清干净不算清掉");
        assertTrue(Files.exists(session), "会话文件夹还在（删了一半）");
        assertFalse(Files.exists(session.resolve("b.md")), "前提成立：b.md 已经被删了");

        // 次日：换回正常的清理器，必须能接着清完
        assertEquals(1, new WorkspaceJanitor(base).sweepExpired(100), "半删的会话次日仍算过期，接着清完");
        assertFalse(Files.exists(session), "会话文件夹清掉了");
        assertFalse(Files.exists(backup), "留底目录一起清掉");
    }

    @Test
    void aLeftoverBackupFolderWithoutItsSessionIsCleanedUpToo(@TempDir Path base) throws Exception {
        // 多审第 1 席 S1-09（另一半）：会话目录删完了、留底目录没删成 → 留底目录成了孤儿，
        // 清理只从 s/ 数会话，这个孤儿永远不会再被看到
        seedSession(base, "th-orphan", "orphan", Duration.ofDays(31));
        Path session = WorkspacePaths.sessionDir(base, TENANT, USER, "th-orphan");
        Path backup = WorkspacePaths.backupDir(base, TENANT, USER, "th-orphan");
        deleteRecursively(session);

        int deleted = new WorkspaceJanitor(base).sweepExpired(100);

        assertEquals(1, deleted, "孤儿留底目录算清掉一个会话");
        assertFalse(Files.exists(backup), "孤儿留底目录被清掉");
    }

    @Test
    void aFreshBackupFolderIsNotMistakenForAnExpiredSession(@TempDir Path base) throws Exception {
        // 对照：上一条不是「见留底就删」—— 3 天前的孤儿留底（比如刚被恢复过）不许动
        seedSession(base, "th-fresh-orphan", "fresh", Duration.ofDays(3));
        Path session = WorkspacePaths.sessionDir(base, TENANT, USER, "th-fresh-orphan");
        Path backup = WorkspacePaths.backupDir(base, TENANT, USER, "th-fresh-orphan");
        deleteRecursively(session);

        assertEquals(0, new WorkspaceJanitor(base).sweepExpired(100), "保留期内的孤儿留底不动");
        assertTrue(Files.exists(backup));
    }

    @Test
    void cleanupWaitsForAWriterOnTheSameSession(@TempDir Path base) throws Exception {
        // 多审第 1 席 S1-04：清理和写入取同一把会话锁，不会删到一半撞上正在进行的写入
        cleanupWaitsForAWriter(base, "th-busy");
    }

    @Test
    void cleanupWaitsForAWriterEvenWhenTheThreadIdHadToBeRewrittenForTheDisk(@TempDir Path base) throws Exception {
        // 第二轮多审 glm54 P2-7：会话号里有 . 这类字符时，盘上目录名是改写过的（a.b → a~00002eb）。
        // 写入方拿原始会话号算锁、清理器拿的是目录名——目录名再「净化」一遍会变样（~ 自己也被编），
        // 两边算到两把不同的锁，清理就不等正在写的人了
        assertEquals("a~00002eb", WorkspacePaths.safeSegment("a.b"), "前提：这个会话号在盘上确实被改写了");
        cleanupWaitsForAWriter(base, "a.b");
    }

    private static void cleanupWaitsForAWriter(Path base, String thread) throws Exception {
        seedSession(base, thread, "busy", Duration.ofDays(31));
        Path session = WorkspacePaths.sessionDir(base, TENANT, USER, thread);
        CountDownLatch writerHoldsLock = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> writer = pool.submit(() -> WorkspaceStore.underSessionLock(TENANT, USER, thread, () -> {
                writerHoldsLock.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return null;
            }));
            assertTrue(writerHoldsLock.await(5, TimeUnit.SECONDS), "写入方拿到了会话锁");
            Future<Integer> sweep = pool.submit(() -> new WorkspaceJanitor(base).sweepExpired(100));

            try {
                sweep.get(500, TimeUnit.MILLISECONDS);
                fail("写入还在进行，清理不该抢先把 31 天前的会话删掉");
            } catch (TimeoutException expected) {
                // 清理在等锁：正是要的行为
            }
            assertTrue(Files.exists(session), "写入进行期间会话文件夹还在");

            release.countDown();
            writer.get(10, TimeUnit.SECONDS);
            assertEquals(1, sweep.get(10, TimeUnit.SECONDS), "写入结束后清理照常完成");
            assertFalse(Files.exists(session));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    /**
     * 第二轮多审 glm54 P2-1：跑脚本用的小房间（tmp/exec-*）平时用完即删；后端中途被杀、或者删失败了，
     * 目录会留在那——原来没有任何清理会扫到它（代码注释里说的「下一次启动前的清理」并不存在），也不占配额。
     * 现在每日清理顺带扫：五小时没人动过的小房间整体删掉（脚本最长跑 4 小时，放那么久的不可能还在用；
     * 2026-12-09 上限从 10 分钟放宽到 4 小时后同步改这条线）。
     * 「没人动过」看的是房间目录<b>和里面所有文件</b>的修改时间——只看目录时间不够，脚本原地覆盖文件不刷新它。
     */
    @Test
    void staleScriptRoomsAreSweptButFreshOnesAndForeignFoldersAreLeftAlone(@TempDir Path base) throws Exception {
        Path tmp = Files.createDirectories(base.resolve("tmp"));
        Path stale = Files.createDirectories(tmp.resolve("exec-stale000001"));
        Path staleFile = stale.resolve("result.txt");
        Files.writeString(staleFile, "脚本跑挂后留下的", StandardCharsets.UTF_8);
        Path busy = Files.createDirectories(tmp.resolve("exec-busy000001"));
        Files.writeString(busy.resolve("out.txt"), "还在写", StandardCharsets.UTF_8);
        Path fresh = Files.createDirectories(tmp.resolve("exec-fresh000001"));
        Path foreign = Files.createDirectories(tmp.resolve("someone-else"));
        FileTime sixHoursAgo = FileTime.from(Instant.now().minus(Duration.ofHours(6)));
        FileTime twoHoursAgo = FileTime.from(Instant.now().minus(Duration.ofHours(2)));
        Files.setLastModifiedTime(stale, sixHoursAgo);
        Files.setLastModifiedTime(staleFile, sixHoursAgo);
        Files.setLastModifiedTime(busy, twoHoursAgo);
        Files.setLastModifiedTime(foreign, sixHoursAgo);

        assertEquals(0, new WorkspaceJanitor(base).sweepExpired(10), "小房间不是会话，不计入「清了几个会话」");

        assertFalse(Files.exists(stale), "房间和里面的文件都是六小时前的：清掉");
        assertTrue(Files.exists(busy), "目录时间是两小时前、里面刚写过文件：还在用（4 小时任务也可能），不动");
        assertTrue(Files.exists(fresh), "刚建的小房间（可能还有脚本在跑）不动");
        assertTrue(Files.exists(foreign), "tmp 下不是我们建的目录不碰");
        assertTrue(Files.isDirectory(tmp), "tmp 目录自己留着");
    }

    @Test
    void scriptRoomIdleLineLeavesEnoughGraceOverTheMaxCommandLife() {
        long commandLifeMillis = Duration.ofSeconds(AssistantRuntimeLimits.UPPER).toMillis();
        assertTrue(WorkspaceJanitor.SCRIPT_ROOM_IDLE_MILLIS > commandLifeMillis + Duration.ofMinutes(1).toMillis(),
            "清场线必须高于单条命令上限（4 小时）再留一分钟宽限，否则还在跑的房间会被清掉");
    }

    @Test
    void cleanupRemovesALinkButNeverWhatItPointsTo(@TempDir Path base) throws Exception {
        // 多审回修自查（顺着第 1 席 S1-05 往下追）：Files.walk 会走进 Windows 的目录联接——
        // 清理删到联接时要是顺着走进去，删掉的就是工作区外面那个目录里的文件
        seedSession(base, "th-link", "link", Duration.ofDays(31));
        Path session = WorkspacePaths.sessionDir(base, TENANT, USER, "th-link");
        Path outside = base.resolve("outside");
        Path keep = outside.resolve("keep.txt");
        WorkspaceTestLinks.dir(session.resolve("escape"), outside);
        Files.writeString(keep, "do not delete\n");
        // 外面那个文件也是「31 天前」的，建联接又把会话文件夹的修改时间刷成了现在：都拨回去，
        // 这样这个会话在清理器眼里确实是「过期」的，才会真去删（否则测不到删除这条路）
        FileTime old = FileTime.from(Instant.now().minus(Duration.ofDays(31)));
        Files.setLastModifiedTime(keep, old);
        Files.setLastModifiedTime(outside, old);
        Files.setLastModifiedTime(session, old);

        int swept = new WorkspaceJanitor(base).sweepExpired(100);

        assertEquals("do not delete\n", Files.readString(keep), "联接指向的外面那个文件不许被删");
        try (Stream<Path> left = Files.list(outside)) {
            assertEquals(List.of("keep.txt"), left.map(p -> p.getFileName().toString()).toList(), "外面目录原样");
        }
        assertEquals(1, swept, "这个过期会话被清掉");
        assertFalse(Files.exists(session), "会话文件夹没了");
    }

    private static void deleteRecursively(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}

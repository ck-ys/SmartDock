package org.dromara.test.assistant;

import com.smartdock.assistant.engine.workspace.WorkspaceContent;
import com.smartdock.assistant.engine.workspace.WorkspaceFile;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.engine.workspace.WorkspaceVersion;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件拍板板（2026-12-04）STEP 3 / STEP 5 的存储层用例：写前留底、版本轮换、恢复、读截断。
 *
 * <p>守五件事——①版本号从第 1 次写入连着数到当前；②留底每个文件最多 5 版，第 6 次写入挤掉第 1 版；
 * ③恢复 = 先给当前内容留底、再把旧版写回去（恢复错了还能再恢复）；④读内容最多 256 KB ＋ 截断标记
 * ＋ 总字节数；⑤同一个文件并发写 / 恢复不会写出半截内容、版本号不丢。</p>
 *
 * <p>纯函数单测（@Tag("local")）：只碰临时目录，不依赖 Spring 与数据库。</p>
 */
@Tag("local")
class WorkspaceStoreTest {

    private static final String TENANT = "000000";
    private static final Long USER = 1L;
    private static final String THREAD = "ws-store-thread";

    private static WorkspaceStore store(Path base) {
        return new WorkspaceStore(base, TENANT, USER, THREAD);
    }

    private static int statusOf(Executable call) {
        return assertThrows(WorkspaceFileException.class, call).status();
    }

    @Test
    void versionsRunFromFirstWriteToCurrent(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        s.write("a.md", "one\n");
        s.write("a.md", "two\n");
        WorkspaceFile current = s.write("a.md", "three\n");

        assertEquals(3, current.version(), "第 3 次写入 = 当前第 3 版");
        List<WorkspaceVersion> versions = s.versions("a.md");
        assertEquals(List.of(1, 2, 3), versions.stream().map(WorkspaceVersion::version).toList(), "1、2、3 版连着数");
        assertEquals("one\n", s.read("a.md", 1).content(), "第 1 版读的是留底里的旧内容");
        assertEquals("three\n", s.read("a.md", null).content(), "不带版本号 = 当前内容");
        assertTrue(s.read("a.md", 3).current(), "当前版本带 current 标记");
        assertFalse(s.read("a.md", 2).current(), "旧版本不带 current 标记");
    }

    @Test
    void newFileIsNotBackedUpButOverwriteIs(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        WorkspaceFile first = s.write("a.md", "one\n");
        assertEquals(1, first.version());
        assertEquals(List.of(1), s.versions("a.md").stream().map(WorkspaceVersion::version).toList(),
            "新建之后只有当前这一版（没有留底）");

        WorkspaceFile second = s.write("a.md", "two\n");
        assertEquals(2, second.version());
        assertEquals(List.of(1, 2), s.versions("a.md").stream().map(WorkspaceVersion::version).toList(), "覆盖后才多出留底");
    }

    @Test
    void sixthWriteRotatesOutTheFirstVersion(@TempDir Path base) throws Exception {
        // 板 STEP 3 验收原话：第 6 版挤掉第 1 版
        WorkspaceStore s = store(base);
        for (int i = 1; i <= 5; i++) {
            s.write("a.md", "v" + i + "\n");
        }
        assertEquals(List.of(1, 2, 3, 4, 5), s.versions("a.md").stream().map(WorkspaceVersion::version).toList(),
            "写到第 5 版：1–5 版都在（留底 4 份 + 当前 1 份）");

        s.write("a.md", "v6\n");

        assertEquals(List.of(2, 3, 4, 5, 6), s.versions("a.md").stream().map(WorkspaceVersion::version).toList(),
            "第 6 次写入后：留底 5 份（2–6 的前一版）+ 当前第 6 版；第 1 版被挤掉");
        WorkspaceFileException gone = assertThrows(WorkspaceFileException.class, () -> s.read("a.md", 1));
        assertEquals(404, gone.status());
        assertTrue(gone.getMessage().contains("清理"), "读被挤掉的版本要说明是自动清理了: " + gone.getMessage());
        assertEquals("v5\n", s.read("a.md", 5).content(), "还在的旧版本照常能读");
    }

    @Test
    void restoreBacksUpCurrentThenWritesOldVersionBack(@TempDir Path base) throws Exception {
        // 板 Q6 / Q14：恢复 = 先弹确认（接口层），确认后写回去；写回之前照样留底，所以恢复错了还能再恢复
        WorkspaceStore s = store(base);
        s.write("a.md", "one\n");
        s.write("a.md", "two\n");
        s.write("a.md", "three\n");

        WorkspaceFile restored = s.restore("a.md", 2);

        assertEquals("two\n", Files.readString(s.sessionDir().resolve("a.md")), "盘上回到第 2 版的内容");
        assertEquals(4, restored.version(), "恢复本身是一次新的写入 = 第 4 版");
        assertEquals(List.of(1, 2, 3, 4), s.versions("a.md").stream().map(WorkspaceVersion::version).toList(),
            "留底里多一版（恢复前的第 3 版）");
        assertEquals("three\n", s.read("a.md", 3).content(), "恢复前的内容还能读回来（再恢复一次就回去）");
    }

    @Test
    void restoreRefusesMissingOrRotatedVersions(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        s.write("a.md", "one\n");
        assertEquals(404, statusOf(() -> s.restore("a.md", 7)), "没有这一版 → 404");
        assertEquals(404, statusOf(() -> s.restore("nope.md", 1)), "文件不存在 → 404");
        assertEquals("one\n", Files.readString(s.sessionDir().resolve("a.md")), "被拒的恢复不动原文件");
    }

    @Test
    void readTruncatesAt256KbWithFlagAndTotalBytes(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        String big = "数".repeat(300_000);   // UTF-8 下每个汉字 3 字节 = 900 KB
        s.write("big.txt", big);

        WorkspaceContent c = s.read("big.txt", null);

        assertTrue(c.truncated(), "超过 256 KB 要带「已截断」标记");
        assertEquals(big.getBytes(StandardCharsets.UTF_8).length, c.totalBytes(), "总字节数照实给");
        assertTrue(c.content().getBytes(StandardCharsets.UTF_8).length <= 256 * 1024,
            "返回的内容不超过 256 KB，实际=" + c.content().getBytes(StandardCharsets.UTF_8).length);
        assertTrue(big.startsWith(c.content()), "截断保序：返回的是开头一段");
        assertFalse(c.content().contains("\uFFFD"), "不许在多字节字符中间切开（不许出现乱码替代符）");
    }

    @Test
    void customByteLimitAlsoTruncatesInOrder(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        s.write("a.txt", "0123456789");

        WorkspaceContent c = s.read("a.txt", null, 4);

        assertTrue(c.truncated());
        assertEquals(4, c.content().length(), "按调用方给的字节上限截");
        assertTrue("0123456789".startsWith(c.content()), "保序");
        assertEquals(10, c.totalBytes());
    }

    @Test
    void smallFileIsNotMarkedTruncated(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        s.write("a.txt", "hello\n");
        WorkspaceContent c = s.read("a.txt", null);
        assertFalse(c.truncated());
        assertEquals("hello\n", c.content());
        assertEquals(6, c.totalBytes());
    }

    @Test
    void readRefusesMissingFilesAs404(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        assertEquals(404, statusOf(() -> s.read("nope.md", null)));
        assertEquals(404, statusOf(() -> s.bytes("nope.md", null)));
        assertEquals(404, statusOf(() -> s.versions("nope.md")));
    }

    @Test
    void touchKeepsTheSessionAlive(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        Path dir = s.sessionDir();
        Files.setLastModifiedTime(dir, FileTime.from(Instant.now().minus(Duration.ofDays(20))));

        s.touch();

        long ageMs = System.currentTimeMillis() - Files.getLastModifiedTime(dir).toMillis();
        assertTrue(ageMs < Duration.ofMinutes(1).toMillis(), "touch 之后会话文件夹的修改时间是刚刚，实际差=" + ageMs + "ms");
    }

    @Test
    void listSortsByPathAndCarriesVersion(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        s.write("b.md", "1\n");
        s.write("a/c.csv", "2\n");
        s.write("a.md", "3\n");
        s.write("a.md", "3b\n");

        List<String> paths = s.list().stream().map(WorkspaceFile::path).toList();
        assertEquals(List.of("a.md", "a/c.csv", "b.md"), paths, "按相对路径排序");
        assertEquals(2, s.list().get(0).version(), "清单里的版本号 = 写入次数");
    }

    @Test
    void parallelWritesNeverLeaveAHalfWrittenFile(@TempDir Path base) throws Exception {
        // 板上「没查的高风险区 ③」的并发用例（写入侧）：同一个文件 8 线程各写 5 次
        WorkspaceStore s = store(base);
        int threads = 8;
        int perThread = 5;
        Set<String> bodies = java.util.concurrent.ConcurrentHashMap.newKeySet();
        ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                futures.add(pool.submit(() -> {
                    go.await();
                    int ok = 0;
                    for (int i = 0; i < perThread; i++) {
                        String body = "thread-" + tid + "-write-" + i + "\n" + "x".repeat(50_000);
                        bodies.add(body);
                        s.write("shared.md", body);
                        ok++;
                    }
                    return ok;
                }));
            }
            go.countDown();
            int total = 0;
            for (Future<Integer> f : futures) {
                total += f.get(60, TimeUnit.SECONDS);
            }
            assertEquals(threads * perThread, total, "40 次写入全部成功");
        } finally {
            pool.shutdownNow();
        }

        String onDisk = Files.readString(s.sessionDir().resolve("shared.md"));
        assertTrue(bodies.contains(onDisk), "盘上内容必须是某一次完整写入的内容（不能是两半拼起来的）");
        assertEquals(threads * perThread, s.list().get(0).version(), "版本号一次不丢 = 40");
        try (var files = Files.list(s.sessionDir())) {
            assertEquals(List.of("shared.md"), files.map(p -> p.getFileName().toString()).toList(), "不残留临时文件");
        }
        assertEquals(5, countBackups(s.backupDir()), "留底封顶 5 份");
    }

    @Test
    void parallelRestoreAndWriteStayConsistent(@TempDir Path base) throws Exception {
        // 板上「没查的高风险区 ③」：两个窗口同时点「恢复成这版」+ 同时还有写入
        WorkspaceStore s = store(base);
        s.write("a.md", "one\n");
        s.write("a.md", "two\n");
        s.write("a.md", "three\n");
        Set<String> legal = Set.of("one\n", "two\n", "three\n", "fresh\n");
        ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(3);
        try {
            List<Future<?>> futures = List.of(
                pool.submit(() -> s.restore("a.md", 1)),
                pool.submit(() -> s.restore("a.md", 2)),
                pool.submit(() -> s.write("a.md", "fresh\n")));
            for (Future<?> f : futures) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        String onDisk = Files.readString(s.sessionDir().resolve("a.md"));
        assertTrue(legal.contains(onDisk), "盘上内容是三者之一: " + onDisk);
        assertEquals(onDisk, s.read("a.md", null).content(), "读到的当前内容 = 盘上内容");
        List<Integer> versions = s.versions("a.md").stream().map(WorkspaceVersion::version).toList();
        assertEquals(versions.size(), new HashSet<>(versions).size(), "版本号不重复: " + versions);
        assertEquals(versions.stream().max(Integer::compare).orElse(0), s.list().get(0).version(), "清单版本号 = 最大版本号");
        for (int v : versions) {
            // glm54 P2-9：原来是「不是 null 就行」——哪一版读成别人的内容也照绿。每一版都得是写过的那四种之一
            String content = s.read("a.md", v).content();
            assertTrue(legal.contains(content), "第 " + v + " 版的内容要认得出来（one/two/three/fresh 之一）: " + content);
        }
    }

    @Test
    void aFileExactlyAtTheLimitIsWrittenOneByteMoreIsRefused(@TempDir Path base) throws Exception {
        // glm54 J16（2026-12-06）：单文件上限是「大于才拒」。正好 10 MB 收、多 1 个字节拒。
        // 把 writeBytes 里的 > 改成 >=，这条就红（原来的用例只测了「超了拒」）
        int limit = (int) WorkspaceStore.DEFAULT_FILE_LIMIT;
        byte[] edge = new byte[limit];
        java.util.Arrays.fill(edge, (byte) 'a');
        WorkspaceStore s = store(base);

        WorkspaceFile written = s.writeBytes("正好十兆.txt", edge, false);

        assertEquals(limit, written.bytes(), "正好到上限，一个字节不少地存下");
        assertEquals(limit, Files.size(s.sessionDir().resolve("正好十兆.txt")));

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
            () -> s.writeBytes("多一字节.txt", java.util.Arrays.copyOf(edge, limit + 1), false));
        assertEquals(400, e.status(), e.getMessage());
        assertTrue(e.getMessage().contains("单个文件最多 10 MB"), e.getMessage());
        assertFalse(Files.exists(s.sessionDir().resolve("多一字节.txt")), "拒了就没落盘");
    }

    private static int countBackups(Path backupDir) throws Exception {
        try (var files = Files.walk(backupDir)) {
            return (int) files.filter(Files::isRegularFile).count();
        }
    }

    // ---------------------------------------------------------------- 多审回修（2026-12-04，第 1 / 2 / 4 席）

    @Test
    void caseVariantsOfOneFileShareOneVersionChain(@TempDir Path base) throws Exception {
        // 多审第 1 席 S1-02 / 第 2 席 S2-04：大小写不敏感的卷上 REPORT.md 与 report.md 是同一个文件，
        // 留底却按拼写精确匹配各算各的版本号——换个大小写就从第 1 版重新数，旧版本从界面上消失
        Assumptions.assumeTrue(caseInsensitive(base), "临时目录大小写敏感（Linux）：REPORT.md 与 report.md 是两个文件，不适用");

        WorkspaceStore s = store(base);
        s.write("report.md", "v1\n");
        s.write("REPORT.md", "v2\n");
        WorkspaceFile third = s.write("Report.MD", "v3\n");

        assertEquals(3, third.version(), "第 3 次写入 = 第 3 版（不是换了个大小写就从 1 重新数）");
        assertEquals("report.md", third.path(), "路径以盘上真实名字为准");
        assertEquals("v1\n", s.read("REPORT.md", 1).content(), "最早那版找得回");
        assertEquals(List.of(1, 2, 3), s.versions("report.MD").stream().map(WorkspaceVersion::version).toList(),
            "三种拼写看到的是同一条版本链");
        assertEquals(List.of("report.md"), s.list().stream().map(WorkspaceFile::path).toList(), "盘上只有一个文件");
        assertEquals(2, countBackups(s.backupDir()), "留底 2 份（同一条链），不是每种拼写各留各的");
    }

    private static boolean caseInsensitive(Path base) throws Exception {
        Path probe = base.resolve("case-probe.txt");
        Files.writeString(probe, "x");
        return Files.exists(base.resolve("CASE-PROBE.TXT"));
    }

    @Test
    void userQuotaHoldsWhenTwoSessionsWriteAtOnce(@TempDir Path base) throws Exception {
        // 多审第 1 席 S1-03：用户上限是「先查后写」且只按会话加锁 → 同一用户两个会话同时写，两边都读到旧占用、都放行
        final int file = 256 * 1024;                          // 每次写 256 KB
        // 预置 1200 个小文件：把「查占用」的窗口拉长（树越大，两个会话越容易都读到旧占用）
        Path filler = WorkspacePaths.userRoot(base, TENANT, USER).resolve("filler");
        Files.createDirectories(filler);
        for (int i = 0; i < 1200; i++) {
            Files.writeString(filler.resolve("f" + i + ".txt"), "x");
        }
        final long userLimit = 1200 + file * 3L / 2;          // 上限 = 现有 + 1.5 个文件：两份同时写只该成一份
        final String body = "x".repeat(file);
        ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 12; round++) {
                final String aName = "a" + round + ".txt";
                final String bName = "b" + round + ".txt";
                CountDownLatch go = new CountDownLatch(1);
                Future<Boolean> a = pool.submit(() -> tryWrite(base, "th-a", userLimit, aName, body, go));
                Future<Boolean> b = pool.submit(() -> tryWrite(base, "th-b", userLimit, bName, body, go));
                go.countDown();
                int ok = (a.get(60, TimeUnit.SECONDS) ? 1 : 0) + (b.get(60, TimeUnit.SECONDS) ? 1 : 0);
                assertEquals(1, ok, "第 " + round + " 轮：同一用户两个会话同时写，只该成一份");
                // 清场：下一轮从同一起点开始
                for (String th : new String[] {"th-a", "th-b"}) {
                    try (var walk = Files.walk(WorkspacePaths.sessionDir(base, TENANT, USER, th))) {
                        for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                            Files.deleteIfExists(p);
                        }
                    }
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** 以「同一用户的某个会话」身份写一个文件：成了回 true，因配额被拒回 false，别的异常原样抛 */
    private static boolean tryWrite(Path base, String thread, long userLimit, String name, String body,
                                    CountDownLatch go) throws Exception {
        go.await();
        try {
            new WorkspaceStore(base, TENANT, USER, thread, WorkspaceStore.DEFAULT_SESSION_LIMIT, userLimit,
                WorkspaceStore.DEFAULT_FILE_LIMIT).write(name, body);
            return true;
        } catch (WorkspaceFileException e) {
            assertTrue(e.getMessage().contains("上限"), "被拒只该是因为配额: " + e.getMessage());
            return false;
        }
    }

    @Test
    void readSideRefusesLinksThatEscapeTheSessionFolder(@TempDir Path base) throws Exception {
        // 多审第 1 席 S1-05 / 第 2 席 S2-01：真实路径只在写路径核过；读 / 下载 / 列版本 / 列清单一次都不核，
        // 会话文件夹里有个指向外面的链接就能顺着读出去（链接本身得有盘上权限才放得进来，所以是纵深缺口）
        WorkspaceStore s = store(base);
        Path outside = base.resolve("outside");
        Files.createDirectories(outside);
        Files.writeString(outside.resolve("secret.txt"), "top-secret\n");
        Path link = WorkspaceTestLinks.dir(s.sessionDir().resolve("escape"), outside);
        try {
            assertEquals(400, statusOf(() -> s.read("escape/secret.txt", null)), "读内容不许顺着链接出去");
            assertEquals(400, statusOf(() -> s.bytes("escape/secret.txt", null)), "取大小不许");
            assertEquals(400, statusOf(() -> s.rawBytes("escape/secret.txt", null)), "下载不许");
            assertEquals(400, statusOf(() -> s.versions("escape/secret.txt")), "列版本不许");
            assertTrue(s.list().isEmpty(), "清单里不许出现链接后面的文件: " + s.list());
        } finally {
            Files.delete(link);
        }
    }

    @Test
    void aSessionFolderSwappedForALinkIsRefused(@TempDir Path base) throws Exception {
        // 顺着 S1-05 再往上一层自查：会话文件夹【自己】被换成了目录联接（指到别人的文件夹）——
        // 读会读到别人的文件、写会写进别人的文件夹、清单会列出别人的文件，三样都该按越界拒
        WorkspaceStore s = store(base);
        Path victim = base.resolve("victim");
        Files.createDirectories(victim);
        Files.writeString(victim.resolve("secret.md"), "not yours\n");
        Path link = WorkspaceTestLinks.dir(WorkspacePaths.sessionDir(base, TENANT, USER, THREAD), victim);
        try {
            assertEquals(400, statusOf(() -> s.read("secret.md", null)), "读不许顺着被换掉的会话文件夹读别人的文件");
            assertEquals(400, statusOf(() -> s.list()), "清单不许列别人的文件");
            assertEquals(400, statusOf(() -> s.write("mine.md", "x\n")), "写不许写进别人的文件夹");
            assertEquals("not yours\n", Files.readString(victim.resolve("secret.md")), "别人的文件原样");
            try (var left = Files.list(victim)) {
                assertEquals(List.of("secret.md"), left.map(p -> p.getFileName().toString()).toList(), "别人的文件夹里没多出东西");
            }
        } finally {
            Files.delete(link);
        }
    }

    @Test
    void aFailedWriteDoesNotLeakServerPaths(@TempDir Path base) throws Exception {
        // 多审第 1 席 S1-06：盘上写失败时 500 文案把异常原文（含服务器绝对路径）拼了回去，还会回给模型
        WorkspaceStore s = store(base);
        s.write("a.md", "one\n");
        // 留底根目录的位置被一个普通文件占住 → 第二次写（要留底）必然失败
        Files.writeString(base.resolve(WorkspacePaths.BACKUP_DIR), "not a dir");

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> s.write("a.md", "two\n"));

        assertEquals(500, e.status());
        assertEquals("写入失败：盘上写不进去，请稍后再试", e.getMessage());
        assertFalse(e.getMessage().contains(base.toString()), "文案里不许出现服务器路径");
    }

    @Test
    void systemArchivesDoNotCountAgainstTheUserQuota(@TempDir Path base) throws Exception {
        // 多审第 1 席 S1-07：会话配额不算系统归档目录、用户配额却算——用户看不到也删不掉的东西把他拒之门外
        WorkspaceStore s = new WorkspaceStore(base, TENANT, USER, THREAD,
            50L * 1024 * 1024, 1024L * 1024, 1024L * 1024);
        Path archive = s.sessionDir().resolve(WorkspacePaths.RESERVED_DIR + "/agent-a");
        Files.createDirectories(archive);
        Files.write(archive.resolve("big.json"), new byte[600 * 1024]);

        WorkspaceFile f = s.write("mine.md", "x".repeat(500 * 1024));

        assertEquals(1, f.version(), "归档不占用户配额，500 KB 写得进去");
        assertTrue(s.list().stream().noneMatch(x -> x.path().startsWith(WorkspacePaths.RESERVED_DIR)),
            "归档也不算会话文件：清单里不出现");
    }

    @Test
    void aSingleFileOver10MbIsRejected(@TempDir Path base) {
        // 多审第 4 席 S4-08：配额三件里唯一没有用例的一条——删掉这个上限没有任何测试会红
        WorkspaceStore s = store(base);
        String justOver = "x".repeat(10 * 1024 * 1024 + 1);

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> s.write("big.txt", justOver));

        assertEquals(400, e.status());
        assertTrue(e.getMessage().contains("单文件最多 10 MB"), e.getMessage());
        assertTrue(Files.notExists(s.sessionDir().resolve("big.txt")), "被拒的文件不落盘");
    }

    /**
     * W3c（运行环境板裁定 10，2026-12-08）：{@code .py} 是纯文本（读得出、写 / 改照常）；
     * {@code .zip} 是压缩包——上传 / 下载 / 清单都认，但纯文本通道（read / write / edit / 行数）一律不当文本：
     * 读给「是压缩包，不能当纯文本读」那句、写 / 改给 ARCHIVE_NOT_TEXT、行数恒 0（不拿二进制字节凑行数）。
     */
    @Test
    void archivesAreNotTextButPyStaysPlainText(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);

        // .py 全套照常
        s.write("script.py", "print('你好')\n");
        assertEquals("print('你好')\n", s.read("script.py", null).content(), ".py 当纯文本读");
        s.write("script.py", "print('改过了')\n");
        assertEquals("print('改过了')\n", s.read("script.py", null).content(), ".py 的写 / 改走纯文本通道");
        WorkspaceFile py = s.list().stream().filter((f) -> f.path().equals("script.py")).findFirst().orElseThrow();
        assertEquals(1, py.lines(), ".py 的行数照常算");

        // .zip 上传（字节原样落盘）
        byte[] zipBytes = {0x50, 0x4b, 0x03, 0x04, 0x00, 0x00};
        WorkspaceFile zip = s.writeBytes("包.zip", zipBytes, false);
        assertEquals("zip", zip.ext());
        assertEquals(0, zip.lines(), "压缩包的行数恒为 0（不把二进制当文本数行）");
        assertTrue(s.list().stream().anyMatch((f) -> f.path().equals("包.zip")), "清单里认 .zip");

        WorkspaceFileException readDenied = assertThrows(WorkspaceFileException.class, () -> s.read("包.zip", null));
        assertEquals(400, readDenied.status());
        assertEquals("包.zip 是压缩包，不能当纯文本读；要解包请让助手跑脚本（unzip，或 python 的 zipfile）",
            readDenied.getMessage(), "读 .zip 给压缩包那句，不是笼统的类型错");
        assertEquals(WorkspacePaths.ARCHIVE_NOT_TEXT,
            assertThrows(WorkspaceFileException.class, () -> s.write("包.zip", "text")).getMessage(),
            "写 .zip 被 ARCHIVE_NOT_TEXT 拦下");
        assertEquals(WorkspacePaths.ARCHIVE_NOT_TEXT,
            assertThrows(WorkspaceFileException.class, () -> s.edit("包.zip", "a", "b")).getMessage(),
            "改 .zip 同样被拦");
        // 原始字节还在：writeBytes 走的是 SERVED（上传口径），不受纯文本通道影响
        assertTrue(Files.isRegularFile(s.sessionDir().resolve("包.zip")));
    }

    /**
     * Q1-1·14（2026-12-10）：撤回要可重试——巡检补做时「上次已经撤过」按成功算，不因为版本号变了就误判。
     * 覆盖（第 2 版→退成第 1 版）与新建（第 1 版→拿掉）两种。
     */
    @Test
    void undoIsIdempotentSoAPendingRevokeCanBeRetried(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        s.write("a.md", "一\n");
        s.write("a.md", "二\n");

        assertTrue(s.undoWrite("a.md", 2).startsWith("已撤回"));
        assertEquals(3, s.read("a.md", null).version(), "撤回是一次新写入");
        assertTrue(s.undoWrite("a.md", 2).contains("此前已完成"), "第二次按「已经撤过」算成功");
        assertEquals(3, s.read("a.md", null).version(), "第二次没有再写一版");
        assertEquals("一\n", s.read("a.md", null).content());

        s.write("new.md", "x\n");
        s.undoWrite("new.md", 1);
        assertTrue(s.undoWrite("new.md", 1).contains("此前已完成"), "新建文件拿掉之后再补做也按成功");
        assertFalse(Files.exists(s.sessionDir().resolve("new.md")));
    }
}

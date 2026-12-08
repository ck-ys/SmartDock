package org.dromara.test.assistant;

import com.smartdock.assistant.engine.workspace.WorkspaceFile;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspaceJanitor;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.engine.workspace.WorkspaceVersion;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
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
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件落地二轮多审（2026-12-05，四席）的存储层 / 清理层用例：每条对着一条审查结论，
 * 都是「修之前会红」的关。
 *
 * <ul>
 *   <li>第 1 席 S1-1：覆盖写失败不回滚留底、裁剪先于落盘 → 失败的写入不许多出版本、不许把最旧的留底挤掉；</li>
 *   <li>第 1 席 S1-3：{@code .writing-*.tmp} 残留算配额、没人回收 → 下一次写入顺手清掉、不计配额；</li>
 *   <li>第 3 席 S3-2：孤儿留底被当成「当前版」读出来、还能恢复 → 一律 404；</li>
 *   <li>第 3 席 S3-5：先建目录后核真实路径 → 先核、建完再核，越界时一个目录都不许建出去；</li>
 *   <li>第 3 席 S3-7：配额话术让人「先删掉不用的文件」——这批没有删除界面 → 换成做得到的出路；</li>
 *   <li>第 4 席 S4-01：孤儿留底删一半失败不拨回修改时间 → 次日还算过期；</li>
 *   <li>第 4 席 S4-07：{@code backup/<租户>} 被换成联接后清理会顺着删到外面 → 不跟。</li>
 * </ul>
 *
 * <p>纯函数单测（@Tag("local")）：只碰临时目录，不依赖 Spring 与数据库。</p>
 */
@Tag("local")
class WorkspaceRound2ReviewTest {

    private static final String TENANT = "000000";
    private static final Long USER = 1L;

    private static int statusOf(Executable call) {
        return assertThrows(WorkspaceFileException.class, call).status();
    }

    private static List<Integer> versions(WorkspaceStore s, String path) {
        return s.versions(path).stream().map(WorkspaceVersion::version).toList();
    }

    /** 第几步「换上位」开始失败：0 = 从不失败（测试自己翻开关） */
    private static final class FlakyStore extends WorkspaceStore {
        private volatile boolean failNextMove;

        FlakyStore(Path base, String thread) {
            super(base, TENANT, USER, thread);
        }

        @Override
        protected void moveIntoPlace(Path tmp, Path target) throws IOException {
            if (failNextMove) {
                throw new IOException("simulated: rename refused");
            }
            super.moveIntoPlace(tmp, target);
        }
    }

    // ---------------------------------------------------------------- 第 1 席 S1-1

    @Test
    void aFailedOverwriteLeavesNoExtraVersionAndNoDuplicateBackup(@TempDir Path base) throws Exception {
        // 盘上写不进去（改名被拒）：留底不该先落、版本号不该 +1——文件还是失败前的样子
        FlakyStore s = new FlakyStore(base, "th-r2-fail");
        s.write("a.md", "v1\n");
        s.write("a.md", "v2\n");

        s.failNextMove = true;
        assertEquals(500, statusOf(() -> s.write("a.md", "v3\n")), "写失败如实回 500");

        assertEquals("v2\n", Files.readString(s.sessionDir().resolve("a.md"), StandardCharsets.UTF_8), "当前内容没被改动");
        assertEquals(List.of(1, 2), versions(s, "a.md"),
            "失败的写入不多出版本（修之前留底已落：第 2 版出现两份、当前变成「第 3 版」）");
        assertEquals("v1\n", s.read("a.md", 1).content(), "已有的留底照常读得到");
    }

    @Test
    void aFailedWriteNeverRotatesOutABackupThatWasStillReachable(@TempDir Path base) throws Exception {
        // 留底已经满 5 份时再写失败：原本还读得到的最旧一版不许被挤掉（修之前「先裁剪、后落盘」，裁掉就找不回来了）
        FlakyStore s = new FlakyStore(base, "th-r2-rotate");
        for (int i = 1; i <= 7; i++) {
            s.write("a.md", "v" + i + "\n");
        }
        // 写到第 7 版：留底是第 2–6 版、当前第 7 版；对外能查到的是含当前的最近 5 版 = 第 3–7 版
        assertEquals(List.of(3, 4, 5, 6, 7), versions(s, "a.md"), "前提：失败之前能查到的版本");
        assertEquals("v3\n", s.read("a.md", 3).content(), "前提：最旧的能读到的那版是第 3 版");

        s.failNextMove = true;
        assertEquals(500, statusOf(() -> s.write("a.md", "v8\n")));

        assertEquals(List.of(3, 4, 5, 6, 7), versions(s, "a.md"),
            "失败的写入不许多出版本、不许挤掉旧版（修之前第 3 版被挤掉、还多出一份「第 7 版留底」）");
        assertEquals("v3\n", s.read("a.md", 3).content(), "写失败了：原本读得到的那版必须还在（修之前这里 404）");
        assertEquals("v7\n", s.read("a.md", null).content(), "当前内容还是第 7 版");
    }

    // ---------------------------------------------------------------- 第 1 席 S1-3

    @Test
    void staleTemporaryFilesNeitherEatTheQuotaNorSurviveTheNextWrite(@TempDir Path base) throws Exception {
        // 上次写一半时进程被杀：临时文件留在会话文件夹里。它不是用户写的文件——不该占配额，下一次写要顺手清掉
        WorkspaceStore s = new WorkspaceStore(base, TENANT, USER, "th-r2-tmp",
            2L * 1024 * 1024, 500L * 1024 * 1024, 10L * 1024 * 1024);
        s.write("big.md", "x".repeat(1_500_000));
        Path stale = s.sessionDir().resolve(".writing-1234.tmp");
        Files.writeString(stale, "t".repeat(1_000_000));
        Files.setLastModifiedTime(stale, FileTime.from(Instant.now().minus(Duration.ofHours(1))));
        // 另一个后端实例可能正在往同一个账号的别的会话里写：它的临时文件是「刚刚」的，不许动（只是不占配额）
        Path fresh = WorkspacePaths.sessionDir(base, TENANT, USER, "th-r2-other").resolve(".writing-9999.tmp");
        Files.createDirectories(fresh.getParent());
        Files.writeString(fresh, "f".repeat(1_000_000));

        WorkspaceFile small = s.write("small.md", "y".repeat(400_000));

        assertEquals("small.md", small.path(), "1.5 MB ＋ 0.4 MB < 2 MB：写得进去（修之前残留的 1 MB 也算进去，被拒）");
        assertFalse(Files.exists(stale), "拿着锁写文件时，一小时前残留的临时文件被顺手清掉");
        assertTrue(Files.exists(fresh), "别的会话刚写的临时文件不动");
    }

    // ---------------------------------------------------------------- 第 3 席 S3-2

    @Test
    void orphanBackupsAreNeverServedAsTheCurrentFile(@TempDir Path base) throws Exception {
        // 会话文件夹没了（被外面删掉）、只剩留底：清单是空的，读 / 下载 / 列版本 / 恢复却都当「文件还在」
        WorkspaceStore s = new WorkspaceStore(base, TENANT, USER, "th-r2-orphan");
        s.write("a.md", "v1\n");
        s.write("a.md", "v2\n");
        s.write("a.md", "v3\n");
        deleteRecursively(s.sessionDir());

        assertTrue(s.list().isEmpty(), "前提：清单里没有它");
        assertEquals(404, statusOf(() -> s.read("a.md", null)), "读当前版 → 404（修之前把留底当成当前版返回）");
        assertEquals(404, statusOf(() -> s.read("a.md", 2)), "读旧版 → 404");
        assertEquals(404, statusOf(() -> s.bytes("a.md", null)), "取大小 → 404");
        assertEquals(404, statusOf(() -> s.rawBytes("a.md", null)), "下载 → 404");
        assertEquals(404, statusOf(() -> s.versions("a.md")), "列版本 → 404");
        assertEquals(404, statusOf(() -> s.restore("a.md", 2)), "恢复 → 404（修之前会从留底里把文件复活）");
        assertFalse(Files.exists(s.sessionDir().resolve("a.md")), "盘上也没有被复活出来");
    }

    // ---------------------------------------------------------------- 第 3 席 S3-5

    @Test
    void aRedirectedSessionChainIsRefusedBeforeAnyFolderIsCreated(@TempDir Path base) throws Exception {
        // 会话文件夹的上级（s/<租户>/<用户>）被换成指到外面的联接：第一次写入就该拒，
        // 而且「拒」之前不许顺着联接把目录建到外面去（修之前先建后核）
        Path userDir = base.resolve("s").resolve(TENANT).resolve("1");
        Path outside = base.resolve("outside-session");
        WorkspaceTestLinks.dir(userDir, outside);

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
            () -> new WorkspaceStore(base, TENANT, USER, "th-r2-link").write("a.md", "x\n"));

        assertEquals(400, e.status(), "按越界拒");
        try (Stream<Path> kids = Files.list(outside)) {
            assertEquals(List.of(), kids.map(p -> p.getFileName().toString()).toList(), "外面那个目录里一个文件夹都不许多出来");
        }
    }

    @Test
    void aRedirectedBackupChainIsRefusedBeforeAnyFolderIsCreated(@TempDir Path base) throws Exception {
        // 留底那棵树的上级被换成联接：覆盖写要留底时被拒，外面不许长出目录，当前文件原样
        WorkspaceStore s = new WorkspaceStore(base, TENANT, USER, "th-r2-backup-link");
        s.write("a.md", "v1\n");
        Path userBackup = base.resolve("backup").resolve(TENANT).resolve("1");
        Path outside = base.resolve("outside-backup");
        WorkspaceTestLinks.dir(userBackup, outside);

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> s.write("a.md", "v2\n"));

        assertEquals(400, e.status(), "按越界拒");
        try (Stream<Path> kids = Files.list(outside)) {
            assertEquals(List.of(), kids.map(p -> p.getFileName().toString()).toList(), "外面那个目录里一个文件夹都不许多出来");
        }
        assertEquals("v1\n", Files.readString(s.sessionDir().resolve("a.md"), StandardCharsets.UTF_8), "当前文件没被改动");
    }

    // ---------------------------------------------------------------- 第 3 席 S3-7

    @Test
    void theSessionQuotaMessageOffersSomethingTheUserCanActuallyDo(@TempDir Path base) throws Exception {
        WorkspaceStore s = new WorkspaceStore(base, TENANT, USER, "th-r2-quota",
            200L, 500L * 1024 * 1024, 10L * 1024 * 1024);
        s.write("a.md", "x".repeat(150));

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> s.write("b.md", "y".repeat(150)));

        assertEquals(400, e.status());
        assertFalse(e.getMessage().contains("先删掉"), "这批没有删除界面，不许让人去删一个删不了的东西: " + e.getMessage());
        assertTrue(e.getMessage().contains("新会话"), "给出的出路要做得到（换个新会话接着写）: " + e.getMessage());
    }

    @Test
    void theUserQuotaMessageSaysWhereTheSpaceWent(@TempDir Path base) throws Exception {
        WorkspaceStore s = new WorkspaceStore(base, TENANT, USER, "th-r2-user-quota",
            50L * 1024 * 1024, 250L, 10L * 1024 * 1024);
        s.write("a.md", "x".repeat(150));

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> s.write("b.md", "y".repeat(150)));

        assertEquals(400, e.status());
        assertFalse(e.getMessage().contains("先删掉"), "同上: " + e.getMessage());
        assertTrue(e.getMessage().contains("30 天"), "账号配额含留底，要说清留底是跟着 30 天没动的会话自动清的: " + e.getMessage());
    }

    // ---------------------------------------------------------------- 第 4 席 S4-01

    @Test
    void anOrphanBackupWhoseCleanupFailsHalfwayIsStillExpiredTheNextDay(@TempDir Path base) throws Exception {
        // 只剩留底的会话，删到一半失败（目录本身删不掉）：目录时间被刚才删掉的文件刷成「现在」，
        // 不拨回去的话清理器会以为它「刚被访问」，这个半删的孤儿要再等 30 天
        WorkspaceStore s = new WorkspaceStore(base, TENANT, USER, "th-r2-orphan-stuck");
        s.write("a.md", "v1\n");
        s.write("a.md", "v2\n");
        Path session = s.sessionDir();
        Path backup = s.backupDir();
        deleteRecursively(session);
        FileTime old = FileTime.from(Instant.now().minus(Duration.ofDays(31)));
        try (Stream<Path> walk = Files.walk(backup)) {
            for (Path p : walk.sorted(Comparator.comparingInt(Path::getNameCount).reversed()).toList()) {
                Files.setLastModifiedTime(p, old);
            }
        }
        WorkspaceJanitor failing = new WorkspaceJanitor(base) {
            @Override
            protected void deleteEntry(Path entry) throws IOException {
                if (entry.equals(backup)) {
                    throw new IOException("simulated: backup folder itself cannot be removed");
                }
                super.deleteEntry(entry);
            }
        };

        assertEquals(0, failing.sweepExpired(100), "没清干净不算清掉");
        assertTrue(Files.exists(backup), "留底目录还在（里面的文件已经删了）");

        assertEquals(1, new WorkspaceJanitor(base).sweepExpired(100), "次日换回正常的清理器：仍然算过期，接着清完");
        assertFalse(Files.exists(backup));
    }

    // ---------------------------------------------------------------- 第 4 席 S4-07

    @Test
    void cleanupNeverFollowsASwappedBackupFolder(@TempDir Path base) throws Exception {
        // backup/<租户> 这一级被换成指到外面的联接：清理删留底时只核了 backup 根，会顺着联接把外面的文件删掉
        WorkspaceStore s = new WorkspaceStore(base, TENANT, USER, "th-r2-swap");
        s.write("a.md", "v1\n");
        s.write("a.md", "v2\n");
        Path session = s.sessionDir();
        Path tenantBackup = base.resolve("backup").resolve(TENANT);
        Path outside = base.resolve("outside-backup");
        Files.createDirectories(outside);
        Path moved = outside.resolve(TENANT);
        Files.move(tenantBackup, moved);
        Path keep;
        try (Stream<Path> walk = Files.walk(moved)) {
            keep = walk.filter(Files::isRegularFile).findFirst().orElseThrow();
        }
        WorkspaceTestLinks.dir(tenantBackup, moved);
        FileTime old = FileTime.from(Instant.now().minus(Duration.ofDays(31)));
        try (Stream<Path> walk = Files.walk(session)) {
            for (Path p : walk.sorted(Comparator.comparingInt(Path::getNameCount).reversed()).toList()) {
                Files.setLastModifiedTime(p, old);
            }
        }

        new WorkspaceJanitor(base).sweepExpired(100);

        assertTrue(Files.exists(keep), "联接指向的那个留底文件不许被删（修之前顺着联接删掉了）");
        assertFalse(Files.exists(session), "会话文件夹本身照常清掉");
    }

    private static void deleteRecursively(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}

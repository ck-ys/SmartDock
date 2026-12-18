package com.smartdock.assistant.engine.workspace;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 会话文件整理与回收站（三张板并行 Q1，2026-12-17）：mkdir / rename / move / delete→trash→restore、
 * 重名冲突、过期拒绝、跨会话隔离、路径穿越拒绝、目录移进子树拒绝、台账失败回滚。
 *
 * <p>纯盘 ＋ 内存假台账（{@link FakeLedger}），不连数据库、不碰正式库。</p>
 */
@Tag("local")
class WorkspaceStoreTrashTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;
    private static final String THREAD = "th-organize";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static WorkspaceStore store(Path base, String thread, WorkspaceTrashLedger ledger) {
        return new WorkspaceStore(base, TENANT, USER, thread, ledger);
    }

    private static WorkspaceStore store(Path base, WorkspaceTrashLedger ledger) {
        return store(base, THREAD, ledger);
    }

    private static boolean hasFile(WorkspaceStore store, String path) {
        return store.list().stream().anyMatch(f -> f.path().equals(path));
    }

    private static boolean hasDir(WorkspaceStore store, String path) {
        return store.dirs().stream().anyMatch(d -> d.path().equals(path));
    }

    private static void assertBad(org.junit.jupiter.api.function.Executable action, String contains) {
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, action);
        assertEquals(400, e.status(), "应当是 400：" + e.getMessage());
        assertTrue(e.getMessage().contains(contains), e.getMessage());
    }

    // ---------------------------------------------------------------- 全流程

    @Test
    void 全流程_mkdir_rename_move_delete_restore_且留底原件跟随(@TempDir Path base) throws IOException {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = store(base, ledger);

        // 写两版 -> 改名：备份跟着改名，版本链不断
        assertEquals(1, store.write("notes/a.md", "v1\n").version());
        assertEquals(2, store.write("notes/a.md", "v2\n").version());
        assertEquals("notes/b.md", store.rename("notes/a.md", "b.md"));
        assertFalse(hasFile(store, "notes/a.md"));
        assertTrue(hasFile(store, "notes/b.md"));
        assertEquals(2, store.versions("notes/b.md").size());
        assertEquals("v1\n", store.read("notes/b.md", 1).content());
        assertEquals("v2\n", store.read("notes/b.md", null).content());

        // 上传原件改名：.originals 登记跟着改
        store.writeBytes("notes/orig.txt", "orig".getBytes(StandardCharsets.UTF_8), true);
        assertEquals("notes/kept.txt", store.rename("notes/orig.txt", "kept.txt"));
        assertTrue(store.list().stream().filter(f -> f.path().equals("notes/kept.txt")).findFirst().orElseThrow().original());

        // 新建文件夹（两层）、移动文件到文件夹
        assertEquals("归档/2026", store.mkdir("归档/2026"));
        assertTrue(hasDir(store, "归档"));
        assertTrue(hasDir(store, "归档/2026"));
        assertEquals("归档/2026/b.md", store.move("notes/b.md", "归档/2026"));
        assertFalse(hasFile(store, "notes/b.md"));
        assertTrue(hasFile(store, "归档/2026/b.md"));
        assertEquals(2, store.versions("归档/2026/b.md").size(), "移动后留底跟着搬，版本链还在");
        assertEquals("v1\n", store.read("归档/2026/b.md", 1).content());
        assertEquals("归档/2026/kept.txt", store.move("notes/kept.txt", "归档/2026"));
        assertTrue(store.list().stream().filter(f -> f.path().equals("归档/2026/kept.txt")).findFirst().orElseThrow().original());

        // 目录改名：「助手新建」目录记录跟着改前缀
        store.write("newdir/x.md", "x\n");
        assertTrue(store.dirs().stream().filter(d -> d.path().equals("newdir")).findFirst().orElseThrow().createdByAssistant());
        assertEquals("renamed", store.rename("newdir", "renamed"));
        assertFalse(hasDir(store, "newdir"));
        assertTrue(store.dirs().stream().filter(d -> d.path().equals("renamed")).findFirst().orElseThrow().createdByAssistant());

        // 删除文件 -> 进回收站（会话可见目录之外），/list 不再出现，trash 列表出现
        WorkspaceTrashRecord rec = store.delete("归档/2026/b.md");
        assertNotNull(rec.id());
        assertEquals(36, rec.trashKey().length(), "trashId 是 UUID 字符串");
        assertEquals("归档/2026/b.md", rec.originalPath());
        assertEquals("b.md", rec.name());
        assertFalse(rec.isDir());
        assertEquals("v2\n".getBytes(StandardCharsets.UTF_8).length, rec.sizeBytes());
        assertNotNull(rec.deletedAt());
        assertEquals(rec.deletedAt().plusDays(30), rec.expiresAt(), "30 天保留 = deletedAt + 30 天");

        assertFalse(hasFile(store, "归档/2026/b.md"), "删除后 /list 不再出现");
        Path itemDir = WorkspacePaths.trashItemDir(base, TENANT, USER, THREAD, rec.trashKey());
        assertTrue(Files.isRegularFile(itemDir.resolve("b.md")), "物理文件在回收站条目目录里");
        assertFalse(itemDir.startsWith(WorkspacePaths.sessionDir(base, TENANT, USER, THREAD)),
            "回收站物理目录在会话可见目录之外");
        assertTrue(store.dirs().stream().noneMatch(d -> d.path().startsWith("trash") || d.path().contains("trash")),
            "回收站目录不出现在 dirs 里");

        List<WorkspaceTrashRecord> trash = store.listTrash();
        assertEquals(1, trash.size());
        assertEquals(rec.trashKey(), trash.get(0).trashKey());
        assertEquals("归档/2026/b.md", trash.get(0).originalPath());

        // 恢复：回到原位置，/list 重新出现，trash 清空
        assertEquals("归档/2026/b.md", store.restoreTrash(rec.trashKey()));
        assertTrue(hasFile(store, "归档/2026/b.md"));
        assertEquals("v2\n", store.read("归档/2026/b.md", null).content());
        assertTrue(store.listTrash().isEmpty());
        assertFalse(Files.exists(itemDir), "恢复后回收站条目目录要清掉");

        // 删除整棵目录（含原件文件）-> 恢复 -> 原件标记还在
        WorkspaceTrashRecord dirRec = store.delete("归档");
        assertTrue(dirRec.isDir());
        assertEquals("归档", dirRec.originalPath());
        assertEquals("归档", dirRec.name());
        assertTrue(dirRec.sizeBytes() >= 7L, "目录树字节数含里面的文件");
        assertFalse(hasFile(store, "归档/2026/b.md"));
        assertFalse(hasFile(store, "归档/2026/kept.txt"));
        assertFalse(hasDir(store, "归档/2026"));
        assertEquals(1, store.listTrash().size());
        assertEquals("归档", store.listTrash().get(0).name());

        assertEquals("归档", store.restoreTrash(dirRec.trashKey()));
        assertTrue(hasFile(store, "归档/2026/b.md"));
        assertTrue(hasFile(store, "归档/2026/kept.txt"));
        assertTrue(hasDir(store, "归档/2026"));
        assertTrue(store.list().stream().filter(f -> f.path().equals("归档/2026/kept.txt")).findFirst().orElseThrow().original(),
            "目录恢复后上传原件标记还在");

        // 原件文件单独删除再恢复：还是原件
        WorkspaceTrashRecord origRec = store.delete("归档/2026/kept.txt");
        assertFalse(hasFile(store, "归档/2026/kept.txt"));
        assertEquals("归档/2026/kept.txt", store.restoreTrash(origRec.trashKey()));
        assertEquals("orig", store.read("归档/2026/kept.txt", null).content());
        assertTrue(store.list().stream().filter(f -> f.path().equals("归档/2026/kept.txt")).findFirst().orElseThrow().original());
    }

    @Test
    void 上传原件_删除进回收站再恢复仍是原件_内容不变(@TempDir Path base) {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = store(base, ledger);
        store.writeBytes("orig.txt", "orig-bytes".getBytes(StandardCharsets.UTF_8), true);
        assertTrue(store.list().get(0).original());

        WorkspaceTrashRecord rec = store.delete("orig.txt");
        assertTrue(store.list().isEmpty());
        assertEquals("orig.txt", store.restoreTrash(rec.trashKey()));
        assertEquals("orig-bytes", store.read("orig.txt", null).content());
        assertTrue(store.list().get(0).original());
    }

    // ---------------------------------------------------------------- 冲突与守卫

    @Test
    void 重名冲突_同名文件夹_同名改名_移动占用(@TempDir Path base) {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = store(base, ledger);
        store.mkdir("归档");
        assertBad(() -> store.mkdir("归档"), "同名");

        store.write("a.md", "a");
        store.write("b.md", "b");
        assertBad(() -> store.rename("a.md", "b.md"), "同名文件或文件夹已存在");
        assertBad(() -> store.rename("a.md", "a.html"), "新名字");
        assertBad(() -> store.rename("a.md", "sub/b.md"), "不能带目录");

        store.mkdir("sub");
        store.write("sub/a.md", "c");
        assertBad(() -> store.move("sub/a.md", ""), "同名文件或文件夹已存在");
        assertBad(() -> store.move("a.md", "sub"), "同名文件或文件夹已存在");

        WorkspaceFileException missingTarget = assertThrows(WorkspaceFileException.class,
            () -> store.move("a.md", "不存在"));
        assertEquals(404, missingTarget.status());
        assertTrue(missingTarget.getMessage().contains("目标文件夹不存在"), missingTarget.getMessage());
    }

    @Test
    void 路径穿越与绝对路径一律拒绝(@TempDir Path base) {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = store(base, ledger);
        store.write("a.md", "x");

        assertBad(() -> store.mkdir("../escape"), "..");
        assertBad(() -> store.mkdir("/abs"), "绝对路径");
        assertBad(() -> store.mkdir("C:\\abs"), "绝对路径");
        assertBad(() -> store.mkdir("large_tool_results"), "系统目录");
        assertBad(() -> store.rename("a.md", "../b.md"), "不能带目录");
        assertBad(() -> store.move("a.md", "../escape"), "..");
        assertBad(() -> store.move("a.md", "/abs"), "绝对路径");
        assertBad(() -> store.delete("../escape"), "..");
        assertBad(() -> store.restoreTrash("../escape"), "回收站编号不合法");
        assertBad(() -> store.restoreTrash("a/b"), "回收站编号不合法");
    }

    @Test
    void 跨会话与跨用户隔离(@TempDir Path base) {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore a = store(base, "th-a", ledger);
        WorkspaceStore b = store(base, "th-b", ledger);
        WorkspaceStore other = new WorkspaceStore(base, TENANT, 999L, "th-c", ledger);

        a.write("x.md", "a");
        b.write("x.md", "b");
        WorkspaceTrashRecord recA = a.delete("x.md");

        assertTrue(b.listTrash().isEmpty(), "别的会话看不到这条回收站");
        assertTrue(other.listTrash().isEmpty());
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> b.restoreTrash(recA.trashKey()));
        assertEquals(404, e.status());
        assertTrue(e.getMessage().contains("回收站里没有这一项"), e.getMessage());
        e = assertThrows(WorkspaceFileException.class, () -> other.restoreTrash(recA.trashKey()));
        assertEquals(404, e.status());
        assertTrue(hasFile(b, "x.md"), "B 会话自己的文件不受影响");

        WorkspaceTrashRecord recB = b.delete("x.md");
        assertEquals(1, a.listTrash().size());
        assertEquals(recA.trashKey(), a.listTrash().get(0).trashKey());
        assertEquals(recB.trashKey(), b.listTrash().get(0).trashKey());
        assertTrue(other.listTrash().isEmpty());

        // A 的 x.md 还在回收站里，会话里看不见；恢复后才回来
        assertFalse(hasFile(a, "x.md"));
        assertEquals("x.md", a.restoreTrash(recA.trashKey()));
        assertTrue(hasFile(a, "x.md"));
    }

    @Test
    void 目录移进自身子树拒绝_目录层数与数量上限(@TempDir Path base) {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = store(base, ledger);
        store.mkdir("a");
        store.mkdir("a/b");
        store.mkdir("x/y");
        store.mkdir("z");

        assertBad(() -> store.move("a", "a"), "不能把文件夹移到它自己");
        assertBad(() -> store.move("a", "a/b"), "不能把文件夹移到它自己");

        WorkspaceFileException tooDeep = assertThrows(WorkspaceFileException.class, () -> store.move("z", "x/y"));
        assertEquals(422, tooDeep.status());
        assertEquals(WorkspaceDirs.DIR_LIMIT_MESSAGE, tooDeep.getMessage());

        WorkspaceFileException mkdirDeep = assertThrows(WorkspaceFileException.class, () -> store.mkdir("a/b/c"));
        assertEquals(422, mkdirDeep.status());
        assertEquals(WorkspaceDirs.DIR_LIMIT_MESSAGE, mkdirDeep.getMessage());

        // 同目录移动 = 不动（不是冲突）
        store.write("a/note.md", "n");
        assertEquals("a/note.md", store.move("a/note.md", "a"));
        assertTrue(hasFile(store, "a/note.md"));

        // 目录数量：已有 4 个可见目录（a, a/b, x, x/y, z 一共 5 个），补到 20 个后第 21 个拒绝
        int existing = store.dirs().size();
        for (int i = existing; i < WorkspaceDirs.MAX_DIR_COUNT; i++) {
            store.mkdir("d" + i);
        }
        assertEquals(WorkspaceDirs.MAX_DIR_COUNT, store.dirs().size());
        WorkspaceFileException tooMany = assertThrows(WorkspaceFileException.class, () -> store.mkdir("d-overflow"));
        assertEquals(422, tooMany.status());
        assertEquals(WorkspaceDirs.DIR_LIMIT_MESSAGE, tooMany.getMessage());
    }

    @Test
    void 移动目录_子树子目录沉到第三层拒绝_顶层合法仍可移(@TempDir Path base) throws IOException {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = store(base, ledger);
        store.write("a/b/f.md", "x");
        store.mkdir("x");

        WorkspaceFileException tooDeep = assertThrows(WorkspaceFileException.class, () -> store.move("a", "x"));
        assertEquals(422, tooDeep.status(), tooDeep.getMessage());
        assertEquals(WorkspaceDirs.DIR_LIMIT_MESSAGE, tooDeep.getMessage());
        assertTrue(hasFile(store, "a/b/f.md"), "被拒后原目录和文件不动");
        assertFalse(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, THREAD).resolve("x/a")),
            "目标位置不能出现半移过去的目录");

        store.write("s/f.md", "y");
        assertEquals("x/s", store.move("s", "x"), "没有更深子目录的目录移到第二层仍合法");
        assertTrue(hasFile(store, "x/s/f.md"));
    }

    @Test
    void 恢复复核会话配额_超限留在回收站(@TempDir Path base) throws IOException {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = new WorkspaceStore(base, TENANT, USER, THREAD, 10L, 1000L, 100L, ledger);
        store.write("a.md", "12345");
        WorkspaceTrashRecord rec = store.delete("a.md");
        store.write("b.md", "123456");

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> store.restoreTrash(rec.trashKey()));
        assertEquals(400, e.status(), e.getMessage());
        assertTrue(e.getMessage().contains("这个会话"), e.getMessage());
        Path itemDir = WorkspacePaths.trashItemDir(base, TENANT, USER, THREAD, rec.trashKey());
        assertTrue(Files.isRegularFile(itemDir.resolve("a.md")), "恢复被拒后文件仍在回收站");
        assertNotNull(ledger.find(TENANT, USER, THREAD, rec.trashKey()), "台账行仍在");
        assertFalse(hasFile(store, "a.md"));
        assertEquals(1, store.listTrash().size());
    }

    @Test
    void 恢复复核用户配额_超限留在回收站(@TempDir Path base) throws IOException {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = new WorkspaceStore(base, TENANT, USER, THREAD, 1000L, 10L, 100L, ledger);
        store.write("a.md", "12345");
        WorkspaceTrashRecord rec = store.delete("a.md");
        store.write("b.md", "123456");

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> store.restoreTrash(rec.trashKey()));
        assertEquals(400, e.status(), e.getMessage());
        assertTrue(e.getMessage().contains("这个账号"), e.getMessage());
        Path itemDir = WorkspacePaths.trashItemDir(base, TENANT, USER, THREAD, rec.trashKey());
        assertTrue(Files.isRegularFile(itemDir.resolve("a.md")), "恢复被拒后文件仍在回收站");
        assertNotNull(ledger.find(TENANT, USER, THREAD, rec.trashKey()));
        assertFalse(hasFile(store, "a.md"));
    }

    @Test
    void 恢复复核目录数_删了再建再恢复不能绕过20个上限(@TempDir Path base) throws IOException {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = store(base, ledger);
        for (int i = 0; i < WorkspaceDirs.MAX_DIR_COUNT; i++) {
            store.mkdir("d" + i);
        }
        WorkspaceTrashRecord rec = store.delete("d0");
        store.mkdir("d-new");
        assertEquals(WorkspaceDirs.MAX_DIR_COUNT, store.dirs().size());

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> store.restoreTrash(rec.trashKey()));
        assertEquals(422, e.status(), e.getMessage());
        assertEquals(WorkspaceDirs.DIR_LIMIT_MESSAGE, e.getMessage());
        Path itemDir = WorkspacePaths.trashItemDir(base, TENANT, USER, THREAD, rec.trashKey());
        assertTrue(Files.isDirectory(itemDir.resolve("d0")), "恢复被拒后目录仍在回收站");
        assertNotNull(ledger.find(TENANT, USER, THREAD, rec.trashKey()));
        assertFalse(hasDir(store, "d0"));
    }

    @Test
    void 恢复条目不存在_返回404且不提前建会话目录(@TempDir Path base) throws IOException {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = store(base, ledger);
        LocalDateTime now = LocalDateTime.now(ZONE);
        ledger.insert(new WorkspaceTrashRecord(null, TENANT, USER, THREAD, "missing-key", "a.md", "a.md",
            false, 1L, now, now.plusDays(30)));
        Path sessionDir = WorkspacePaths.sessionDir(base, TENANT, USER, THREAD);
        assertFalse(Files.exists(sessionDir));

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> store.restoreTrash("missing-key"));
        assertEquals(404, e.status(), e.getMessage());
        assertFalse(Files.exists(sessionDir), "校验回收站条目通过前不该先建会话目录");
    }

    @Test
    void 删除台账写失败且原位置被占_文件留在回收站不清掉(@TempDir Path base) throws IOException {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = store(base, ledger);
        store.write("a.md", "a");
        Path target = WorkspacePaths.sessionDir(base, TENANT, USER, THREAD).resolve("a.md");
        ledger.onInsert = () -> {
            try {
                Files.createDirectory(target);    // 模拟回滚前原位置被别的对象占住
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        ledger.failInsert = true;

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> store.delete("a.md"));
        assertEquals(500, e.status(), e.getMessage());
        assertTrue(e.getMessage().contains("不会出现在回收站列表"), e.getMessage());
        assertFalse(e.getMessage().contains("请稍后再试"), "不能让用户以为稍后可在回收站恢复");
        assertFalse(e.getMessage().contains("请刷新后重试"), "不能再让用户刷新重试（文件没有放回原处）");
        assertTrue(Files.isDirectory(target), "占位对象还在");
        Path trashRoot = WorkspacePaths.trashDir(base, TENANT, USER, THREAD);
        List<Path> itemDirs;
        try (var stream = Files.list(trashRoot)) {
            itemDirs = stream.toList();
        }
        assertEquals(1, itemDirs.size(), "回滚失败时不能把回收站条目目录清掉");
        assertTrue(Files.isRegularFile(itemDirs.get(0).resolve("a.md")), "原文件必须完整留在回收站");
        assertEquals("a", Files.readString(itemDirs.get(0).resolve("a.md")));
        assertTrue(ledger.rows.isEmpty(), "台账没写进去");
    }

    // ---------------------------------------------------------------- 过期、清理与回滚

    @Test
    void 过期条目_列表不显示_恢复拒绝_清理只清过期(@TempDir Path base) throws IOException {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = store(base, ledger);
        store.write("a.md", "a");
        WorkspaceTrashRecord recA = store.delete("a.md");
        store.write("b.md", "b");
        WorkspaceTrashRecord recB = store.delete("b.md");

        LocalDateTime now = LocalDateTime.now(ZONE);
        ledger.setExpires(recA.trashKey(), now.minusSeconds(5));

        List<WorkspaceTrashRecord> trash = store.listTrash();
        assertEquals(1, trash.size(), "过期项不在列表里显示");
        assertEquals(recB.trashKey(), trash.get(0).trashKey());

        WorkspaceFileException expired = assertThrows(WorkspaceFileException.class,
            () -> store.restoreTrash(recA.trashKey()));
        assertEquals(400, expired.status());
        assertTrue(expired.getMessage().contains("已过期"), expired.getMessage());

        Path itemA = WorkspacePaths.trashItemDir(base, TENANT, USER, THREAD, recA.trashKey());
        Path itemB = WorkspacePaths.trashItemDir(base, TENANT, USER, THREAD, recB.trashKey());
        assertTrue(Files.isDirectory(itemA));

        int purged = store.purgeExpiredTrash(now.plusSeconds(1), 100);
        assertEquals(1, purged);
        assertFalse(Files.exists(itemA), "过期条目的物理目录被清掉");
        assertNull(ledger.find(TENANT, USER, THREAD, recA.trashKey()), "过期条目的台账行被删掉");
        assertNotNull(ledger.find(TENANT, USER, THREAD, recB.trashKey()), "没过期的不动");
        assertTrue(Files.isDirectory(itemB));
        assertEquals(1, store.listTrash().size());
        assertEquals(0, store.purgeExpiredTrash(now.plusSeconds(1), 100), "再跑一次幂等为 0");

        // 物理目录已经不在（上次删了一半）也照样把台账删掉
        ledger.setExpires(recB.trashKey(), now.minusSeconds(5));
        try (var walk = Files.walk(itemB)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
        assertEquals(1, store.purgeExpiredTrash(now.plusSeconds(1), 100));
        assertNull(ledger.find(TENANT, USER, THREAD, recB.trashKey()));
    }

    @Test
    void 删除台账写失败_文件放回原处_原件登记还原(@TempDir Path base) throws IOException {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = store(base, ledger);
        store.write("a.md", "a");
        store.writeBytes("orig.txt", "o".getBytes(StandardCharsets.UTF_8), true);
        int rowsBefore = ledger.rows.size();

        ledger.failInsert = true;
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> store.delete("a.md"));
        assertEquals(500, e.status());
        assertTrue(e.getMessage().contains("回收站台账没记上"), e.getMessage());
        assertTrue(hasFile(store, "a.md"), "文件必须回到会话里");
        assertEquals(rowsBefore, ledger.rows.size());
        assertTrue(trashDirHasNoEntries(base), "回收站条目目录不能留下垃圾");

        WorkspaceFileException e2 = assertThrows(WorkspaceFileException.class, () -> store.delete("orig.txt"));
        assertEquals(500, e2.status());
        assertTrue(hasFile(store, "orig.txt"));
        assertTrue(store.list().stream().filter(f -> f.path().equals("orig.txt")).findFirst().orElseThrow().original(),
            "原件登记必须还原");

        ledger.failInsert = false;
        WorkspaceTrashRecord rec = store.delete("a.md");
        assertFalse(hasFile(store, "a.md"));
        assertEquals("a.md", store.restoreTrash(rec.trashKey()));
        assertTrue(hasFile(store, "a.md"));
    }

    @Test
    void 恢复台账删失败_文件移回回收站_两处仍一致(@TempDir Path base) throws IOException {
        FakeLedger ledger = new FakeLedger();
        WorkspaceStore store = store(base, ledger);
        store.write("a.md", "a");
        WorkspaceTrashRecord rec = store.delete("a.md");
        Path itemDir = WorkspacePaths.trashItemDir(base, TENANT, USER, THREAD, rec.trashKey());

        ledger.failDelete = true;
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> store.restoreTrash(rec.trashKey()));
        assertEquals(500, e.status());
        assertTrue(e.getMessage().contains("回收站台账没更新成功"), e.getMessage());
        assertFalse(hasFile(store, "a.md"), "恢复失败后文件不能凭空出现在会话里");
        assertTrue(Files.exists(itemDir.resolve("a.md")), "文件移回回收站");
        assertNotNull(ledger.find(TENANT, USER, THREAD, rec.trashKey()), "台账行还在");
        assertEquals(1, store.listTrash().size());

        ledger.failDelete = false;
        assertEquals("a.md", store.restoreTrash(rec.trashKey()));
        assertTrue(hasFile(store, "a.md"));
        assertTrue(store.listTrash().isEmpty());
    }

    private static boolean trashDirHasNoEntries(Path base) throws IOException {
        Path dir = WorkspacePaths.trashDir(base, TENANT, USER, THREAD);
        if (!Files.exists(dir)) {
            return true;
        }
        try (var stream = Files.list(dir)) {
            return stream.findAny().isEmpty();
        }
    }

    // ---------------------------------------------------------------- 假台账

    /**
     * 内存假台账：按 (tenant, userId, thread) 过滤（模拟 Mapper 的归属谓词）；可注入 insert / delete 失败。
     */
    static final class FakeLedger implements WorkspaceTrashLedger {

        final Map<String, WorkspaceTrashRecord> rows = new LinkedHashMap<>();
        long seq = 1L;
        boolean failInsert;
        boolean failDelete;
        Runnable onInsert;

        @Override
        public Long insert(WorkspaceTrashRecord record) {
            Runnable hook = onInsert;
            onInsert = null;
            if (hook != null) {
                hook.run();
            }
            if (failInsert) {
                throw new IllegalStateException("fake insert failed");
            }
            WorkspaceTrashRecord saved = record.withId(seq++);
            rows.put(saved.trashKey(), saved);
            return saved.id();
        }

        @Override
        public List<WorkspaceTrashRecord> listBySession(String tenantId, Long userId, String threadId) {
            List<WorkspaceTrashRecord> out = new ArrayList<>();
            for (WorkspaceTrashRecord r : rows.values()) {
                if (owned(r, tenantId, userId, threadId)) {
                    out.add(r);
                }
            }
            return out;
        }

        @Override
        public WorkspaceTrashRecord find(String tenantId, Long userId, String threadId, String trashKey) {
            WorkspaceTrashRecord r = rows.get(trashKey);
            return owned(r, tenantId, userId, threadId) ? r : null;
        }

        @Override
        public void delete(String tenantId, Long userId, String threadId, String trashKey) {
            if (failDelete) {
                throw new IllegalStateException("fake delete failed");
            }
            WorkspaceTrashRecord r = rows.get(trashKey);
            if (owned(r, tenantId, userId, threadId)) {
                rows.remove(trashKey);
            }
        }

        @Override
        public void deleteBySession(String tenantId, Long userId, String threadId) {
            if (failDelete) {
                throw new IllegalStateException("fake delete failed");
            }
            rows.entrySet().removeIf(e -> owned(e.getValue(), tenantId, userId, threadId));
        }

        @Override
        public void deleteByUser(String tenantId, Long userId) {
            if (failDelete) {
                throw new IllegalStateException("fake delete failed");
            }
            rows.entrySet().removeIf(e -> {
                WorkspaceTrashRecord r = e.getValue();
                return r != null && Objects.equals(r.tenantId(), tenantId) && Objects.equals(r.userId(), userId);
            });
        }

        @Override
        public List<WorkspaceTrashRecord> listExpired(LocalDateTime now, int limit) {
            List<WorkspaceTrashRecord> out = new ArrayList<>();
            for (WorkspaceTrashRecord r : rows.values()) {
                if (r.expiresAt() != null && !r.expiresAt().isAfter(now)) {
                    out.add(r);
                }
            }
            out.sort(Comparator.comparing(WorkspaceTrashRecord::expiresAt));
            if (out.size() > limit) {
                return new ArrayList<>(out.subList(0, limit));
            }
            return out;
        }

        @Override
        public void deleteById(Long id) {
            if (failDelete) {
                throw new IllegalStateException("fake delete failed");
            }
            rows.entrySet().removeIf(e -> Objects.equals(e.getValue().id(), id));
        }

        void setExpires(String trashKey, LocalDateTime expiresAt) {
            WorkspaceTrashRecord r = rows.get(trashKey);
            rows.put(trashKey, new WorkspaceTrashRecord(r.id(), r.tenantId(), r.userId(), r.threadId(), r.trashKey(),
                r.originalPath(), r.name(), r.isDir(), r.sizeBytes(), r.deletedAt(), expiresAt));
        }

        private static boolean owned(WorkspaceTrashRecord r, String tenantId, Long userId, String threadId) {
            return r != null && Objects.equals(r.tenantId(), tenantId) && Objects.equals(r.userId(), userId)
                && Objects.equals(r.threadId(), threadId);
        }
    }
}

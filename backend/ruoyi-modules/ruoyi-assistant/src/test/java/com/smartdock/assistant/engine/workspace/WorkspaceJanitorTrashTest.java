package com.smartdock.assistant.engine.workspace;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回收站 30 天清理（三张板并行 Q1，2026-12-17）：{@link WorkspaceJanitor} 按台账过期时间清物理目录与台账行，
 * 按会话段隔离、幂等（物理目录已不在也删台账）、未过期不动；{@code sweepExpired} 顺带清一批但不计入会话数。
 */
@Tag("local")
class WorkspaceJanitorTrashTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Test
    void 清理过期回收站_删物理目录和台账_按会话隔离_幂等(@TempDir Path base) throws IOException {
        WorkspaceStoreTrashTest.FakeLedger ledger = new WorkspaceStoreTrashTest.FakeLedger();
        WorkspaceStore a = new WorkspaceStore(base, TENANT, USER, "th-jan-a", ledger);
        WorkspaceStore b = new WorkspaceStore(base, TENANT, USER, "th-jan-b", ledger);
        a.write("a.md", "a");
        b.write("b.md", "b");
        WorkspaceTrashRecord recA = a.delete("a.md");
        WorkspaceTrashRecord recB = b.delete("b.md");
        LocalDateTime now = LocalDateTime.now(ZONE);
        ledger.setExpires(recA.trashKey(), now.minusSeconds(5));

        Path itemA = WorkspacePaths.trashItemDir(base, TENANT, USER, "th-jan-a", recA.trashKey());
        Path itemB = WorkspacePaths.trashItemDir(base, TENANT, USER, "th-jan-b", recB.trashKey());
        assertTrue(Files.isDirectory(itemA));
        assertTrue(Files.isDirectory(itemB));

        WorkspaceJanitor janitor = new WorkspaceJanitor(base, ledger);
        assertEquals(1, janitor.sweepExpiredTrash(10));
        assertFalse(Files.exists(itemA), "过期条目的物理目录被清掉");
        assertNull(ledger.find(TENANT, USER, "th-jan-a", recA.trashKey()), "过期条目的台账行被删掉");
        assertTrue(Files.isDirectory(itemB), "别的会话的未过期条目不动");
        assertNotNull(ledger.find(TENANT, USER, "th-jan-b", recB.trashKey()));
        assertEquals(0, janitor.sweepExpiredTrash(10), "再跑一次幂等为 0");

        // 物理目录已经不在：台账行照样清掉（幂等）
        ledger.setExpires(recB.trashKey(), now.minusSeconds(5));
        try (var walk = Files.walk(itemB)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
        assertFalse(Files.exists(itemB));
        assertEquals(1, janitor.sweepExpiredTrash(10));
        assertNull(ledger.find(TENANT, USER, "th-jan-b", recB.trashKey()));
    }

    @Test
    void sweepExpired顺带清回收站_回收站条数不计入会话数(@TempDir Path base) {
        WorkspaceStoreTrashTest.FakeLedger ledger = new WorkspaceStoreTrashTest.FakeLedger();
        WorkspaceStore a = new WorkspaceStore(base, TENANT, USER, "th-jan-c", ledger);
        a.write("a.md", "a");
        WorkspaceTrashRecord rec = a.delete("a.md");
        LocalDateTime now = LocalDateTime.now(ZONE);
        ledger.setExpires(rec.trashKey(), now.minusSeconds(5));
        Path itemDir = WorkspacePaths.trashItemDir(base, TENANT, USER, "th-jan-c", rec.trashKey());
        assertTrue(Files.isDirectory(itemDir));

        // 会话文件夹刚动过（未过期），只有回收站条目过期：清掉 1 条回收站，但会话删数仍是 0
        WorkspaceJanitor janitor = new WorkspaceJanitor(base, ledger);
        assertEquals(0, janitor.sweepExpired(100));
        assertFalse(Files.exists(itemDir));
        assertNull(ledger.find(TENANT, USER, "th-jan-c", rec.trashKey()));
    }

    @Test
    void 个人数据清除_回收站物理文件与台账行一并清掉_别的用户与租户不动(@TempDir Path base) throws IOException {
        WorkspaceStoreTrashTest.FakeLedger ledger = new WorkspaceStoreTrashTest.FakeLedger();
        WorkspaceStore mine = new WorkspaceStore(base, TENANT, USER, "th-purge", ledger);
        mine.write("a.md", "a");
        mine.write("keep.md", "keep");
        WorkspaceTrashRecord rec = mine.delete("a.md");
        Path itemDir = WorkspacePaths.trashItemDir(base, TENANT, USER, "th-purge", rec.trashKey());
        assertTrue(Files.isRegularFile(itemDir.resolve("a.md")));

        WorkspaceStore otherUser = new WorkspaceStore(base, TENANT, 8L, "th-other", ledger);
        otherUser.write("b.md", "b");
        WorkspaceTrashRecord recOtherUser = otherUser.delete("b.md");
        Path otherUserItem = WorkspacePaths.trashItemDir(base, TENANT, 8L, "th-other", recOtherUser.trashKey());

        WorkspaceStore otherTenant = new WorkspaceStore(base, "other-tenant", USER, "th-tenant", ledger);
        otherTenant.write("c.md", "c");
        WorkspaceTrashRecord recOtherTenant = otherTenant.delete("c.md");
        Path otherTenantItem = WorkspacePaths.trashItemDir(base, "other-tenant", USER, "th-tenant",
            recOtherTenant.trashKey());

        int files = new WorkspaceJanitor(base, ledger).purgeUserFiles(TENANT, USER);
        assertEquals(2, files, "会话里的 keep.md 与回收站里的 a.md 都算删除文件");
        assertFalse(Files.exists(itemDir), "该用户的回收站物理目录被删");
        assertNull(ledger.find(TENANT, USER, "th-purge", rec.trashKey()), "该用户的回收站台账行被删");
        assertTrue(Files.isRegularFile(otherUserItem.resolve("b.md")), "别的用户的回收站文件不动");
        assertNotNull(ledger.find(TENANT, 8L, "th-other", recOtherUser.trashKey()));
        assertTrue(Files.isRegularFile(otherTenantItem.resolve("c.md")), "别的租户的回收站文件不动");
        assertNotNull(ledger.find("other-tenant", USER, "th-tenant", recOtherTenant.trashKey()));
    }

    @Test
    void 草稿会话清理_回收站物理目录与台账行一并清掉_别的会话不动(@TempDir Path base) throws IOException {
        WorkspaceStoreTrashTest.FakeLedger ledger = new WorkspaceStoreTrashTest.FakeLedger();
        WorkspaceStore draft = new WorkspaceStore(base, TENANT, USER, "th-draft", ledger);
        draft.write("a.md", "a");
        WorkspaceTrashRecord rec = draft.delete("a.md");
        Path itemDir = WorkspacePaths.trashItemDir(base, TENANT, USER, "th-draft", rec.trashKey());
        assertTrue(Files.isRegularFile(itemDir.resolve("a.md")));

        WorkspaceStore keep = new WorkspaceStore(base, TENANT, USER, "th-keep", ledger);
        keep.write("b.md", "b");
        WorkspaceTrashRecord recKeep = keep.delete("b.md");
        Path keepItem = WorkspacePaths.trashItemDir(base, TENANT, USER, "th-keep", recKeep.trashKey());

        WorkspaceJanitor janitor = new WorkspaceJanitor(base, ledger);
        assertTrue(janitor.deleteDraftSessionDirs(TENANT, USER, "th-draft"));
        assertFalse(Files.exists(itemDir), "草稿会话回收站物理目录被删");
        assertNull(ledger.find(TENANT, USER, "th-draft", rec.trashKey()), "草稿会话回收站台账行被删");
        assertTrue(Files.isRegularFile(keepItem.resolve("b.md")), "别的会话的回收站文件不动");
        assertNotNull(ledger.find(TENANT, USER, "th-keep", recKeep.trashKey()));

        int files = janitor.purgeUserFiles(TENANT, USER);
        assertTrue(files >= 1, "清理用户时把剩余回收站里的 b.md 也算上并清掉");
        assertFalse(Files.exists(keepItem));
        assertNull(ledger.find(TENANT, USER, "th-keep", recKeep.trashKey()));
    }

    @Test
    void 未过期回收站不动_没有台账的旧清理器不带回收站(@TempDir Path base) {
        WorkspaceStoreTrashTest.FakeLedger ledger = new WorkspaceStoreTrashTest.FakeLedger();
        WorkspaceStore a = new WorkspaceStore(base, TENANT, USER, "th-jan-d", ledger);
        a.write("a.md", "a");
        WorkspaceTrashRecord rec = a.delete("a.md");
        Path itemDir = WorkspacePaths.trashItemDir(base, TENANT, USER, "th-jan-d", rec.trashKey());

        assertEquals(0, new WorkspaceJanitor(base, ledger).sweepExpiredTrash(10));
        assertTrue(Files.isDirectory(itemDir));
        assertNotNull(ledger.find(TENANT, USER, "th-jan-d", rec.trashKey()));

        // 旧构造器（无台账）：不碰回收站
        assertEquals(0, new WorkspaceJanitor(base).sweepExpiredTrash(10));
        assertTrue(Files.isDirectory(itemDir));
    }
}

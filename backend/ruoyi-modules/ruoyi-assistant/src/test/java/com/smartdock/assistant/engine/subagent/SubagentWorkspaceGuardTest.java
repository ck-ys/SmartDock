package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.engine.workspace.WorkspaceDirs;
import com.smartdock.assistant.engine.workspace.WorkspaceFile;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashRecord;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WorkspaceStore 子智能体目录隔离与配额守卫（2026-12-19 回归审查，生产修复已在工作区）。
 *
 * <p>父会话（普通 scope）不能看/读/建/移/删/恢复 {@code subagents/...}（大小写变体同口径）；
 * 子体 scope 可正常读写自己的 {@code subagents/<slug>/}，且有独立会话配额、不挤占父会话额度、
 * 不逃出用户配额。</p>
 */
@Tag("local")
class SubagentWorkspaceGuardTest {

    private static final String TENANT = "000000";
    private static final Long USER = 9L;
    private static final String PARENT = "parent-guard";

    private static WorkspaceStore parent(Path base) {
        return new WorkspaceStore(base, TENANT, USER, PARENT);
    }

    private static WorkspaceStore child(Path base, String slug, String runId) {
        return WorkspaceStore.forSubagent(base, TENANT, USER, PARENT, slug, SubagentKey.childKey(PARENT, runId));
    }

    private static final String SUBAGENT_GUARD_MSG = "子智能体工作目录不能从父会话直接访问";

    private static void assertRejected400(org.junit.jupiter.api.function.Executable call, String what) {
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, call, what + " 必须拒绝");
        assertEquals(400, e.status(), what + " 应回 400：" + e.getMessage());
    }

    private static void assertSubagentRejected(org.junit.jupiter.api.function.Executable call, String what) {
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, call, what + " 必须拒绝");
        assertEquals(400, e.status(), what + " 应回 400：" + e.getMessage());
        assertTrue(e.getMessage().contains(SUBAGENT_GUARD_MSG),
            what + " 应命中子体目录守卫（不是巧合撞上同名文件）：" + e.getMessage());
    }

    @Test
    void parentListAndDirsHideSubagentTreeWhileChildSeesOwnFiles(@TempDir Path base) {
        WorkspaceStore parent = parent(base);
        WorkspaceStore child = child(base, "general-purpose", "run-list");
        child.write("notes.md", "child notes\n");
        child.write("sub/a.md", "nested\n");
        child.mkdir("empty-dir");
        parent.write("mine.md", "parent\n");
        parent.mkdir("notes");

        List<String> parentFiles = parent.list().stream().map(WorkspaceFile::path).toList();
        assertEquals(List.of("mine.md"), parentFiles, "父清单只列自己的文件，不列 subagents 树");
        List<String> parentDirs = parent.dirs().stream().map(WorkspaceDirs.DirInfo::path).toList();
        assertEquals(List.of("notes"), parentDirs, "父目录清单不列 subagents 及其子目录/文件");

        List<String> childFiles = child.list().stream().map(WorkspaceFile::path).toList();
        assertEquals(List.of("notes.md", "sub/a.md"), childFiles, "子体清单看得到自己的文件");
        List<String> childDirs = child.dirs().stream().map(WorkspaceDirs.DirInfo::path).toList();
        assertTrue(childDirs.contains("sub"), "子体目录清单看得到自己的子目录");
        assertTrue(childDirs.contains("empty-dir"));
    }

    @Test
    void parentCannotReadLocateOrStampSubagentPathsInAnyCase(@TempDir Path base) throws Exception {
        WorkspaceStore parent = parent(base);
        WorkspaceStore child = child(base, "general-purpose", "run-read");
        child.write("notes.md", "secret child content\n");

        List<String> variants = List.of(
            "subagents/general-purpose/notes.md",
            "SUBAGENTS/general-purpose/notes.md",
            "SubAgents/general-purpose/notes.md",
            "subagents/general-purpose/NOTES.MD");
        for (String path : variants) {
            assertSubagentRejected(() -> parent.read(path, null), "read " + path);
            assertSubagentRejected(() -> parent.locateForToolRead(path), "locateForToolRead " + path);
            assertSubagentRejected(() -> parent.stampOf(path), "stampOf " + path);
            assertSubagentRejected(() -> parent.write(path, "hack"), "write " + path);
        }
        assertSubagentRejected(() -> parent.locateForToolRead("subagents"), "locateForToolRead subagents dir");
        assertSubagentRejected(() -> parent.locateForToolRead("SUBAGENTS/"), "locateForToolRead SUBAGENTS/");
        assertSubagentRejected(() -> parent.read("SUBAGENTS/general-purpose/notes.md", null), "read must not fall back");

        // 父会话自己的文件照常可读（守卫不误伤普通路径）
        parent.write("own.md", "own\n");
        assertEquals("own\n", parent.read("own.md", null).content());
    }

    @Test
    void parentMutationsAndTrashRestoreRejectSubagentTargetsIncludingCaseVariants(@TempDir Path base) {
        StubLedger ledger = new StubLedger();
        WorkspaceStore parent = new WorkspaceStore(base, TENANT, USER, PARENT, ledger);
        WorkspaceStore child = child(base, "general-purpose", "run-mut");
        child.write("notes.md", "child\n");
        parent.write("a.md", "a\n");

        for (String dir : List.of("subagents", "subagents/x", "SUBAGENTS", "SUBAGENTS/general-purpose", "SubAgents/x")) {
            assertSubagentRejected(() -> parent.mkdir(dir), "mkdir " + dir);
        }
        for (String targetDir : List.of("subagents", "SUBAGENTS/general-purpose", "SubAgents")) {
            assertSubagentRejected(() -> parent.move("a.md", targetDir), "move target " + targetDir);
        }
        assertSubagentRejected(() -> parent.move("SUBAGENTS/general-purpose/notes.md", ""), "move source from subagents");
        assertSubagentRejected(() -> parent.rename("subagents/general-purpose/notes.md", "x.md"), "rename subagents file");
        assertSubagentRejected(() -> parent.rename("SUBAGENTS/general-purpose/notes.md", "x.md"), "rename SUBAGENTS file");
        assertSubagentRejected(() -> parent.delete("subagents/general-purpose/notes.md"), "delete subagents file");
        assertSubagentRejected(() -> parent.delete("SubAgents/general-purpose/notes.md"), "delete SubAgents file");

        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
        ledger.put(new WorkspaceTrashRecord(null, TENANT, USER, PARENT, "trash-1",
            "subagents/general-purpose/notes.md", "notes.md", false, 6, now, now.plusDays(30)));
        assertSubagentRejected(() -> parent.restoreTrash("trash-1"), "restoreTrash subagents");
        ledger.put(new WorkspaceTrashRecord(null, TENANT, USER, PARENT, "trash-2",
            "SubAgents/general-purpose/notes.md", "notes.md", false, 6, now, now.plusDays(30)));
        assertSubagentRejected(() -> parent.restoreTrash("trash-2"), "restoreTrash SubAgents");

        assertTrue(Files.exists(parent.sessionDir().resolve("a.md")), "被拒的 move 不能真的搬走父会话文件");
        assertTrue(Files.exists(child.sessionDir().resolve("notes.md")), "子体文件仍在原处");
    }

    @Test
    void childScopeReadsWritesOwnSubagentDirUnderParent(@TempDir Path base) {
        WorkspaceStore parent = parent(base);
        WorkspaceStore child = child(base, "general-purpose", "run-own");
        child.write("notes.md", "v1\n");
        child.write("notes.md", "v2\n");
        assertEquals("v2\n", child.read("notes.md", null).content());
        assertEquals(2, child.versions("notes.md").size(), "子体版本链正常");
        child.edit("notes.md", "v2", "v3");
        assertEquals("v3\n", child.read("notes.md", null).content());
        assertTrue(Files.isRegularFile(parent.sessionDir().resolve("subagents/" + PARENT + "/general-purpose/notes.md")),
            "物理位置固定在父会话 subagents/<父任务号>/<slug>/ 下");
        assertTrue(parent.list().isEmpty(), "父清单仍看不到子体文件");
    }

    @Test
    void parentSessionQuotaExcludesSubagentFilesAndChildQuotaCountsOwnDir(@TempDir Path base) {
        WorkspaceStore parent = new WorkspaceStore(base, TENANT, USER, PARENT, 40L, 500L, 10_000L);
        WorkspaceStore child = WorkspaceStore.forSubagent(base, TENANT, USER, PARENT, "general-purpose",
            SubagentKey.childKey(PARENT, "run-quota"), 500L, 500L, 10_000L, null);
        child.write("c.md", "c".repeat(60)); // 子体 60 字节：不挤占父会话 40 字节会话配额
        parent.write("p.md", "p".repeat(30));
        assertEquals("p".repeat(30), parent.read("p.md", null).content());
        assertRejected400(() -> parent.write("q.md", "q".repeat(15)),
            "父会话自己的文件仍按 40 字节上限管（30+15>40）");

        // 子体自己的会话配额只算自己目录：60+60 > 100
        WorkspaceStore childSmall = WorkspaceStore.forSubagent(base.resolve("c2"), TENANT, USER, PARENT,
            "general-purpose", SubagentKey.childKey(PARENT, "run-quota-2"), 100L, 500L, 10_000L, null);
        childSmall.write("x.md", "x".repeat(60));
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
            () -> childSmall.write("y.md", "y".repeat(60)));
        assertEquals(400, e.status());
        assertTrue(e.getMessage().contains("这个会话的文件已经超过"), "应命中子体会话配额：" + e.getMessage());
    }

    @Test
    void userQuotaStillCountsSubagentFiles(@TempDir Path base) {
        WorkspaceStore parent = new WorkspaceStore(base, TENANT, USER, PARENT, 10_000L, 100L, 10_000L);
        WorkspaceStore child = WorkspaceStore.forSubagent(base, TENANT, USER, PARENT, "general-purpose",
            SubagentKey.childKey(PARENT, "run-uq"), 10_000L, 100L, 10_000L, null);
        child.write("c.md", "c".repeat(60));
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
            () -> parent.write("p.md", "p".repeat(50)));
        assertEquals(400, e.status());
        assertTrue(e.getMessage().contains("这个账号的文件已经超过"),
            "用户配额不能漏计子体文件（60+50>100）：" + e.getMessage());
        parent.write("p.md", "p".repeat(40)); // 60+40=100 恰好不超
        assertEquals("p".repeat(40), parent.read("p.md", null).content());
    }

    private static final class StubLedger implements WorkspaceTrashLedger {
        private final Map<String, WorkspaceTrashRecord> rows = new HashMap<>();

        void put(WorkspaceTrashRecord record) {
            rows.put(record.trashKey(), record);
        }

        @Override
        public Long insert(WorkspaceTrashRecord record) {
            WorkspaceTrashRecord saved = record.withId(1L);
            rows.put(saved.trashKey(), saved);
            return saved.id();
        }

        @Override
        public List<WorkspaceTrashRecord> listBySession(String tenantId, Long userId, String threadId) {
            return new ArrayList<>(rows.values());
        }

        @Override
        public WorkspaceTrashRecord find(String tenantId, Long userId, String threadId, String trashKey) {
            return rows.get(trashKey);
        }

        @Override
        public void delete(String tenantId, Long userId, String threadId, String trashKey) {
            rows.remove(trashKey);
        }

        @Override
        public void deleteBySession(String tenantId, Long userId, String threadId) {
            rows.clear();
        }

        @Override
        public void deleteByUser(String tenantId, Long userId) {
            rows.clear();
        }

        @Override
        public List<WorkspaceTrashRecord> listExpired(LocalDateTime now, int limit) {
            return List.of();
        }

        @Override
        public void deleteById(Long id) {
        }
    }
}

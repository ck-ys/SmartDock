package com.smartdock.assistant.engine.workspace;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 项目共享工作区（契约 §3.8 / §4 / 设计 §2.5；P1-4）：同项目多任务共享同一目录、
 * 项目 50MB 配额按项目总量算且文案说「这个项目」、账号 500MB 只算一次、
 * 子智能体新目录布局（{@code subagents/<父任务号>/<slug>}）与项目/普通配额根、以及路径转义。
 */
@Tag("local")
class WorkspaceProjectSharingTest {

    private static final String TENANT = "000000";
    private static final Long USER = 9L;
    private static final String PROJECT_KEY = "proj-shared-key";

    private static WorkspaceStore project(Path base, String threadId, long sessionLimit, long userLimit) {
        return new WorkspaceStore(base, TENANT, USER, PROJECT_KEY, threadId, true, sessionLimit, userLimit,
            10_000L, null);
    }

    private static WorkspaceStore projectWithLedger(Path base, String threadId, WorkspaceTrashLedger ledger) {
        return new WorkspaceStore(base, TENANT, USER, PROJECT_KEY, threadId, true,
            10_000_000L, 10_000_000L, 10_000_000L, ledger);
    }

    @Test
    void 同项目两条任务共享同一工作区目录_一条任务的文件另一条可见(@TempDir Path base) {
        WorkspaceStore taskA = project(base, "task-a", 10_000_000L, 100_000_000L);
        WorkspaceStore taskB = project(base, "task-b", 10_000_000L, 100_000_000L);

        taskA.write("a.md", "from A");
        assertTrue(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY).resolve("a.md")),
            "物理目录按 workspaceKey 落盘");
        assertFalse(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, "task-a")),
            "不能再落到任务自己的 threadId 目录");
        assertFalse(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, "task-b")));

        List<String> pathsB = taskB.list().stream().map(WorkspaceFile::path).toList();
        assertEquals(List.of("a.md"), pathsB, "另一条任务看得到共享目录里的文件");
        assertEquals("from A", taskB.read("a.md", null).content());

        taskB.write("b.md", "from B");
        List<String> pathsA = taskA.list().stream().map(WorkspaceFile::path).sorted().toList();
        assertEquals(List.of("a.md", "b.md"), pathsA);
    }

    @Test
    void 任务级删除只进回收站_不删共享目录与其它任务文件(@TempDir Path base) throws Exception {
        MemoryLedger ledger = new MemoryLedger();
        WorkspaceStore taskA = projectWithLedger(base, "task-a", ledger);
        WorkspaceStore taskB = projectWithLedger(base, "task-b", ledger);
        taskA.write("a.md", "A content");
        taskB.write("b.md", "B content");

        WorkspaceTrashRecord trashed = taskA.delete("a.md");
        assertEquals("a.md", trashed.originalPath());
        assertFalse(taskA.list().stream().anyMatch(f -> f.path().equals("a.md")));
        assertTrue(Files.exists(taskB.sessionDir().resolve("b.md")),
            "删一条任务里的文件不能动共享目录里其它任务的文件");
        assertEquals("B content", Files.readString(taskB.sessionDir().resolve("b.md"), StandardCharsets.UTF_8));
        assertTrue(Files.isDirectory(WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY)));
    }

    @Test
    void 项目配额50MB按共享目录总量算_文案说这个项目_边界精确(@TempDir Path base) {
        WorkspaceStore taskA = project(base, "task-a", 100L, 100_000L);
        WorkspaceStore taskB = project(base, "task-b", 100L, 100_000L);

        taskA.write("a.md", "a".repeat(60));
        WorkspaceFileException over = assertThrows(WorkspaceFileException.class,
            () -> taskB.write("b.md", "b".repeat(50)), "60+50 > 100 必须超");
        assertEquals(400, over.status());
        assertTrue(over.getMessage().contains("这个项目的文件已经超过"), over.getMessage());
        assertFalse(over.getMessage().contains("这个会话"), "项目配额文案不能说成这个会话：" + over.getMessage());

        taskB.write("b.md", "b".repeat(40)); // 60+40 == 100 恰好不超
        assertTrue(Files.exists(taskB.sessionDir().resolve("b.md")));

        WorkspaceFileException aOver = assertThrows(WorkspaceFileException.class,
            () -> taskA.write("a.md", "a".repeat(61)), "覆盖也要按项目总量核（100-60+61>100）");
        assertTrue(aOver.getMessage().contains("这个项目"));
    }

    @Test
    void 普通会话配额独立且文案说这个会话(@TempDir Path base) {
        WorkspaceStore project = project(base, "task-a", 10_000L, 100_000L);
        project.write("p.md", "p".repeat(80));
        WorkspaceStore normal = new WorkspaceStore(base, TENANT, USER, "plain-th", 100L, 100_000L, 10_000L);

        normal.write("n.md", "n".repeat(60)); // 普通会话配额不看项目目录
        WorkspaceFileException over = assertThrows(WorkspaceFileException.class,
            () -> normal.write("m.md", "m".repeat(50)));
        assertTrue(over.getMessage().contains("这个会话的文件已经超过"), over.getMessage());
        assertFalse(over.getMessage().contains("这个项目"));
    }

    @Test
    void 账号配额把项目文件只算一次_跨任务与普通会话共享(@TempDir Path base) {
        WorkspaceStore taskA = project(base, "task-a", 10_000L, 200L);
        WorkspaceStore taskB = project(base, "task-b", 10_000L, 200L);

        taskA.write("a.md", "a".repeat(100));
        taskB.write("b.md", "b".repeat(60)); // 若重复计数 100*2+60 > 200 会误拒

        WorkspaceFileException over = assertThrows(WorkspaceFileException.class,
            () -> taskB.write("c.md", "c".repeat(41)), "100+60+41 = 201 > 200");
        assertTrue(over.getMessage().contains("这个账号的文件已经超过"), over.getMessage());

        WorkspaceStore normal = new WorkspaceStore(base, TENANT, USER, "plain", 10_000L, 200L, 10_000L);
        normal.write("n.md", "n".repeat(40)); // 160+40 == 200 恰好不超
        assertThrows(WorkspaceFileException.class, () -> normal.write("m.md", "m".repeat(1)));
    }

    @Test
    void 项目子体配额根是项目共享目录_父子互相计入且文案说这个项目(@TempDir Path base) throws Exception {
        // 场景一：父先写 40，子体写 50 可过，再写 20 超（40+50+20 > 100）→「这个项目」
        Path base1 = base.resolve("c1");
        WorkspaceStore parent = project(base1, "task-1", 100L, 100_000L);
        parent.write("p.md", "p".repeat(40));
        WorkspaceStore child = WorkspaceStore.forSubagent(base1, TENANT, USER, PROJECT_KEY, "task-1",
            "gen", "child-key-1", true, 100L, 100_000L, 1000L, null);
        assertTrue(child.subagentScope());
        assertTrue(child.projectScope());
        assertEquals(WorkspacePaths.sessionDir(base1, TENANT, USER, PROJECT_KEY)
                .resolve("subagents").resolve("task-1").resolve("gen"), child.sessionDir());
        child.write("c.md", "c".repeat(50)); // 40+50=90 <= 100
        WorkspaceFileException over = assertThrows(WorkspaceFileException.class,
            () -> child.write("d.md", "d".repeat(20)));
        assertTrue(over.getMessage().contains("这个项目的文件已经超过"), over.getMessage());
        assertFalse(over.getMessage().contains("这个会话"));

        // 场景二：子体先写 60，父再写 50 → 110 > 100 被拒（父配额根含项目子体文件）
        Path base2 = base.resolve("c2");
        WorkspaceStore parent2 = project(base2, "task-2", 100L, 100_000L);
        WorkspaceStore child2 = WorkspaceStore.forSubagent(base2, TENANT, USER, PROJECT_KEY, "task-2",
            "gen", "child-key-2", true, 100L, 100_000L, 1000L, null);
        child2.write("c.md", "c".repeat(60));
        WorkspaceFileException parentOver = assertThrows(WorkspaceFileException.class,
            () -> parent2.write("p.md", "p".repeat(50)));
        assertTrue(parentOver.getMessage().contains("这个项目"), parentOver.getMessage());
    }

    @Test
    void 普通子体配额独立于父会话_文案说这个会话(@TempDir Path base) {
        Path base1 = base.resolve("n1");
        WorkspaceStore parent = new WorkspaceStore(base1, TENANT, USER, "parent-th", 100L, 100_000L, 1000L);
        parent.write("p.md", "p".repeat(100));
        WorkspaceStore child = WorkspaceStore.forSubagent(base1, TENANT, USER, "parent-th", "parent-th",
            "gen", "child-key", false, 100L, 100_000L, 1000L, null);
        assertTrue(child.subagentScope());
        assertFalse(child.projectScope());
        child.write("c.md", "c".repeat(100)); // 不挤占父会话 50MB，自己也恰好 100
        WorkspaceFileException over = assertThrows(WorkspaceFileException.class,
            () -> child.write("d.md", "d".repeat(1)));
        assertTrue(over.getMessage().contains("这个会话的文件已经超过"), over.getMessage());
        assertFalse(over.getMessage().contains("这个项目"));
    }

    @Test
    void forSubagent新布局按父任务号隔离_同项目不同任务同名slug互不相通(@TempDir Path base) {
        WorkspaceStore child1 = WorkspaceStore.forSubagent(base, TENANT, USER, PROJECT_KEY, "task-1",
            "general-purpose", "scope-1", true);
        WorkspaceStore child2 = WorkspaceStore.forSubagent(base, TENANT, USER, PROJECT_KEY, "task-2",
            "general-purpose", "scope-2", true);

        assertNotEquals(child1.sessionDir().toAbsolutePath().normalize(),
            child2.sessionDir().toAbsolutePath().normalize());
        assertEquals(WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY)
            .resolve("subagents").resolve("task-1").resolve("general-purpose").toAbsolutePath().normalize(),
            child1.sessionDir().toAbsolutePath().normalize());
        assertEquals(WorkspacePaths.backupDir(base, TENANT, USER, PROJECT_KEY)
            .resolve("subagents").resolve("task-2").resolve("general-purpose").toAbsolutePath().normalize(),
            child2.backupDir().toAbsolutePath().normalize());
        assertEquals(PROJECT_KEY, child1.workspaceKey());
        assertEquals("scope-1", child1.threadId());
        assertEquals("scope-2", child2.threadId());

        child1.write("notes.md", "child-1");
        child2.write("notes.md", "child-2");
        assertEquals("child-1", child1.read("notes.md", null).content());
        assertEquals("child-2", child2.read("notes.md", null).content());
        assertFalse(Files.exists(child1.sessionDir().resolve("child-2.md")));
        assertFalse(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY).resolve("notes.md")),
            "子体文件不落到项目共享根目录");
    }

    @Test
    void 子体目录路径只对父任务号转义一次_越界字符被编码进单段(@TempDir Path base) {
        String parentWsKey = "proj/wk 键";
        String parentThread = "task.1:中文";
        Path session = WorkspacePaths.subagentSessionDir(base, TENANT, USER, parentWsKey, parentThread, "gen");
        Path expectedSession = WorkspacePaths.sessionDir(base, TENANT, USER, parentWsKey)
            .resolve("subagents")
            .resolve(WorkspacePaths.safeSegment(parentThread))
            .resolve("gen");
        assertEquals(expectedSession, session);
        // 父工作区键没有二次转义（路径里不能出现 safeSegment 对 ~ 再编码的 ~00007e）
        assertFalse(session.toString().contains("~00007e"));
        Path backup = WorkspacePaths.subagentBackupDir(base, TENANT, USER, parentWsKey, parentThread, "gen");
        assertEquals(WorkspacePaths.backupDir(base, TENANT, USER, parentWsKey)
            .resolve("subagents")
            .resolve(WorkspacePaths.safeSegment(parentThread))
            .resolve("gen"), backup);

        // 目录穿越串只能成为 subagents 下的单个编码段
        Path evil = WorkspacePaths.subagentSessionDir(base, TENANT, USER, PROJECT_KEY, "../../evil/../x", "gen");
        Path subagentsRoot = WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY).resolve("subagents");
        assertEquals(subagentsRoot.resolve(WorkspacePaths.safeSegment("../../evil/../x")).resolve("gen"), evil);
        assertTrue(evil.normalize().startsWith(subagentsRoot.normalize()));

        // 6 参旧路径重载等价于 parentWorkspaceKey=parentThreadId（新布局仍含父任务号段）
        Path sixArg = WorkspacePaths.subagentSessionDir(base, TENANT, USER, "p-th", "gen");
        assertEquals(WorkspacePaths.sessionDir(base, TENANT, USER, "p-th")
            .resolve("subagents").resolve(WorkspacePaths.safeSegment("p-th")).resolve("gen"), sixArg);
    }

    /** 内存假台账（任务级删除 / 恢复用） */
    private static final class MemoryLedger implements WorkspaceTrashLedger {
        private final Map<String, WorkspaceTrashRecord> rows = new HashMap<>();
        private long seq = 1L;

        @Override
        public Long insert(WorkspaceTrashRecord record) {
            WorkspaceTrashRecord saved = record.withId(seq++);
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

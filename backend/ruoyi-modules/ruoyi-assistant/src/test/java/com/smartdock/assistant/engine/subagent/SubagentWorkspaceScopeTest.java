package com.smartdock.assistant.engine.subagent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 子智能体工作区作用域单测（WP-B）：目录只在 parent/subagents/slug 下、父会话看不到也碰不到、
 * 兄弟子体互不越界、路径越界与深度上限照旧生效。
 */
@Tag("local")
class SubagentWorkspaceScopeTest {

    private static final String TENANT = "000000";
    private static final Long USER = 9L;
    private static final String PARENT = "parent-thread-1";

    @Test
    void scopedStoreLayoutIsUnderParentSessionAndExposesChildKey(@TempDir Path base) throws Exception {
        WorkspaceStore parent = new WorkspaceStore(base, TENANT, USER, PARENT);
        String runId = "abcdef1234567890abcdef1234567890";
        String childKey = SubagentKey.childKey(PARENT, runId);
        WorkspaceStore child = WorkspaceStore.forSubagent(base, TENANT, USER, PARENT, "general-purpose", childKey);

        assertEquals(childKey, child.threadId(), "读后写账本与工具守卫按 childKey 记，不污染父 thread");
        assertEquals(parent.sessionDir().resolve("subagents").resolve(PARENT).resolve("general-purpose").toAbsolutePath().normalize(),
            child.sessionDir().toAbsolutePath().normalize());
        assertEquals(parent.backupDir().resolve("subagents").resolve(PARENT).resolve("general-purpose").toAbsolutePath().normalize(),
            child.backupDir().toAbsolutePath().normalize());
        assertNotEquals(base.toAbsolutePath().normalize(),
            WorkspacePaths.baseOf(child.sessionDir()), "子体 store 不能被 baseOf 反推使用（反推会算错层级）");

        child.write("notes.md", "child content\n");
        Path childFile = child.sessionDir().resolve("notes.md");
        assertTrue(Files.isRegularFile(childFile));
        assertEquals("child content\n", Files.readString(childFile, StandardCharsets.UTF_8));

        // 父会话清单/读取不暴露也不允许直接碰子体目录
        assertTrue(parent.list().isEmpty(), "父会话清单不包含子体工作区文件");
        assertThrows(WorkspaceFileException.class,
            () -> parent.read("subagents/general-purpose/notes.md", null), "父体不能借相对路径读子体文件");
        assertThrows(WorkspaceFileException.class,
            () -> parent.write("subagents/other/a.md", "x"), "父体不能直接写子体目录");
        assertThrows(WorkspaceFileException.class,
            () -> parent.edit("subagents/general-purpose/notes.md", "child", "hacked"), "父体不能改子体文件");
    }

    @Test
    void childCannotEscapeByDotDotAbsoluteOrSiblingPath(@TempDir Path base) {
        WorkspaceStore parent = new WorkspaceStore(base, TENANT, USER, PARENT);
        WorkspaceStore childA = WorkspaceStore.forSubagent(base, TENANT, USER, PARENT, "slug-a",
            SubagentKey.childKey(PARENT, "runA"));
        WorkspaceStore childB = WorkspaceStore.forSubagent(base, TENANT, USER, PARENT, "slug-b",
            SubagentKey.childKey(PARENT, "runB"));

        childA.write("a.md", "A\n");
        childB.write("b.md", "B\n");

        for (String bad : List.of("../b.md", "../../b.md", "../slug-b/b.md", "../slug-a/../slug-b/b.md")) {
            assertThrows(WorkspaceFileException.class, () -> childA.read(bad, null), "读越界必须拒绝: " + bad);
            assertThrows(WorkspaceFileException.class, () -> childA.write(bad, "x"), "写越界必须拒绝: " + bad);
        }
        for (String abs : List.of(childB.sessionDir().resolve("b.md").toString(),
            base.resolve("outside.md").toString(), "C:\\Windows\\win.ini")) {
            assertThrows(WorkspaceFileException.class, () -> childA.read(abs, null), "绝对路径必须拒绝: " + abs);
            assertThrows(WorkspaceFileException.class, () -> childA.write(abs, "x"), "绝对路径必须拒绝: " + abs);
        }

        childA.write("ok.md", "still in A");
        assertFalse(Files.exists(parent.sessionDir().resolve("b.md")), "子体 B 文件不落到父目录");
        assertTrue(Files.exists(childA.sessionDir().resolve("ok.md")));
        assertTrue(Files.exists(childB.sessionDir().resolve("b.md")));
        assertFalse(Files.exists(childA.sessionDir().resolve("b.md")), "兄弟子体目录互不相通");
    }

    @Test
    void childPathDepthLimitAndInvalidSlugStillEnforced(@TempDir Path base) {
        WorkspaceStore parent = new WorkspaceStore(base, TENANT, USER, PARENT);
        WorkspaceStore child = WorkspaceStore.forSubagent(base, TENANT, USER, PARENT, "depth-slug",
            SubagentKey.childKey(PARENT, "run-depth"));

        child.write("a/b/c.md", "three segments allowed");
        assertTrue(Files.exists(child.sessionDir().resolve("a/b/c.md")));
        assertThrows(WorkspaceFileException.class, () -> child.write("a/b/c/d.md", "four segments rejected"),
            "子体也不能突破既有三层深度上限");

        for (String slug : List.of("", " ", "../x", "UPPER", "_under", "a/b", "a".repeat(49))) {
            assertThrows(IllegalArgumentException.class,
                () -> WorkspaceStore.forSubagent(base, TENANT, USER, PARENT, slug, "scope"), "非法 slug 必须拒绝: " + slug);
            assertFalse(WorkspacePaths.isValidSubagentSlug(slug), "非法 slug 判定: " + slug);
        }
        assertTrue(WorkspacePaths.isValidSubagentSlug("general-purpose"));
        assertTrue(WorkspacePaths.isValidSubagentSlug("explore_2"));

        assertNotEquals(parent.threadId(), child.threadId());
        assertEquals(child.threadId(), SubagentKey.childKey(PARENT, "run-depth"));
    }
}

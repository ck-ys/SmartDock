package com.smartdock.assistant.engine.workspace;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code WorkspaceStore.dirs()}：会话文件夹的目录清单（运行环境与文档工具链板 R6-1，2026-12-08）。
 *
 * <p>守四件事——①空目录也要出现在清单里（files=0）；②目录的文件数 / 子目录数<b>含嵌套</b>；
 * ③系统目录（{@code large_tool_results}）与点开头的目录（{@code .fp-meta} / 隐藏目录）一律不列；
 * ④「刚由助手新建」只认记录（{@code .fp-meta/dirs.json}），用户建的目录不出徽章。</p>
 */
@Tag("local")
class WorkspaceStoreDirsTest {

    private static final String TENANT = "000000";
    private static final Long USER = 1L;
    private static final String THREAD = "dirs-store-thread";

    private static WorkspaceStore store(Path base) {
        return new WorkspaceStore(base, TENANT, USER, THREAD);
    }

    private static Map<String, WorkspaceDirs.DirInfo> byPath(List<WorkspaceDirs.DirInfo> dirs) {
        return dirs.stream().collect(Collectors.toMap(WorkspaceDirs.DirInfo::path, Function.identity()));
    }

    @Test
    void emptyDirsAreListedToo(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        s.write("a.md", "x\n");    // 确保会话文件夹先存在
        Files.createDirectories(s.sessionDir().resolve("empty"));

        List<WorkspaceDirs.DirInfo> dirs = s.dirs();

        assertEquals(1, dirs.size(), "空目录也要出现在清单里");
        assertEquals("empty", dirs.get(0).path());
        assertEquals(0, dirs.get(0).files());
        assertEquals(0, dirs.get(0).dirs());
        assertFalse(dirs.get(0).createdByAssistant(), "没人记录过，按用户建的处理");
        assertFalse(dirs.get(0).createdAt() == null || dirs.get(0).createdAt().isBlank(),
            "createdAt 用目录自己的修改时间兜底，不空");
    }

    @Test
    void countsIncludeNestedChildren(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        s.write("scripts/run.py", "x\n");
        s.write("scripts/sub/next.py", "y\n");

        Map<String, WorkspaceDirs.DirInfo> dirs = byPath(s.dirs());

        assertEquals(2, dirs.size());
        assertEquals(2, dirs.get("scripts").files(), "父目录的文件数含嵌套（run.py + sub/next.py）");
        assertEquals(1, dirs.get("scripts").dirs(), "子目录数含嵌套（sub）");
        assertEquals(1, dirs.get("scripts/sub").files());
        assertEquals(0, dirs.get("scripts/sub").dirs());
    }

    @Test
    void metaAndReservedDirsAreSkipped(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        s.write("scripts/a.py", "x\n");    // 会顺手建出 .fp-meta（记录文件所在）
        Files.createDirectories(s.sessionDir().resolve("large_tool_results").resolve("deep"));
        Files.createDirectories(s.sessionDir().resolve(".hiddendir"));

        List<WorkspaceDirs.DirInfo> dirs = s.dirs();

        assertEquals(1, dirs.size(), "系统目录 / 点开头目录一律不列");
        assertEquals("scripts", dirs.get(0).path());
    }

    @Test
    void assistantBadgeOnlyForRecordedDirs(@TempDir Path base) throws Exception {
        WorkspaceStore s = store(base);
        s.write("a.md", "x\n");
        Files.createDirectories(s.sessionDir().resolve("userdir"));    // 用户手工建的（没有记录）
        s.write("scripts/a.py", "x\n");    // write_file 自动建父目录 → 记录

        Map<String, WorkspaceDirs.DirInfo> dirs = byPath(s.dirs());

        assertFalse(dirs.get("userdir").createdByAssistant(), "用户建的不出「刚由助手新建」");
        assertTrue(dirs.get("scripts").createdByAssistant(), "write_file 建的目录带「刚由助手新建」");
        assertFalse(dirs.get("scripts").createdAt() == null || dirs.get("scripts").createdAt().isBlank());
    }
}

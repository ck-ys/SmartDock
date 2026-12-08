package com.smartdock.assistant.engine.workspace;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 会话文件夹的目录清单与「谁建的」记录（运行环境与文档工具链板 R6-1，2026-12-08）：
 * <ul>
 *   <li>{@code write_file}/{@code edit_file} 自动建父目录时，把建出来的每一层记进
 *       {@code .fp-meta/dirs.json}（{@code {"path":..,"by":"assistant","at":..}}）；
 *       用户上传不建目录，已有的目录不覆盖记录；</li>
 *   <li>上限代码写死（不靠审批）：目录最多 2 层、每会话最多 20 个；超了 {@code write_file}
 *       回 UNSUPPORTED（HTTP 422），话里说清「换个别处放，或者把没用的空文件夹删掉」；</li>
 *   <li>记录文件损坏时退回「都是用户建的」，不抛错、不挡写。</li>
 * </ul>
 */
@Tag("local")
class WorkspaceDirsTest {

    private static final String TENANT = "000000";
    private static final Long USER = 1L;
    private static final String THREAD = "dirs-thread";

    private static Path session(Path base) throws IOException {
        Path s = WorkspacePaths.sessionDir(base, TENANT, USER, THREAD);
        Files.createDirectories(s);
        return s;
    }

    private static WorkspaceStore store(Path base) {
        return new WorkspaceStore(base, TENANT, USER, THREAD);
    }

    @Test
    void recordCreatedWritesMetaAndKeepsExistingEntries(@TempDir Path base) throws Exception {
        Path s = session(base);
        WorkspaceDirs.recordCreated(s, List.of("scripts"));
        String at1 = WorkspaceDirs.readMeta(s).get(0).at();
        Thread.sleep(5);    // 记的是毫秒，留出间隔才能断言「不覆盖」

        WorkspaceDirs.recordCreated(s, List.of("scripts", "out"));

        List<WorkspaceDirs.MetaEntry> meta = WorkspaceDirs.readMeta(s);
        assertEquals(2, meta.size(), "已有的目录不覆盖记录，新的追加在后面");
        assertEquals("scripts", meta.get(0).path());
        assertEquals("assistant", meta.get(0).by(), "记录形状：{\"path\":..,\"by\":\"assistant\",\"at\":..}");
        assertEquals(at1, meta.get(0).at(), "scripts 的记录还是第一次那一份");
        assertNotEquals(at1, meta.get(1).at());
        assertEquals("out", meta.get(1).path());
        assertTrue(Files.isRegularFile(s.resolve(".fp-meta").resolve("dirs.json")),
            "记录落 .fp-meta/dirs.json（保留目录本身已在 list()/dirs() 里被跳过）");
    }

    @Test
    void corruptedMetaFallsBackToUserCreatedWithoutThrowing(@TempDir Path base) throws Exception {
        Path s = session(base);
        Files.createDirectories(s.resolve(".fp-meta"));
        Files.writeString(s.resolve(".fp-meta").resolve("dirs.json"), "not-json{{{");

        assertTrue(WorkspaceDirs.readMeta(s).isEmpty(), "记录损坏：退回空（都是用户建的），不抛错");

        WorkspaceStore store = store(base);
        assertDoesNotThrow(() -> store.write("scripts/a.py", "print('x')\n"),
            "记录损坏不许挡正常写入");
        assertTrue(store.dirs().get(0).createdByAssistant(), "下一次写入顺手把记录重建起来");
        assertEquals(1, WorkspaceDirs.readMeta(s).size());
    }

    @Test
    void twentyOneDirsAreRefusedWithUnsupported(@TempDir Path base) throws Exception {
        WorkspaceStore store = store(base);
        for (int i = 1; i <= 20; i++) {
            store.write(String.format("d%02d/a.md", i), "x\n");
        }
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
            () -> store.write("d21/a.md", "x\n"));
        assertEquals(422, e.status(), "超上限回 UNSUPPORTED（422），不是没权限也不是系统错");
        assertTrue(e.getMessage().contains("20 个文件夹"), "话里要说清上限：20 个");
        assertTrue(e.getMessage().contains("2 层"), "话里要说清上限：2 层");
        assertTrue(e.getMessage().contains("删掉"), "话里要给下一步：把没用的空文件夹删掉");
        // 第 21 个目录建不出来，但已有目录里再写一个文件不受影响（目录数没变）
        assertDoesNotThrow(() -> store.write("d01/second.md", "y\n"));
    }

    @Test
    void thirdLevelDirectoryIsRefusedWithUnsupported(@TempDir Path base) throws Exception {
        WorkspaceStore store = store(base);
        // a/b 两层目录是允许的（a/b/c.md），第三层 a/b/c/ 拒
        assertDoesNotThrow(() -> store.write("a/b/c.md", "ok\n"));
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
            () -> store.write("a/b/c/d.md", "x\n"));
        assertEquals(422, e.status(), "第 3 层目录拒，回 UNSUPPORTED");
        assertTrue(e.getMessage().contains("2 层"));
    }
}

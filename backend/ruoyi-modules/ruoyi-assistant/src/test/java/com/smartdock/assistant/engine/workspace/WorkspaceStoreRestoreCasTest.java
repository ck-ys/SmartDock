package com.smartdock.assistant.engine.workspace;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 整轮回滚的「期望当前版本」核对（2026-12-11 文件改动摘要拍板 Q3-1）。
 *
 * <p>网页端回滚前先在本地核过文件还是本轮最后一版，但核完到执行之间还有窗口：
 * 另一个标签页可能又写了一次。存储层在会话写锁内再核一遍，对不上就 400——不把后面的改动静默盖掉。
 * 不传期望版本时保持旧行为（历史版本里手动恢复某一版）。</p>
 */
@Tag("local")
class WorkspaceStoreRestoreCasTest {

    private static final String TENANT = "000000";
    private static final Long USER = 1L;
    private static final String THREAD = "restore-cas-thread";

    @Test
    void restoreWithExpectedVersionRejectsWhenFileChangedSince(@TempDir Path base) {
        WorkspaceStore store = new WorkspaceStore(base, TENANT, USER, THREAD);
        assertEquals(1, store.write("a.md", "v1\n").version());
        assertEquals(2, store.write("a.md", "v2\n").version());
        assertEquals(3, store.write("a.md", "v3\n").version());

        // 当前还是第 3 版：按预期回滚到第 1 版，成功并写出版本 4
        assertEquals(4, store.restore("a.md", 1, 3).version());

        // 文件已经被回滚改到第 4 版：再按旧预期（3）回滚必须拒绝，且文件不动
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> store.restore("a.md", 1, 3));
        assertEquals(400, e.status());
        assertTrue(e.getMessage().contains("又被改过"), e.getMessage());

        // 不传期望版本：保持旧行为（历史版本里手动恢复不受影响）
        assertEquals(5, store.restore("a.md", 1, null).version());
    }
}

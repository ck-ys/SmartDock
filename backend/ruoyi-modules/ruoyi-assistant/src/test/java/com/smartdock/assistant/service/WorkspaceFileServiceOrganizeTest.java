package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.vo.WorkspaceFileContentVo;
import com.smartdock.assistant.domain.vo.WorkspaceFileListVo;
import com.smartdock.assistant.domain.vo.WorkspaceFileVo;
import com.smartdock.assistant.domain.vo.WorkspaceTrashItemVo;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashRecord;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 会话文件整理服务层（三张板并行 Q1，2026-12-17）：六个接口的归属校验（不是本人 / 不存在的会话一律 404，
 * 连文件名都不出现）、返回值形状与 TrashItemVo 字段、无台账时的失败人话。
 */
@Tag("local")
class WorkspaceFileServiceOrganizeTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;
    private static final String THREAD = "th-svc-organize";

    private static AssistantConversation conversation(String thread, Long owner) {
        AssistantConversation c = new AssistantConversation();
        c.setTenantId(TENANT);
        c.setThreadId(thread);
        c.setUserId(owner);
        return c;
    }

    private static boolean hasFile(WorkspaceFileListVo list, String path) {
        return list.getFiles().stream().map(WorkspaceFileVo::getPath).anyMatch(path::equals);
    }

    private static boolean hasDir(WorkspaceFileListVo list, String path) {
        return list.getDirs().stream().anyMatch(d -> d.getPath().equals(path));
    }

    private static WorkspaceFileException assert404(org.junit.jupiter.api.function.Executable action) {
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, action);
        assertEquals(404, e.status());
        assertTrue(e.getMessage().contains("会话不存在或无权访问"), e.getMessage());
        assertFalse(e.getMessage().contains("secret"), "报错里不能泄露别人的文件名");
        return e;
    }

    @Test
    void 六个接口全流程_返回清单与TrashItemVo字段(@TempDir Path base) {
        AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(conversation(THREAD, USER));
        FakeLedger ledger = new FakeLedger();
        WorkspaceFileService svc = new WorkspaceFileService(conversations, base, ledger);

        // 预置一个文件（走现有 store 写法）
        new WorkspaceStore(base, TENANT, USER, THREAD).write("notes/a.md", "hello\n");

        WorkspaceFileListVo afterMkdir = svc.mkdir(TENANT, USER, THREAD, "归档/2026");
        assertTrue(hasDir(afterMkdir, "归档"));
        assertTrue(hasDir(afterMkdir, "归档/2026"));
        assertTrue(hasFile(afterMkdir, "notes/a.md"));

        WorkspaceFileListVo afterRename = svc.rename(TENANT, USER, THREAD, "notes/a.md", "b.md");
        assertFalse(hasFile(afterRename, "notes/a.md"));
        assertTrue(hasFile(afterRename, "notes/b.md"));

        WorkspaceFileListVo afterMove = svc.move(TENANT, USER, THREAD, "notes/b.md", "归档/2026");
        assertFalse(hasFile(afterMove, "notes/b.md"));
        assertTrue(hasFile(afterMove, "归档/2026/b.md"));

        WorkspaceTrashItemVo item = svc.delete(TENANT, USER, THREAD, "归档/2026/b.md");
        assertNotNull(item.getTrashId());
        assertEquals(36, item.getTrashId().length());
        assertEquals("归档/2026/b.md", item.getOriginalPath());
        assertEquals("b.md", item.getName());
        assertEquals(Boolean.FALSE, item.getIsDir());
        assertEquals(6L, item.getSizeBytes());
        assertNotNull(item.getDeletedAt());
        assertTrue(item.getDeletedAt() > 0L);
        assertEquals(item.getDeletedAt() + 30L * 24 * 3600 * 1000, item.getExpiresAt(),
            "expiresAt = deletedAt + 30 天（毫秒）");

        WorkspaceFileListVo afterDelete = svc.list(TENANT, USER, THREAD);
        assertFalse(hasFile(afterDelete, "归档/2026/b.md"), "删除后 /list 不再出现");

        List<WorkspaceTrashItemVo> trash = svc.listTrash(TENANT, USER, THREAD);
        assertEquals(1, trash.size());
        assertEquals(item.getTrashId(), trash.get(0).getTrashId());
        assertEquals("归档/2026/b.md", trash.get(0).getOriginalPath());
        assertEquals(Boolean.FALSE, trash.get(0).getIsDir());

        WorkspaceFileListVo afterRestore = svc.restoreTrash(TENANT, USER, THREAD, item.getTrashId());
        assertTrue(hasFile(afterRestore, "归档/2026/b.md"));
        assertTrue(svc.listTrash(TENANT, USER, THREAD).isEmpty());
        WorkspaceFileContentVo content = svc.content(TENANT, USER, THREAD, "归档/2026/b.md", null);
        assertEquals("hello\n", content.getContent());
    }

    @Test
    void 别人会话_或不存在会话_六个接口一律404且不碰文件(@TempDir Path base) {
        AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(conversation(THREAD, USER));
        when(conversations.selectByThread(TENANT, "other")).thenReturn(conversation("other", 999L));
        when(conversations.selectByThread(TENANT, "missing")).thenReturn(null);
        new WorkspaceStore(base, TENANT, 999L, "other").write("secret.md", "secret\n");
        FakeLedger ledger = new FakeLedger();
        WorkspaceFileService svc = new WorkspaceFileService(conversations, base, ledger);

        assert404(() -> svc.list(TENANT, USER, "other"));
        assert404(() -> svc.mkdir(TENANT, USER, "other", "x"));
        assert404(() -> svc.rename(TENANT, USER, "other", "secret.md", "x.md"));
        assert404(() -> svc.move(TENANT, USER, "other", "secret.md", ""));
        assert404(() -> svc.delete(TENANT, USER, "other", "secret.md"));
        assert404(() -> svc.listTrash(TENANT, USER, "other"));
        assert404(() -> svc.restoreTrash(TENANT, USER, "other", "any-key"));
        assert404(() -> svc.list(TENANT, USER, "missing"));
        assert404(() -> svc.delete(TENANT, USER, "missing", "secret.md"));
        assertTrue(ledger.rows.isEmpty(), "别人的会话不能写进回收站");
        assertTrue(new WorkspaceStore(base, TENANT, 999L, "other").list().stream()
            .anyMatch(f -> f.path().equals("secret.md")), "别人的文件原样保留");

        WorkspaceFileException blank = assertThrows(WorkspaceFileException.class,
            () -> svc.list(TENANT, USER, "  "));
        assertEquals(400, blank.status());
        assertTrue(blank.getMessage().contains("会话编号不能为空"), blank.getMessage());
    }

    @Test
    void 没带台账的旧构造器_删除和恢复报回收站不可用_列表为空(@TempDir Path base) {
        AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(conversation(THREAD, USER));
        new WorkspaceStore(base, TENANT, USER, THREAD).write("a.md", "a");
        WorkspaceFileService legacy = new WorkspaceFileService(conversations, base);

        WorkspaceFileException del = assertThrows(WorkspaceFileException.class,
            () -> legacy.delete(TENANT, USER, THREAD, "a.md"));
        assertEquals(500, del.status());
        assertTrue(del.getMessage().contains("回收站暂时不可用"), del.getMessage());
        assertTrue(legacy.listTrash(TENANT, USER, THREAD).isEmpty());

        WorkspaceFileException res = assertThrows(WorkspaceFileException.class,
            () -> legacy.restoreTrash(TENANT, USER, THREAD, "k"));
        assertEquals(500, res.status());
        assertTrue(res.getMessage().contains("回收站暂时不可用"), res.getMessage());
        assertTrue(hasFile(legacy.list(TENANT, USER, THREAD), "a.md"));
    }

    /** 内存假台账（服务层单测用） */
    private static final class FakeLedger implements WorkspaceTrashLedger {

        final LinkedHashMap<String, WorkspaceTrashRecord> rows = new LinkedHashMap<>();
        private long seq = 1L;

        @Override
        public Long insert(WorkspaceTrashRecord record) {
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
            WorkspaceTrashRecord r = rows.get(trashKey);
            if (owned(r, tenantId, userId, threadId)) {
                rows.remove(trashKey);
            }
        }

        @Override
        public void deleteBySession(String tenantId, Long userId, String threadId) {
            rows.entrySet().removeIf(e -> owned(e.getValue(), tenantId, userId, threadId));
        }

        @Override
        public void deleteByUser(String tenantId, Long userId) {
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
            return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
        }

        @Override
        public void deleteById(Long id) {
            rows.entrySet().removeIf(e -> Objects.equals(e.getValue().id(), id));
        }

        private static boolean owned(WorkspaceTrashRecord r, String tenantId, Long userId, String threadId) {
            return r != null && Objects.equals(r.tenantId(), tenantId) && Objects.equals(r.userId(), userId)
                && Objects.equals(r.threadId(), threadId);
        }
    }
}

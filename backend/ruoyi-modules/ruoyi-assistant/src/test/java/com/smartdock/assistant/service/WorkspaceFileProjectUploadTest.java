package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.domain.vo.WorkspaceFileContentVo;
import com.smartdock.assistant.domain.vo.WorkspaceFileListVo;
import com.smartdock.assistant.domain.vo.WorkspaceFileVo;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.WorkspaceScope;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashRecord;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 上传带可选 folderId 与项目归档只读（契约 §3.10 / P1-6 / Q5）：
 * 会话不存在建项目草稿、同项目直接写共享目录、普通正式会话 / 异项目 / 非空草稿 409、
 * 空普通草稿 CAS 补挂、异主 404、归档项目读操作放行写操作一律 403 同一文案。
 */
@Tag("local")
class WorkspaceFileProjectUploadTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;
    private static final Long OTHER = 999L;
    private static final Long FOLDER_ID = 88L;
    private static final String PROJECT_KEY = "wk-proj";
    private static final byte[] BYTES = "hello 资料".getBytes(StandardCharsets.UTF_8);

    private final AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
    private final AssistantWorkspaceScopeResolver resolver = mock(AssistantWorkspaceScopeResolver.class);
    private final FakeLedger ledger = new FakeLedger();

    private WorkspaceFileService svc(Path base) {
        return new WorkspaceFileService(conversations, base, ledger, resolver);
    }

    private static WorkspaceScope projectScope(String threadId, boolean archived) {
        AssistantFolder f = new AssistantFolder();
        f.setId(FOLDER_ID);
        f.setTenantId(TENANT);
        f.setUserId(USER);
        f.setWorkspaceKey(PROJECT_KEY);
        f.setIsArchived(archived ? "1" : "0");
        f.setDelFlag("0");
        return new WorkspaceScope(PROJECT_KEY, threadId, FOLDER_ID, archived, f);
    }

    private static AssistantConversation row(Long userId, String threadId, String isDraft, Long folderId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(100L);
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setThreadId(threadId);
        c.setStatus("ACTIVE");
        c.setDelFlag("0");
        c.setIsDraft(isDraft);
        c.setIsPinned("0");
        c.setFolderId(folderId);
        c.setFolderTask(folderId == null ? "0" : "1");
        return c;
    }

    private static WorkspaceFileException expectStatus(org.junit.jupiter.api.function.Executable call, int status) {
        WorkspaceFileException e = org.junit.jupiter.api.Assertions.assertThrows(WorkspaceFileException.class, call);
        assertThat(e.status()).isEqualTo(status);
        return e;
    }

    private void stubProject(boolean archived) {
        when(resolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(projectScope(null, archived));
    }

    /** 内存会话行表：selectByThread 按 threadId 返回，insertProjectDraftIgnore / bindDraftFolder 改表 */
    private Map<String, AssistantConversation> wireConversations() {
        Map<String, AssistantConversation> rows = new HashMap<>();
        when(conversations.selectByThread(eq(TENANT), anyString()))
            .thenAnswer(inv -> rows.get(inv.getArgument(1, String.class)));
        doAnswer(inv -> {
            AssistantConversation c = inv.getArgument(0);
            rows.put(c.getThreadId(), c);
            return null;
        }).when(conversations).insertProjectDraftIgnore(any());
        doAnswer(inv -> {
            AssistantConversation c = rows.get(inv.getArgument(2, String.class));
            if (c != null && "1".equals(c.getIsDraft()) && c.getFolderId() == null
                && USER.equals(c.getUserId())) {
                c.setFolderId(inv.getArgument(3, Long.class));
                c.setFolderTask("1");
                return 1;
            }
            return 0;
        }).when(conversations).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        return rows;
    }

    // ── 带 folderId 上传 ──────────────────────────────────────────────

    @Test
    void 会话不存在_建项目草稿行并写入项目共享目录(@TempDir Path base) {
        stubProject(false);
        Map<String, AssistantConversation> rows = wireConversations();

        WorkspaceFileVo vo = svc(base).upload(TENANT, USER, "th-new", "资料.txt", BYTES, FOLDER_ID);

        ArgumentCaptor<AssistantConversation> cap = ArgumentCaptor.forClass(AssistantConversation.class);
        verify(conversations).insertProjectDraftIgnore(cap.capture());
        AssistantConversation draft = cap.getValue();
        assertThat(draft.getId()).isNotNull();
        assertThat(draft.getTenantId()).isEqualTo(TENANT);
        assertThat(draft.getUserId()).isEqualTo(USER);
        assertThat(draft.getThreadId()).isEqualTo("th-new");
        assertThat(draft.getTitle()).isNull();
        assertThat(draft.getStatus()).isEqualTo("ACTIVE");
        assertThat(draft.getIsDraft()).isEqualTo("1");
        assertThat(draft.getIsPinned()).isEqualTo("0");
        assertThat(draft.getDelFlag()).isEqualTo("0");
        assertThat(draft.getFolderId()).isEqualTo(FOLDER_ID);
        assertThat(draft.getFolderTask()).isEqualTo("1");
        verify(conversations, never()).insertDraftIgnore(any());
        verify(conversations, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());

        Path shared = WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY);
        assertThat(Files.exists(shared.resolve("资料.txt"))).isTrue();
        assertThat(vo.getName()).isEqualTo("资料.txt");
        assertThat(vo.getPath()).isEqualTo("资料.txt");
        assertThat(vo.getBytes()).isEqualTo(BYTES.length);
        assertThat(rows.get("th-new").getFolderId()).isEqualTo(FOLDER_ID);
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, "th-new"))).isFalse();
    }

    @Test
    void 同项目已有任务_直接写共享目录不再插入不补挂(@TempDir Path base) throws Exception {
        stubProject(false);
        Map<String, AssistantConversation> rows = wireConversations();
        rows.put("th-task", row(USER, "th-task", "0", FOLDER_ID));

        WorkspaceFileVo vo = svc(base).upload(TENANT, USER, "th-task", "说明.md", BYTES, FOLDER_ID);

        verify(conversations, never()).insertProjectDraftIgnore(any());
        verify(conversations, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        assertThat(vo.getPath()).isEqualTo("说明.md");
        Path shared = WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY);
        assertThat(Files.readString(shared.resolve("说明.md"), StandardCharsets.UTF_8))
            .isEqualTo("hello 资料");

        // 另一条任务也看得到同一份文件
        when(resolver.resolve(TENANT, USER, "th-task")).thenReturn(projectScope("th-task", false));
        WorkspaceFileListVo list = svc(base).list(TENANT, USER, "th-task");
        assertThat(list.getFiles().stream().map(WorkspaceFileVo::getPath)).contains("说明.md");
    }

    @Test
    void 普通正式会话带folderId_409不建不补挂不落盘(@TempDir Path base) {
        stubProject(false);
        Map<String, AssistantConversation> rows = wireConversations();
        rows.put("th-formal", row(USER, "th-formal", "0", null));

        WorkspaceFileException e = expectStatus(
            () -> svc(base).upload(TENANT, USER, "th-formal", "a.txt", BYTES, FOLDER_ID), 409);
        assertThat(e.getMessage()).isEqualTo("会话已存在，请新建任务");
        verify(conversations, never()).insertProjectDraftIgnore(any());
        verify(conversations, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY))).isFalse();
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, "th-formal"))).isFalse();
    }

    @Test
    void 普通草稿目录非空_409不补挂且不动已有文件(@TempDir Path base) throws Exception {
        stubProject(false);
        Map<String, AssistantConversation> rows = wireConversations();
        rows.put("th-draft", row(USER, "th-draft", "1", null));
        Path draftDir = WorkspacePaths.sessionDir(base, TENANT, USER, "th-draft");
        Files.createDirectories(draftDir);
        Files.writeString(draftDir.resolve("old.txt"), "keep", StandardCharsets.UTF_8);

        WorkspaceFileException e = expectStatus(
            () -> svc(base).upload(TENANT, USER, "th-draft", "new.txt", BYTES, FOLDER_ID), 409);
        assertThat(e.getMessage()).isEqualTo("草稿已有文件，请新建任务");
        verify(conversations, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        verify(conversations, never()).insertProjectDraftIgnore(any());
        assertThat(Files.readString(draftDir.resolve("old.txt"), StandardCharsets.UTF_8)).isEqualTo("keep");
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY))).isFalse();
    }

    @Test
    void 普通草稿目录为空_CAS补挂后写入项目共享目录(@TempDir Path base) throws Exception {
        stubProject(false);
        Map<String, AssistantConversation> rows = wireConversations();
        rows.put("th-draft", row(USER, "th-draft", "1", null));
        // 空目录（存在但没有条目）也应视为空
        Files.createDirectories(WorkspacePaths.sessionDir(base, TENANT, USER, "th-draft"));

        WorkspaceFileVo vo = svc(base).upload(TENANT, USER, "th-draft", "补挂.txt", BYTES, FOLDER_ID);

        verify(conversations).bindDraftFolder(TENANT, USER, "th-draft", FOLDER_ID);
        verify(conversations, never()).insertProjectDraftIgnore(any());
        assertThat(vo.getName()).isEqualTo("补挂.txt");
        assertThat(rows.get("th-draft").getFolderId()).isEqualTo(FOLDER_ID);
        assertThat(rows.get("th-draft").getFolderTask()).isEqualTo("1");
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY).resolve("补挂.txt")))
            .isTrue();
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, "th-draft").resolve("补挂.txt")))
            .isFalse();
    }

    @Test
    void 普通草稿目录不存在也按空处理_CAS补挂(@TempDir Path base) {
        stubProject(false);
        Map<String, AssistantConversation> rows = wireConversations();
        rows.put("th-draft-no-dir", row(USER, "th-draft-no-dir", "1", null));

        svc(base).upload(TENANT, USER, "th-draft-no-dir", "a.txt", BYTES, FOLDER_ID);

        verify(conversations).bindDraftFolder(TENANT, USER, "th-draft-no-dir", FOLDER_ID);
        verify(conversations, never()).insertProjectDraftIgnore(any());
        assertThat(rows.get("th-draft-no-dir").getFolderId()).isEqualTo(FOLDER_ID);
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY).resolve("a.txt")))
            .isTrue();
    }

    @Test
    void 已归属其他项目_409不补挂不落盘(@TempDir Path base) {
        stubProject(false);
        Map<String, AssistantConversation> rows = wireConversations();
        rows.put("th-other-proj", row(USER, "th-other-proj", "0", 99L));

        WorkspaceFileException e = expectStatus(
            () -> svc(base).upload(TENANT, USER, "th-other-proj", "a.txt", BYTES, FOLDER_ID), 409);
        assertThat(e.getMessage()).isEqualTo("会话已归属其他项目，请新建任务");
        verify(conversations, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        verify(conversations, never()).insertProjectDraftIgnore(any());
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY))).isFalse();
    }

    @Test
    void 会话异主_404防探测不建不写(@TempDir Path base) {
        stubProject(false);
        Map<String, AssistantConversation> rows = wireConversations();
        rows.put("th-other", row(OTHER, "th-other", "0", null));

        WorkspaceFileException e = expectStatus(
            () -> svc(base).upload(TENANT, USER, "th-other", "a.txt", BYTES, FOLDER_ID), 404);
        assertThat(e.getMessage()).isEqualTo("会话不存在或无权访问");
        assertThat(e.getMessage()).doesNotContain("a.txt");
        verify(conversations, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        verify(conversations, never()).insertProjectDraftIgnore(any());
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY))).isFalse();
    }

    @Test
    void 项目不存在或异主_404不碰会话表(@TempDir Path base) {
        when(resolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenThrow(WorkspaceFileException.notFound("项目不存在或无权访问"));

        WorkspaceFileException e = expectStatus(
            () -> svc(base).upload(TENANT, USER, "th-new", "a.txt", BYTES, FOLDER_ID), 404);
        assertThat(e.getMessage()).isEqualTo("项目不存在或无权访问");
        verifyNoInteractions(conversations);
    }

    @Test
    void 归档项目带folderId上传_403不碰会话表(@TempDir Path base) {
        stubProject(true);

        WorkspaceFileException e = expectStatus(
            () -> svc(base).upload(TENANT, USER, "th-new", "a.txt", BYTES, FOLDER_ID), 403);
        assertThat(e.getMessage()).isEqualTo(WorkspaceFileService.ARCHIVED_READONLY_MESSAGE);
        verifyNoInteractions(conversations);
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY))).isFalse();
    }

    @Test
    void 归档项目不带folderId上传_403同文案(@TempDir Path base) {
        when(resolver.resolve(TENANT, USER, "th-arch")).thenReturn(projectScope("th-arch", true));
        when(conversations.selectByThread(TENANT, "th-arch")).thenReturn(row(USER, "th-arch", "0", FOLDER_ID));

        WorkspaceFileException e = expectStatus(
            () -> svc(base).upload(TENANT, USER, "th-arch", "a.txt", BYTES), 403);
        assertThat(e.getMessage()).isEqualTo("项目已归档（只读回放），请先恢复项目后再操作");
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY))).isFalse();
    }

    @Test
    void 空会话编号_上传400(@TempDir Path base) {
        WorkspaceFileException e1 = expectStatus(
            () -> svc(base).upload(TENANT, USER, "  ", "a.txt", BYTES, FOLDER_ID), 400);
        assertThat(e1.getMessage()).isEqualTo("会话编号不能为空");
        verifyNoInteractions(resolver);
        verifyNoInteractions(conversations);
    }

    @Test
    void 会话编号带首尾空格或超128_上传400不查库不落盘(@TempDir Path base) {
        // 契约 §3.8 + 复核 P2-2：不悄悄 trim 改写、不等到写库（varchar(128)）才报 500
        for (String bad : new String[]{" th-1", "th-1 ", "\tth-1", "t".repeat(129)}) {
            WorkspaceFileException e = expectStatus(
                () -> svc(base).upload(TENANT, USER, bad, "a.txt", BYTES, FOLDER_ID), 400);
            assertThat(e.getMessage()).as("threadId=[%s]", bad).isEqualTo("会话编号不合法");
        }
        verifyNoInteractions(resolver);
        verifyNoInteractions(conversations);
        try (var stream = Files.list(base)) {
            assertThat(stream.findAny().isPresent()).as("不合法的会话号不许在盘上留下任何目录").isFalse();
        } catch (java.io.IOException ex) {
            throw new AssertionError(ex);
        }
    }

    // ── 归档项目读放行写拒绝 ─────────────────────────────────────────

    @Test
    void 归档项目_读操作照常允许_写操作一律403同一文案(@TempDir Path base) throws Exception {
        WorkspaceScope archived = projectScope("th-arch", true);
        when(resolver.resolve(TENANT, USER, "th-arch")).thenReturn(archived);
        when(resolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(archived);
        when(conversations.selectByThread(TENANT, "th-arch")).thenReturn(row(USER, "th-arch", "0", FOLDER_ID));
        WorkspaceStore projectStore = new WorkspaceStore(base, TENANT, USER, PROJECT_KEY, "th-arch", true, ledger);
        projectStore.write("a.md", "hello\n");
        projectStore.write("b.md", "world\n");

        WorkspaceFileService svc = svc(base);
        // 读操作（含回收站列表 / 文档信息）不被 403 拦
        WorkspaceFileListVo list = svc.list(TENANT, USER, "th-arch");
        assertThat(list.getFiles().stream().map(WorkspaceFileVo::getPath)).contains("a.md", "b.md");
        WorkspaceFileContentVo content = svc.content(TENANT, USER, "th-arch", "a.md", null);
        assertThat(content.getContent()).isEqualTo("hello\n");
        assertThat(svc.versions(TENANT, USER, "th-arch", "a.md")).isNotEmpty();
        WorkspaceFileService.Download dl = svc.download(TENANT, USER, "th-arch", "a.md", null);
        assertThat(new String(dl.data(), StandardCharsets.UTF_8)).isEqualTo("hello\n");
        assertThat(svc.listTrash(TENANT, USER, "th-arch")).isEmpty();
        WorkspaceFileException docInfo = expectStatus(
            () -> svc.docInfo(TENANT, USER, "th-arch", "a.md"), 400);
        assertThat(docInfo.getMessage()).doesNotContain("归档");

        // 写操作全部 403 同一文案
        String msg = "项目已归档（只读回放），请先恢复项目后再操作";
        for (org.junit.jupiter.api.function.Executable write : List.<org.junit.jupiter.api.function.Executable>of(
            () -> svc.mkdir(TENANT, USER, "th-arch", "newdir"),
            () -> svc.rename(TENANT, USER, "th-arch", "a.md", "c.md"),
            () -> svc.move(TENANT, USER, "th-arch", "a.md", "sub"),
            () -> svc.delete(TENANT, USER, "th-arch", "a.md"),
            () -> svc.restoreTrash(TENANT, USER, "th-arch", "any-key"),
            () -> svc.restore(TENANT, USER, "th-arch", "a.md", "1", null),
            () -> svc.undoAutoWrite(TENANT, USER, "th-arch", "a.md", 2),
            () -> svc.upload(TENANT, USER, "th-arch", "x.txt", BYTES, null),
            () -> svc.upload(TENANT, USER, "th-arch", "x.txt", BYTES, FOLDER_ID))) {
            WorkspaceFileException e = expectStatus(write, 403);
            assertThat(e.getMessage()).isEqualTo(msg);
        }
        assertThat(Files.readString(projectStore.sessionDir().resolve("a.md"), StandardCharsets.UTF_8))
            .isEqualTo("hello\n");
        assertThat(Files.exists(projectStore.sessionDir().resolve("b.md"))).isTrue();
        assertThat(Files.exists(projectStore.sessionDir().resolve("newdir"))).isFalse();
        assertThat(Files.exists(projectStore.sessionDir().resolve("c.md"))).isFalse();
        assertThat(Files.exists(projectStore.sessionDir().resolve("x.txt"))).isFalse();
        assertThat(ledger.rows).isEmpty();
    }

    /** 内存假台账（删除 / 恢复用） */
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
                if (tenantId.equals(r.tenantId()) && userId.equals(r.userId()) && threadId.equals(r.threadId())) {
                    out.add(r);
                }
            }
            return out;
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
            rows.entrySet().removeIf(e -> tenantId.equals(e.getValue().tenantId())
                && userId.equals(e.getValue().userId()) && threadId.equals(e.getValue().threadId()));
        }

        @Override
        public void deleteByUser(String tenantId, Long userId) {
            rows.entrySet().removeIf(e -> tenantId.equals(e.getValue().tenantId())
                && userId.equals(e.getValue().userId()));
        }

        @Override
        public List<WorkspaceTrashRecord> listExpired(LocalDateTime now, int limit) {
            return List.of();
        }

        @Override
        public void deleteById(Long id) {
            rows.entrySet().removeIf(e -> id.equals(e.getValue().id()));
        }
    }
}

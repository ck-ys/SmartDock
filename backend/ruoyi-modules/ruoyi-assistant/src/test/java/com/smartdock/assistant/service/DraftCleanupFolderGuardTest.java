package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantFolderMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 草稿清理（契约 §4.3 / P1-2）：SQL 只清 folder_id IS NULL 的普通草稿；单条在会话锁内
 * 「复核盘上无文件 → 条件删行 → 复核项目未刚建 → 删草稿三目录」；项目草稿 mock 防御跳过；
 * 刚建项目（existsByWorkspace=true）时不删目录；单条异常不拖垮整轮。
 */
@Tag("local")
class DraftCleanupFolderGuardTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final WorkspaceTrashLedger trashLedger = mock(WorkspaceTrashLedger.class);
    private final AssistantFolderMapper folderMapper = mock(AssistantFolderMapper.class);

    private static AssistantConversation draft(long id, String threadId, Long folderId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(id);
        c.setTenantId(TENANT);
        c.setUserId(USER);
        c.setThreadId(threadId);
        c.setStatus("ACTIVE");
        c.setDelFlag("0");
        c.setIsDraft("1");
        c.setIsPinned("0");
        c.setFolderId(folderId);
        return c;
    }

    private DraftCleanupService svc(Path base) {
        WorkspaceManager wm = mock(WorkspaceManager.class);
        when(wm.getWorkspace()).thenReturn(base);
        return new DraftCleanupService(conversationMapper, wm, trashLedger, folderMapper);
    }

    /** 把草稿三目录都真实建出来（空目录），避免「目录不存在」让不删断言空转 */
    private static void createDraftDirs(Path base, String threadId) throws IOException {
        Files.createDirectories(WorkspacePaths.sessionDir(base, TENANT, USER, threadId));
        Files.createDirectories(WorkspacePaths.backupDir(base, TENANT, USER, threadId));
        Files.createDirectories(WorkspacePaths.trashDir(base, TENANT, USER, threadId));
    }

    private static void assertDraftDirsKept(Path base, String threadId) {
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, threadId)))
            .as("会话目录应保留：%s", threadId).isTrue();
        assertThat(Files.exists(WorkspacePaths.backupDir(base, TENANT, USER, threadId)))
            .as("留底目录应保留：%s", threadId).isTrue();
        assertThat(Files.exists(WorkspacePaths.trashDir(base, TENANT, USER, threadId)))
            .as("回收站目录应保留：%s", threadId).isTrue();
    }

    private static void assertDraftDirsDeleted(Path base, String threadId) {
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, threadId)))
            .as("会话目录应被删除：%s", threadId).isFalse();
        assertThat(Files.exists(WorkspacePaths.backupDir(base, TENANT, USER, threadId)))
            .as("留底目录应被删除：%s", threadId).isFalse();
        assertThat(Files.exists(WorkspacePaths.trashDir(base, TENANT, USER, threadId)))
            .as("回收站目录应被删除：%s", threadId).isFalse();
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    @Test
    void 清理前先复核磁盘无文件_有文件不删行不删目录(@TempDir Path base) throws Exception {
        AssistantConversation c = draft(1L, "draft-file", null);
        Path sessionDir = WorkspacePaths.sessionDir(base, TENANT, USER, "draft-file");
        Files.createDirectories(sessionDir);
        Files.writeString(sessionDir.resolve("keep.txt"), "user content", StandardCharsets.UTF_8);
        when(conversationMapper.selectStaleDrafts(RetentionPolicyService.DRAFT_RETENTION_DAYS, 200, 0L))
            .thenReturn(List.of(c));

        int deleted = svc(base).sweep();

        assertThat(deleted).isZero();
        verify(conversationMapper, never()).deleteDraft(anyLong());
        verify(folderMapper, never()).existsByWorkspace(org.mockito.ArgumentMatchers.anyString(),
            anyLong(), org.mockito.ArgumentMatchers.anyString());
        assertThat(Files.exists(sessionDir.resolve("keep.txt"))).isTrue();
    }

    @Test
    void 留底目录有文件_同样不删行不删目录(@TempDir Path base) throws Exception {
        AssistantConversation c = draft(11L, "draft-backup-file", null);
        createDraftDirs(base, "draft-backup-file");
        Path backupFile = WorkspacePaths.backupDir(base, TENANT, USER, "draft-backup-file").resolve("old.md");
        Files.writeString(backupFile, "留底内容", StandardCharsets.UTF_8);
        when(conversationMapper.selectStaleDrafts(RetentionPolicyService.DRAFT_RETENTION_DAYS, 200, 0L))
            .thenReturn(List.of(c));

        int deleted = svc(base).sweep();

        assertThat(deleted).isZero();
        verify(conversationMapper, never()).deleteDraft(anyLong());
        assertThat(Files.readString(backupFile, StandardCharsets.UTF_8)).isEqualTo("留底内容");
        assertDraftDirsKept(base, "draft-backup-file");
    }

    @Test
    void 项目草稿行即使被mock返回也跳过_不删行不删目录(@TempDir Path base) throws Exception {
        AssistantConversation projectDraft = draft(2L, "proj-draft", 88L);
        // 盘上真实存在三目录（空）——项目草稿即使被旧 SQL/mock 漏进候选也不能删任何目录
        createDraftDirs(base, "proj-draft");
        when(conversationMapper.selectStaleDrafts(RetentionPolicyService.DRAFT_RETENTION_DAYS, 200, 0L))
            .thenReturn(List.of(projectDraft));

        int deleted = svc(base).sweep();

        assertThat(deleted).isZero();
        verify(conversationMapper, never()).deleteDraft(2L);
        verify(folderMapper, never()).existsByWorkspace(org.mockito.ArgumentMatchers.anyString(),
            anyLong(), org.mockito.ArgumentMatchers.anyString());
        verify(trashLedger, never()).deleteBySession(TENANT, USER, "proj-draft");
        assertDraftDirsKept(base, "proj-draft");
    }

    @Test
    void 删行后项目已存在_不删草稿目录且不计删除(@TempDir Path base) throws Exception {
        AssistantConversation c = draft(3L, "draft-just-became-project", null);
        createDraftDirs(base, "draft-just-became-project");
        when(conversationMapper.selectStaleDrafts(RetentionPolicyService.DRAFT_RETENTION_DAYS, 200, 0L))
            .thenReturn(List.of(c));
        when(conversationMapper.deleteDraft(3L)).thenReturn(1);
        when(folderMapper.existsByWorkspace(TENANT, USER, "draft-just-became-project")).thenReturn(true);

        int deleted = svc(base).sweep();

        assertThat(deleted).isZero();
        verify(conversationMapper).deleteDraft(3L);
        verify(folderMapper).existsByWorkspace(TENANT, USER, "draft-just-became-project");
        assertDraftDirsKept(base, "draft-just-became-project");
        verify(trashLedger, never()).deleteBySession(TENANT, USER, "draft-just-became-project");
    }

    @Test
    void 无文件普通草稿照常删行并删三目录(@TempDir Path base) throws Exception {
        AssistantConversation c = draft(4L, "draft-clean", null);
        createDraftDirs(base, "draft-clean");
        when(conversationMapper.selectStaleDrafts(RetentionPolicyService.DRAFT_RETENTION_DAYS, 200, 0L))
            .thenReturn(List.of(c));
        when(conversationMapper.deleteDraft(4L)).thenReturn(1);
        when(folderMapper.existsByWorkspace(TENANT, USER, "draft-clean")).thenReturn(false);

        int deleted = svc(base).sweep();

        assertThat(deleted).isEqualTo(1);
        verify(conversationMapper).deleteDraft(4L);
        assertDraftDirsDeleted(base, "draft-clean");
        verify(trashLedger).deleteBySession(TENANT, USER, "draft-clean");
    }

    @Test
    void 三目录断言反向探针_漏删留底或误删项目草稿目录会报错(@TempDir Path base) throws Exception {
        // 模拟错误实现：普通草稿只删了 session + trash，漏删 backup
        createDraftDirs(base, "probe-leak");
        deleteRecursively(WorkspacePaths.sessionDir(base, TENANT, USER, "probe-leak"));
        deleteRecursively(WorkspacePaths.trashDir(base, TENANT, USER, "probe-leak"));
        Throwable leak = catchThrowable(() -> assertDraftDirsDeleted(base, "probe-leak"));
        assertThat(leak).as("漏删留底目录必须被三目录断言捕获").isInstanceOf(AssertionError.class);
        assertThat(leak.getMessage()).contains("留底目录应被删除");

        // 模拟错误实现：项目草稿被误删了 backup 目录
        createDraftDirs(base, "probe-keep");
        deleteRecursively(WorkspacePaths.backupDir(base, TENANT, USER, "probe-keep"));
        Throwable keep = catchThrowable(() -> assertDraftDirsKept(base, "probe-keep"));
        assertThat(keep).as("项目草稿目录被误删必须被保留断言捕获").isInstanceOf(AssertionError.class);
        assertThat(keep.getMessage()).contains("留底目录应保留");
    }

    @Test
    void 单条异常不拖垮整轮_后续草稿照删(@TempDir Path base) throws Exception {
        AssistantConversation bad = draft(5L, "draft-bad", null);
        AssistantConversation good = draft(6L, "draft-good", null);
        createDraftDirs(base, "draft-good");
        when(conversationMapper.selectStaleDrafts(RetentionPolicyService.DRAFT_RETENTION_DAYS, 200, 0L))
            .thenReturn(List.of(bad, good));
        when(conversationMapper.deleteDraft(5L)).thenThrow(new IllegalStateException("db blip"));
        when(conversationMapper.deleteDraft(6L)).thenReturn(1);
        when(folderMapper.existsByWorkspace(TENANT, USER, "draft-good")).thenReturn(false);

        int deleted = svc(base).sweep();

        assertThat(deleted).isEqualTo(1);
        verify(conversationMapper, times(1)).deleteDraft(5L);
        verify(conversationMapper, times(1)).deleteDraft(6L);
        assertDraftDirsDeleted(base, "draft-good");
    }

    @Test
    void 草稿SQL带folder_id空守卫_项目草稿与补挂条件不可放宽() throws Exception {
        String stale = join(AssistantConversationMapper.class.getMethod("selectStaleDrafts",
            int.class, int.class, long.class).getAnnotation(Select.class).value());
        assertThat(stale).contains("c.folder_id IS NULL");

        String delete = join(AssistantConversationMapper.class.getMethod("deleteDraft", Long.class)
            .getAnnotation(Delete.class).value());
        assertThat(delete).contains("is_draft='1' AND folder_id IS NULL");

        String bindDraft = join(AssistantConversationMapper.class.getMethod("bindDraftFolder",
            String.class, Long.class, String.class, Long.class).getAnnotation(Update.class).value());
        assertThat(bindDraft).contains("is_draft='1' AND folder_id IS NULL AND del_flag='0'");

        String bindFolder = join(AssistantConversationMapper.class.getMethod("bindFolder",
            String.class, Long.class, Long.class, Long.class).getAnnotation(Update.class).value());
        assertThat(bindFolder).contains("folder_id IS NULL AND del_flag='0' AND is_draft='0'");

        String projectDraft = join(AssistantConversationMapper.class.getMethod("insertProjectDraftIgnore",
            AssistantConversation.class).getAnnotation(Insert.class).value());
        assertThat(projectDraft).contains("folder_id", "folder_task", "'1'", "'0'", "ON CONFLICT");
    }

    @Test
    void 清理路径顺序锁内复核_sourceGuard() throws Exception {
        String src = readServiceSource();
        String sweepOne = methodBody(src, "private int sweepOne(WorkspaceJanitor janitor, AssistantConversation c)");
        int lock = sweepOne.indexOf("WorkspaceStore.underSessionLock");
        int hasFiles = sweepOne.indexOf("janitor.sessionHasFiles");
        int del = sweepOne.indexOf("conversationMapper.deleteDraft");
        int exists = sweepOne.indexOf("folderMapper.existsByWorkspace");
        int delDirs = sweepOne.indexOf("janitor.deleteDraftSessionDirs");
        assertThat(lock).isGreaterThanOrEqualTo(0);
        assertThat(hasFiles).isGreaterThan(lock);
        assertThat(del).isGreaterThan(hasFiles);
        assertThat(exists).isGreaterThan(del);
        assertThat(delDirs).isGreaterThan(exists);
    }

    private static String join(String[] parts) {
        return String.join("", parts);
    }

    private static String readServiceSource() throws Exception {
        String rel = "backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/"
            + "service/DraftCleanupService.java";
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve(rel);
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate, StandardCharsets.UTF_8);
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 DraftCleanupService.java");
    }

    private static String methodBody(String src, String signaturePrefix) {
        int at = src.indexOf(signaturePrefix);
        if (at < 0) {
            throw new AssertionError("找不到方法：" + signaturePrefix);
        }
        int brace = src.indexOf('{', at);
        int depth = 0;
        for (int i = brace; i < src.length(); i++) {
            char ch = src.charAt(i);
            if (ch == '{') {
                depth++;
            } else if (ch == '}') {
                depth--;
                if (depth == 0) {
                    return src.substring(brace, i + 1);
                }
            }
        }
        throw new AssertionError("方法体未闭合：" + signaturePrefix);
    }
}

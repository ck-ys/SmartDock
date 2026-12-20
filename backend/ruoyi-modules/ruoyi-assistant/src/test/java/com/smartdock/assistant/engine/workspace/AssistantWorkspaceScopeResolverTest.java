package com.smartdock.assistant.engine.workspace;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantFolderMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工作区统一解析器（契约 §3.9 / 设计 §2.4）：严格解析 resolve、按项目解析 resolveByFolder、
 * 运行期兜底 resolveForRuntime 的失败关闭口径与旧构造兼容（folderMapper=null 遇 folder_id 一律 404）。
 */
@Tag("local")
class AssistantWorkspaceScopeResolverTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long OTHER = 8L;
    private static final Long FOLDER_ID = 88L;

    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final AssistantFolderMapper folderMapper = mock(AssistantFolderMapper.class);
    private final AssistantWorkspaceScopeResolver resolver =
        new AssistantWorkspaceScopeResolver(conversationMapper, folderMapper);

    private static AssistantConversation conv(Long userId, String threadId, Long folderId) {
        AssistantConversation c = new AssistantConversation();
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setThreadId(threadId);
        c.setFolderId(folderId);
        return c;
    }

    private static AssistantFolder folder(Long id, String workspaceKey, String archived) {
        AssistantFolder f = new AssistantFolder();
        f.setId(id);
        f.setTenantId(TENANT);
        f.setUserId(USER);
        f.setWorkspaceKey(workspaceKey);
        f.setIsArchived(archived);
        f.setDelFlag("0");
        return f;
    }

    private static WorkspaceFileException expectStatus(org.junit.jupiter.api.function.Executable call, int status,
                                                       String msgPart) {
        WorkspaceFileException e = org.junit.jupiter.api.Assertions.assertThrows(WorkspaceFileException.class, call);
        assertThat(e.status()).isEqualTo(status);
        assertThat(e.getMessage()).contains(msgPart);
        return e;
    }

    // ── resolve ───────────────────────────────────────────────────────

    @Test
    void resolve_空thread400_不存在或异主404() {
        expectStatus(() -> resolver.resolve(TENANT, USER, null), 400, "会话编号不能为空");
        expectStatus(() -> resolver.resolve(TENANT, USER, "  "), 400, "会话编号不能为空");

        when(conversationMapper.selectByThread(TENANT, "missing")).thenReturn(null);
        expectStatus(() -> resolver.resolve(TENANT, USER, "missing"), 404, "会话不存在或无权访问");

        when(conversationMapper.selectByThread(TENANT, "other")).thenReturn(conv(OTHER, "other", null));
        expectStatus(() -> resolver.resolve(TENANT, USER, "other"), 404, "会话不存在或无权访问");
        verify(folderMapper, never()).selectOwned(org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void resolve_普通会话返回threadId目录且不查项目表() {
        when(conversationMapper.selectByThread(TENANT, "th-plain")).thenReturn(conv(USER, "th-plain", null));

        AssistantWorkspaceScopeResolver.WorkspaceScope scope = resolver.resolve(TENANT, USER, "th-plain");

        assertThat(scope.workspaceKey()).isEqualTo("th-plain");
        assertThat(scope.threadId()).isEqualTo("th-plain");
        assertThat(scope.folderId()).isNull();
        assertThat(scope.archived()).isFalse();
        assertThat(scope.folder()).isNull();
        assertThat(scope.hasFolder()).isFalse();
        assertThat(scope.projectScope()).isFalse();
        verify(folderMapper, never()).selectOwned(org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void resolve_项目任务返回项目共享目录与归档标记() {
        AssistantFolder f = folder(FOLDER_ID, "wk-proj", "1");
        when(conversationMapper.selectByThread(TENANT, "th-proj")).thenReturn(conv(USER, "th-proj", FOLDER_ID));
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID)).thenReturn(f);

        AssistantWorkspaceScopeResolver.WorkspaceScope scope = resolver.resolve(TENANT, USER, "th-proj");

        assertThat(scope.workspaceKey()).isEqualTo("wk-proj");
        assertThat(scope.threadId()).isEqualTo("th-proj");
        assertThat(scope.folderId()).isEqualTo(FOLDER_ID);
        assertThat(scope.archived()).isTrue();
        assertThat(scope.folder()).isSameAs(f);
        assertThat(scope.hasFolder()).isTrue();
        assertThat(scope.projectScope()).isTrue();
    }

    @Test
    void resolve_项目缺失不回退任务目录_旧构造folderMapper空也404_failClosed() {
        when(conversationMapper.selectByThread(TENANT, "th-proj")).thenReturn(conv(USER, "th-proj", FOLDER_ID));
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID)).thenReturn(null);
        expectStatus(() -> resolver.resolve(TENANT, USER, "th-proj"), 404, "项目不存在或无权访问");

        // 兼容 1 参构造：folderMapper=null，遇 folder_id 必须 404 不回退 threadId 目录
        AssistantWorkspaceScopeResolver legacy = new AssistantWorkspaceScopeResolver(conversationMapper);
        expectStatus(() -> legacy.resolve(TENANT, USER, "th-proj"), 404, "项目不存在或无权访问");
    }

    @Test
    void resolve_项目工作区键为空500_实体id缺失回落请求id() {
        AssistantFolder blankKey = folder(null, "  ", "0");
        when(conversationMapper.selectByThread(TENANT, "th-proj")).thenReturn(conv(USER, "th-proj", FOLDER_ID));
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID)).thenReturn(blankKey);
        expectStatus(() -> resolver.resolve(TENANT, USER, "th-proj"), 500, "项目工作区不可用");

        AssistantFolder noId = folder(null, "wk-proj", "0");
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID)).thenReturn(noId);
        AssistantWorkspaceScopeResolver.WorkspaceScope scope = resolver.resolve(TENANT, USER, "th-proj");
        assertThat(scope.folderId()).isEqualTo(FOLDER_ID);
    }

    // ── resolveByFolder ──────────────────────────────────────────────

    @Test
    void resolveByFolder_空或非正400_不存在404_成功threadId为空() {
        for (Long bad : new Long[]{null, 0L, -1L}) {
            expectStatus(() -> resolver.resolveByFolder(TENANT, USER, bad), 400, "项目编号不正确");
        }
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID)).thenReturn(null);
        expectStatus(() -> resolver.resolveByFolder(TENANT, USER, FOLDER_ID), 404, "项目不存在或无权访问");

        AssistantFolder f = folder(FOLDER_ID, "wk-proj", "0");
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID)).thenReturn(f);
        AssistantWorkspaceScopeResolver.WorkspaceScope scope = resolver.resolveByFolder(TENANT, USER, FOLDER_ID);
        assertThat(scope.workspaceKey()).isEqualTo("wk-proj");
        assertThat(scope.threadId()).isNull();
        assertThat(scope.folderId()).isEqualTo(FOLDER_ID);
        assertThat(scope.archived()).isFalse();
        assertThat(scope.projectScope()).isTrue();
    }

    @Test
    void resolveByFolder_旧构造folderMapper空按404处理() {
        AssistantWorkspaceScopeResolver legacy = new AssistantWorkspaceScopeResolver(conversationMapper);
        expectStatus(() -> legacy.resolveByFolder(TENANT, USER, FOLDER_ID), 404, "项目不存在或无权访问");
        expectStatus(() -> legacy.resolveByFolder(TENANT, USER, 0L), 400, "项目编号不正确");
    }

    // ── resolveForRuntime ───────────────────────────────────────────

    @Test
    void resolveForRuntime_空thread按普通工作区不查库() {
        AssistantWorkspaceScopeResolver.WorkspaceScope nullScope = resolver.resolveForRuntime(TENANT, USER, null);
        assertThat(nullScope.workspaceKey()).isEmpty();
        assertThat(nullScope.threadId()).isNull();
        assertThat(nullScope.projectScope()).isFalse();

        AssistantWorkspaceScopeResolver.WorkspaceScope blankScope = resolver.resolveForRuntime(TENANT, USER, "  ");
        assertThat(blankScope.workspaceKey()).isEqualTo("  ");
        assertThat(blankScope.threadId()).isEqualTo("  ");
        assertThat(blankScope.projectScope()).isFalse();
        verify(conversationMapper, never()).selectByThread(org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void resolveForRuntime_会话查不到或DB异常降级普通工作区() {
        when(conversationMapper.selectByThread(TENANT, "missing")).thenReturn(null);
        AssistantWorkspaceScopeResolver.WorkspaceScope missing = resolver.resolveForRuntime(TENANT, USER, "missing");
        assertThat(missing.workspaceKey()).isEqualTo("missing");
        assertThat(missing.threadId()).isEqualTo("missing");
        assertThat(missing.projectScope()).isFalse();

        when(conversationMapper.selectByThread(TENANT, "db-down"))
            .thenThrow(new DataAccessResourceFailureException("pg down"));
        AssistantWorkspaceScopeResolver.WorkspaceScope degraded = resolver.resolveForRuntime(TENANT, USER, "db-down");
        assertThat(degraded.workspaceKey()).isEqualTo("db-down");
        assertThat(degraded.threadId()).isEqualTo("db-down");
        assertThat(degraded.projectScope()).isFalse();
        assertThat(degraded.folderId()).isNull();
    }

    @Test
    void resolveForRuntime_异主404_普通会话返回普通scope() {
        when(conversationMapper.selectByThread(TENANT, "other")).thenReturn(conv(OTHER, "other", null));
        expectStatus(() -> resolver.resolveForRuntime(TENANT, USER, "other"), 404, "会话不存在或无权访问");

        when(conversationMapper.selectByThread(TENANT, "th-plain")).thenReturn(conv(USER, "th-plain", null));
        AssistantWorkspaceScopeResolver.WorkspaceScope plain = resolver.resolveForRuntime(TENANT, USER, "th-plain");
        assertThat(plain.workspaceKey()).isEqualTo("th-plain");
        assertThat(plain.folderId()).isNull();
        assertThat(plain.projectScope()).isFalse();
    }

    @Test
    void resolveForRuntime_项目查询DB异常503_failClosed不落任务目录() {
        when(conversationMapper.selectByThread(TENANT, "th-proj")).thenReturn(conv(USER, "th-proj", FOLDER_ID));
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID))
            .thenThrow(new DataAccessResourceFailureException("pg down"));

        WorkspaceFileException e = expectStatus(() -> resolver.resolveForRuntime(TENANT, USER, "th-proj"),
            503, "项目工作区暂不可用，请稍后重试");
        assertThat(e.status()).isEqualTo(503);
    }

    @Test
    void resolveForRuntime_项目缺失或旧构造404_成功返回项目scope() {
        when(conversationMapper.selectByThread(TENANT, "th-proj")).thenReturn(conv(USER, "th-proj", FOLDER_ID));
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID)).thenReturn(null);
        expectStatus(() -> resolver.resolveForRuntime(TENANT, USER, "th-proj"), 404, "项目不存在或无权访问");

        AssistantWorkspaceScopeResolver legacy = new AssistantWorkspaceScopeResolver(conversationMapper);
        expectStatus(() -> legacy.resolveForRuntime(TENANT, USER, "th-proj"), 404, "项目不存在或无权访问");

        AssistantFolder f = folder(FOLDER_ID, "wk-proj", "0");
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID)).thenReturn(f);
        AssistantWorkspaceScopeResolver.WorkspaceScope scope = resolver.resolveForRuntime(TENANT, USER, "th-proj");
        assertThat(scope.workspaceKey()).isEqualTo("wk-proj");
        assertThat(scope.threadId()).isEqualTo("th-proj");
        assertThat(scope.folderId()).isEqualTo(FOLDER_ID);
        assertThat(scope.projectScope()).isTrue();
        assertThat(scope.archived()).isFalse();
    }
}

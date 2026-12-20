package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.WorkspaceScope;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 草稿服务项目分支（契约 §3.7.1）：带 folderId 时校验项目归属 / 归档；无会话建项目草稿行；
 * 已有同项目返回、异项目 409、普通正式 409、普通草稿空目录 CAS 补挂、非空 409；
 * 3 参旧重载保持普通草稿行为；两重载事务 rollbackFor。
 */
@Tag("local")
class ConversationDraftServiceProjectTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long OTHER = 8L;
    private static final Long FOLDER_ID = 88L;
    private static final String PROJECT_KEY = "wk-proj";

    private final AssistantConversationMapper mapper = mock(AssistantConversationMapper.class);
    private final AssistantWorkspaceScopeResolver scopeResolver = mock(AssistantWorkspaceScopeResolver.class);
    private final WorkspaceManager workspaceManager = mock(WorkspaceManager.class);

    private ConversationDraftService svc(Path base) {
        when(workspaceManager.getWorkspace()).thenReturn(base);
        return new ConversationDraftService(mapper, scopeResolver, workspaceManager);
    }

    private ConversationDraftService svc() {
        return svc(Path.of("."));
    }

    private static WorkspaceScope scope(boolean archived) {
        AssistantFolder f = new AssistantFolder();
        f.setId(FOLDER_ID);
        f.setTenantId(TENANT);
        f.setUserId(USER);
        f.setName("项目 A");
        f.setWorkspaceKey(PROJECT_KEY);
        f.setIsArchived(archived ? "1" : "0");
        return new WorkspaceScope(PROJECT_KEY, null, FOLDER_ID, archived, f);
    }

    private static AssistantConversation row(Long userId, String threadId, String isDraft, Long folderId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(101L);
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

    private static ServiceException expect(org.junit.jupiter.api.function.Executable call, int code) {
        ServiceException e = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class, call);
        assertThat(e.getCode()).isEqualTo(code);
        return e;
    }

    @Test
    void 新会话带folderId_建项目草稿行并返回() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(false));
        AssistantConversation stored = row(USER, "th-1", "1", FOLDER_ID);
        when(mapper.selectByThread(TENANT, "th-1")).thenReturn(null, stored);

        AssistantConversation out = svc().ensureDraft(TENANT, USER, "  th-1  ", FOLDER_ID);

        assertThat(out).isSameAs(stored);
        ArgumentCaptor<AssistantConversation> cap = ArgumentCaptor.forClass(AssistantConversation.class);
        verify(mapper).insertProjectDraftIgnore(cap.capture());
        AssistantConversation draft = cap.getValue();
        assertThat(draft.getId()).isNotNull();
        assertThat(draft.getTenantId()).isEqualTo(TENANT);
        assertThat(draft.getUserId()).isEqualTo(USER);
        assertThat(draft.getThreadId()).isEqualTo("th-1");
        assertThat(draft.getTitle()).isNull();
        assertThat(draft.getStatus()).isEqualTo("ACTIVE");
        assertThat(draft.getIsDraft()).isEqualTo("1");
        assertThat(draft.getIsPinned()).isEqualTo("0");
        assertThat(draft.getDelFlag()).isEqualTo("0");
        assertThat(draft.getFolderId()).isEqualTo(FOLDER_ID);
        assertThat(draft.getFolderTask()).isEqualTo("1");
        verify(mapper, never()).insertDraftIgnore(any());
        verify(mapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        verify(mapper, org.mockito.Mockito.times(2)).selectByThread(TENANT, "th-1");
    }

    @Test
    void 已有同项目会话_直接返回不插入不补挂() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(false));
        AssistantConversation existing = row(USER, "th-1", "0", FOLDER_ID);
        when(mapper.selectByThread(TENANT, "th-1")).thenReturn(existing);

        AssistantConversation out = svc().ensureDraft(TENANT, USER, "th-1", FOLDER_ID);

        assertThat(out).isSameAs(existing);
        verify(mapper, never()).insertProjectDraftIgnore(any());
        verify(mapper, never()).insertDraftIgnore(any());
        verify(mapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
    }

    @Test
    void 已有同项目草稿会话_直接返回不补挂不重复插入() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(false));
        AssistantConversation existingDraft = row(USER, "th-draft-p", "1", FOLDER_ID);
        when(mapper.selectByThread(TENANT, "th-draft-p")).thenReturn(existingDraft);

        AssistantConversation out = svc().ensureDraft(TENANT, USER, "th-draft-p", FOLDER_ID);

        assertThat(out).isSameAs(existingDraft);
        assertThat(out.getIsDraft()).isEqualTo("1");
        assertThat(out.getFolderId()).isEqualTo(FOLDER_ID);
        verify(mapper, never()).insertProjectDraftIgnore(any());
        verify(mapper, never()).insertDraftIgnore(any());
        verify(mapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
    }

    @Test
    void 已有普通正式会话_409不改挂() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(false));
        when(mapper.selectByThread(TENANT, "th-1")).thenReturn(row(USER, "th-1", "0", null));

        ServiceException e = expect(() -> svc().ensureDraft(TENANT, USER, "th-1", FOLDER_ID), 409);
        assertThat(e.getMessage()).isEqualTo("该会话已有归属，不能改挂项目，请新建任务");
        verify(mapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        verify(mapper, never()).insertProjectDraftIgnore(any());
        verify(mapper, never()).insertDraftIgnore(any());
    }

    @Test
    void 已有异项目会话_409不改挂() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(false));
        when(mapper.selectByThread(TENANT, "th-1")).thenReturn(row(USER, "th-1", "1", 99L));

        ServiceException e = expect(() -> svc().ensureDraft(TENANT, USER, "th-1", FOLDER_ID), 409);
        assertThat(e.getMessage()).isEqualTo("该会话已归属其他项目，不能改挂，请新建任务");
        verify(mapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        verify(mapper, never()).insertProjectDraftIgnore(any());
        verify(mapper, never()).insertDraftIgnore(any());
    }

    @Test
    void 已有异主会话_403不泄露不补挂() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(false));
        when(mapper.selectByThread(TENANT, "th-1")).thenReturn(row(OTHER, "th-1", "1", null));

        ServiceException e = expect(() -> svc().ensureDraft(TENANT, USER, "th-1", FOLDER_ID), 403);
        assertThat(e.getMessage()).isEqualTo("会话不存在或无权访问");
        verify(mapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
    }

    @Test
    void 归档项目_403不查会话不建行() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(true));

        ServiceException e = expect(() -> svc().ensureDraft(TENANT, USER, "th-1", FOLDER_ID), 403);
        assertThat(e.getMessage()).isEqualTo("项目已归档（只读回放），请先恢复项目后再操作");
        verifyNoInteractions(mapper);
    }

    @Test
    void 项目不存在404_非法项目号400_不查会话() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenThrow(WorkspaceFileException.notFound("项目不存在或无权访问"));
        ServiceException e404 = expect(() -> svc().ensureDraft(TENANT, USER, "th-1", FOLDER_ID), 404);
        assertThat(e404.getMessage()).isEqualTo("项目不存在或无权访问");

        when(scopeResolver.resolveByFolder(TENANT, USER, 0L))
            .thenThrow(WorkspaceFileException.badRequest("项目编号不正确"));
        ServiceException e400 = expect(() -> svc().ensureDraft(TENANT, USER, "th-1", 0L), 400);
        assertThat(e400.getMessage()).isEqualTo("项目编号不正确");
        verifyNoInteractions(mapper);
    }

    @Test
    void 普通草稿空目录_CAS补挂后返回项目行(@TempDir Path base) throws Exception {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(false));
        AssistantConversation draft = row(USER, "th-1", "1", null);
        AssistantConversation bound = row(USER, "th-1", "1", FOLDER_ID);
        when(mapper.selectByThread(TENANT, "th-1")).thenReturn(draft, bound);
        when(mapper.bindDraftFolder(TENANT, USER, "th-1", FOLDER_ID)).thenReturn(1);
        Files.createDirectories(WorkspacePaths.sessionDir(base, TENANT, USER, "th-1")); // 空目录

        AssistantConversation out = svc(base).ensureDraft(TENANT, USER, "th-1", FOLDER_ID);

        assertThat(out).isSameAs(bound);
        verify(mapper).bindDraftFolder(TENANT, USER, "th-1", FOLDER_ID);
        verify(mapper, never()).insertProjectDraftIgnore(any());
    }

    @Test
    void 普通草稿目录非空_409不补挂(@TempDir Path base) throws Exception {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(false));
        when(mapper.selectByThread(TENANT, "th-1")).thenReturn(row(USER, "th-1", "1", null));
        Path dir = WorkspacePaths.sessionDir(base, TENANT, USER, "th-1");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("x.txt"), "keep", StandardCharsets.UTF_8);

        ServiceException e = expect(() -> svc(base).ensureDraft(TENANT, USER, "th-1", FOLDER_ID), 409);
        assertThat(e.getMessage()).isEqualTo("草稿已有文件，请新建任务");
        verify(mapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        assertThat(Files.readString(dir.resolve("x.txt"), StandardCharsets.UTF_8)).isEqualTo("keep");
    }

    @Test
    void 普通草稿旧路径是文件或工作区缺失_保守409(@TempDir Path base) throws Exception {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(false));
        when(mapper.selectByThread(TENANT, "th-file")).thenReturn(row(USER, "th-file", "1", null));
        Path dir = WorkspacePaths.sessionDir(base, TENANT, USER, "th-file");
        Files.createDirectories(dir.getParent());
        Files.writeString(dir, "not a dir", StandardCharsets.UTF_8);
        ServiceException e = expect(() -> svc(base).ensureDraft(TENANT, USER, "th-file", FOLDER_ID), 409);
        assertThat(e.getMessage()).isEqualTo("草稿已有文件，请新建任务");

        ConversationDraftService svc = svc(base);
        when(workspaceManager.getWorkspace()).thenThrow(new IllegalStateException("no workspace"));
        when(mapper.selectByThread(TENANT, "th-null")).thenReturn(row(USER, "th-null", "1", null));
        ServiceException e2 = expect(() -> svc.ensureDraft(TENANT, USER, "th-null", FOLDER_ID), 409);
        assertThat(e2.getMessage()).isEqualTo("草稿已有文件，请新建任务");
        verify(mapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
    }

    @Test
    void CAS未命中_回查同项目成功_其他项目409_空500_异主403(@TempDir Path base) {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(false));
        // 同项目：回查已挂同一项目
        AssistantConversation draftA = row(USER, "th-a", "1", null);
        when(mapper.selectByThread(TENANT, "th-a"))
            .thenReturn(draftA, row(USER, "th-a", "1", FOLDER_ID));
        when(mapper.bindDraftFolder(TENANT, USER, "th-a", FOLDER_ID)).thenReturn(0);
        AssistantConversation ok = svc(base).ensureDraft(TENANT, USER, "th-a", FOLDER_ID);
        assertThat(ok.getFolderId()).isEqualTo(FOLDER_ID);

        // 其他项目
        when(mapper.selectByThread(TENANT, "th-b"))
            .thenReturn(row(USER, "th-b", "1", null), row(USER, "th-b", "1", 99L));
        when(mapper.bindDraftFolder(TENANT, USER, "th-b", FOLDER_ID)).thenReturn(0);
        ServiceException e409 = expect(() -> svc(base).ensureDraft(TENANT, USER, "th-b", FOLDER_ID), 409);
        assertThat(e409.getMessage()).isEqualTo("该会话已归属其他项目，不能改挂，请新建任务");

        // 并发删了
        when(mapper.selectByThread(TENANT, "th-c"))
            .thenReturn(row(USER, "th-c", "1", null), (AssistantConversation) null);
        when(mapper.bindDraftFolder(TENANT, USER, "th-c", FOLDER_ID)).thenReturn(0);
        ServiceException e500 = expect(() -> svc(base).ensureDraft(TENANT, USER, "th-c", FOLDER_ID), 500);
        assertThat(e500.getMessage()).isEqualTo("草稿会话创建失败");

        // 并发变成异主
        when(mapper.selectByThread(TENANT, "th-d"))
            .thenReturn(row(USER, "th-d", "1", null), row(OTHER, "th-d", "1", FOLDER_ID));
        when(mapper.bindDraftFolder(TENANT, USER, "th-d", FOLDER_ID)).thenReturn(0);
        ServiceException e403 = expect(() -> svc(base).ensureDraft(TENANT, USER, "th-d", FOLDER_ID), 403);
        assertThat(e403.getMessage()).isEqualTo("会话不存在或无权访问");
    }

    @Test
    void 插入后回查为空500_异主403() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(false));
        when(mapper.selectByThread(TENANT, "th-null")).thenReturn(null, (AssistantConversation) null);
        ServiceException e = expect(() -> svc().ensureDraft(TENANT, USER, "th-null", FOLDER_ID), 500);
        assertThat(e.getMessage()).isEqualTo("草稿会话创建失败");
        verify(mapper).insertProjectDraftIgnore(any());

        when(mapper.selectByThread(TENANT, "th-other")).thenReturn(null, row(OTHER, "th-other", "1", FOLDER_ID));
        ServiceException e403 = expect(() -> svc().ensureDraft(TENANT, USER, "th-other", FOLDER_ID), 403);
        assertThat(e403.getMessage()).isEqualTo("会话不存在或无权访问");
    }

    @Test
    void 三参旧重载保持普通草稿行为_不查项目表只写普通草稿() {
        AssistantConversation stored = row(USER, "th-1", "1", null);
        when(mapper.selectByThread(TENANT, "th-1")).thenReturn(null, stored);

        AssistantConversation out = svc().ensureDraft(TENANT, USER, "th-1");

        assertThat(out).isSameAs(stored);
        verify(mapper).insertDraftIgnore(any());
        verify(mapper, never()).insertProjectDraftIgnore(any());
        verifyNoInteractions(scopeResolver);
    }

    @Test
    void 两重载均带事务回滚() throws Exception {
        for (Class<?>[] params : new Class<?>[][]{
            {String.class, Long.class, String.class},
            {String.class, Long.class, String.class, Long.class}}) {
            Method m = ConversationDraftService.class.getMethod("ensureDraft", params);
            Transactional tx = m.getAnnotation(Transactional.class);
            assertThat(tx).as(Arrays.toString(params) + " 必须带 @Transactional").isNotNull();
            assertThat(Arrays.asList(tx.rollbackFor())).contains(Exception.class);
        }
    }
}

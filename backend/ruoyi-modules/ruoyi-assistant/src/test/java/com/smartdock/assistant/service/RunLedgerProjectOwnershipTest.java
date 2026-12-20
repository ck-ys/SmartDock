package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.InstanceIdentityGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.WorkspaceScope;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantRunIssueMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.support.AssistantPiiFilter;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * RunLedger 项目归属与草稿补挂（契约 §3.7.1 / §3.9 / P1-6）：首句落库前校验项目（404/403/400），
 * 新会话写 folder_id + folder_task='1'；已有正式普通会话 / 异项目 409 不改挂；普通草稿空目录在会话锁内
 * CAS 补挂后转正并返回项目作用域；普通会话不带 folderId 仍为 threadId scope；失败路径不登记 run、
 * 不落 user 消息；6 参 / 7 参 persistUserRound 均带 rollbackFor 事务。
 */
@Tag("local")
class RunLedgerProjectOwnershipTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long OTHER = 8L;
    private static final Long FOLDER_ID = 88L;
    private static final String PROJECT_KEY = "wk-proj";

    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final AssistantMessageMapper messageMapper = mock(AssistantMessageMapper.class);
    private final AssistantRunMapper runMapper = mock(AssistantRunMapper.class);
    private final AssistantRunIssueMapper issueMapper = mock(AssistantRunIssueMapper.class);
    private final AssistantPiiFilter piiFilter = mock(AssistantPiiFilter.class);
    private final InstanceIdentityGateway instanceIdentity = mock(InstanceIdentityGateway.class);
    private final MessageWriteService messageWriteService = mock(MessageWriteService.class);
    private final AssistantWorkspaceScopeResolver scopeResolver = mock(AssistantWorkspaceScopeResolver.class);
    private final WorkspaceManager workspaceManager = mock(WorkspaceManager.class);

    private RunLedgerService svc(Path base) {
        when(workspaceManager.getWorkspace()).thenReturn(base);
        return new RunLedgerService(conversationMapper, messageMapper, runMapper, issueMapper, piiFilter,
            instanceIdentity, messageWriteService, scopeResolver, workspaceManager);
    }

    private RunLedgerService svc() {
        return svc(Path.of("."));
    }

    private static WorkspaceScope scope(Long folderId, String workspaceKey, boolean archived) {
        AssistantFolder f = null;
        if (folderId != null) {
            f = new AssistantFolder();
            f.setId(folderId);
            f.setTenantId(TENANT);
            f.setUserId(USER);
            f.setWorkspaceKey(workspaceKey);
            f.setIsArchived(archived ? "1" : "0");
        }
        return new WorkspaceScope(workspaceKey, folderId == null ? workspaceKey : null, folderId, archived, f);
    }

    private static AssistantConversation row(Long userId, String threadId, String isDraft, Long folderId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(11L);
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setThreadId(threadId);
        c.setTitle(null);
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

    // ── ensureConversation / persistUserRound 项目分支 ────────────────

    @Test
    void 新会话带folderId_插入行写folderId与folderTask1_返回项目scope并落消息(@TempDir Path base) {
        WorkspaceScope project = scope(FOLDER_ID, PROJECT_KEY, false);
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(project);
        AssistantConversation stored = row(USER, "th-new", "0", FOLDER_ID);
        when(conversationMapper.selectByThread(TENANT, "th-new")).thenReturn(null, stored);
        when(runMapper.insertIgnoreRun(any())).thenReturn(1);

        WorkspaceScope out = svc(base).persistUserRound(TENANT, USER, "th-new", "run-1", "首条标题", "你好", FOLDER_ID);

        assertThat(out).isSameAs(project);
        assertThat(out.projectScope()).isTrue();
        assertThat(out.workspaceKey()).isEqualTo(PROJECT_KEY);
        ArgumentCaptor<AssistantConversation> cap = ArgumentCaptor.forClass(AssistantConversation.class);
        verify(conversationMapper).insertIgnoreThread(cap.capture());
        AssistantConversation inserted = cap.getValue();
        assertThat(inserted.getTenantId()).isEqualTo(TENANT);
        assertThat(inserted.getUserId()).isEqualTo(USER);
        assertThat(inserted.getThreadId()).isEqualTo("th-new");
        assertThat(inserted.getTitle()).isEqualTo("首条标题");
        assertThat(inserted.getStatus()).isEqualTo("ACTIVE");
        assertThat(inserted.getDelFlag()).isEqualTo("0");
        assertThat(inserted.getFolderId()).isEqualTo(FOLDER_ID);
        assertThat(inserted.getFolderTask()).isEqualTo("1");
        verify(messageWriteService).appendUserMessage(TENANT, 11L, USER, "你好");
        verify(runMapper).acquireThreadSendLock(TENANT, USER, "th-new");
        verify(runMapper).countOtherRunning(TENANT, "th-new", USER, "run-1");
    }

    @Test
    void 新会话不带folderId_写null与folderTask0_不查项目表_返回普通scope() {
        AssistantConversation stored = row(USER, "th-plain", "0", null);
        when(conversationMapper.selectByThread(TENANT, "th-plain")).thenReturn(null, stored);
        when(runMapper.insertIgnoreRun(any())).thenReturn(1);

        WorkspaceScope out = svc().persistUserRound(TENANT, USER, "th-plain", "run-1", "标题", null);

        assertThat(out.workspaceKey()).isEqualTo("th-plain");
        assertThat(out.threadId()).isEqualTo("th-plain");
        assertThat(out.folderId()).isNull();
        assertThat(out.projectScope()).isFalse();
        assertThat(out.archived()).isFalse();
        ArgumentCaptor<AssistantConversation> cap = ArgumentCaptor.forClass(AssistantConversation.class);
        verify(conversationMapper).insertIgnoreThread(cap.capture());
        assertThat(cap.getValue().getFolderId()).isNull();
        assertThat(cap.getValue().getFolderTask()).isEqualTo("0");
        verifyNoInteractions(scopeResolver);
        verify(messageWriteService, never()).appendUserMessage(anyString(), anyLong(), anyLong(), anyString());
    }

    @Test
    void 已有普通正式会话带folderId_409不改挂不转正不落消息() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenReturn(scope(FOLDER_ID, PROJECT_KEY, false));
        when(conversationMapper.selectByThread(TENANT, "th-formal"))
            .thenReturn(row(USER, "th-formal", "0", null));

        ServiceException e = expect(
            () -> svc().ensureConversation(TENANT, USER, "th-formal", "标题", FOLDER_ID), 409);
        assertThat(e.getMessage()).isEqualTo("该会话已有归属，不能改挂项目，请新建任务");
        verify(conversationMapper, never()).insertIgnoreThread(any());
        verify(conversationMapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        verify(conversationMapper, never()).promoteDraft(anyString(), anyLong(), anyString(), anyString());
        verifyNoInteractions(runMapper);
        verifyNoInteractions(messageWriteService);
    }

    @Test
    void 已有项目会话带不同folderId_409不改挂() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenReturn(scope(FOLDER_ID, PROJECT_KEY, false));
        when(conversationMapper.selectByThread(TENANT, "th-p")).thenReturn(row(USER, "th-p", "0", 99L));

        ServiceException e = expect(
            () -> svc().ensureConversation(TENANT, USER, "th-p", "标题", FOLDER_ID), 409);
        assertThat(e.getMessage()).isEqualTo("该会话已归属其他项目，不能改挂，请新建任务");
        verify(conversationMapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        verify(conversationMapper, never()).promoteDraft(anyString(), anyLong(), anyString(), anyString());
    }

    @Test
    void 已有同项目会话带folderId_直接返回不补挂不重复转正() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenReturn(scope(FOLDER_ID, PROJECT_KEY, false));
        when(conversationMapper.selectByThread(TENANT, "th-p")).thenReturn(row(USER, "th-p", "0", FOLDER_ID));

        Long id = svc().ensureConversation(TENANT, USER, "th-p", "标题", FOLDER_ID);

        assertThat(id).isEqualTo(11L);
        verify(conversationMapper, never()).insertIgnoreThread(any());
        verify(conversationMapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        verify(conversationMapper, never()).promoteDraft(anyString(), anyLong(), anyString(), anyString());
    }

    @Test
    void 已有项目会话未带folderId且项目归档_403不发消息不登记run() {
        when(conversationMapper.selectByThread(TENANT, "th-arch"))
            .thenReturn(row(USER, "th-arch", "0", FOLDER_ID));
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenReturn(scope(FOLDER_ID, PROJECT_KEY, true));

        ServiceException e = expect(
            () -> svc().persistUserRound(TENANT, USER, "th-arch", "run-1", "标题", "你好", null), 403);
        assertThat(e.getMessage()).isEqualTo("项目已归档（只读回放），请先恢复项目后再发消息");
        verify(runMapper, never()).insertIgnoreRun(any());
        verify(runMapper, never()).countOtherRunning(anyString(), anyString(), anyLong(), anyString());
        verifyNoInteractions(messageWriteService);
    }

    @Test
    void 请求已归档项目folderId_403在任何会话行查询之前() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenReturn(scope(FOLDER_ID, PROJECT_KEY, true));

        ServiceException e = expect(
            () -> svc().ensureConversation(TENANT, USER, "th-new", "标题", FOLDER_ID), 403);
        assertThat(e.getMessage()).isEqualTo("项目已归档（只读回放），请先恢复项目后再发消息");
        verifyNoInteractions(conversationMapper);
        verifyNoInteractions(runMapper);
        verifyNoInteractions(messageWriteService);
    }

    @Test
    void 请求不存在或异主项目_404不碰会话表_非法项目号400() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenThrow(WorkspaceFileException.notFound("项目不存在或无权访问"));

        ServiceException e = expect(
            () -> svc().ensureConversation(TENANT, USER, "th-new", "标题", FOLDER_ID), 404);
        assertThat(e.getMessage()).isEqualTo("项目不存在或无权访问");

        when(scopeResolver.resolveByFolder(TENANT, USER, 0L))
            .thenThrow(WorkspaceFileException.badRequest("项目编号不正确"));
        ServiceException bad = expect(
            () -> svc().ensureConversation(TENANT, USER, "th-new", "标题", 0L), 400);
        assertThat(bad.getMessage()).isEqualTo("项目编号不正确");

        verifyNoInteractions(conversationMapper);
        verifyNoInteractions(runMapper);
    }

    @Test
    void 空白threadId带或不带folderId与persistUserRound一律400_不查会话不碰项目不登记run() {
        for (String blank : Arrays.asList(null, "", "   ", "\t\n")) {
            ServiceException plain = expect(
                () -> svc().ensureConversation(TENANT, USER, blank, "标题"), 400);
            assertThat(plain.getMessage()).as("threadId=%s", blank).isEqualTo("缺少会话标识");

            ServiceException withFolder = expect(
                () -> svc().ensureConversation(TENANT, USER, blank, "标题", FOLDER_ID), 400);
            assertThat(withFolder.getMessage()).as("threadId=%s", blank).isEqualTo("缺少会话标识");

            ServiceException persisted = expect(
                () -> svc().persistUserRound(TENANT, USER, blank, "run-x", "标题", "你好", FOLDER_ID), 400);
            assertThat(persisted.getMessage()).as("threadId=%s", blank).isEqualTo("缺少会话标识");
        }
        verifyNoInteractions(conversationMapper);
        verifyNoInteractions(scopeResolver);
        verifyNoInteractions(runMapper);
        verifyNoInteractions(messageWriteService);
    }

    @Test
    void 普通草稿空目录带folderId_锁内CAS补挂并转正_返回项目scope(@TempDir Path base) throws Exception {
        WorkspaceScope project = scope(FOLDER_ID, PROJECT_KEY, false);
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(project);
        AssistantConversation draft = row(USER, "th-draft", "1", null);
        when(conversationMapper.selectByThread(TENANT, "th-draft")).thenReturn(draft);
        when(conversationMapper.bindDraftFolder(TENANT, USER, "th-draft", FOLDER_ID)).thenReturn(1);
        when(conversationMapper.promoteDraft(TENANT, USER, "th-draft", "标题")).thenReturn(1);
        when(runMapper.insertIgnoreRun(any())).thenReturn(1);
        Files.createDirectories(WorkspacePaths.sessionDir(base, TENANT, USER, "th-draft")); // 空目录也算空

        WorkspaceScope out = svc(base).persistUserRound(TENANT, USER, "th-draft", "run-1", "标题", "你好", FOLDER_ID);

        assertThat(out).isSameAs(project);
        verify(conversationMapper).bindDraftFolder(TENANT, USER, "th-draft", FOLDER_ID);
        verify(conversationMapper).promoteDraft(TENANT, USER, "th-draft", "标题");
        verify(conversationMapper, never()).insertIgnoreThread(any());
        assertThat(draft.getFolderId()).isEqualTo(FOLDER_ID);
        assertThat(draft.getFolderTask()).isEqualTo("1");
        assertThat(draft.getIsDraft()).isEqualTo("0");
        verify(messageWriteService).appendUserMessage(TENANT, 11L, USER, "你好");
    }

    @Test
    void 普通草稿目录非空带folderId_409不补挂不转正不落消息(@TempDir Path base) throws Exception {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenReturn(scope(FOLDER_ID, PROJECT_KEY, false));
        when(conversationMapper.selectByThread(TENANT, "th-draft"))
            .thenReturn(row(USER, "th-draft", "1", null));
        Path dir = WorkspacePaths.sessionDir(base, TENANT, USER, "th-draft");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("old.txt"), "keep", StandardCharsets.UTF_8);

        ServiceException e = expect(
            () -> svc(base).persistUserRound(TENANT, USER, "th-draft", "run-1", "标题", "你好", FOLDER_ID), 409);
        assertThat(e.getMessage()).isEqualTo("草稿已有文件，请新建任务");
        verify(conversationMapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
        verify(conversationMapper, never()).promoteDraft(anyString(), anyLong(), anyString(), anyString());
        verify(runMapper, never()).insertIgnoreRun(any());
        verify(runMapper, never()).countOtherRunning(anyString(), anyString(), anyLong(), anyString());
        verifyNoInteractions(messageWriteService);
        assertThat(Files.readString(dir.resolve("old.txt"), StandardCharsets.UTF_8)).isEqualTo("keep");
    }

    @Test
    void 草稿旧路径是普通文件而非目录_保守409(@TempDir Path base) throws Exception {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenReturn(scope(FOLDER_ID, PROJECT_KEY, false));
        when(conversationMapper.selectByThread(TENANT, "th-draft-file"))
            .thenReturn(row(USER, "th-draft-file", "1", null));
        Path dir = WorkspacePaths.sessionDir(base, TENANT, USER, "th-draft-file");
        Files.createDirectories(dir.getParent());
        Files.writeString(dir, "i am a file", StandardCharsets.UTF_8);

        ServiceException e = expect(
            () -> svc(base).ensureConversation(TENANT, USER, "th-draft-file", "标题", FOLDER_ID), 409);
        assertThat(e.getMessage()).isEqualTo("草稿已有文件，请新建任务");
        verify(conversationMapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
    }

    @Test
    void 草稿目录读取异常或工作区缺失_保守409(@TempDir Path base) {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenReturn(scope(FOLDER_ID, PROJECT_KEY, false));
        when(conversationMapper.selectByThread(TENANT, "th-draft"))
            .thenReturn(row(USER, "th-draft", "1", null));
        RunLedgerService svc = svc(base);
        when(workspaceManager.getWorkspace()).thenReturn(null);

        ServiceException e = expect(
            () -> svc.ensureConversation(TENANT, USER, "th-draft", "标题", FOLDER_ID), 409);
        assertThat(e.getMessage()).isEqualTo("草稿已有文件，请新建任务");
        verify(conversationMapper, never()).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());
    }

    @Test
    void CAS未命中_回查同项目则继续成功(@TempDir Path base) {
        WorkspaceScope project = scope(FOLDER_ID, PROJECT_KEY, false);
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(project);
        AssistantConversation draft = row(USER, "th-draft", "1", null);
        AssistantConversation latest = row(USER, "th-draft", "1", FOLDER_ID);
        when(conversationMapper.selectByThread(TENANT, "th-draft")).thenReturn(draft, latest);
        when(conversationMapper.bindDraftFolder(TENANT, USER, "th-draft", FOLDER_ID)).thenReturn(0);
        when(conversationMapper.promoteDraft(TENANT, USER, "th-draft", "标题")).thenReturn(1);
        when(runMapper.insertIgnoreRun(any())).thenReturn(1);

        WorkspaceScope out = svc(base).persistUserRound(TENANT, USER, "th-draft", "run-1", "标题", null, FOLDER_ID);

        assertThat(out).isSameAs(project);
        verify(conversationMapper).bindDraftFolder(TENANT, USER, "th-draft", FOLDER_ID);
        verify(conversationMapper).promoteDraft(TENANT, USER, "th-draft", "标题");
        verify(conversationMapper, times(2)).selectByThread(TENANT, "th-draft");
    }

    @Test
    void CAS未命中_回查已归属其他项目409_被删或异主403(@TempDir Path base) {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenReturn(scope(FOLDER_ID, PROJECT_KEY, false));
        AssistantConversation draft1 = row(USER, "th-d1", "1", null);
        when(conversationMapper.selectByThread(TENANT, "th-d1"))
            .thenReturn(draft1, row(USER, "th-d1", "1", 99L));
        when(conversationMapper.bindDraftFolder(TENANT, USER, "th-d1", FOLDER_ID)).thenReturn(0);
        ServiceException e1 = expect(
            () -> svc(base).ensureConversation(TENANT, USER, "th-d1", "标题", FOLDER_ID), 409);
        assertThat(e1.getMessage()).isEqualTo("该会话已归属其他项目，不能改挂，请新建任务");

        AssistantConversation draft2 = row(USER, "th-d2", "1", null);
        when(conversationMapper.selectByThread(TENANT, "th-d2")).thenReturn(draft2, (AssistantConversation) null);
        when(conversationMapper.bindDraftFolder(TENANT, USER, "th-d2", FOLDER_ID)).thenReturn(0);
        ServiceException e2 = expect(
            () -> svc(base).ensureConversation(TENANT, USER, "th-d2", "标题", FOLDER_ID), 403);
        assertThat(e2.getMessage()).isEqualTo("会话不存在或无权访问");

        AssistantConversation draft3 = row(USER, "th-d3", "1", null);
        when(conversationMapper.selectByThread(TENANT, "th-d3")).thenReturn(draft3, row(OTHER, "th-d3", "1", 88L));
        when(conversationMapper.bindDraftFolder(TENANT, USER, "th-d3", FOLDER_ID)).thenReturn(0);
        ServiceException e3 = expect(
            () -> svc(base).ensureConversation(TENANT, USER, "th-d3", "标题", FOLDER_ID), 403);
        assertThat(e3.getMessage()).isEqualTo("会话不存在或无权访问");
    }

    // ── 失败路径与事务 ───────────────────────────────────────────────

    @Test
    void 已登记过的run重放_409不落user消息() {
        AssistantConversation stored = row(USER, "th-1", "0", null);
        when(conversationMapper.selectByThread(TENANT, "th-1")).thenReturn(stored);
        when(runMapper.insertIgnoreRun(any())).thenReturn(0); // 冲突未插入 = 同 runId 已登记过

        ServiceException e = expect(
            () -> svc().persistUserRound(TENANT, USER, "th-1", "run-dup", "标题", "内容", null), 409);
        assertThat(e.getMessage()).contains("检测到重复请求");
        verify(messageWriteService, never()).appendUserMessage(anyString(), anyLong(), anyLong(), anyString());
    }

    @Test
    void 同thread存在其它在途run_409不落user消息() {
        AssistantConversation stored = row(USER, "th-1", "0", null);
        when(conversationMapper.selectByThread(TENANT, "th-1")).thenReturn(stored);
        when(runMapper.insertIgnoreRun(any())).thenReturn(1);
        when(runMapper.countOtherRunning(TENANT, "th-1", USER, "run-2")).thenReturn(1);

        ServiceException e = expect(
            () -> svc().persistUserRound(TENANT, USER, "th-1", "run-2", "标题", "内容", null), 409);
        assertThat(e.getMessage()).contains("上一轮回答还在生成中");
        verify(messageWriteService, never()).appendUserMessage(anyString(), anyLong(), anyLong(), anyString());
    }

    @Test
    void persistUserRound两重载均带事务回滚且7参返回作用域() throws Exception {
        for (Class<?>[] params : new Class<?>[][]{
            {String.class, Long.class, String.class, String.class, String.class, String.class},
            {String.class, Long.class, String.class, String.class, String.class, String.class, Long.class}}) {
            Method m = RunLedgerService.class.getMethod("persistUserRound", params);
            assertThat(m.getReturnType()).isEqualTo(WorkspaceScope.class);
            Transactional tx = m.getAnnotation(Transactional.class);
            assertThat(tx).as(Arrays.toString(params) + " 必须带 @Transactional").isNotNull();
            assertThat(Arrays.asList(tx.rollbackFor())).contains(Exception.class);
        }
    }

    @Test
    void 事务参数6参旧行为保留_空内容不落消息() {
        AssistantConversation stored = row(USER, "th-old", "0", null);
        when(conversationMapper.selectByThread(TENANT, "th-old")).thenReturn(stored);
        when(runMapper.insertIgnoreRun(any())).thenReturn(1);

        WorkspaceScope out = svc().persistUserRound(TENANT, USER, "th-old", "run-3", "标题", "   ");

        assertThat(out.threadId()).isEqualTo("th-old");
        assertThat(out.projectScope()).isFalse();
        verify(messageWriteService, never()).appendUserMessage(anyString(), anyLong(), anyLong(), anyString());
    }
}

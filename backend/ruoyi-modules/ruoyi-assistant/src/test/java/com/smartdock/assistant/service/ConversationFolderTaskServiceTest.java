package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 图标接线板 Q1补-1 文件夹任务 + 项目工作区（契约 §3.7）：
 * POST /assistant/conversation/folder-task 的字段约定、幂等、归属与占用冲突，
 * 以及创建时先按 threadId 幂等确保项目行（ensureForWorkspace）再落带 folder_id 的任务行。
 */
@Tag("local")
class ConversationFolderTaskServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long OTHER = 8L;
    private static final Long FOLDER_ID = 88L;

    private final AssistantConversationMapper mapper = mock(AssistantConversationMapper.class);
    private final AssistantFolderService folderService = mock(AssistantFolderService.class);
    private final ConversationFolderTaskService service = new ConversationFolderTaskService(mapper, folderService);

    private static AssistantConversation row(Long userId, String threadId, String folderTask) {
        return row(userId, threadId, folderTask, FOLDER_ID);
    }

    private static AssistantConversation row(Long userId, String threadId, String folderTask, Long folderId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(201L);
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setThreadId(threadId);
        c.setTitle("2026Q4 资料");
        c.setStatus("ACTIVE");
        c.setDelFlag("0");
        c.setIsDraft("0");
        c.setIsPinned("0");
        c.setFolderTask(folderTask);
        c.setFolderId(folderId);
        return c;
    }

    private static AssistantFolder folder(Long id, String workspaceKey) {
        AssistantFolder f = new AssistantFolder();
        f.setId(id);
        f.setWorkspaceKey(workspaceKey);
        f.setName("2026Q4 资料");
        return f;
    }

    @Test
    void 首次创建_插入行带folderTask1与folderId及正式会话字段_并回查返回() {
        AssistantConversation stored = row(USER, "thread-f1", "1");
        when(folderService.ensureForWorkspace(TENANT, USER, "thread-f1", "2026Q4 资料"))
            .thenReturn(folder(FOLDER_ID, "thread-f1"));
        when(mapper.selectByThread(TENANT, "thread-f1")).thenReturn(null, stored);

        AssistantConversation out = service.create(TENANT, USER, "  thread-f1  ", "  2026Q4 资料  ");

        assertThat(out).isSameAs(stored);
        ArgumentCaptor<AssistantConversation> cap = ArgumentCaptor.forClass(AssistantConversation.class);
        verify(mapper).insertFolderTaskIgnore(cap.capture());
        AssistantConversation task = cap.getValue();
        assertThat(task.getId()).isNotNull();
        assertThat(task.getTenantId()).isEqualTo(TENANT);
        assertThat(task.getUserId()).isEqualTo(USER);
        assertThat(task.getThreadId()).isEqualTo("thread-f1");
        assertThat(task.getTitle()).isEqualTo("2026Q4 资料");
        assertThat(task.getStatus()).isEqualTo("ACTIVE");
        assertThat(task.getIsDraft()).isEqualTo("0");
        assertThat(task.getIsPinned()).isEqualTo("0");
        assertThat(task.getDelFlag()).isEqualTo("0");
        assertThat(task.getFolderTask()).isEqualTo("1");
        assertThat(task.getFolderId()).isEqualTo(FOLDER_ID);
        InOrder order = inOrder(folderService, mapper);
        order.verify(folderService).ensureForWorkspace(TENANT, USER, "thread-f1", "2026Q4 资料");
        order.verify(mapper).insertFolderTaskIgnore(any(AssistantConversation.class));
        verify(mapper, times(2)).selectByThread(TENANT, "thread-f1");
    }

    @Test
    void 重复提交_同租户同用户同thread且已归属项目返回同一行_不再插入也不查项目() {
        AssistantConversation existing = row(USER, "thread-f1", "1");
        when(mapper.selectByThread(TENANT, "thread-f1")).thenReturn(existing);

        AssistantConversation out = service.create(TENANT, USER, "thread-f1", "改名");

        assertThat(out).isSameAs(existing);
        verify(mapper, never()).insertFolderTaskIgnore(any());
        verifyNoInteractions(folderService);
    }

    @Test
    void 同thread异主_403且不插入不查项目() {
        when(mapper.selectByThread(TENANT, "thread-f1")).thenReturn(row(OTHER, "thread-f1", "1"));

        assertThatThrownBy(() -> service.create(TENANT, USER, "thread-f1", "资料"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verify(mapper, never()).insertFolderTaskIgnore(any());
        verifyNoInteractions(folderService);
    }

    @Test
    void threadId已被普通会话占用_409且不插入不查项目() {
        when(mapper.selectByThread(TENANT, "thread-plain")).thenReturn(row(USER, "thread-plain", "0", null));

        assertThatThrownBy(() -> service.create(TENANT, USER, "thread-plain", "资料"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        verify(mapper, never()).insertFolderTaskIgnore(any());
        verifyNoInteractions(folderService);
    }

    @Test
    void 名称空白或超60字_400且不查库() {
        assertThatThrownBy(() -> service.create(TENANT, USER, "thread-f1", "   "))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> service.create(TENANT, USER, "thread-f1", "名".repeat(61)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verify(mapper, never()).selectByThread(any(), any());
        verify(mapper, never()).insertFolderTaskIgnore(any());
        verifyNoInteractions(folderService);
    }

    @Test
    void threadId缺失或超128字_400且不查库() {
        assertThatThrownBy(() -> service.create(TENANT, USER, "  ", "资料"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> service.create(TENANT, USER, "t".repeat(129), "资料"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verify(mapper, never()).selectByThread(any(), any());
        verifyNoInteractions(folderService);
    }

    @Test
    void 插入后回查为空_500() {
        when(folderService.ensureForWorkspace(TENANT, USER, "thread-f1", "资料"))
            .thenReturn(folder(FOLDER_ID, "thread-f1"));
        when(mapper.selectByThread(TENANT, "thread-f1")).thenReturn(null, null);

        assertThatThrownBy(() -> service.create(TENANT, USER, "thread-f1", "资料"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        verify(mapper).insertFolderTaskIgnore(any());
    }

    // ── 旧任务行缺 folder_id 的幂等补挂（P1-5） ─────────────────────

    @Test
    void 旧任务行缺folderId_确保项目并CAS补挂后回查返回() {
        AssistantConversation legacy = row(USER, "thread-old", "1", null);
        legacy.setTitle("旧任务名");
        AssistantConversation linked = row(USER, "thread-old", "1", FOLDER_ID);
        linked.setTitle("旧任务名");
        when(mapper.selectByThread(TENANT, "thread-old")).thenReturn(legacy, linked);
        when(folderService.ensureForWorkspace(TENANT, USER, "thread-old", "旧任务名"))
            .thenReturn(folder(FOLDER_ID, "thread-old"));

        AssistantConversation out = service.create(TENANT, USER, "thread-old", "新请求名");

        assertThat(out).isSameAs(linked);
        verify(folderService).ensureForWorkspace(TENANT, USER, "thread-old", "旧任务名");
        verify(mapper).bindFolder(TENANT, USER, 201L, FOLDER_ID);
        verify(mapper, never()).insertFolderTaskIgnore(any());
        verify(mapper, times(2)).selectByThread(TENANT, "thread-old");
    }

    @Test
    void 旧任务行标题空白_用请求名做项目名() {
        AssistantConversation legacy = row(USER, "thread-old", "1", null);
        legacy.setTitle("   ");
        AssistantConversation linked = row(USER, "thread-old", "1", FOLDER_ID);
        when(mapper.selectByThread(TENANT, "thread-old")).thenReturn(legacy, linked);
        when(folderService.ensureForWorkspace(TENANT, USER, "thread-old", "新请求名"))
            .thenReturn(folder(FOLDER_ID, "thread-old"));

        AssistantConversation out = service.create(TENANT, USER, "thread-old", "新请求名");

        assertThat(out.getFolderId()).isEqualTo(FOLDER_ID);
        verify(folderService).ensureForWorkspace(TENANT, USER, "thread-old", "新请求名");
        verify(mapper).bindFolder(TENANT, USER, 201L, FOLDER_ID);
    }

    @Test
    void 插入未生效回查到旧格式行_同样走补挂不回null() {
        AssistantConversation legacy = row(USER, "thread-f1", "1", null);
        legacy.setTitle("旧任务名");
        AssistantConversation linked = row(USER, "thread-f1", "1", FOLDER_ID);
        when(mapper.selectByThread(TENANT, "thread-f1")).thenReturn(null, legacy, linked);
        when(folderService.ensureForWorkspace(TENANT, USER, "thread-f1", "资料"))
            .thenReturn(folder(90L, "thread-f1"));
        when(folderService.ensureForWorkspace(TENANT, USER, "thread-f1", "旧任务名"))
            .thenReturn(folder(FOLDER_ID, "thread-f1"));

        AssistantConversation out = service.create(TENANT, USER, "thread-f1", "资料");

        assertThat(out).isSameAs(linked);
        verify(mapper).insertFolderTaskIgnore(any());
        verify(mapper).bindFolder(TENANT, USER, 201L, FOLDER_ID);
        verify(mapper, times(3)).selectByThread(TENANT, "thread-f1");
        verify(folderService).ensureForWorkspace(TENANT, USER, "thread-f1", "旧任务名");
    }

    @Test
    void 补挂后回查为空_500() {
        AssistantConversation legacy = row(USER, "thread-old", "1", null);
        when(mapper.selectByThread(TENANT, "thread-old")).thenReturn(legacy, (AssistantConversation) null);
        when(folderService.ensureForWorkspace(TENANT, USER, "thread-old", "2026Q4 资料"))
            .thenReturn(folder(FOLDER_ID, "thread-old"));

        ServiceException e = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class,
            () -> service.create(TENANT, USER, "thread-old", "资料"));
        assertThat(e.getCode()).isEqualTo(500);
        assertThat(e.getMessage()).isEqualTo("项目任务创建失败");
        verify(mapper).bindFolder(TENANT, USER, 201L, FOLDER_ID);
    }

    @Test
    void 补挂后回查folderId不一致_500_异主403() {
        AssistantConversation legacy = row(USER, "thread-old", "1", null);
        when(mapper.selectByThread(TENANT, "thread-old")).thenReturn(legacy, row(USER, "thread-old", "1", 99L));
        when(folderService.ensureForWorkspace(TENANT, USER, "thread-old", "2026Q4 资料"))
            .thenReturn(folder(FOLDER_ID, "thread-old"));
        ServiceException e = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class,
            () -> service.create(TENANT, USER, "thread-old", "资料"));
        assertThat(e.getCode()).isEqualTo(500);
        assertThat(e.getMessage()).isEqualTo("项目任务创建失败");

        AssistantConversation legacy2 = row(USER, "thread-old2", "1", null);
        when(mapper.selectByThread(TENANT, "thread-old2")).thenReturn(legacy2, row(OTHER, "thread-old2", "1", FOLDER_ID));
        when(folderService.ensureForWorkspace(TENANT, USER, "thread-old2", "2026Q4 资料"))
            .thenReturn(folder(FOLDER_ID, "thread-old2"));
        ServiceException e403 = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class,
            () -> service.create(TENANT, USER, "thread-old2", "资料"));
        assertThat(e403.getCode()).isEqualTo(403);
        assertThat(e403.getMessage()).isEqualTo("会话不存在或无权访问");
    }

    @Test
    void 名称60码点边界接受_项目名原样传ensureForWorkspace() {
        String sixty = "😀".repeat(60);
        AssistantConversation stored = row(USER, "thread-60", "1");
        stored.setTitle(sixty);
        when(folderService.ensureForWorkspace(TENANT, USER, "thread-60", sixty))
            .thenReturn(folder(FOLDER_ID, "thread-60"));
        when(mapper.selectByThread(TENANT, "thread-60")).thenReturn(null, stored);

        AssistantConversation out = service.create(TENANT, USER, "thread-60", "  " + sixty + "  ");

        assertThat(out).isSameAs(stored);
        verify(folderService).ensureForWorkspace(TENANT, USER, "thread-60", sixty);
        ArgumentCaptor<AssistantConversation> cap = ArgumentCaptor.forClass(AssistantConversation.class);
        verify(mapper).insertFolderTaskIgnore(cap.capture());
        assertThat(cap.getValue().getTitle()).isEqualTo(sixty);
    }

    @Test
    void 已有项目草稿行_按契约直接返回不查项目不插入() {
        AssistantConversation draft = row(USER, "thread-draft", "1");
        draft.setIsDraft("1");
        when(mapper.selectByThread(TENANT, "thread-draft")).thenReturn(draft);

        AssistantConversation out = service.create(TENANT, USER, "thread-draft", "资料");

        assertThat(out).isSameAs(draft);
        assertThat(out.getFolderId()).isEqualTo(FOLDER_ID);
        verify(mapper, never()).insertFolderTaskIgnore(any());
        verifyNoInteractions(folderService);
    }

    @Test
    void 插入未生效回查异项目行_500不回滚返回他人项目行() {
        AssistantConversation other = row(USER, "thread-f1", "1", 99L);
        when(mapper.selectByThread(TENANT, "thread-f1")).thenReturn(null, other);
        when(folderService.ensureForWorkspace(TENANT, USER, "thread-f1", "资料"))
            .thenReturn(folder(FOLDER_ID, "thread-f1"));

        ServiceException e = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class,
            () -> service.create(TENANT, USER, "thread-f1", "资料"));
        assertThat(e.getCode()).isEqualTo(500);
        assertThat(e.getMessage()).isEqualTo("项目任务创建失败");
        verify(mapper).insertFolderTaskIgnore(any());
    }

    @Test
    void 插入未生效回查同项目草稿行_409不把草稿当任务返回() {
        AssistantConversation draft = row(USER, "thread-f1", "1");
        draft.setIsDraft("1");
        when(mapper.selectByThread(TENANT, "thread-f1")).thenReturn(null, draft);
        when(folderService.ensureForWorkspace(TENANT, USER, "thread-f1", "资料"))
            .thenReturn(folder(FOLDER_ID, "thread-f1"));

        ServiceException e = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class,
            () -> service.create(TENANT, USER, "thread-f1", "资料"));
        assertThat(e.getCode()).isEqualTo(409);
        assertThat(e.getMessage()).isEqualTo("会话状态已变化，请刷新后重试");
        verify(mapper).insertFolderTaskIgnore(any());
    }

    @Test
    void create方法带事务回滚() throws Exception {
        java.lang.reflect.Method m = ConversationFolderTaskService.class.getMethod("create",
            String.class, Long.class, String.class, String.class);
        org.springframework.transaction.annotation.Transactional tx =
            m.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(java.util.Arrays.asList(tx.rollbackFor())).contains(Exception.class);
    }
}

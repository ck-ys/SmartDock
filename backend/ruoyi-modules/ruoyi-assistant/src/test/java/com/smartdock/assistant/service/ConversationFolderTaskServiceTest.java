package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 图标接线板 Q1补-1 文件夹任务：POST /assistant/conversation/folder-task 的字段约定、幂等、归属与占用冲突。
 */
@Tag("local")
class ConversationFolderTaskServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long OTHER = 8L;

    private final AssistantConversationMapper mapper = mock(AssistantConversationMapper.class);
    private final ConversationFolderTaskService service = new ConversationFolderTaskService(mapper);

    private static AssistantConversation row(Long userId, String threadId, String folderTask) {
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
        return c;
    }

    @Test
    void 首次创建_插入行带folderTask1与正式会话字段_并回查返回() {
        AssistantConversation stored = row(USER, "thread-f1", "1");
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
        verify(mapper, times(2)).selectByThread(TENANT, "thread-f1");
    }

    @Test
    void 重复提交_同租户同用户同thread返回同一行_不再插入() {
        AssistantConversation existing = row(USER, "thread-f1", "1");
        when(mapper.selectByThread(TENANT, "thread-f1")).thenReturn(existing);

        AssistantConversation out = service.create(TENANT, USER, "thread-f1", "改名");

        assertThat(out).isSameAs(existing);
        verify(mapper, never()).insertFolderTaskIgnore(any());
    }

    @Test
    void 同thread异主_403且不插入() {
        when(mapper.selectByThread(TENANT, "thread-f1")).thenReturn(row(OTHER, "thread-f1", "1"));

        assertThatThrownBy(() -> service.create(TENANT, USER, "thread-f1", "资料"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verify(mapper, never()).insertFolderTaskIgnore(any());
    }

    @Test
    void threadId已被普通会话占用_409且不插入() {
        when(mapper.selectByThread(TENANT, "thread-plain")).thenReturn(row(USER, "thread-plain", "0"));

        assertThatThrownBy(() -> service.create(TENANT, USER, "thread-plain", "资料"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        verify(mapper, never()).insertFolderTaskIgnore(any());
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
    }

    @Test
    void 插入后回查为空_500() {
        when(mapper.selectByThread(TENANT, "thread-f1")).thenReturn(null, null);

        assertThatThrownBy(() -> service.create(TENANT, USER, "thread-f1", "资料"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        verify(mapper).insertFolderTaskIgnore(any());
    }
}

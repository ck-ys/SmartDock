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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q13 草稿会话：POST /assistant/conversation/draft 的幂等、归属与字段约定。
 */
@Tag("local")
class ConversationDraftServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long OTHER = 8L;

    private final AssistantConversationMapper mapper = mock(AssistantConversationMapper.class);
    private final ConversationDraftService service = new ConversationDraftService(mapper,
        mock(com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.class),
        mock(io.agentscope.harness.agent.workspace.WorkspaceManager.class));

    private static AssistantConversation conversation(Long userId, String threadId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(101L);
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setThreadId(threadId);
        c.setStatus("ACTIVE");
        c.setDelFlag("0");
        c.setIsDraft("1");
        c.setIsPinned("0");
        return c;
    }

    @Test
    void 首次建草稿_插入行带is_draft1与is_pinned0_并回查返回() {
        AssistantConversation stored = conversation(USER, "thread-1");
        when(mapper.selectByThread(TENANT, "thread-1")).thenReturn(null, stored);

        AssistantConversation out = service.ensureDraft(TENANT, USER, "  thread-1  ");

        assertThat(out).isSameAs(stored);
        ArgumentCaptor<AssistantConversation> cap = ArgumentCaptor.forClass(AssistantConversation.class);
        verify(mapper).insertDraftIgnore(cap.capture());
        AssistantConversation draft = cap.getValue();
        assertThat(draft.getId()).isNotNull();
        assertThat(draft.getTenantId()).isEqualTo(TENANT);
        assertThat(draft.getUserId()).isEqualTo(USER);
        assertThat(draft.getThreadId()).isEqualTo("thread-1");
        assertThat(draft.getTitle()).isNull();
        assertThat(draft.getStatus()).isEqualTo("ACTIVE");
        assertThat(draft.getIsDraft()).isEqualTo("1");
        assertThat(draft.getIsPinned()).isEqualTo("0");
        assertThat(draft.getDelFlag()).isEqualTo("0");
        verify(mapper, times(2)).selectByThread(TENANT, "thread-1");
    }

    @Test
    void 重复调用_同租户同用户同thread返回同一行_不再插入() {
        AssistantConversation existing = conversation(USER, "thread-1");
        when(mapper.selectByThread(TENANT, "thread-1")).thenReturn(existing);

        AssistantConversation out = service.ensureDraft(TENANT, USER, "thread-1");

        assertThat(out).isSameAs(existing);
        verify(mapper, never()).insertDraftIgnore(any());
    }

    @Test
    void 已有正式会话_同主直接返回不触发转正() {
        AssistantConversation formal = conversation(USER, "thread-1");
        formal.setIsDraft("0");
        when(mapper.selectByThread(TENANT, "thread-1")).thenReturn(formal);

        AssistantConversation out = service.ensureDraft(TENANT, USER, "thread-1");

        assertThat(out).isSameAs(formal);
        assertThat(out.getIsDraft()).isEqualTo("0");
        verify(mapper, never()).insertDraftIgnore(any());
        verify(mapper, never()).promoteDraft(any(), any(), any(), any());
    }

    @Test
    void 已有草稿异主_403且不插入() {
        when(mapper.selectByThread(TENANT, "thread-1")).thenReturn(conversation(OTHER, "thread-1"));

        assertThatThrownBy(() -> service.ensureDraft(TENANT, USER, "thread-1"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(403);
                assertThat(e.getMessage()).contains("无权访问");
            });
        verify(mapper, never()).insertDraftIgnore(any());
    }

    @Test
    void 并发插入落成对方行_二次回查异主403并提示不存在() {
        when(mapper.selectByThread(TENANT, "thread-1"))
            .thenReturn(null, conversation(OTHER, "thread-1"));

        assertThatThrownBy(() -> service.ensureDraft(TENANT, USER, "thread-1"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verify(mapper).insertDraftIgnore(any());
    }

    @Test
    void 插入后回查仍为空_500() {
        when(mapper.selectByThread(TENANT, "thread-1")).thenReturn(null, (AssistantConversation) null);

        assertThatThrownBy(() -> service.ensureDraft(TENANT, USER, "thread-1"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
    }

    @Test
    void 缺少会话标识或超128字符_400且不访问mapper() {
        assertThatThrownBy(() -> service.ensureDraft(TENANT, USER, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> service.ensureDraft(TENANT, USER, "   "))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> service.ensureDraft(TENANT, USER, "x".repeat(129)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verifyNoInteractions(mapper);
    }

    @Test
    void 长度128边界合法() {
        String tid = "x".repeat(128);
        AssistantConversation stored = conversation(USER, tid);
        when(mapper.selectByThread(TENANT, tid)).thenReturn(stored);

        assertThat(service.ensureDraft(TENANT, USER, tid)).isSameAs(stored);
    }
}

package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.domain.vo.RewindPreflightVo;
import com.smartdock.assistant.domain.vo.RewindResultVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.spring.boot.agui.common.ThreadSessionManager;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q8-E 消息回退单测：preflight 永远 supported=false + blocked=true + 可读 reason；
 * rewind 校验最后一条用户消息；preserve 路径先取会话发送锁再查在途 run、标记 superseded，
 * 并清 AgentScope 线程记忆/会话缓存（有事务同步时延后到 afterCommit，无同步时直接执行）；
 * workspaceMode=rewind 直接 400 且不碰任何状态（文件与对话不变）；在途 run 409；markSuperseded=0 409；
 * 无事务同步时记忆删除失败向上抛（不吞错）。
 */
@Tag("local")
class ConversationRewindServiceTest {

    private static final String T = "t1";
    private static final Long U = 7L;
    private static final Long OTHER = 8L;
    private static final Long CID = 100L;
    private static final Long MID = 200L;
    private static final String THREAD = "th-1";
    private static final String RC_USER = "t:t1:7";

    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final AssistantMessageMapper messageMapper = mock(AssistantMessageMapper.class);
    private final AssistantRunMapper runMapper = mock(AssistantRunMapper.class);
    private final AgentStateStore stateStore = mock(AgentStateStore.class);
    private final ThreadSessionManager threadSessionManager = mock(ThreadSessionManager.class);
    private final ConversationRewindService svc = new ConversationRewindService(conversationMapper,
        messageMapper, runMapper, stateStore, threadSessionManager);

    private static AssistantConversation conv(Long owner) {
        AssistantConversation c = new AssistantConversation();
        c.setId(CID);
        c.setTenantId(T);
        c.setUserId(owner);
        c.setThreadId(THREAD);
        return c;
    }

    private static AssistantMessage msg(Long id, Long convId, String role, Long userId) {
        AssistantMessage m = new AssistantMessage();
        m.setId(id);
        m.setConversationId(convId);
        m.setTenantId(T);
        m.setUserId(userId);
        m.setRole(role);
        return m;
    }

    private void validLastUserMessage() {
        when(conversationMapper.selectOwned(T, CID, U)).thenReturn(conv(U));
        when(messageMapper.selectByIdOwned(T, U, MID)).thenReturn(msg(MID, CID, "user", U));
        when(messageMapper.selectLatestUserMessageId(T, CID, U)).thenReturn(MID);
    }

    private static ServiceException catchServiceException(Runnable r) {
        return org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class, r::run);
    }

    @Test
    void preflight_平台无安全回退机制时返回不支持与阻断和可读原因() {
        validLastUserMessage();

        RewindPreflightVo vo = svc.preflight(T, U, CID, MID);

        assertThat(vo.isSupported()).isFalse();
        assertThat(vo.isBlocked()).isTrue();
        assertThat(vo.getReason()).isNotBlank().contains("文件").contains("不支持");
        assertThat(vo.getFiles()).isEmpty();
        verifyNoInteractions(runMapper, stateStore, threadSessionManager);
        verify(messageMapper, never()).markSuperseded(anyString(), anyLong(), anyLong(), anyLong());
    }

    @Test
    void preflight_异主或不存在统一404_不查消息() {
        when(conversationMapper.selectOwned(T, CID, OTHER)).thenReturn(null);

        ServiceException e = catchServiceException(() -> svc.preflight(T, OTHER, CID, MID));

        assertThat(e.getCode()).isEqualTo(404);
        assertThat(e.getMessage()).isEqualTo("会话不存在或无权访问");
        verifyNoInteractions(messageMapper, runMapper, stateStore, threadSessionManager);
    }

    @Test
    void 只能编辑当前会话最后一条用户消息_非最后一条或角色或归属或已退出均400() {
        // 不是最新一条 user
        when(conversationMapper.selectOwned(T, CID, U)).thenReturn(conv(U));
        when(messageMapper.selectByIdOwned(T, U, MID)).thenReturn(msg(MID, CID, "user", U));
        when(messageMapper.selectLatestUserMessageId(T, CID, U)).thenReturn(MID + 50);
        ServiceException notLast = catchServiceException(() -> svc.preflight(T, U, CID, MID));
        assertThat(notLast.getCode()).isEqualTo(400);
        assertThat(notLast.getMessage()).isEqualTo("只能编辑当前会话的最后一条用户消息");

        // assistant 消息
        when(messageMapper.selectByIdOwned(T, U, MID)).thenReturn(msg(MID, CID, "assistant", U));
        assertThat(catchServiceException(() -> svc.preflight(T, U, CID, MID)).getCode()).isEqualTo(400);

        // 别会话的消息
        when(messageMapper.selectByIdOwned(T, U, MID)).thenReturn(msg(MID, CID + 1, "user", U));
        assertThat(catchServiceException(() -> svc.preflight(T, U, CID, MID)).getCode()).isEqualTo(400);

        // 已 superseded 的消息
        AssistantMessage retired = msg(MID, CID, "user", U);
        retired.setSupersededAt(new java.util.Date());
        when(messageMapper.selectByIdOwned(T, U, MID)).thenReturn(retired);
        assertThat(catchServiceException(() -> svc.preflight(T, U, CID, MID)).getCode()).isEqualTo(400);

        // 消息不存在
        when(messageMapper.selectByIdOwned(T, U, MID)).thenReturn(null);
        assertThat(catchServiceException(() -> svc.preflight(T, U, CID, MID)).getCode()).isEqualTo(400);

        // messageId 为空：400 且在查消息前
        org.mockito.Mockito.clearInvocations(messageMapper);
        ServiceException noId = catchServiceException(() -> svc.preflight(T, U, CID, null));
        assertThat(noId.getCode()).isEqualTo(400);
        verify(messageMapper, never()).selectByIdOwned(anyString(), anyLong(), any());
    }

    @Test
    void rewind_preserve取锁后检查在途run_标记该条及之后消息并清AgentScope持久化记忆与缓存会话() {
        validLastUserMessage();
        when(runMapper.countOtherRunning(T, THREAD, U, null)).thenReturn(0);
        when(messageMapper.markSuperseded(T, CID, U, MID)).thenReturn(3);

        RewindResultVo result = svc.rewind(T, U, CID, MID, "preserve");

        assertThat(result.isOk()).isTrue();
        assertThat(result.getCutCount()).isEqualTo(3);
        InOrder order = inOrder(runMapper, messageMapper);
        order.verify(runMapper).acquireThreadSendLock(T, U, THREAD);
        order.verify(runMapper).countOtherRunning(T, THREAD, U, null);
        order.verify(messageMapper).markSuperseded(T, CID, U, MID);
        verify(messageMapper, never()).deleteById(anyLong());
        verify(messageMapper, never()).deletePartial(anyLong(), anyString());
        verify(stateStore).delete(RC_USER, THREAD);
        verify(threadSessionManager).removeSession(RC_USER, THREAD);
    }

    @Test
    void rewind_workspaceMode空或空白默认preserve() {
        validLastUserMessage();
        when(runMapper.countOtherRunning(T, THREAD, U, null)).thenReturn(0);
        when(messageMapper.markSuperseded(T, CID, U, MID)).thenReturn(1);

        assertThat(svc.rewind(T, U, CID, MID, null).isOk()).isTrue();
        assertThat(svc.rewind(T, U, CID, MID, "   ").getCutCount()).isEqualTo(1);
        verify(runMapper, times(2)).acquireThreadSendLock(T, U, THREAD);
        verify(messageMapper, times(2)).markSuperseded(T, CID, U, MID);
        verify(stateStore, times(2)).delete(RC_USER, THREAD);
        verify(threadSessionManager, times(2)).removeSession(RC_USER, THREAD);
    }

    @Test
    void rewind_同时重置文件走preflight且平台不支持_400且文件与对话均不变() {
        validLastUserMessage();

        ServiceException e = catchServiceException(() -> svc.rewind(T, U, CID, MID, "rewind"));

        assertThat(e.getCode()).isEqualTo(400);
        assertThat(e.getMessage()).isEqualTo(ConversationRewindService.REWIND_UNSUPPORTED_REASON);
        verifyNoInteractions(runMapper, stateStore, threadSessionManager);
        verify(messageMapper, never()).markSuperseded(anyString(), anyLong(), anyLong(), anyLong());
        verify(messageMapper, never()).deleteById(anyLong());
        verify(conversationMapper, never()).update(any(), any());
        verify(conversationMapper, never()).touch(anyString(), anyLong(), anyLong());
    }

    @Test
    void rewind_非法workspaceMode400且不查库() {
        ServiceException e = catchServiceException(() -> svc.rewind(T, U, CID, MID, "delete"));

        assertThat(e.getCode()).isEqualTo(400);
        assertThat(e.getMessage()).contains("工作区模式");
        verifyNoInteractions(conversationMapper, messageMapper, runMapper, stateStore, threadSessionManager);
    }

    @Test
    void rewind_存在在途run409且不写任何状态() {
        validLastUserMessage();
        when(runMapper.countOtherRunning(T, THREAD, U, null)).thenReturn(1);

        ServiceException e = catchServiceException(() -> svc.rewind(T, U, CID, MID, "preserve"));

        assertThat(e.getCode()).isEqualTo(409);
        assertThat(e.getMessage()).contains("生成中");
        verify(runMapper).acquireThreadSendLock(T, U, THREAD);
        verifyNoInteractions(stateStore, threadSessionManager);
        verify(messageMapper, never()).markSuperseded(anyString(), anyLong(), anyLong(), anyLong());
    }

    @Test
    void rewind_命中0条409且不清记忆() {
        validLastUserMessage();
        when(runMapper.countOtherRunning(T, THREAD, U, null)).thenReturn(0);
        when(messageMapper.markSuperseded(T, CID, U, MID)).thenReturn(0);

        ServiceException e = catchServiceException(() -> svc.rewind(T, U, CID, MID, "preserve"));

        assertThat(e.getCode()).isEqualTo(409);
        verifyNoInteractions(stateStore, threadSessionManager);
    }

    @Test
    void rewind_有事务同步时记忆清理延后到afterCommit() {
        validLastUserMessage();
        when(runMapper.countOtherRunning(T, THREAD, U, null)).thenReturn(0);
        when(messageMapper.markSuperseded(T, CID, U, MID)).thenReturn(2);
        TransactionSynchronizationManager.initSynchronization();
        try {
            RewindResultVo result = svc.rewind(T, U, CID, MID, "preserve");

            assertThat(result.getCutCount()).isEqualTo(2);
            verify(stateStore, never()).delete(RC_USER, THREAD);
            verify(threadSessionManager, never()).removeSession(RC_USER, THREAD);
            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).hasSize(1);
            syncs.forEach(TransactionSynchronization::afterCommit);
            verify(stateStore).delete(RC_USER, THREAD);
            verify(threadSessionManager).removeSession(RC_USER, THREAD);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void rewind_afterCommit记忆清理异常不向外抛且不删缓存会话() {
        validLastUserMessage();
        when(runMapper.countOtherRunning(T, THREAD, U, null)).thenReturn(0);
        when(messageMapper.markSuperseded(T, CID, U, MID)).thenReturn(2);
        doThrow(new IllegalStateException("state store down")).when(stateStore).delete(RC_USER, THREAD);
        TransactionSynchronizationManager.initSynchronization();
        try {
            svc.rewind(T, U, CID, MID, "preserve");

            assertThatCode(() -> TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit)).doesNotThrowAnyException();
            verify(threadSessionManager, never()).removeSession(RC_USER, THREAD);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void rewind_无事务同步时记忆清理异常直接上抛不吞错() {
        validLastUserMessage();
        when(runMapper.countOtherRunning(T, THREAD, U, null)).thenReturn(0);
        when(messageMapper.markSuperseded(T, CID, U, MID)).thenReturn(2);
        doThrow(new IllegalStateException("state store down")).when(stateStore).delete(RC_USER, THREAD);

        assertThatThrownBy(() -> svc.rewind(T, U, CID, MID, "preserve"))
            .isInstanceOf(IllegalStateException.class).hasMessage("state store down");
        verify(threadSessionManager, never()).removeSession(RC_USER, THREAD);
    }

    @Test
    void rewind_校验最后一条用户消息与预检同口径_异主404() {
        when(conversationMapper.selectOwned(T, CID, OTHER)).thenReturn(null);
        ServiceException e = catchServiceException(() -> svc.rewind(T, OTHER, CID, MID, "preserve"));
        assertThat(e.getCode()).isEqualTo(404);
        verifyNoInteractions(stateStore, threadSessionManager, runMapper);
    }
}

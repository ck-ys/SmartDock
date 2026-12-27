package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.domain.vo.RewindPreflightVo;
import com.smartdock.assistant.domain.vo.RewindResultVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.spring.boot.agui.common.ThreadSessionManager;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;

/**
 * 消息回退（Q8-E，2026-12-27 契约 §5）：append-only 语义，把「最后一条用户消息及之后」的消息标记
 * {@code superseded_at}（不物理删除），并同步清掉 AgentScope 线程记忆/会话缓存，避免模型继续看到已退出内容。
 *
 * <p>文件回退（workspaceMode=rewind）：当前平台没有安全的文件回退/检查点机制，preflight 恒返回
 * {@code supported=false, blocked=true, files=[]} 与用户可读原因；rewind 模式直接 400 拒绝，文件与对话均不改变。</p>
 */
@Service
@RequiredArgsConstructor
public class ConversationRewindService {

    /** preflight 与 workspaceMode=rewind 统一使用的用户可读原因。 */
    public static final String REWIND_UNSUPPORTED_REASON =
        "当前平台不支持安全回退文件，无法同时重置文件；请保留文件后重试";
    private static final String MODE_PRESERVE = "preserve";
    private static final String MODE_REWIND = "rewind";
    private static final String ROLE_USER = "user";
    private static final String LAST_USER_MESSAGE_INVALID = "只能编辑当前会话的最后一条用户消息";

    private final AssistantConversationMapper conversationMapper;
    private final AssistantMessageMapper messageMapper;
    private final AssistantRunMapper runMapper;
    private final AgentStateStore agentStateStore;
    private final ThreadSessionManager threadSessionManager;

    /** 回退预检：永远拒绝文件回退，但不写任何 run / 消息 / 记忆 / 会话状态。 */
    public RewindPreflightVo preflight(String tenantId, Long userId, Long conversationId, Long messageId) {
        validateLastUserMessage(tenantId, userId, conversationId, messageId);
        RewindPreflightVo vo = new RewindPreflightVo();
        vo.setSupported(false);
        vo.setReason(REWIND_UNSUPPORTED_REASON);
        vo.setBlocked(true);
        return vo;
    }

    /**
     * 执行回退：校验 workspaceMode 与「最后一条用户消息」，标记 superseded 并清 AgentScope 记忆。
     * preserve 路径事务内任一步失败（含记忆删除异常）整体回滚。
     */
    @Transactional(rollbackFor = Exception.class)
    public RewindResultVo rewind(String tenantId, Long userId, Long conversationId, Long messageId,
                                 String workspaceMode) {
        String mode = normalizeMode(workspaceMode);
        AssistantConversation conversation = validateLastUserMessage(tenantId, userId, conversationId, messageId);
        if (MODE_REWIND.equals(mode)) {
            // 文件回退没有安全实现：拒绝，不触碰任何文件、消息、run 或记忆
            throw new ServiceException(REWIND_UNSUPPORTED_REASON, 400);
        }
        List<AssistantRun> runs = runMapper.selectByThread(tenantId, conversation.getThreadId(), userId, 1);
        if (runs != null && runs.stream().anyMatch(r -> r != null && "RUNNING".equals(r.getStatus()))) {
            throw new ServiceException("当前会话正在生成中，请稍后再试", 409);
        }
        int cutCount = messageMapper.markSuperseded(tenantId, conversationId, userId, messageId);
        if (cutCount <= 0) {
            throw new ServiceException("没有可回退的消息", 409);
        }
        clearAgentScopeThreadMemory(tenantId, userId, conversation.getThreadId());
        RewindResultVo result = new RewindResultVo();
        result.setOk(true);
        result.setCutCount(cutCount);
        return result;
    }

    private String normalizeMode(String workspaceMode) {
        if (workspaceMode == null || workspaceMode.isBlank()) {
            return MODE_PRESERVE;
        }
        String mode = workspaceMode.trim().toLowerCase(Locale.ROOT);
        if (!MODE_PRESERVE.equals(mode) && !MODE_REWIND.equals(mode)) {
            throw new ServiceException("不支持的工作区模式", 400);
        }
        return mode;
    }

    private AssistantConversation validateLastUserMessage(String tenantId, Long userId,
                                                           Long conversationId, Long messageId) {
        if (conversationId == null) {
            throw new ServiceException("会话 ID 不能为空", 400);
        }
        AssistantConversation conversation = conversationMapper.selectOwned(tenantId, conversationId, userId);
        if (conversation == null) {
            throw new ServiceException("会话不存在或无权访问", 404);
        }
        if (messageId == null) {
            throw new ServiceException("消息 ID 不能为空", 400);
        }
        AssistantMessage message = messageMapper.selectByIdOwned(tenantId, userId, messageId);
        if (message == null || !conversationId.equals(message.getConversationId())
            || !ROLE_USER.equals(message.getRole()) || message.getSupersededAt() != null) {
            throw new ServiceException(LAST_USER_MESSAGE_INVALID, 400);
        }
        Long latestUserMessageId = messageMapper.selectLatestUserMessageId(tenantId, conversationId, userId);
        if (!messageId.equals(latestUserMessageId)) {
            throw new ServiceException(LAST_USER_MESSAGE_INVALID, 400);
        }
        return conversation;
    }

    /**
     * 清 AgentScope 持久化状态 + 本机会话缓存：RuntimeContext 的 userId 与 threadId 必须同源，
     * 否则会像无参单参重载那样落到匿名用户键、漏清真实会话记忆。
     */
    private void clearAgentScopeThreadMemory(String tenantId, Long userId, String threadId) {
        String runtimeUserId = "t:" + tenantId + ":" + userId;
        agentStateStore.delete(runtimeUserId, threadId);
        threadSessionManager.removeSession(runtimeUserId, threadId);
    }
}

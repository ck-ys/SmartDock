package com.smartdock.assistant.infrastructure;

import com.smartdock.assistant.domain.gateway.ReadOnlyAgentGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantExpertTeamRun;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamRunMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.service.MessageWriteService;
import org.dromara.system.service.ISysPermissionService;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 专家团汇总归属守卫：会话被物理删除后 threadId 被他人复用时，汇总/兜底绝不把消息写进他人会话。
 */
@Tag("local")
class ExpertTeamSummaryOwnershipTest {

    private AssistantExpertTeamRunMapper teamRunMapper;
    private AssistantConversationMapper conversationMapper;
    private ReadOnlyAgentGateway agentGateway;
    private MessageWriteService messageWriteService;
    private ExpertTeamSummaryGatewayImpl gateway;

    @BeforeEach
    void setUp() {
        teamRunMapper = mock(AssistantExpertTeamRunMapper.class);
        conversationMapper = mock(AssistantConversationMapper.class);
        agentGateway = mock(ReadOnlyAgentGateway.class);
        messageWriteService = mock(MessageWriteService.class);
        gateway = new ExpertTeamSummaryGatewayImpl(teamRunMapper, mock(AssistantSubagentRunMapper.class),
            conversationMapper, agentGateway, messageWriteService,
            mock(ISysUserService.class), mock(ISysPermissionService.class));
    }

    private void seedCompletedRunWithForeignConv() {
        AssistantExpertTeamRun run = new AssistantExpertTeamRun();
        run.setId(55L);
        run.setTenantId("t1");
        run.setUserId(7L);
        run.setParentThreadId("th-reused");
        run.setTeamName("评审团");
        run.setStatus("completed");
        run.setPlanJson("{\"members\":[]}");
        when(teamRunMapper.selectByIdTenant("t1", 55L)).thenReturn(run);
        AssistantConversation conv = new AssistantConversation();
        conv.setId(99L);
        conv.setTenantId("t1");
        conv.setUserId(8L);
        conv.setThreadId("th-reused");
        when(conversationMapper.selectByThread("t1", "th-reused")).thenReturn(conv);
    }

    @Test
    void 会话不属于开团人时兜底不写消息只记错误() {
        seedCompletedRunWithForeignConv();
        gateway.fallback("t1", 55L, "超时");
        verify(messageWriteService, never()).appendAssistantMessage(
            anyString(), anyLong(), anyLong(), anyString(), any(), anyString(), any());
        verify(teamRunMapper, never()).updateSummaryMessage(anyString(), anyLong(), anyLong());
    }

    @Test
    void 会话不属于开团人时汇总不调用模型也不写消息() {
        seedCompletedRunWithForeignConv();
        gateway.summarize("t1", 55L);
        verify(agentGateway, never()).createReadOnly(any(), anyString(), any(), any());
        verify(messageWriteService, never()).appendAssistantMessage(
            anyString(), anyLong(), anyLong(), anyString(), any(), anyString(), any());
        verify(messageWriteService, never()).appendAssistantMessage(
            anyString(), anyLong(), anyLong(), anyString(), any(), anyString(), any(), any());
    }
}

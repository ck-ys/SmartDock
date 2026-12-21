package com.smartdock.assistant.engine.persist;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.engine.core.AssistantModelChoiceHolder;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.AssistantFollowupService;
import com.smartdock.assistant.service.AssistantMemoryAutoService;
import com.smartdock.assistant.service.MessageWriteService;
import com.smartdock.assistant.service.RunLedgerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 回合结束触发点（P1-5）：persistAssistantMessage 正常完结分支里，紧跟追问之后投递自动记任务；
 * 投递异常自吞、绝不影响消息落库；构造器签名不变（可空 setter 注入）。
 */
@Tag("local")
class AssistantMemoryAutoTriggerPointTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String THREAD = "th1";
    private static final String RUN_ID = "r1";
    private static final Long CONV_ID = 99L;
    private static final Long MSG_ID = 555L;

    private final RunLedgerService runLedgerService = mock(RunLedgerService.class);
    private final MessageWriteService messageWriteService = mock(MessageWriteService.class);
    private final ConversationQueryService conversationQueryService = mock(ConversationQueryService.class);
    private final AssistantFollowupService followupService = mock(AssistantFollowupService.class);
    private final AssistantMemoryAutoService memoryAutoService = mock(AssistantMemoryAutoService.class);
    private AssistantRunRecorder recorder;

    @BeforeEach
    void setUp() {
        recorder = new AssistantRunRecorder(runLedgerService, messageWriteService,
            conversationQueryService, null, null, null, followupService, null, null);
        recorder.setMemoryAutoService(memoryAutoService);

        AssistantRun run = new AssistantRun();
        run.setTenantId(TENANT);
        run.setUserId(USER);
        run.setThreadId(THREAD);
        run.setRunId(RUN_ID);
        when(runLedgerService.runByRunId(RUN_ID)).thenReturn(run);

        AssistantConversation conv = new AssistantConversation();
        conv.setId(CONV_ID);
        conv.setTitle("会话");
        when(conversationQueryService.conversationByThread(TENANT, THREAD)).thenReturn(conv);
        when(conversationQueryService.lastUserQuestion(TENANT, USER, CONV_ID)).thenReturn("问题");
        when(messageWriteService.appendAssistantMessage(eq(TENANT), eq(CONV_ID), eq(USER),
            eq("回答"), isNull(), eq("stop"), isNull(), isNull())).thenReturn(MSG_ID);
        AssistantModelChoiceHolder.set(THREAD, 123L);
    }

    @AfterEach
    void tearDown() {
        AssistantModelChoiceHolder.set(THREAD, null);
    }

    private void invokePersist(String endReason) throws Exception {
        Method m = AssistantRunRecorder.class.getDeclaredMethod("persistAssistantMessage",
            String.class, String.class, String.class, String.class, String.class, Long.class);
        m.setAccessible(true);
        m.invoke(recorder, RUN_ID, "回答", null, endReason, null, null);
    }

    @Test
    void stopTurnEnqueuesAutoMemoryAfterFollowup() throws Exception {
        invokePersist("stop");

        verify(followupService).tryStart(eq(TENANT), eq(USER), eq(MSG_ID), eq(THREAD), eq("会话"),
            eq("问题"), eq("回答"));
        verify(memoryAutoService).enqueueForTurn(TENANT, USER, MSG_ID, THREAD, RUN_ID, 123L);
    }

    @Test
    void enqueueFailureNeverBreaksMessagePersistence() throws Exception {
        doThrow(new RuntimeException("boom")).when(memoryAutoService)
            .enqueueForTurn(eq(TENANT), eq(USER), eq(MSG_ID), eq(THREAD), eq(RUN_ID), eq(123L));

        assertDoesNotThrow(() -> invokePersist("stop"));

        verify(messageWriteService).appendAssistantMessage(eq(TENANT), eq(CONV_ID), eq(USER),
            eq("回答"), isNull(), eq("stop"), isNull(), isNull());
        verify(followupService).tryStart(eq(TENANT), eq(USER), eq(MSG_ID), eq(THREAD), eq("会话"),
            eq("问题"), eq("回答"));
    }

    @Test
    void nonStopTurnDoesNotEnqueueOrFollowup() throws Exception {
        when(messageWriteService.appendAssistantMessage(eq(TENANT), eq(CONV_ID), eq(USER),
            eq("回答"), isNull(), eq("error"), isNull(), isNull())).thenReturn(MSG_ID);

        invokePersist("error");

        verify(memoryAutoService, never()).enqueueForTurn(anyString(), any(), any(), anyString(), anyString(), any());
        verify(followupService, never()).tryStart(anyString(), any(), any(), anyString(), any(), any(), any());
    }
}

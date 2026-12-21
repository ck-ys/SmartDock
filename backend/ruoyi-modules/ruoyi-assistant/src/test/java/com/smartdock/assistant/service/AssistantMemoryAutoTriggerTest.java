package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantAction;
import com.smartdock.assistant.domain.model.AssistantMemoryAutoTask;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.infrastructure.AssistantMemoryAutoQuota;
import com.smartdock.assistant.mapper.AssistantMemoryAutoTaskMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.support.AssistantMemoryCards;
import com.smartdock.assistant.support.AssistantMemoryFacts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 自动记投递前的跳过规则（P1-6）：开关 → 本轮已显式记过 → 合格用户文本 → 记忆已满 → 今日到量；
 * 命中任一条都不建任务行；合格才 upsertPending（新回合顶掉旧等待位）。
 */
@Tag("local")
class AssistantMemoryAutoTriggerTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String THREAD = "th1";
    private static final String RUN = "r1";
    private static final Long ANCHOR = 555L;
    private static final Long CONV = 99L;

    private final AssistantMemoryAutoTaskMapper taskMapper = mock(AssistantMemoryAutoTaskMapper.class);
    private final AssistantMessageMapper messageMapper = mock(AssistantMessageMapper.class);
    private final AssistantMemoryService memoryService = mock(AssistantMemoryService.class);
    private final AssistantActionService actionService = mock(AssistantActionService.class);
    private final AssistantConfigService configService = mock(AssistantConfigService.class);
    private final AssistantMemoryAutoQuota quota = mock(AssistantMemoryAutoQuota.class);

    private AssistantMemoryAutoService service;

    @BeforeEach
    void setUp() {
        service = new AssistantMemoryAutoService(taskMapper, messageMapper, memoryService,
            mock(AssistantMemoryTurnService.class), actionService, configService, null, null, null,
            null, null, null, null, null, quota, null, null, null, 60);
        service.disableFastLaneForTest();

        when(configService.effective(TENANT)).thenReturn(cfg("1", Map.of()));
        when(memoryService.isUserEnabled(TENANT, USER)).thenReturn(true);
        when(actionService.listForUser(TENANT, USER, RUN, THREAD)).thenReturn(List.of());
        when(messageMapper.selectByIdOwned(TENANT, USER, ANCHOR))
            .thenReturn(msg(ANCHOR, CONV, "assistant", "好的"));
        when(messageMapper.selectTailBefore(TENANT, CONV, USER, ANCHOR, 6))
            .thenReturn(List.of(msg(3L, CONV, "user", "以后周报都用这个格式"),
                msg(2L, CONV, "assistant", "收到")));
        when(memoryService.countActive(TENANT, USER)).thenReturn(1);
        when(quota.usedToday(TENANT, USER)).thenReturn(5L);
    }

    private static AssistantConfigService.EffectiveConfig cfg(String memoryEnabled, Map<String, String> options) {
        return new AssistantConfigService.EffectiveConfig(true, true, 50, BigDecimal.ZERO,
            memoryEnabled, 60000, 20, "0", "助手", Map.of(), null, options);
    }

    private static AssistantMessage msg(Long id, Long conversationId, String role, String content) {
        return msg(id, conversationId, role, content, null);
    }

    private static AssistantMessage msg(Long id, Long conversationId, String role, String content, String endReason) {
        AssistantMessage m = new AssistantMessage();
        m.setId(id);
        m.setConversationId(conversationId);
        m.setTenantId(TENANT);
        m.setUserId(USER);
        m.setRole(role);
        m.setContent(content);
        m.setEndReason(endReason);
        return m;
    }

    private static AssistantAction action(String toolName, String status) {
        AssistantAction a = new AssistantAction();
        a.setId(900L);
        a.setToolName(toolName);
        a.setStatus(status);
        return a;
    }

    private void enqueue() {
        service.enqueueForTurn(TENANT, USER, ANCHOR, THREAD, RUN, 123L);
    }

    @Test
    void skipsWhenTenantMemorySwitchIsOff() {
        when(configService.effective(TENANT)).thenReturn(cfg("0", Map.of()));
        enqueue();
        verifyNoInteractions(taskMapper);
    }

    @Test
    void skipsWhenTenantAutoOptionIsOff() {
        when(configService.effective(TENANT)).thenReturn(cfg("1", Map.of("auto", "0")));
        enqueue();
        verifyNoInteractions(taskMapper);
    }

    @Test
    void skipsWhenPersonalMemorySwitchIsOff() {
        when(memoryService.isUserEnabled(TENANT, USER)).thenReturn(false);
        enqueue();
        verifyNoInteractions(taskMapper);
    }

    @Test
    void skipsWhenTurnAlreadySavedExplicitly() {
        when(actionService.listForUser(TENANT, USER, RUN, THREAD))
            .thenReturn(List.of(action("save_memory", AssistantActionService.STATUS_DONE)));
        enqueue();
        verifyNoInteractions(taskMapper);
    }

    @Test
    void doesNotTreatFailedSaveActionAsExplicitSaved() {
        when(actionService.listForUser(TENANT, USER, RUN, THREAD))
            .thenReturn(List.of(action("save_memory", AssistantActionService.STATUS_FAILED)));
        enqueue();
        verify(taskMapper).upsertPending(any());
    }

    @Test
    void skipsWhenOnlyStopWordUserText() {
        when(messageMapper.selectTailBefore(TENANT, CONV, USER, ANCHOR, 6))
            .thenReturn(List.of(msg(3L, CONV, "user", "好的"), msg(2L, CONV, "assistant", "收到")));
        enqueue();
        verifyNoInteractions(taskMapper);
    }

    @Test
    void enqueuesWhenTailContainsStreamingPartialAssistant() {
        // 真实流式回合：最终 assistant 行先落库，partial 占位行（end_reason=partial）
        // 尚未删除就触发投递；尾查询按 id DESC 返回 [partial, user, 上一轮 assistant]。
        // partial 是生成中的占位行，不是已完结回答，不得挡住当前用户文本。
        when(messageMapper.selectTailBefore(TENANT, CONV, USER, ANCHOR, 6))
            .thenReturn(List.of(msg(4L, CONV, "assistant", "正在生成中的半句", "partial"),
                msg(3L, CONV, "user", "我在上海做销售，主要负责华东区的客户回款"),
                msg(2L, CONV, "assistant", "收到")));
        enqueue();
        verify(taskMapper).upsertPending(any());
    }

    @Test
    void skipsWhenNoTailMessages() {
        when(messageMapper.selectTailBefore(TENANT, CONV, USER, ANCHOR, 6)).thenReturn(List.of());
        enqueue();
        verifyNoInteractions(taskMapper);
    }

    @Test
    void skipsWhenMemoryIsFull() {
        when(memoryService.countActive(TENANT, USER)).thenReturn(AssistantMemoryFacts.MAX_PER_USER);
        enqueue();
        verifyNoInteractions(taskMapper);
    }

    @Test
    void skipsWhenDailyAutoQuotaReached() {
        when(quota.usedToday(TENANT, USER)).thenReturn(60L);
        enqueue();
        verifyNoInteractions(taskMapper);
        verify(quota, never()).tryAcquire(eq(TENANT), eq(USER), anyInt());
    }

    @Test
    void enqueuesPendingTaskWithLatestTurnContext() {
        enqueue();
        ArgumentCaptor<AssistantMemoryAutoTask> captor = ArgumentCaptor.forClass(AssistantMemoryAutoTask.class);
        verify(taskMapper).upsertPending(captor.capture());
        AssistantMemoryAutoTask task = captor.getValue();
        assertThat(task.getId()).isNotNull();
        assertThat(task.getTenantId()).isEqualTo(TENANT);
        assertThat(task.getUserId()).isEqualTo(USER);
        assertThat(task.getThreadId()).isEqualTo(THREAD);
        assertThat(task.getRunId()).isEqualTo(RUN);
        assertThat(task.getAnchorMessageId()).isEqualTo(ANCHOR);
        assertThat(task.getModelId()).isEqualTo(123L);
        assertThat(task.getStatus()).isEqualTo(AssistantMemoryAutoService.ST_PENDING);
        assertThat(task.getAttempts()).isZero();
        assertThat(task.getSavedCount()).isZero();
        assertThat(task.getNextRunAt()).isNotNull();
        assertThat(task.getCreateTime()).isNotNull();
        assertThat(task.getUpdateTime()).isNotNull();
        // 触发点只读今日已用数判到量，不提前消耗额度（真实模型调用才计 1）
        verify(quota).usedToday(TENANT, USER);
        verify(quota, never()).tryAcquire(eq(TENANT), eq(USER), anyInt());
    }
}

package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantAction;
import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.domain.model.AssistantMemoryAutoTask;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.infrastructure.AssistantMemoryAutoQuota;
import com.smartdock.assistant.mapper.AssistantMemoryAutoTaskMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.support.AssistantMemoryCards;
import com.smartdock.assistant.support.AssistantPiiFilter;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.invocation.Invocation;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 自动记提取工人与补扫编排（P1-7 / P1-3）纯单测：假 Mapper + 假模型执行器，不起 Spring。
 */
@Tag("local")
class AssistantMemoryAutoServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String THREAD = "th1";
    private static final String RUN = "r1";
    private static final Long CONV = 99L;
    private static final Long TASK_ID = 1001L;
    private static final Long ANCHOR = 555L;

    private final AtomicInteger saveProgressResult = new AtomicInteger(1);
    private final AtomicInteger finishOwnedResult = new AtomicInteger(1);
    private final AtomicInteger finishPendingResult = new AtomicInteger(1);
    private final AtomicReference<AssistantMemoryAutoTask> selectedRow = new AtomicReference<>();
    private final AssistantMemoryAutoTaskMapper taskMapper = mock(AssistantMemoryAutoTaskMapper.class, inv -> {
        String name = inv.getMethod().getName();
        if ("saveProgress".equals(name)) {
            return saveProgressResult.get();
        }
        if ("finishOwned".equals(name)) {
            return finishOwnedResult.get();
        }
        if ("finishPending".equals(name)) {
            return finishPendingResult.get();
        }
        if ("selectOwned".equals(name)) {
            return selectedRow.get();
        }
        return RETURNS_DEFAULTS.answer(inv);
    });
    private final AssistantMessageMapper messageMapper = mock(AssistantMessageMapper.class);
    private final AssistantMemoryService memoryService = mock(AssistantMemoryService.class);
    private final AssistantMemoryTurnService turnService = mock(AssistantMemoryTurnService.class);
    private final AssistantActionService actionService = mock(AssistantActionService.class);
    private final AssistantConfigService configService = mock(AssistantConfigService.class);
    private final AssistantPiiFilter piiFilter = mock(AssistantPiiFilter.class);
    private final AssistantMemoryAutoQuota quota = mock(AssistantMemoryAutoQuota.class);
    private final ConfigService sysConfigService = mock(ConfigService.class);
    private final AssistantDailyQuota dailyQuota = mock(AssistantDailyQuota.class);
    private final AssistantUserQuotaService quotaService = mock(AssistantUserQuotaService.class);

    private final Deque<String> modelReplies = new ArrayDeque<>();
    private final List<String> capturedUserPrompts = new ArrayList<>();
    private final AtomicReference<String> capturedSystemPrompt = new AtomicReference<>();
    private final AtomicInteger modelCalls = new AtomicInteger();
    private final AtomicLong actionSeq = new AtomicLong(9000L);
    private RuntimeException modelFailure;
    private long usedToday = 0L;
    private int acquireLimit = 60;

    private AssistantMemoryAutoService service;

    @BeforeEach
    void setUp() {
        service = new AssistantMemoryAutoService(taskMapper, messageMapper, memoryService,
            turnService, actionService, configService, null, null, piiFilter, null, null, null,
            null, null, quota, sysConfigService, dailyQuota, quotaService, 60);
        service.disableFastLaneForTest();
        AssistantMemoryAutoTask self = new AssistantMemoryAutoTask();
        self.setId(TASK_ID);
        self.setTenantId(TENANT);
        self.setUserId(USER);
        self.setStatus(AssistantMemoryAutoService.ST_RUNNING);
        self.setLeaseOwner(service.leaseOwnerForTest());
        selectedRow.set(self);
        service.setModelCallerForTest((t, u, modelId, threadId, sys, userPrompt) -> {
            capturedSystemPrompt.set(sys);
            capturedUserPrompts.add(userPrompt);
            modelCalls.incrementAndGet();
            if (modelFailure != null) {
                throw modelFailure;
            }
            String reply = modelReplies.poll();
            if (reply == null) {
                return "{\"memories\":[]}";
            }
            return reply;
        });

        when(configService.effective(TENANT)).thenReturn(cfg("1", Map.of()));
        when(memoryService.isUserEnabled(eq(TENANT), anyLong())).thenReturn(true);
        when(messageMapper.selectByIdOwned(TENANT, USER, ANCHOR))
            .thenReturn(msg(ANCHOR, CONV, "assistant", "好的"));
        when(messageMapper.selectTailBefore(TENANT, CONV, USER, ANCHOR, 6))
            .thenReturn(List.of(msg(3L, CONV, "user", "以后周报都用这个格式"),
                msg(2L, CONV, "assistant", "收到")));
        when(memoryService.listForUser(TENANT, USER)).thenReturn(List.of());
        when(memoryService.catalogLines(any())).thenReturn(List.of());
        when(piiFilter.mask(anyString(), eq(TENANT))).thenAnswer(inv -> {
            String text = inv.getArgument(0, String.class);
            return text == null ? null : text.replace("13800138000", "138****8000");
        });
        when(quota.usedToday(eq(TENANT), anyLong())).thenAnswer(inv -> usedToday);
        when(quota.tryAcquire(eq(TENANT), anyLong(), anyInt())).thenAnswer(inv -> {
            int limit = inv.getArgument(2, Integer.class);
            return limit <= acquireLimit;
        });
        when(taskMapper.finishOwned(anyLong(), anyString(), anyLong(), anyString(), anyString(), any(), any(),
            any(), any(), any()))
            .thenReturn(1);
        when(taskMapper.releaseToPending(anyLong(), anyString(), anyLong(), anyString(), any(), any(), any()))
            .thenReturn(1);
        when(actionService.openExecution(anyString(), anyLong(), any(), any(), anyString(), anyString(),
            anyString(), anyString()))
            .thenAnswer(inv -> new AssistantActionService.OpenResult(actionRow(actionSeq.incrementAndGet()), true));
    }

    private static AssistantConfigService.EffectiveConfig cfg(String memoryEnabled, Map<String, String> options) {
        return new AssistantConfigService.EffectiveConfig(true, true, 50, BigDecimal.ZERO,
            memoryEnabled, 60000, 20, "0", "助手", Map.of(), null, options);
    }

    private static AssistantMessage msg(Long id, Long conversationId, String role, String content) {
        AssistantMessage m = new AssistantMessage();
        m.setId(id);
        m.setConversationId(conversationId);
        m.setTenantId(TENANT);
        m.setUserId(USER);
        m.setRole(role);
        m.setContent(content);
        return m;
    }

    private static AssistantAction actionRow(Long id) {
        AssistantAction a = new AssistantAction();
        a.setId(id);
        a.setStatus(AssistantActionService.STATUS_EXECUTING);
        return a;
    }

    private AssistantMemoryAutoTask task(String status, int attempts) {
        AssistantMemoryAutoTask t = new AssistantMemoryAutoTask();
        t.setId(TASK_ID);
        t.setTenantId(TENANT);
        t.setUserId(USER);
        t.setThreadId(THREAD);
        t.setRunId(RUN);
        t.setAnchorMessageId(ANCHOR);
        t.setStatus(status);
        t.setAttempts(attempts);
        t.setModelId(123L);
        t.setSavedCount(0);
        t.setLeaseOwner(service == null ? null : service.leaseOwnerForTest());
        return t;
    }

    private static AssistantMemory memory(long id) {
        AssistantMemory m = new AssistantMemory();
        m.setId(id);
        m.setTenantId(TENANT);
        m.setUserId(USER);
        return m;
    }

    // ---------- 永久跳过 ----------

    @Test
    void workerSkipsTurnGoneWhenAnchorMissing() {
        when(messageMapper.selectByIdOwned(TENANT, USER, ANCHOR)).thenReturn(null);
        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));
        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("SKIPPED"),
            eq("TURN_GONE"), eq(0), isNull(), isNull(), any(Date.class));
        assertThat(modelCalls).hasValue(0);
        verify(quota, never()).tryAcquire(anyString(), anyLong(), anyInt());
    }

    @Test
    void workerSkipsSwitchOffAtClaimTime() {
        when(configService.effective(TENANT)).thenReturn(cfg("0", Map.of()));
        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));
        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("SKIPPED"),
            eq("SWITCH_OFF"), eq(0), isNull(), isNull(), any(Date.class));
        assertThat(modelCalls).hasValue(0);
    }

    @Test
    void workerSkipsQuotaWhenUsedUpBeforePrompt() {
        usedToday = 60L;
        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));
        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("SKIPPED"),
            eq("QUOTA"), eq(0), isNull(), isNull(), any(Date.class));
        assertThat(modelCalls).hasValue(0);
        verify(quota, never()).tryAcquire(anyString(), anyLong(), anyInt());
    }

    // ---------- 成功提取 ----------

    @Test
    void workerExtractsSavesAndFinishesDone() throws Exception {
        AssistantMessage sensitive = msg(3L, CONV, "user", "我的手机13800138000，以后周报都用这个格式");
        when(messageMapper.selectTailBefore(TENANT, CONV, USER, ANCHOR, 6))
            .thenReturn(List.of(sensitive, msg(2L, CONV, "assistant", "收到")));
        when(memoryService.listForUser(TENANT, USER)).thenReturn(List.of(memory(19L)));
        when(memoryService.catalogLines(any())).thenReturn(List.of("#19 周报格式｜表格"));
        modelReplies.add("{\"memories\":["
            + "{\"title\":\"周报格式\",\"summary\":\"周报用表格\",\"content\":\"以后周报都用表格格式\","
            + "\"why\":\"长期偏好\",\"applies_when\":\"写周报时\",\"memory_type\":\"preference\"},"
            + "{\"title\":\"深色模式\",\"summary\":\"偏好深色\",\"content\":\"用户喜欢深色模式\","
            + "\"why\":\"界面偏好\",\"applies_when\":\"涉及界面时\",\"memory_type\":\"preference\"}]}");
        when(turnService.saveStructured(eq(TENANT), eq(USER), any(AssistantMemoryCards.Card.class),
            eq(THREAD), eq(AssistantMemoryCards.SOURCE_AUTO)))
            .thenReturn(new AssistantMemoryTurnService.SaveOutcome("已记住：以后周报都用表格格式", 7001L))
            .thenReturn(new AssistantMemoryTurnService.SaveOutcome("已记住：用户喜欢深色模式", 7002L));

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        // 提示词：正文过脱敏、每条限制 1500 字、带上现有记忆清单；系统提示词与冻结原文一致
        assertThat(capturedUserPrompts).hasSize(1);
        String prompt = capturedUserPrompts.get(0);
        assertThat(prompt).contains("#19 周报格式｜表格");
        assertThat(prompt).contains("138****8000");
        assertThat(prompt).doesNotContain("13800138000");
        assertThat(prompt).contains("以后周报都用这个格式");
        assertThat(capturedSystemPrompt.get()).isEqualTo(frozenPrompt());

        // 逐条保存：来源 AUTO；每一条同时开一笔账本（save_memory / allow / source:AUTO / 任务号 / 幂等键）
        ArgumentCaptor<AssistantMemoryCards.Card> cardCaptor = ArgumentCaptor.forClass(AssistantMemoryCards.Card.class);
        verify(turnService, times(2)).saveStructured(eq(TENANT), eq(USER), cardCaptor.capture(),
            eq(THREAD), eq(AssistantMemoryCards.SOURCE_AUTO));
        assertThat(cardCaptor.getAllValues().get(0).content()).isEqualTo("以后周报都用表格格式");
        assertThat(cardCaptor.getAllValues().get(0).title()).isEqualTo("周报格式");
        assertThat(cardCaptor.getAllValues().get(0).summary()).isEqualTo("周报用表格");
        assertThat(cardCaptor.getAllValues().get(0).why()).isEqualTo("长期偏好");
        assertThat(cardCaptor.getAllValues().get(0).appliesWhen()).isEqualTo("写周报时");

        ArgumentCaptor<String> argsCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(actionService, times(2)).openExecution(eq(TENANT), eq(USER), eq(RUN), eq(THREAD),
            eq("save_memory"), argsCaptor.capture(), keyCaptor.capture(), eq("allow"));
        String key1 = "assistant:t1:memauto:1001:" + org.springframework.util.DigestUtils.md5DigestAsHex(
            "以后周报都用表格格式".getBytes(StandardCharsets.UTF_8)).substring(0, 16);
        String key2 = "assistant:t1:memauto:1001:" + org.springframework.util.DigestUtils.md5DigestAsHex(
            "用户喜欢深色模式".getBytes(StandardCharsets.UTF_8)).substring(0, 16);
        assertThat(keyCaptor.getAllValues()).containsExactly(key1, key2);
        assertThat(argsCaptor.getAllValues().get(0)).contains("\"source\":\"AUTO\"")
            .contains("\"taskId\":1001");

        verify(actionService).markDone(eq(9001L), eq("已记住：以后周报都用表格格式"), eq(7001L));
        verify(actionService).markDone(eq(9002L), eq("已记住：用户喜欢深色模式"), eq(7002L));

        ArgumentCaptor<String> resultCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("DONE"), isNull(), eq(2),
            resultCaptor.capture(), isNull(), any(Date.class));
        assertThat(resultCaptor.getValue()).contains("\"memoryId\":7001")
            .contains("\"actionId\":9001").contains("\"title\":\"周报格式\"")
            .contains("\"memoryId\":7002");
        verify(quota, times(1)).tryAcquire(TENANT, USER, 60);
    }

    @Test
    void workerDedupOutcomeIsNotCountedAsSaved() {
        modelReplies.add("{\"memories\":[{\"title\":\"重复\",\"content\":\"这条已经记过了\"}]}");
        when(turnService.saveStructured(eq(TENANT), eq(USER), any(AssistantMemoryCards.Card.class),
            eq(THREAD), eq(AssistantMemoryCards.SOURCE_AUTO)))
            .thenReturn(new AssistantMemoryTurnService.SaveOutcome("这条已经记过了，不重复保存", null));

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("DONE"), isNull(), eq(0),
            eq("{\"saved\":[]}"), isNull(), any(Date.class));
        verify(actionService).markDone(eq(9001L), eq("这条已经记过了，不重复保存"), isNull());
    }

    @Test
    void workerEmptyMemoriesFinishesDoneZero() {
        modelReplies.add("{\"memories\":[]}");
        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));
        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("DONE"), isNull(), eq(0),
            eq("{\"saved\":[]}"), isNull(), any(Date.class));
        verify(turnService, never()).saveStructured(anyString(), anyLong(), any(), any(), anyString());
    }

    // ---------- 解析重试 ----------

    @Test
    void workerRetriesOnceOnParseFailureThenSucceeds() throws Exception {
        modelReplies.add("完全不是 JSON");
        modelReplies.add("{\"memories\":[{\"title\":\"称呼\",\"content\":\"叫我小林\"}]}");
        when(turnService.saveStructured(eq(TENANT), eq(USER), any(AssistantMemoryCards.Card.class),
            eq(THREAD), eq(AssistantMemoryCards.SOURCE_AUTO)))
            .thenReturn(new AssistantMemoryTurnService.SaveOutcome("已记住：叫我小林", 7100L));

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        assertThat(modelCalls).hasValue(2);
        assertThat(capturedUserPrompts).hasSize(2);
        assertThat(capturedUserPrompts.get(1)).contains("只输出 JSON");
        // 两次真实模型调用各计 1 次额度
        verify(quota, times(2)).tryAcquire(TENANT, USER, 60);
        ArgumentCaptor<String> resultCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("DONE"), isNull(), eq(1),
            resultCaptor.capture(), isNull(), any(Date.class));
        assertThat(resultCaptor.getValue()).contains("\"memoryId\":7100");
    }

    @Test
    void workerParseFailureTwiceSchedulesRetry() {
        modelReplies.add("坏输出一");
        modelReplies.add("坏输出二");
        long before = System.currentTimeMillis();

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        assertThat(modelCalls).hasValue(2);
        verify(quota, times(2)).tryAcquire(TENANT, USER, 60);
        ArgumentCaptor<Date> nextCaptor = ArgumentCaptor.forClass(Date.class);
        ArgumentCaptor<String> errCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskMapper).releaseToPending(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), nextCaptor.capture(),
            errCaptor.capture(), any(Date.class));
        long delta = nextCaptor.getValue().getTime() - before;
        assertThat(delta).isBetween(50_000L, 90_000L);
        assertThat(errCaptor.getValue()).contains("PARSE_ERROR");
        verify(taskMapper, never()).finishOwned(anyLong(), anyString(), anyLong(), anyString(), anyString(), any(), any(), any(), any(), any());
    }

    @Test
    void workerParseFailureAfterMaxAttemptsAbandons() {
        modelReplies.add("坏输出一");
        modelReplies.add("坏输出二");
        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 4));
        verify(taskMapper, never()).releaseToPending(anyLong(), anyString(), anyLong(), anyString(), any(), any(), any());
        ArgumentCaptor<String> errCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("ABANDONED"), eq("PARSE_ERROR"),
            eq(0), isNull(), errCaptor.capture(), any(Date.class));
        assertThat(errCaptor.getValue()).contains("PARSE_ERROR");
    }

    // ---------- 模型/保存失败 ----------

    @Test
    void workerModelFailureSchedulesRetryWithOneMinute() {
        modelFailure = new RuntimeException("boom");
        long before = System.currentTimeMillis();
        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));
        assertThat(modelCalls).hasValue(1);
        ArgumentCaptor<Date> nextCaptor = ArgumentCaptor.forClass(Date.class);
        ArgumentCaptor<String> errCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskMapper).releaseToPending(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), nextCaptor.capture(),
            errCaptor.capture(), any(Date.class));
        assertThat(nextCaptor.getValue().getTime() - before).isBetween(50_000L, 90_000L);
        assertThat(errCaptor.getValue()).contains("MODEL_ERROR");
    }

    @Test
    void workerSaveFailureMarksLedgerFailedAndSchedulesRetry() {
        modelReplies.add("{\"memories\":[{\"title\":\"称呼\",\"content\":\"叫我小林\"}]}");
        when(turnService.saveStructured(eq(TENANT), eq(USER), any(AssistantMemoryCards.Card.class),
            eq(THREAD), eq(AssistantMemoryCards.SOURCE_AUTO)))
            .thenThrow(new RuntimeException("db down"));
        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));
        verify(actionService).markFailed(eq(9001L), eq("保存失败：db down"), isNull());
        ArgumentCaptor<String> errCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskMapper).releaseToPending(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), any(Date.class),
            errCaptor.capture(), any(Date.class));
        assertThat(errCaptor.getValue()).contains("SAVE_FAILED");
        verify(taskMapper, never()).finishOwned(anyLong(), anyString(), anyLong(), anyString(), anyString(), any(), any(), any(), any(), any());
    }

    @Test
    void workerReleaseConflictAbandonsOldTask() {
        modelFailure = new RuntimeException("boom");
        when(taskMapper.releaseToPending(anyLong(), anyString(), anyLong(), anyString(), any(), any(), any())).thenReturn(0);
        AssistantMemoryAutoTask latest = task(AssistantMemoryAutoService.ST_RUNNING, 1);
        latest.setSavedCount(1);
        latest.setResultJson("{\"saved\":[{\"memoryId\":7001,\"actionId\":9001,\"title\":\"称呼\"}]}");
        selectedRow.set(latest);
        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));
        ArgumentCaptor<String> errCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> resultCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER),
            eq(service.leaseOwnerForTest()), eq("ABANDONED"), eq("MODEL_ERROR"),
            eq(1), resultCaptor.capture(), errCaptor.capture(), any(Date.class));
        assertThat(resultCaptor.getValue()).contains("\"memoryId\":7001");
        assertThat(errCaptor.getValue()).contains("SUPERSEDED_BY_NEW_TURN");
    }

    // ---------- 系统参数上限 / 日预算闸 ----------

    @Test
    void workerReadsDailyLimitFromSystemParam() {
        when(sysConfigService.getConfigValue("assistant.memory.auto.daily-limit")).thenReturn("2");
        usedToday = 1L;
        modelReplies.add("{\"memories\":[]}");
        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));
        verify(quota, times(1)).tryAcquire(TENANT, USER, 2);
        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("DONE"), isNull(), eq(0),
            eq("{\"saved\":[]}"), isNull(), any(Date.class));
    }

    @Test
    void workerSkipsQuotaWhenSystemParamLimitReached() {
        when(sysConfigService.getConfigValue("assistant.memory.auto.daily-limit")).thenReturn("2");
        usedToday = 2L;
        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));
        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("SKIPPED"),
            eq("QUOTA"), eq(0), isNull(), isNull(), any(Date.class));
        assertThat(modelCalls).hasValue(0);
        verify(quota, never()).tryAcquire(anyString(), anyLong(), anyInt());
    }

    @Test
    void workerSkipsWhenDailyBudgetGateRejects() {
        when(quotaService.billingAwareLimits(TENANT, USER)).thenReturn(
            new AssistantUserQuotaService.BillingAwareLimits(50, 20, false, false, null, false));
        org.mockito.Mockito.doThrow(new ServiceException("本租户今日 AI 助手预算已用完，明日 0 点自动恢复", 429))
            .when(dailyQuota).checkBudget(eq(TENANT), any());
        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));
        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("SKIPPED"),
            eq("BUDGET_GATE"), eq(0), isNull(), isNull(), any(Date.class));
        assertThat(modelCalls).hasValue(0);
        verify(quota, never()).tryAcquire(anyString(), anyLong(), anyInt());
    }

    @Test
    void workerSkipsBudgetGateCheckWhenCreditsOnlyWithoutWalletFallback() {
        when(quotaService.billingAwareLimits(TENANT, USER)).thenReturn(
            new AssistantUserQuotaService.BillingAwareLimits(1_000_000, 20, false, true, "PRO", false));
        modelReplies.add("{\"memories\":[]}");
        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));
        verify(dailyQuota, never()).checkBudget(anyString(), any());
        verify(taskMapper).finishOwned(eq(TASK_ID), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("DONE"), isNull(), eq(0),
            eq("{\"saved\":[]}"), isNull(), any(Date.class));
    }

    // ---------- 补扫 ----------

    @Test
    void sweepRecoversPurgesSkipsDisabledAndClaimsDueRows() {
        AssistantMemoryAutoTask due = pending(201L, USER, new Date(System.currentTimeMillis() - 60_000));
        AssistantMemoryAutoTask disabled = pending(202L, 8L, new Date(System.currentTimeMillis() - 60_000));
        AssistantMemoryAutoTask notDue = pending(203L, 9L, new Date(System.currentTimeMillis() + 600_000));
        when(taskMapper.listPending(anyInt())).thenReturn(List.of(due, disabled, notDue));
        when(memoryService.isUserEnabled(TENANT, 8L)).thenReturn(false);
        when(memoryService.isUserEnabled(TENANT, 9L)).thenReturn(true);
        AssistantMemoryAutoTask claimed = task(AssistantMemoryAutoService.ST_RUNNING, 1);
        claimed.setId(201L);
        when(taskMapper.claim(eq(201L), eq(TENANT), eq(USER), anyString(), any(Date.class), any(Date.class)))
            .thenReturn(claimed);
        modelReplies.add("{\"memories\":[]}");

        service.sweepOnce();

        ArgumentCaptor<Date> retry1 = ArgumentCaptor.forClass(Date.class);
        ArgumentCaptor<Date> retry2 = ArgumentCaptor.forClass(Date.class);
        ArgumentCaptor<Date> retry3 = ArgumentCaptor.forClass(Date.class);
        ArgumentCaptor<Date> cutoff = ArgumentCaptor.forClass(Date.class);
        long before = System.currentTimeMillis();
        verify(taskMapper).recoverExpired(any(Date.class), eq(4), retry1.capture(), retry2.capture(),
            retry3.capture());
        assertThat(retry2.getValue().getTime() - retry1.getValue().getTime()).isBetween(3 * 60_000L, 5 * 60_000L);
        assertThat(retry3.getValue().getTime() - retry2.getValue().getTime()).isBetween(9 * 60_000L, 11 * 60_000L);
        verify(taskMapper).purgeOld(cutoff.capture());
        assertThat(before - cutoff.getValue().getTime()).isBetween(7 * 86_400_000L - 60_000L,
            7 * 86_400_000L + 60_000L);

        verify(taskMapper).finishPending(eq(202L), eq(TENANT), eq(8L), eq("SKIPPED"), eq("SWITCH_OFF"),
            eq(0), isNull(), isNull(), any(Date.class));
        verify(taskMapper, times(1)).claim(anyLong(), anyString(), anyLong(), anyString(), any(Date.class),
            any(Date.class));
        verify(taskMapper).claim(eq(201L), eq(TENANT), eq(USER), anyString(), any(Date.class), any(Date.class));
        verify(taskMapper).finishOwned(eq(201L), eq(TENANT), eq(USER), eq(service.leaseOwnerForTest()), eq("DONE"), isNull(), eq(0),
            eq("{\"saved\":[]}"), isNull(), any(Date.class));
        verify(taskMapper, never()).claim(eq(203L), anyString(), anyLong(), anyString(), any(Date.class),
            any(Date.class));
    }

    // ---------- 收口回修：租约 fencing / 部分进度 / 指纹幂等键 / DB-8 ----------

    private List<Invocation> invocationsNamed(String exact) {
        return mockingDetails(taskMapper).getInvocations().stream()
            .filter(i -> exact.equals(i.getMethod().getName()))
            .toList();
    }

    private Invocation lastTerminalFinish() {
        return mockingDetails(taskMapper).getInvocations().stream()
            .filter(i -> {
                String n = i.getMethod().getName();
                return "finish".equals(n) || "finishOwned".equals(n);
            })
            .reduce((a, b) -> b)
            .orElse(null);
    }

    @Test
    void staleWorkerWithForeignLeaseIsIgnored() {
        AssistantMemoryAutoTask stale = task(AssistantMemoryAutoService.ST_RUNNING, 1);
        stale.setLeaseOwner("memauto-other");
        service.processClaimed(stale);
        assertThat(modelCalls).hasValue(0);
        verifyNoInteractions(taskMapper);
    }

    @Test
    void staleWorkerWithNonRunningStatusIsIgnored() {
        AssistantMemoryAutoTask stale = task(AssistantMemoryAutoService.ST_PENDING, 1);
        stale.setLeaseOwner("memauto-me");
        service.processClaimed(stale);
        assertThat(modelCalls).hasValue(0);
        verifyNoInteractions(taskMapper);
    }

    @Test
    void midRunLeaseLostToForeignWorkerStopsBeforeSave() {
        modelReplies.add("{\"memories\":[{\"title\":\"周报格式\",\"content\":\"以后周报都用表格格式\"}]}");
        AssistantMemoryAutoTask foreign = task(AssistantMemoryAutoService.ST_RUNNING, 2);
        foreign.setLeaseOwner("memauto-other");
        selectedRow.set(foreign);

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        assertThat(modelCalls).hasValue(1);
        assertThat(invocationsNamed("selectOwned")).hasSize(1);
        verify(actionService, never()).openExecution(anyString(), anyLong(), any(), any(), anyString(),
            anyString(), anyString(), anyString());
        verify(turnService, never()).saveStructured(anyString(), anyLong(), any(), any(), anyString());
        assertThat(lastTerminalFinish()).isNull();
        assertThat(invocationsNamed("saveProgress")).isEmpty();
    }

    @Test
    void midRunTaskTerminalStopsBeforeSave() {
        modelReplies.add("{\"memories\":[{\"title\":\"周报格式\",\"content\":\"以后周报都用表格格式\"}]}");
        AssistantMemoryAutoTask terminal = task(AssistantMemoryAutoService.ST_DONE, 2);
        terminal.setLeaseOwner(null);
        selectedRow.set(terminal);

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        assertThat(modelCalls).hasValue(1);
        assertThat(invocationsNamed("selectOwned")).hasSize(1);
        verify(actionService, never()).openExecution(anyString(), anyLong(), any(), any(), anyString(),
            anyString(), anyString(), anyString());
        verify(turnService, never()).saveStructured(anyString(), anyLong(), any(), any(), anyString());
        assertThat(lastTerminalFinish()).isNull();
        assertThat(invocationsNamed("saveProgress")).isEmpty();
    }

    @Test
    void saveUsesContentFingerprintIdempotencyKey() {
        String content = "以后周报都用表格格式";
        modelReplies.add("{\"memories\":[{\"title\":\"周报格式\",\"content\":\"" + content + "\"}]}");
        when(turnService.saveStructured(eq(TENANT), eq(USER), any(AssistantMemoryCards.Card.class),
            eq(THREAD), eq(AssistantMemoryCards.SOURCE_AUTO)))
            .thenReturn(new AssistantMemoryTurnService.SaveOutcome("已记住：" + content, 7001L));

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(actionService).openExecution(eq(TENANT), eq(USER), eq(RUN), eq(THREAD),
            eq("save_memory"), anyString(), keyCaptor.capture(), eq("allow"));
        String hash = org.springframework.util.DigestUtils.md5DigestAsHex(
            content.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
        assertThat(keyCaptor.getValue()).isEqualTo("assistant:t1:memauto:1001:" + hash);
    }

    @Test
    void partialSaveFailurePersistsProgressBeforeRetry() {
        modelReplies.add("{\"memories\":[{\"title\":\"一\",\"content\":\"第一条\"},"
            + "{\"title\":\"二\",\"content\":\"第二条\"}]}");
        when(turnService.saveStructured(eq(TENANT), eq(USER), any(AssistantMemoryCards.Card.class),
            eq(THREAD), eq(AssistantMemoryCards.SOURCE_AUTO)))
            .thenReturn(new AssistantMemoryTurnService.SaveOutcome("已记住：第一条", 7001L))
            .thenThrow(new RuntimeException("db down"));

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        ArgumentCaptor<String> progressCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskMapper).saveProgress(eq(TASK_ID), eq(TENANT), eq(USER),
            eq(service.leaseOwnerForTest()), eq(1), progressCaptor.capture(), any(Date.class));
        assertThat(progressCaptor.getValue()).contains("\"memoryId\":7001");
        verify(taskMapper).releaseToPending(eq(TASK_ID), eq(TENANT), eq(USER),
            eq(service.leaseOwnerForTest()), any(Date.class), anyString(), any(Date.class));
        assertThat(lastTerminalFinish()).isNull();
    }

    @Test
    void sameContentRetryRetainsSavedCountAndDoesNotOverwriteAction() {
        String content = "以后周报都用表格格式";
        AssistantMemoryAutoTask t = task(AssistantMemoryAutoService.ST_RUNNING, 1);
        t.setSavedCount(1);
        t.setResultJson("{\"saved\":[{\"memoryId\":7001,\"actionId\":9001,\"title\":\"周报格式\"}]}");
        modelReplies.add("{\"memories\":[{\"title\":\"周报格式\",\"content\":\"" + content + "\"}]}");
        when(actionService.openExecution(anyString(), anyLong(), any(), any(), anyString(), anyString(),
            anyString(), anyString()))
            .thenReturn(new AssistantActionService.OpenResult(actionRow(9001L), false));
        when(turnService.saveStructured(eq(TENANT), eq(USER), any(AssistantMemoryCards.Card.class),
            eq(THREAD), eq(AssistantMemoryCards.SOURCE_AUTO)))
            .thenReturn(new AssistantMemoryTurnService.SaveOutcome("这条已经记过了，不重复保存", null));

        service.processClaimed(t);

        verify(actionService, never()).markDone(anyLong(), anyString(), any());
        Invocation finish = lastTerminalFinish();
        assertThat(finish).as("必须以终态收口").isNotNull();
        assertThat(finish.getMethod().getName()).isEqualTo("finishOwned");
        Object[] args = finish.getArguments();
        // finishOwned(id, tenant, user, owner, status, skipReason, savedCount, resultJson, errorMsg, now)
        assertThat(args[6]).isEqualTo(1);
        assertThat(String.valueOf(args[7])).contains("\"memoryId\":7001");
    }

    @Test
    void releaseConflictWithForeignRunningWorkerDoesNotAbandon() {
        modelFailure = new RuntimeException("boom");
        when(taskMapper.releaseToPending(anyLong(), anyString(), anyLong(), anyString(), any(), any(), any())).thenReturn(0);
        AssistantMemoryAutoTask reClaimed = task(AssistantMemoryAutoService.ST_RUNNING, 2);
        reClaimed.setLeaseOwner("memauto-other");
        reClaimed.setSavedCount(1);
        reClaimed.setResultJson("{\"saved\":[{\"memoryId\":7001}]}");
        selectedRow.set(reClaimed);

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        assertThat(lastTerminalFinish())
            .as("已被别的 worker 认领的 RUNNING 行不得被旧 worker 改写").isNull();
    }

    @Test
    void releaseConflictWithNewTurnSlotAbandonsOwnRowUsingDbProgress() {
        modelFailure = new RuntimeException("boom");
        when(taskMapper.releaseToPending(anyLong(), anyString(), anyLong(), anyString(), any(), any(), any())).thenReturn(0);
        AssistantMemoryAutoTask latest = task(AssistantMemoryAutoService.ST_RUNNING, 1);
        latest.setLeaseOwner(service.leaseOwnerForTest());
        latest.setSavedCount(2);
        latest.setResultJson("{\"saved\":[{\"memoryId\":7001},{\"memoryId\":7002}]}");
        selectedRow.set(latest);

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        Invocation finish = lastTerminalFinish();
        assertThat(finish).isNotNull();
        assertThat(finish.getMethod().getName()).isEqualTo("finishOwned");
        Object[] args = finish.getArguments();
        assertThat(args[6]).isEqualTo(2);
        assertThat(String.valueOf(args[7])).contains("7001").contains("7002");
    }

    @Test
    void switchOffSweepUsesPendingOnlyFinish() {
        AssistantMemoryAutoTask disabled = pending(202L, 8L, new Date(System.currentTimeMillis() - 60_000));
        when(taskMapper.listPending(anyInt())).thenReturn(List.of(disabled));
        when(memoryService.isUserEnabled(TENANT, 8L)).thenReturn(false);

        service.sweepOnce();

        assertThat(invocationsNamed("finishPending")).isNotEmpty();
        assertThat(invocationsNamed("finish")).isEmpty();
        assertThat(invocationsNamed("finishOwned")).isEmpty();
    }

    @Test
    void finishUsesFreshTimestampAfterModelCall() {
        AtomicReference<Long> afterModelAt = new AtomicReference<>();
        service.setModelCallerForTest((t, u, m, th, sys, userPrompt) -> {
            Thread.sleep(30);
            afterModelAt.set(System.currentTimeMillis());
            return "{\"memories\":[]}";
        });

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        Invocation finish = lastTerminalFinish();
        assertThat(finish).isNotNull();
        Object[] args = finish.getArguments();
        Date finishedAt = (Date) args[args.length - 1];
        assertThat(finishedAt.getTime()).isGreaterThanOrEqualTo(afterModelAt.get());
    }

    @Test
    void saveProgressRejectedStopsWorkerFromFurtherWrites() {
        saveProgressResult.set(0);
        modelReplies.add("{\"memories\":[{\"title\":\"一\",\"content\":\"第一条\"},"
            + "{\"title\":\"二\",\"content\":\"第二条\"}]}");
        when(turnService.saveStructured(eq(TENANT), eq(USER), any(AssistantMemoryCards.Card.class),
            eq(THREAD), eq(AssistantMemoryCards.SOURCE_AUTO)))
            .thenReturn(new AssistantMemoryTurnService.SaveOutcome("已记住：第一条", 7001L));

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        verify(turnService, times(1)).saveStructured(eq(TENANT), eq(USER),
            any(AssistantMemoryCards.Card.class), eq(THREAD), eq(AssistantMemoryCards.SOURCE_AUTO));
        assertThat(lastTerminalFinish()).isNull();
        assertThat(invocationsNamed("saveProgress")).hasSize(1);
    }

    @Test
    void workerExtractionIgnoresStreamingPartialAssistant() {
        AssistantMessage partial = msg(4L, CONV, "assistant", "正在生成中的半句");
        partial.setEndReason("partial");
        when(messageMapper.selectTailBefore(TENANT, CONV, USER, ANCHOR, 6))
            .thenReturn(List.of(partial, msg(3L, CONV, "user", "我们在华东做渠道销售，周报按天汇总"),
                msg(2L, CONV, "assistant", "收到")));

        service.processClaimed(task(AssistantMemoryAutoService.ST_RUNNING, 1));

        assertThat(capturedUserPrompts).hasSize(1);
        assertThat(capturedUserPrompts.get(0)).contains("我们在华东做渠道销售，周报按天汇总");
        assertThat(capturedUserPrompts.get(0)).doesNotContain("正在生成中的半句");
    }

    private static AssistantMemoryAutoTask pending(long id, Long userId, Date nextRunAt) {
        AssistantMemoryAutoTask t = new AssistantMemoryAutoTask();
        t.setId(id);
        t.setTenantId(TENANT);
        t.setUserId(userId);
        t.setThreadId("th-" + userId);
        t.setRunId("run-" + userId);
        t.setAnchorMessageId(ANCHOR);
        t.setStatus(AssistantMemoryAutoService.ST_PENDING);
        t.setAttempts(0);
        t.setNextRunAt(nextRunAt);
        return t;
    }

    private static String frozenPrompt() throws Exception {
        try (InputStream in = AssistantMemoryAutoServiceTest.class.getResourceAsStream("/prompts/extract-prompt.txt")) {
            assertThat(in).as("测试资源 /prompts/extract-prompt.txt 必须存在").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n").trim();
        }
    }
}

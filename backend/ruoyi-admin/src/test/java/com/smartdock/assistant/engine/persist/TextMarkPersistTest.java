package com.smartdock.assistant.engine.persist;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.agui.adapter.AguiAdapterConfig;
import io.agentscope.core.agui.adapter.strategy.AguiStreamContext;
import io.agentscope.core.agui.event.AguiEvent;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 过程行时间线（2026-12-20 拍板 Q1-1）：存档补记每段正文的起始序号 textMark。
 *
 * <p>判据：①TEXT_MESSAGE_START 与工具/思考共用同一 seq 计数器；②第二段正文拿到更晚的 seq；
 * ③只有 CONTENT 没有 START 的容错也登记；④带 textMark 的快照是对象形态（steps/thinkSegs/textMark），
 * 单参 snapshotSteps 旧形态零变化；⑤终态清缓冲、INTERRUPTED 保留；⑥掩码不丢 textMark。</p>
 */
@Tag("dev")
class TextMarkPersistTest {

    private static final String TH = "th-tm";
    private static final String RUN = "run-tm";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AssistantRunRecorder recorder = new AssistantRunRecorder(null, null, null, null, null,
        new com.smartdock.assistant.service.AssistantCostLedger());

    private AguiStreamContext ctx() {
        return new AguiStreamContext(TH, RUN, AguiAdapterConfig.builder().build());
    }

    @Test
    void textStartAndToolShareCounter() throws Exception {
        recorder.onEvents(ctx(), List.of(
            new AguiEvent.TextMessageStart(TH, RUN, "m1", "assistant"),
            new AguiEvent.ToolCallStart(TH, RUN, "call-1", "list_my_tasks", null, null),
            new AguiEvent.ToolCallStart(TH, RUN, "call-2", "query_goal", null, null),
            new AguiEvent.TextMessageContent(TH, RUN, "m1", "第一段正文")));
        assertEquals(0, recorder.textSeqBuffers.get(TH).get("m1"), "正文 START 拿 0 号");
        JsonNode legacy = MAPPER.readTree(recorder.snapshotSteps(TH));
        assertTrue(legacy.isArray(), "单参快照保持纯数组旧形态");
        assertEquals(1, legacy.get(0).get("seq").asInt());
        assertEquals(2, legacy.get(1).get("seq").asInt());

        JsonNode root = MAPPER.readTree(recorder.snapshotStepsForTextEnd(TH, "m1"));
        assertEquals(0, root.get("textMark").get("seq").asInt(), "textMark 带正文起始 seq");
        assertEquals(2, root.get("steps").size());
        assertFalse(recorder.textSeqBuffers.get(TH).containsKey("m1"), "END 取走后移除该段登记");
    }

    @Test
    void secondTextSegmentGetsLaterSeq() throws Exception {
        recorder.onEvents(ctx(), List.of(
            new AguiEvent.TextMessageStart(TH, RUN, "m1", "assistant"),
            new AguiEvent.TextMessageContent(TH, RUN, "m1", "先说一句"),
            new AguiEvent.TextMessageEnd(TH, RUN, "m1"),
            new AguiEvent.ToolCallStart(TH, RUN, "call-1", "execute", null, null),
            new AguiEvent.TextMessageStart(TH, RUN, "m2", "assistant"),
            new AguiEvent.TextMessageContent(TH, RUN, "m2", "再说一句")));
        assertEquals(2, recorder.textSeqBuffers.get(TH).get("m2"), "第二段在工具步之后拿更晚 seq");
        assertFalse(recorder.textSeqBuffers.get(TH).containsKey("m1"), "第一段 END 取走后登记已摘除");
        JsonNode root = MAPPER.readTree(recorder.snapshotStepsForTextEnd(TH, "m2"));
        assertEquals(2, root.get("textMark").get("seq").asInt());
    }

    @Test
    void contentWithoutStartRegistersFallback() {
        recorder.onEvents(ctx(), List.of(
            new AguiEvent.TextMessageContent(TH, RUN, "m3", "没有 START 的正文")));
        assertEquals(0, recorder.textSeqBuffers.get(TH).get("m3"), "CONTENT 容错补登 seq");
    }

    @Test
    void emptyEndClearsSeqRegistration() {
        recorder.onEvents(ctx(), List.of(
            new AguiEvent.TextMessageStart(TH, RUN, "m4", "assistant"),
            new AguiEvent.TextMessageEnd(TH, RUN, "m4")));
        assertFalse(recorder.textSeqBuffers.get(TH).containsKey("m4"), "空正文 END 也摘掉登记，不滞留");
    }

    @Test
    void textOnlySnapshotWithMarkIsObject() throws Exception {
        recorder.onEvents(ctx(), List.of(
            new AguiEvent.TextMessageStart(TH, RUN, "m1", "assistant"),
            new AguiEvent.TextMessageContent(TH, RUN, "m1", "只有正文")));
        JsonNode root = MAPPER.readTree(recorder.snapshotStepsForTextEnd(TH, "m1"));
        assertTrue(root.isObject(), "带 textMark 时用对象形态");
        assertEquals(0, root.get("textMark").get("seq").asInt());
        assertTrue(root.get("steps").isArray() && root.get("steps").isEmpty(), "无工具步=空 steps 数组");
    }

    @Test
    void legacySnapshotUnchangedWithoutMark() throws Exception {
        recorder.onEvents(ctx(), List.of(
            new AguiEvent.ToolCallStart(TH, RUN, "call-1", "list_my_tasks", null, null)));
        JsonNode arrayRoot = MAPPER.readTree(recorder.snapshotSteps(TH));
        assertTrue(arrayRoot.isArray(), "无思考无正文标记=纯数组旧形态");
        assertNull(arrayRoot.get(0).get("textMark"));

        recorder.onEvents(ctx(), List.of(
            new AguiEvent.ReasoningStart(TH, RUN, "rm-1", null, 1000L, null),
            new AguiEvent.ReasoningEnd(TH, RUN, "rm-1", 2000L, null)));
        JsonNode obj = MAPPER.readTree(recorder.snapshotSteps(TH));
        assertTrue(obj.isObject());
        assertNull(obj.get("textMark"), "单参快照不带 textMark");
        assertEquals(1, obj.get("thinkSegs").size());
    }

    @Test
    void singleArgWithExplicitMarkHasTextMark() throws Exception {
        recorder.onEvents(ctx(), List.of(
            new AguiEvent.ToolCallStart(TH, RUN, "call-1", "list_my_tasks", null, null)));
        JsonNode root = MAPPER.readTree(recorder.snapshotSteps(TH, 7));
        assertEquals(7, root.get("textMark").get("seq").asInt());
        assertEquals(1, root.get("steps").size());
    }

    @Test
    void completedClearsTextMarksInterruptedKeeps() {
        AssistantRunRecorder withCache = new AssistantRunRecorder(null, null,
            new AssistantPendingInterruptCache(), null, null,
            new com.smartdock.assistant.service.AssistantCostLedger());
        withCache.onEvents(ctx(), List.of(
            new AguiEvent.TextMessageStart(TH, RUN, "m1", "assistant")));
        withCache.onEvents(ctx(), List.of(new AguiEvent.RunFinished(TH, RUN, null,
            new AguiEvent.RunFinishedInterruptOutcome(List.of(
                new AguiEvent.Interrupt("int-1", "hitl", "确认?", "call-9", null, null, null))))));
        assertNotNull(withCache.textSeqBuffers.get(TH), "INTERRUPTED 保留正文 seq 缓冲");
        withCache.onEvents(ctx(), List.of(new AguiEvent.RunFinished(TH, RUN, null,
            new AguiEvent.RunFinishedSuccessOutcome())));
        assertNull(withCache.textSeqBuffers.get(TH), "COMPLETED 清正文 seq 缓冲");
    }

    @Test
    void maskKeepsTextMark() throws Exception {
        AssistantRunRecorder masked = new AssistantRunRecorder(null, null, null,
            new com.smartdock.assistant.support.AssistantPiiFilter(null) {
                @Override
                public String mask(String text, String tenantId) {
                    return "[已脱敏]";
                }
            }, null, new com.smartdock.assistant.service.AssistantCostLedger());
        masked.onEvents(ctx(), List.of(
            new AguiEvent.TextMessageStart(TH, RUN, "m1", "assistant"),
            new AguiEvent.ToolCallStart(TH, RUN, "call-1", "list_my_tasks", null, null),
            new AguiEvent.ToolCallArgs(TH, RUN, "call-1", "{\"phone\":\"13800000000\"}", null, null)));
        JsonNode root = MAPPER.readTree(masked.maskThinkText(masked.snapshotSteps(TH, 0), "000000"));
        assertEquals(0, root.get("textMark").get("seq").asInt(), "掩码后 textMark 仍在");
        assertEquals("[已脱敏]", root.get("steps").get(0).get("argsText").asText());
    }

    @Test
    void activeTextSeqScopedToCurrentRunMessages() {
        // 上一轮（INTERRUPTED）只 START 没正文：登记保留（resume 续用），seq=0
        recorder.onEvents(ctx(), List.of(
            new AguiEvent.TextMessageStart(TH, RUN, "old-m", "assistant")));
        String run2 = "run-tm-2";
        AguiStreamContext ctx2 = new AguiStreamContext(TH, run2, AguiAdapterConfig.builder().build());
        recorder.onEvents(ctx2, List.of(
            new AguiEvent.ToolCallStart(TH, run2, "call-1", "list_my_tasks", null, null),
            new AguiEvent.TextMessageStart(TH, run2, "new-m", "assistant"),
            new AguiEvent.TextMessageContent(TH, run2, "new-m", "第二轮残句")));
        assertEquals(0, recorder.textSeqBuffers.get(TH).get("old-m"), "上一轮登记仍在");
        assertEquals(2, recorder.textSeqBuffers.get(TH).get("new-m"), "工具步 seq=1，正文 new-m 拿 2");
        assertEquals(2, recorder.activeTextSeq(TH, Set.of("new-m")), "按本轮 messageId 取，不取上一轮残留");
        assertNull(recorder.activeTextSeq(TH, Set.of()), "空集合=没有在流正文");
        assertEquals(2, recorder.activeTextSeqOfRun(run2, TH), "partial 冲刷按本轮 buffers 的 messageId 取");
    }

    @Test
    void leftoverTextMarkScopedToCurrentRunNotPreviousInterruptedRun() throws Exception {
        com.smartdock.assistant.service.RunLedgerService ledger =
            org.mockito.Mockito.mock(com.smartdock.assistant.service.RunLedgerService.class);
        com.smartdock.assistant.service.MessageWriteService writer =
            org.mockito.Mockito.mock(com.smartdock.assistant.service.MessageWriteService.class);
        com.smartdock.assistant.query.ConversationQueryService convQuery =
            org.mockito.Mockito.mock(com.smartdock.assistant.query.ConversationQueryService.class);
        com.smartdock.assistant.domain.model.AssistantRun run1 = new com.smartdock.assistant.domain.model.AssistantRun();
        run1.setTenantId("000000");
        run1.setUserId(1L);
        run1.setThreadId(TH);
        run1.setRunId(RUN);
        String run2 = "run-tm-2";
        com.smartdock.assistant.domain.model.AssistantRun run2Row = new com.smartdock.assistant.domain.model.AssistantRun();
        run2Row.setTenantId("000000");
        run2Row.setUserId(1L);
        run2Row.setThreadId(TH);
        run2Row.setRunId(run2);
        com.smartdock.assistant.domain.model.AssistantConversation conv =
            new com.smartdock.assistant.domain.model.AssistantConversation();
        conv.setId(99L);
        org.mockito.Mockito.when(ledger.runByRunId(RUN)).thenReturn(run1);
        org.mockito.Mockito.when(ledger.runByRunId(run2)).thenReturn(run2Row);
        org.mockito.Mockito.when(convQuery.conversationByThread("000000", TH)).thenReturn(conv);
        org.mockito.Mockito.when(writer.appendAssistantMessage(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(1L);
        AssistantRunRecorder rec = new AssistantRunRecorder(ledger, writer, convQuery, null,
            new AssistantPendingInterruptCache(), null, null, null,
            new com.smartdock.assistant.service.AssistantCostLedger());
        // 上一轮（INTERRUPTED）只 START 没正文：登记 old-m 保留（seq=0）
        rec.onEvents(ctx(), List.of(
            new AguiEvent.TextMessageStart(TH, RUN, "old-m", "assistant"),
            new AguiEvent.RunFinished(TH, RUN, null,
                new AguiEvent.RunFinishedInterruptOutcome(List.of(
                    new AguiEvent.Interrupt("int-1", "hitl", "确认?", "call-9", null, null, null))))));
        // 新一轮同 thread：工具步 seq=1、正文 new-m seq=2，无 END → finishRun 走残余 truncated 落库
        AguiStreamContext ctx2 = new AguiStreamContext(TH, run2, AguiAdapterConfig.builder().build());
        rec.onEvents(ctx2, List.of(
            new AguiEvent.ToolCallStart(TH, run2, "call-1", "list_my_tasks", null, null),
            new AguiEvent.TextMessageStart(TH, run2, "new-m", "assistant"),
            new AguiEvent.TextMessageContent(TH, run2, "new-m", "第二轮残句"),
            new AguiEvent.RunFinished(TH, run2, null, new AguiEvent.RunFinishedSuccessOutcome())));
        org.mockito.ArgumentCaptor<String> stepsCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(writer, org.mockito.Mockito.timeout(2000)).appendAssistantMessage(
            org.mockito.ArgumentMatchers.eq("000000"), org.mockito.ArgumentMatchers.eq(99L),
            org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq("第二轮残句"),
            org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq("truncated"),
            stepsCaptor.capture(), org.mockito.ArgumentMatchers.any());
        JsonNode root = MAPPER.readTree(stepsCaptor.getValue());
        assertEquals(2, root.get("textMark").get("seq").asInt(),
            "残余正文 textMark 取本轮 new-m 的 seq=2，不取上一轮残留 old-m=0");
    }

    @Test
    void interruptedLeftoverConsumesTextSeqRegistration() {
        AssistantRunRecorder withCache = new AssistantRunRecorder(null, null,
            new AssistantPendingInterruptCache(), null, null,
            new com.smartdock.assistant.service.AssistantCostLedger());
        withCache.onEvents(ctx(), List.of(
            new AguiEvent.TextMessageStart(TH, RUN, "m1", "assistant"),
            new AguiEvent.TextMessageContent(TH, RUN, "m1", "残句")));
        assertNotNull(withCache.textSeqBuffers.get(TH).get("m1"));
        withCache.onEvents(ctx(), List.of(new AguiEvent.RunFinished(TH, RUN, null,
            new AguiEvent.RunFinishedInterruptOutcome(List.of(
                new AguiEvent.Interrupt("int-1", "hitl", "确认?", "call-9", null, null, null))))));
        // 残余正文已按 truncated 落库（带 textMark）：该 messageId 的登记随之消费，不滞留到下一轮
        assertFalse(withCache.textSeqBuffers.get(TH).containsKey("m1"),
            "INTERRUPTED 残余正文的 seq 登记已消费，不滞留到下一轮");
    }
}

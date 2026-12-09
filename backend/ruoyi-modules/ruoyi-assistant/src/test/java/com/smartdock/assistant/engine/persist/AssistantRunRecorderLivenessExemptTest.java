package com.smartdock.assistant.engine.persist;

import io.agentscope.core.agui.adapter.AguiAdapterConfig;
import io.agentscope.core.agui.adapter.strategy.AguiStreamContext;
import io.agentscope.core.agui.event.AguiEvent;
import java.util.List;
import com.smartdock.assistant.engine.core.AssistantToolProgressConverter;
import com.smartdock.assistant.engine.core.HeartbeatMiddleware;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.support.AssistantPiiFilter;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.MessageWriteService;
import com.smartdock.assistant.service.RunLedgerService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ckys3 题1 三审席1 P1 红绿单测：tool_progress 进度帧不得喂养「业务活性」——
 * 它只证明节拍器活着（独立线程 2s 一跳），不证明工具/模型在动；若被算成业务帧，
 * 挂死工具会无限刷新 lastBusinessEventAt，10 分钟纯心跳收割永不触发（额度/资源占死）。
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
class AssistantRunRecorderLivenessExemptTest {

    @Mock
    private RunLedgerService runLedgerService;

    @Mock
    private MessageWriteService messageWriteService;

    @Mock
    private ConversationQueryService conversationQueryService;
    @Mock
    private AssistantDailyQuota dailyQuota;
    @Mock
    private AssistantPendingInterruptCache pendingInterrupts;
    @Mock
    private AssistantPiiFilter piiFilter;
    @Mock
    private com.smartdock.assistant.service.AssistantFollowupService followupService;
    @Mock
    private com.smartdock.assistant.service.AssistantCostLedger costLedger;

    @InjectMocks
    private AssistantRunRecorder recorder;

    @Test
    void exemptionListCoversHeartbeatAndProgressOnly() {
        assertTrue(AssistantRunRecorder.isLivenessExemptFrame(HeartbeatMiddleware.HEARTBEAT_NAME),
            "心跳=连接级帧，不算业务");
        assertTrue(AssistantRunRecorder.isLivenessExemptFrame(AssistantToolProgressConverter.FRAME_NAME),
            "工具进度=节拍器帧，不算业务（三审席1 P1）");
        assertFalse(AssistantRunRecorder.isLivenessExemptFrame("cost_meta"), "计费帧=真业务");
        assertFalse(AssistantRunRecorder.isLivenessExemptFrame(null), "无名帧按业务算（fail-safe 侧）");
    }

    @Test
    void progressOnlyBatchDoesNotFeedBusinessLiveness() {
        AguiStreamContext ctx = new AguiStreamContext("t-lv", "r-lv", AguiAdapterConfig.builder().build());
        recorder.onEvents(ctx, List.of(new AguiEvent.Custom("t-lv", "r-lv",
            AssistantToolProgressConverter.FRAME_NAME, java.util.Map.of("text", "执行中·已用时 2 秒"))));

        // 两张活性表均为包级字段（为同包单测留的直断口），不走反射
        assertFalse(recorder.lastBusinessEventAt.containsKey("r-lv"),
            "纯进度帧批不得刷新业务活性时刻（刷新=挂死收割被击穿）");
        assertTrue(recorder.lastEventAt.containsKey("r-lv"),
            "连接级 lastEventAt 照常刷新（看门狗口径不变）");
    }

    @Test
    void aLongExecuteIsNotReapedByTheTenMinuteHeartbeatGuard() {
        // 2026-12-09 多审 P1-3：4 小时脚本期间只有心跳，旧的 10 分钟纯心跳收割会把合法任务标成挂死
        AguiStreamContext ctx = new AguiStreamContext("t-long", "r-long", AguiAdapterConfig.builder().build());
        recorder.onEvents(ctx, List.of(new AguiEvent.ToolCallStart(
            "t-long", "r-long", "call-exec", AssistantRunRecorder.LONG_RUNNING_TOOL, null, null)));
        Long started = recorder.longCallsInFlight.get("t-long").get("call-exec");
        long elevenMinutesLater = started + 11 * 60_000L;

        assertFalse(recorder.heartbeatStalled("r-long", started, elevenMinutesLater),
            "execute 在飞：4 小时任务不能在第 11 分钟被标成挂死");
        assertTrue(recorder.heartbeatStalled("r-long", started,
                started + AssistantRunRecorder.LONG_TOOL_MAX_MS + 1),
            "execute 超过「命令上限＋余量」仍在飞：按挂死收割（工具不是免死金牌）");

        // 工具返回后回到 10 分钟口径
        recorder.onEvents(ctx, List.of(new AguiEvent.ToolCallResult(
            "t-long", "r-long", "call-exec", "done", "assistant", "m1")));
        assertTrue(recorder.heartbeatStalled("r-long", started, elevenMinutesLater),
            "工具已返回：纯心跳超 10 分钟照旧按挂死收割");
    }

    @Test
    void onlyTheLongRunningToolGetsTheRelaxedGuard() {
        // 别的工具在飞不给长跑豁免：挂死检测口径不能被普遍放宽
        AguiStreamContext ctx = new AguiStreamContext("t-web", "r-web", AguiAdapterConfig.builder().build());
        recorder.onEvents(ctx, List.of(new AguiEvent.ToolCallStart(
            "t-web", "r-web", "call-search", "web_search", null, null)));
        long started = System.currentTimeMillis();
        assertFalse(recorder.longCallsInFlight.containsKey("t-web"),
            "只有 execute 进长跑在飞表");
        assertTrue(recorder.heartbeatStalled("r-web", started, started + 11 * 60_000L),
            "普通工具 10 分钟零业务事件照旧按挂死处理");
    }
}

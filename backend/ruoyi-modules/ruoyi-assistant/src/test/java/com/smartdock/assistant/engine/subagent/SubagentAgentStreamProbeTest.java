package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.support.SubagentRunStatus;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.Event;
import io.agentscope.core.agent.EventType;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.agent.StreamOptions;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.Model;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;

@Tag("local")
class SubagentAgentStreamProbeTest {

    /**
     * 最小探针：确认 AgentScope 2.1-beta2 的 ReActAgent.stream(List&lt;Msg&gt;, StreamOptions, RuntimeContext)
     * 在无 Harness/无中间件的最小装配下确实产出 AGENT_RESULT 事件，且能直接喂给
     * {@link SubagentEventProjector} 产出 result/done（WP-B 事件投影选型依据）。
     */
    @Test
    void reactAgentMinimalStreamEmitsEventsProjectableToResultAndDone() {
        Model model = Mockito.mock(Model.class);
        Mockito.when(model.getModelName()).thenReturn("stub-model");
        Mockito.when(model.getContextWindowSize()).thenReturn(8192);
        ChatResponse response = ChatResponse.builder()
            .id("resp-1")
            .content(List.of(TextBlock.builder().text("探针最终答案").build()))
            .usage(new ChatUsage(11, 7, 0.0))
            .finishReason("stop")
            .build();
        Mockito.when(model.stream(anyList(), anyList(), any())).thenReturn(reactor.core.publisher.Flux.just(response));

        ReActAgent agent = ReActAgent.builder()
            .name("probe-subagent")
            .sysPrompt("你是最小探针子体。直接给结论。")
            .model(model)
            .toolkit(new Toolkit())
            .stateStore(new InMemoryAgentStateStore())
            .permissionContext(PermissionContextState.builder().build())
            .build();
        try {
            RuntimeContext ctx = RuntimeContext.builder()
                .sessionId("probe-session")
                .threadId("probe-thread")
                .userId("7")
                .turnId("probe-run")
                .runId("probe-run")
                .build();
            List<Event> events = agent.stream(
                List.of(Msg.builderForRole(MsgRole.USER).textContent("请回答").build()),
                StreamOptions.defaults(), ctx)
                .collectList()
                .block(Duration.ofSeconds(10));
            assertNotNull(events, "stream 必须在 10 秒内结束");
            assertTrue(events.stream().anyMatch(e -> e.getType() == EventType.AGENT_RESULT),
                "应产出 AGENT_RESULT 事件；实际类型=" + events.stream().map(Event::getType).toList());

            InMemorySubagentRunStore store = new InMemorySubagentRunStore();
            SubagentRunRow row = store.insertRun(SubagentRunRow.builder()
                .tenantId("t1").userId(7L).parentThreadId("parent").subagentRunId("probe-run")
                .defSlug("explore").defName("探索者").status(SubagentRunStatus.RUNNING)
                .taskText("请回答").latestAction("准备").cancelRequested(false)
                .ownerInstance("inst").lastHeartbeatAt(Instant.now()).startedAt(Instant.now()).seq(0L).build());
            SubagentEventProjector projector = new SubagentEventProjector(row, store, path -> null);
            SubagentDefSnapshot def = new SubagentDefSnapshot(1L, "t1", "explore", "探索者", "#2f5fd0",
                null, null, "d", "all", java.util.Set.of(), "s", true, true, true);
            projector.projectStart(def, "请回答");
            for (Event e : events) {
                projector.onEvent(e);
            }
            projector.finishCompleted(10L, null);
            assertEquals("探针最终答案", store.row("probe-run").resultSummary());
            assertEquals(SubagentRunStatus.COMPLETED, store.row("probe-run").status());
            assertTrue(store.eventsOf("probe-run").stream().anyMatch(e -> "result".equals(e.type())));
            assertTrue(store.eventsOf("probe-run").stream().anyMatch(e -> "done".equals(e.type())));
        } finally {
            try {
                agent.close();
            } catch (Exception ignored) {
                // 关闭探针 agent 失败不影响断言
            }
        }
    }
}

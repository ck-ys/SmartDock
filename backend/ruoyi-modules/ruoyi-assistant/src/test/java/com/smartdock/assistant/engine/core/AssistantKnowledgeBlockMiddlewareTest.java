package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.domain.model.KbBinding;
import com.smartdock.assistant.domain.vo.KbSearchResultVo;
import com.smartdock.assistant.engine.tools.KnowledgeSearchGuard;
import com.smartdock.assistant.engine.tools.KnowledgeSearchTools;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.service.AssistantKbSearchService;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.Event;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.agent.StreamOptions;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.CustomEvent;
import io.agentscope.core.event.RequestStopEvent;
import io.agentscope.core.message.GenerateReason;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.Model;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * WP3 BLOCK 停止机制单测：
 * 1) 中间件 onAgent 重置守卫、onActing 在工具批结束后追加 RequestStopEvent（MIDDLEWARE_STOP_REQUESTED）；
 * 2) 真实 ReActAgent 端到端：knowledge_search 命中 BLOCK 后只调用一次模型，不再产出正常正文答案，
 *    工具结果 JSON 仍带 status=BLOCKED 供前端显示阻断卡。
 */
@Tag("local")
class AssistantKnowledgeBlockMiddlewareTest {

    private static final String THREAD = "thread-kb";
    private static final KbBinding BLOCK_BINDING =
        new KbBinding(123L, List.of("kb-1"), 5, 0.3, KbBinding.POLICY_BLOCK, true);

    @Test
    void onAgent开始新回合时重置守卫_耗尽计数后还能再调() {
        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        assertThat(guard.tryAcquire(THREAD)).isTrue();
        assertThat(guard.tryAcquire(THREAD)).isTrue();
        assertThat(guard.tryAcquire(THREAD)).isFalse();

        AssistantKnowledgeBlockMiddleware mw = new AssistantKnowledgeBlockMiddleware(guard, THREAD);
        List<AgentEvent> out = mw.onAgent(null, null, new AgentInput(List.of()),
                input -> Flux.just(new CustomEvent("marker")))
            .collectList().block(Duration.ofSeconds(2));
        assertThat(out).hasSize(1);
        assertThat(guard.tryAcquire(THREAD)).as("新回合重置后可以重新计数").isTrue();
    }

    @Test
    void onActing_未阻断只透传事件_阻断后追加停止事件并清除标记() {
        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        AssistantKnowledgeBlockMiddleware mw = new AssistantKnowledgeBlockMiddleware(guard, THREAD);

        List<AgentEvent> normal = mw.onActing(null, null, new ActingInput(List.of()),
                input -> Flux.just(new CustomEvent("tool-result")))
            .collectList().block(Duration.ofSeconds(2));
        assertThat(normal).hasSize(1);

        guard.markBlocked(THREAD);
        List<AgentEvent> blocked = mw.onActing(null, null, new ActingInput(List.of()),
                input -> Flux.just(new CustomEvent("tool-result")))
            .collectList().block(Duration.ofSeconds(2));
        assertThat(blocked).hasSize(2);
        assertThat(blocked.get(0)).isInstanceOf(CustomEvent.class);
        assertThat(blocked.get(1)).isInstanceOf(RequestStopEvent.class);
        RequestStopEvent stop = (RequestStopEvent) blocked.get(1);
        assertThat(stop.getReason()).isEqualTo(KnowledgeSearchTools.BLOCKED_MESSAGE);
        assertThat(stop.getGenerateReason()).isEqualTo(GenerateReason.MIDDLEWARE_STOP_REQUESTED);
        assertThat(guard.consumeBlocked(THREAD)).as("停止事件只发一次").isFalse();
    }

    @Test
    void onAgent开始新回合时清除上一回合阻断标记() {
        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        guard.markBlocked(THREAD);
        AssistantKnowledgeBlockMiddleware mw = new AssistantKnowledgeBlockMiddleware(guard, THREAD);

        List<AgentEvent> out = mw.onAgent(null, null, new AgentInput(List.of()),
                input -> Flux.just(new CustomEvent("marker")))
            .collectList().block(Duration.ofSeconds(2));

        assertThat(out).hasSize(1);
        assertThat(guard.isBlocked(THREAD)).isFalse();
        assertThat(guard.consumeBlocked(THREAD)).isFalse();
        List<AgentEvent> acting = mw.onActing(null, null, new ActingInput(List.of()),
                input -> Flux.just(new CustomEvent("tool-result")))
            .collectList().block(Duration.ofSeconds(2));
        assertThat(acting).hasSize(1);
        assertThat(acting.get(0)).isInstanceOf(CustomEvent.class);
    }

    @Test
    void onActing_停止事件只发一次_后续工具批不再追加停止事件() {
        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        guard.markBlocked(THREAD);
        AssistantKnowledgeBlockMiddleware mw = new AssistantKnowledgeBlockMiddleware(guard, THREAD);

        List<AgentEvent> first = mw.onActing(null, null, new ActingInput(List.of()),
                input -> Flux.just(new CustomEvent("batch-1")))
            .collectList().block(Duration.ofSeconds(2));
        assertThat(first).hasSize(2);
        assertThat(first.get(1)).isInstanceOf(RequestStopEvent.class);

        List<AgentEvent> second = mw.onActing(null, null, new ActingInput(List.of()),
                input -> Flux.just(new CustomEvent("batch-2")))
            .collectList().block(Duration.ofSeconds(2));
        assertThat(second).hasSize(1);
        assertThat(second.get(0)).isInstanceOf(CustomEvent.class);
        assertThat(guard.isBlocked(THREAD)).isFalse();
    }

    @Test
    void guard为空时onAgent与onActing都只透传事件不抛错() {
        AssistantKnowledgeBlockMiddleware mw = new AssistantKnowledgeBlockMiddleware(null, THREAD);

        List<AgentEvent> agentEvents = mw.onAgent(null, null, new AgentInput(List.of()),
                input -> Flux.just(new CustomEvent("agent")))
            .collectList().block(Duration.ofSeconds(2));
        List<AgentEvent> actingEvents = mw.onActing(null, null, new ActingInput(List.of()),
                input -> Flux.just(new CustomEvent("acting")))
            .collectList().block(Duration.ofSeconds(2));

        assertThat(agentEvents).hasSize(1);
        assertThat(agentEvents.get(0)).isInstanceOf(CustomEvent.class);
        assertThat(actingEvents).hasSize(1);
        assertThat(actingEvents.get(0)).isInstanceOf(CustomEvent.class);
    }

    @Test
    void 真实ReActAgent_命中BLOCK后停止本轮推理_不再产出正文答案() throws Exception {
        AssistantKbSearchService searchService = mock(AssistantKbSearchService.class);
        when(searchService.search(anyString(), anyLong(), anyLong(), any(), anyString()))
            .thenReturn(new KbSearchResultVo("BLOCKED", "CONNECTION_UNAVAILABLE",
                "知识库连接未配置或已停用", List.of()));

        Model model = mock(Model.class);
        when(model.getModelName()).thenReturn("stub-model");
        when(model.getContextWindowSize()).thenReturn(8192);
        ChatResponse first = ChatResponse.builder()
            .id("resp-1")
            .content(List.of(ToolUseBlock.builder().id("call-1").name("knowledge_search")
                .input(Map.of("query", "员工年假几天")).build()))
            .usage(new ChatUsage(10, 5, 0.0))
            .finishReason("tool_calls")
            .build();
        ChatResponse second = ChatResponse.builder()
            .id("resp-2")
            .content(List.of(TextBlock.builder().text("SHOULD_NOT_APPEAR").build()))
            .usage(new ChatUsage(10, 5, 0.0))
            .finishReason("stop")
            .build();
        when(model.stream(anyList(), anyList(), any()))
            .thenReturn(Flux.just(first), Flux.just(second));

        KnowledgeSearchGuard guard = new KnowledgeSearchGuard();
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new KnowledgeSearchTools(
            new ToolIdentity(1L, "t1", ToolIdentity.LEVEL_MEMBER, null),
            searchService, 1L, BLOCK_BINDING, guard, THREAD));
        PermissionContextState permissions = PermissionContextState.builder()
            .addAllowRule("knowledge_search", new PermissionRule("knowledge_search", "",
                PermissionBehavior.ALLOW, "test"))
            .build();

        ReActAgent agent = ReActAgent.builder()
            .name("kb-block-probe")
            .sysPrompt("你是知识库探针。")
            .model(model)
            .toolkit(toolkit)
            .stateStore(new InMemoryAgentStateStore())
            .permissionContext(permissions)
            .middleware(new AssistantKnowledgeBlockMiddleware(guard, THREAD))
            .build();
        try {
            RuntimeContext ctx = RuntimeContext.builder()
                .sessionId(THREAD)
                .threadId(THREAD)
                .userId("1")
                .turnId("run-kb")
                .runId("run-kb")
                .build();
            List<Event> events = agent.stream(
                    List.of(Msg.builderForRole(MsgRole.USER).textContent("员工年假几天").build()),
                    StreamOptions.defaults(), ctx)
                .collectList()
                .block(Duration.ofSeconds(20));

            assertThat(events).isNotNull();
            String all = events.stream()
                .filter(e -> e.getMessage() != null)
                .map(e -> e.getMessage().getContent())
                .flatMap(List::stream)
                .map(AssistantKnowledgeBlockMiddlewareTest::blockText)
                .reduce("", (a, b) -> a + "\n" + b);
            assertThat(all).as("工具结果 BLOCKED 必须进入事件流（前端据此显示阻断卡）")
                .contains("BLOCKED").contains("知识库不可用，本次未回答，请稍后重试");
            assertThat(all).as("BLOCK 后不得继续推理产出正文答案")
                .doesNotContain("SHOULD_NOT_APPEAR");
            verify(model, times(1)).stream(anyList(), anyList(), any());
            verify(searchService, times(1)).search(anyString(), anyLong(), anyLong(), any(), anyString());
        } finally {
            try {
                agent.close();
            } catch (Exception ignored) {
                // 关闭探针 agent 失败不影响断言
            }
        }
    }

    private static String blockText(ContentBlock block) {
        if (block instanceof TextBlock tb) {
            return tb.getText() == null ? "" : tb.getText();
        }
        if (block instanceof ToolResultBlock tr) {
            return tr.getOutput().stream()
                .map(AssistantKnowledgeBlockMiddlewareTest::blockText)
                .reduce("", (a, b) -> a + b);
        }
        return String.valueOf(block);
    }
}

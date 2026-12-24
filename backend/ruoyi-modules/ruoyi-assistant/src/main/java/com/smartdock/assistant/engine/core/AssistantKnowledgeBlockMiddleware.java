package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.engine.tools.KnowledgeSearchGuard;
import com.smartdock.assistant.engine.tools.KnowledgeSearchTools;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.RequestStopEvent;
import io.agentscope.core.message.GenerateReason;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import reactor.core.publisher.Flux;

import java.util.function.Function;

/**
 * 知识库 BLOCK 停止中间件（WP3）：不依赖提示词「自觉停」。
 *
 * <p>机制（基于 AgentScope 2.1.0-beta2 的 ReActAgent 行为，见 ReActAgent$CallExecution）：
 * {@code onAgent} 每轮开始重置 {@link KnowledgeSearchGuard}；工具命中 BLOCK 时在守卫上打标，
 * 并在本轮工具结果 JSON 里返回 status=BLOCKED（前端来源卡显示阻断提示）。
 * {@code onActing} 在整批工具结果流结束后检查标记，若已阻断则追加
 * {@link RequestStopEvent}（reason={@link GenerateReason#MIDDLEWARE_STOP_REQUESTED}）：
 * ReActAgent 的 actingAtBoundary 捕获后调用 buildStopMsg 生成停止消息，
 * reasoningAtBoundary 对 MIDDLEWARE_STOP_REQUESTED 直接判 LoopDone——本轮不再发起下一轮
 * 模型推理，因此不会产出正常正文答案，也不会继续调用工具。</p>
 *
 * <p><b>边界/限制</b>：本中间件只负责「停止后续推理」；BLOCKED 工具结果本身由工具写入，
 * 前端通过工具结果 JSON 的 status=BLOCKED 识别并显示阻断卡。如果上游模型服务在收到
 * 工具结果后仍被框架以停止消息结束本轮，则不会再生成文本。若未来框架升级改变
 * RequestStopEvent 语义，需同步复核本中间件与 {@code AssistantKnowledgeBlockMiddlewareTest}。</p>
 */
public class AssistantKnowledgeBlockMiddleware implements MiddlewareBase {

    public static final String BLOCKED_MESSAGE = KnowledgeSearchTools.BLOCKED_MESSAGE;

    private final KnowledgeSearchGuard guard;
    private final String threadId;

    public AssistantKnowledgeBlockMiddleware(KnowledgeSearchGuard guard, String threadId) {
        this.guard = guard;
        this.threadId = threadId;
    }

    @Override
    public int order() {
        return 1;
    }

    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
                                    Function<AgentInput, Flux<AgentEvent>> next) {
        // 每次 agent 运行（一条用户消息回合）开始时重置次数与阻断状态
        return next.apply(input).doOnSubscribe(s -> {
            if (guard != null) {
                guard.beginTurn(threadId);
            }
        });
    }

    @Override
    public Flux<AgentEvent> onActing(Agent agent, RuntimeContext ctx, ActingInput input,
                                     Function<ActingInput, Flux<AgentEvent>> next) {
        Flux<AgentEvent> source = next.apply(input);
        if (guard == null) {
            return source;
        }
        return source.concatWith(Flux.defer(() -> {
            if (guard.consumeBlocked(threadId)) {
                return Flux.just((AgentEvent) new RequestStopEvent(BLOCKED_MESSAGE,
                    GenerateReason.MIDDLEWARE_STOP_REQUESTED));
            }
            return Flux.empty();
        }));
    }
}

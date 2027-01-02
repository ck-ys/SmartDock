package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.domain.model.KbBinding;
import com.smartdock.assistant.domain.model.KbCallLog;
import com.smartdock.assistant.domain.vo.KbReferenceVo;
import com.smartdock.assistant.domain.vo.KbSearchResultVo;
import com.smartdock.assistant.engine.tools.KnowledgeSearchGuard;
import com.smartdock.assistant.engine.tools.KnowledgeSearchTools;
import com.smartdock.assistant.service.AssistantKbSearchService;
import com.smartdock.assistant.support.ExpertSnapshot;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.RequestStopEvent;
import io.agentscope.core.message.GenerateReason;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ReasoningInput;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * 审慎专家系统先查中间件（Q1）：仅在专家快照 kbEnforced=true 且知识库绑定生效时，
 * 每回合首次 onReasoning 前调用一次知识库检索，把脱敏参考资料以 SYSTEM 消息注入本轮推理。
 */
@Slf4j
public class AssistantKnowledgePreSearchMiddleware implements MiddlewareBase {

    private static final String STATUS_OK = "OK";
    private static final String STATUS_EMPTY = "EMPTY";
    private static final String STATUS_DEGRADED = "DEGRADED";
    private static final String STATUS_BLOCKED = "BLOCKED";

    private final AssistantKbSearchService searchService;
    private final Long expertId;
    private final Long userId;
    private final ExpertSnapshot expertSnapshot;
    private final KbBinding binding;
    private final KnowledgeSearchGuard guard;
    private final String threadId;
    private final String tenantId;
    private final AssistantKnowledgePreSearchSignal signal;
    /** 是否参与本会话（只读运行/专家团汇总不挂：不先查、不注入、也不清理别人信号） */
    private final boolean attached;

    /** 本回合先查结果（同轮后续推理循环复用注入文本，不重复检索） */
    private volatile TurnOutcome turnOutcome;

    public AssistantKnowledgePreSearchMiddleware(AssistantKbSearchService searchService,
                                                 Long expertId, Long userId,
                                                 ExpertSnapshot expertSnapshot,
                                                 KnowledgeSearchGuard guard,
                                                 String threadId, String tenantId,
                                                 AssistantKnowledgePreSearchSignal signal) {
        this(searchService, expertId, userId, expertSnapshot, guard, threadId, tenantId, signal, true);
    }

    public AssistantKnowledgePreSearchMiddleware(AssistantKbSearchService searchService,
                                                 Long expertId, Long userId,
                                                 ExpertSnapshot expertSnapshot,
                                                 KnowledgeSearchGuard guard,
                                                 String threadId, String tenantId,
                                                 AssistantKnowledgePreSearchSignal signal,
                                                 boolean attached) {
        this.searchService = searchService;
        this.expertId = expertId;
        this.userId = userId;
        this.expertSnapshot = expertSnapshot;
        this.binding = expertSnapshot == null ? null : expertSnapshot.kbBinding();
        this.guard = guard;
        this.threadId = threadId;
        this.tenantId = tenantId;
        this.signal = signal;
        this.attached = attached;
    }

    @Override
    public int order() {
        return 1;
    }

    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
                                    Function<AgentInput, Flux<AgentEvent>> next) {
        if (!attached) {
            return next.apply(input);
        }
        if (!enabled()) {
            return next.apply(input).doOnSubscribe(s -> clearSignal());
        }
        return next.apply(input).doOnSubscribe(s -> {
            if (guard != null) {
                guard.beginTurn(threadId);
            }
            turnOutcome = null;
            clearSignal();
        });
    }

    @Override
    public Flux<AgentEvent> onReasoning(Agent agent, RuntimeContext ctx, ReasoningInput input,
                                        Function<ReasoningInput, Flux<AgentEvent>> next) {
        if (!enabled() || input == null) {
            return next.apply(input);
        }
        if (guard == null) {
            return next.apply(input);
        }
        if (!guard.tryBeginPreSearch(threadId)) {
            TurnOutcome cached = turnOutcome;
            if (cached == null) {
                return next.apply(input);
            }
            if (STATUS_BLOCKED.equals(cached.status())) {
                return Flux.just(stopEvent());
            }
            if (cached.prompt() == null) {
                return next.apply(input);
            }
            return next.apply(withPrompt(input, cached.prompt()));
        }
        String query = KnowledgePreSearchQuery.compose(input.messages());
        if (query.isEmpty()) {
            return next.apply(input);
        }
        String logQuery = KnowledgePreSearchQuery.currentQuestion(input.messages());
        if (guard.isBlocked(threadId) || !guard.tryAcquire(threadId)) {
            return next.apply(input);
        }

        KbSearchResultVo result;
        try {
            result = searchService == null ? null
                : searchService.search(tenantId, userId, expertId, binding, query,
                    KbCallLog.TRIGGER_SYSTEM, logQuery.isEmpty() ? query : logQuery);
        } catch (RuntimeException e) {
            // 不记录异常消息，避免把地址或令牌带进日志与提示词
            log.warn("审慎专家系统先查失败 threadId={} type={}", threadId,
                e.getClass().getSimpleName());
            result = null;
        }

        boolean blockPolicy = KbBinding.POLICY_BLOCK.equals(binding.failurePolicy());
        List<KbReferenceVo> sanitized = result == null
            ? List.of() : KnowledgePreSearchPrompt.sanitizeReferences(result.references());
        String status;
        List<KbReferenceVo> references;
        String rawStatus = result == null || result.status() == null
            ? "" : result.status().trim().toUpperCase(Locale.ROOT);
        if (result == null) {
            status = blockPolicy ? STATUS_BLOCKED : STATUS_DEGRADED;
            references = List.of();
        } else if (STATUS_OK.equals(rawStatus)) {
            if (sanitized.isEmpty()) {
                status = STATUS_EMPTY;
                references = List.of();
            } else {
                status = STATUS_OK;
                references = sanitized;
            }
        } else if (STATUS_EMPTY.equals(rawStatus)) {
            status = STATUS_EMPTY;
            references = List.of();
        } else if (STATUS_BLOCKED.equals(rawStatus)) {
            status = STATUS_BLOCKED;
            references = List.of();
        } else {
            status = blockPolicy ? STATUS_BLOCKED : STATUS_DEGRADED;
            references = List.of();
        }
        String prompt = KnowledgePreSearchPrompt.forStatus(status, references);
        turnOutcome = new TurnOutcome(status, references, prompt);
        submitSignal(status, references, query);

        if (STATUS_BLOCKED.equals(status)) {
            guard.markBlocked(threadId);
            return Flux.just(stopEvent());
        }
        if (prompt == null) {
            return next.apply(input);
        }
        return next.apply(withPrompt(input, prompt));
    }

    private boolean enabled() {
        return attached && expertSnapshot != null && expertSnapshot.kbEnforced()
            && binding != null && binding.effective();
    }

    private void clearSignal() {
        if (signal == null) {
            return;
        }
        try {
            signal.clear(tenantId, userId, threadId);
        } catch (RuntimeException e) {
            log.warn("审慎专家系统先查信号清理失败 threadId={} type={}", threadId,
                e.getClass().getSimpleName());
        }
    }

    private void submitSignal(String status, List<KbReferenceVo> references, String query) {
        if (signal == null) {
            return;
        }
        try {
            signal.submit(tenantId, userId, threadId, new AssistantKnowledgePreSearchSignal.Payload(
                status, references, query));
        } catch (RuntimeException e) {
            log.warn("审慎专家系统先查信号提交失败 threadId={} type={}", threadId,
                e.getClass().getSimpleName());
        }
    }

    private static RequestStopEvent stopEvent() {
        return new RequestStopEvent(KnowledgeSearchTools.BLOCKED_MESSAGE,
            GenerateReason.MIDDLEWARE_STOP_REQUESTED);
    }

    private static ReasoningInput withPrompt(ReasoningInput input, String prompt) {
        List<Msg> messages = input.messages() == null || input.messages().isEmpty()
            ? new ArrayList<>() : new ArrayList<>(input.messages());
        messages.add(Msg.builderForRole(MsgRole.SYSTEM).textContent(prompt).build());
        return new ReasoningInput(messages, input.tools(), input.options());
    }

    private record TurnOutcome(String status, List<KbReferenceVo> references, String prompt) {
    }
}

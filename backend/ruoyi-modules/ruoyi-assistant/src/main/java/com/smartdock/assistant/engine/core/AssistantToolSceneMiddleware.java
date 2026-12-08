package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.engine.core.ToolScenePolicy.SceneFacts;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.harness.agent.middleware.HarnessRuntimeMiddleware;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 工具面按场景裁剪的中间件（运行环境与文档工具链板 R4-1，2026-12-08）。
 *
 * <p>每一轮推理前按「场景事实」算一遍这轮不给哪些工具，把无关工具从给模型的
 * schema 清单里摘掉——纯聊天不带文件三件套与执行器，省上下文、也免得模型
 * 幻觉调用注定失败的工具。判定本体在 {@link ToolScenePolicy}（纯函数），本类只负责：</p>
 * <ul>
 *   <li><b>每轮重算</b>：场景事实由构造注入的 {@code Supplier} 现取——附件、会话文件、
 *       运行环境探活、联网开关都是会话里随时变的东西，建 agent 时算一次就是错的；</li>
 *   <li><b>scriptIntent 本轮现判</b>：从 {@code input.messages()} 里取用户本轮的话过词表，
 *       「上一轮调过 execute」也从消息里最近一段工具调用读出来（不碰 onActing，
 *       不改任何 ActingInput）；</li>
 *   <li><b>不许为空</b>：过滤后一份工具都不剩时退回原清单并 warn——模型一轮没有任何
 *       工具只会胡说，宁多勿空；</li>
 *   <li><b>链位</b>：紧跟 {@code AssistantPlanGateMiddleware} 之后装（PlanGate 先、本中间件后），
 *       {@code order()} 同值；只在 {@code onReasoning} 动手，{@code onActing} 不碰，
 *       不重建 agent、不写 state、不发任何帧。</li>
 * </ul>
 */
@Slf4j
public class AssistantToolSceneMiddleware implements HarnessRuntimeMiddleware {

    /** 场景事实来源（AssistantAgentFactory 从各 holder / 会话文件夹现读，每轮重算） */
    private final Supplier<SceneFacts> factsSupplier;
    private final String threadId;

    public AssistantToolSceneMiddleware(Supplier<SceneFacts> factsSupplier, String threadId) {
        this.factsSupplier = factsSupplier;
        this.threadId = threadId;
    }

    /** 链位=1（与 AssistantPlanGateMiddleware 同值；PlanGate 先摘写类，本中间件后摘无关类） */
    @Override
    public int order() {
        return 1;
    }

    @Override
    public Flux<AgentEvent> onReasoning(Agent agent, RuntimeContext ctx, ReasoningInput input,
                                        Function<ReasoningInput, Flux<AgentEvent>> next) {
        if (input.tools() == null || input.tools().isEmpty()) {
            return next.apply(input);
        }
        SceneFacts base;
        try {
            base = factsSupplier.get();
        } catch (Exception e) {
            // 场景事实读不到（盘抖 / 查询失败）不许拖垮推理：原样放行，宁多勿少
            log.warn("[tool-scene] 场景事实读不到，本轮按原清单放行 thread={}: {}", threadId, e.toString());
            return next.apply(input);
        }
        boolean scriptIntent = ToolScenePolicy.scriptIntentOf(
            latestUserText(input.messages()), executedExecuteLastRound(input.messages()));
        SceneFacts round = new SceneFacts(base.hasAttachments(), base.workspaceFileCount(),
            base.runtimeReady(), base.webSearchOn(), base.memoryOn(), base.skillCatalogOn(),
            scriptIntent, base.sessionHasPyFile());
        Set<String> hidden = ToolScenePolicy.decide(round).hidden();
        List<ToolSchema> kept = new ArrayList<>(input.tools().size());
        for (ToolSchema schema : input.tools()) {
            if (schema != null && !hidden.contains(schema.getName())) {
                kept.add(schema);
            }
        }
        if (kept.size() == input.tools().size()) {
            return next.apply(input);
        }
        if (kept.isEmpty()) {
            // 过滤后不许为空：退回原清单（模型一轮没有任何工具只会胡说），warn 留痕
            log.warn("[tool-scene] 场景 {} 过滤后工具清单为空，退回原 {} 项 thread={}",
                ToolScenePolicy.decide(round).key(), input.tools().size(), threadId);
            return next.apply(input);
        }
        return next.apply(new ReasoningInput(input.messages(), kept, input.options()));
    }

    /** 用户本轮的话（最后一条 USER 消息的文本；没有就 null） */
    static String latestUserText(List<Msg> messages) {
        if (messages == null) {
            return null;
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            Msg m = messages.get(i);
            if (m != null && m.getRole() == MsgRole.USER) {
                String text = m.getTextContent();
                return text == null ? "" : text;
            }
        }
        return null;
    }

    /**
     * 「上一轮调过 execute」：从末尾往前找最近一段模型工具调用（TOOL 消息与不带调用的
     * ASSISTANT 消息都越过，直到最近一条带工具调用的 ASSISTANT 消息），那一段里有没有
     * execute。只认最近一段——再早的轮次不算；整段会话都没调过 → false。
     */
    static boolean executedExecuteLastRound(List<Msg> messages) {
        if (messages == null) {
            return false;
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            Msg m = messages.get(i);
            if (m == null) {
                continue;
            }
            if (m.getRole() == MsgRole.ASSISTANT && hasToolCall(m)) {
                for (ContentBlock block : m.getContent()) {
                    if (block instanceof ToolUseBlock use && "execute".equals(use.getName())) {
                        return true;
                    }
                }
                return false;
            }
        }
        return false;
    }

    private static boolean hasToolCall(Msg m) {
        return m.getContent() != null && m.getContent().stream().anyMatch(b -> b instanceof ToolUseBlock);
    }
}

package com.smartdock.assistant.engine.core;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.tool.ToolResultMessageBuilder;
import io.agentscope.harness.agent.middleware.HarnessRuntimeMiddleware;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 动手之前的闸：把 {@link AssistantToolGuard} 的判定接到工具调用链上（写文件总板 v1.2 Q8-1 / Q14-1，2026-12-06）。
 *
 * <p>拦在<b>确认卡之前</b>：没读过就要改的文件、不在名单里或危险的命令，压根不出卡——直接给模型回一句
 * 「已拒绝：…下一步做什么」，模型照话去读 / 去换命令，用户那边工具步骤标「已拒绝」。
 * 官方权限规则拒了只会给模型一句写死的英文，带不了原因，所以不走它。</p>
 *
 * <p>做法与 {@link AssistantPlanGateMiddleware} 同款：拒绝结果写进上下文（模型下一轮看得到），
 * 投递 {@link AssistantPlanSignal#submitDenied} 由 enricher 转 CUSTOM {@code tool_denied} 帧
 * （中间件自产的工具结果事件框架不发布），再从本批调用里把被拒的摘掉；全被拒就不再往下走。
 * 另外在动作账本记一笔（FAILED，摘录就是拒绝原因）——被拒的调用没进工具，工具自己那笔记不上。</p>
 */
public class AssistantToolGuardMiddleware implements HarnessRuntimeMiddleware {

    /** 合成拒绝文案的前缀：给模型看（它会转述人话），也给前端工具卡展示 */
    public static final String DENY_PREFIX = "已拒绝：";

    private final AssistantToolGuard guard;
    private final AssistantPlanSignal planSignal;
    private final AssistantActionLedgerHook actionLedger;
    private final String threadId;

    /**
     * @param actionLedger 动作账本（可空——单测不落账本）
     */
    public AssistantToolGuardMiddleware(AssistantToolGuard guard, AssistantPlanSignal planSignal,
                                        AssistantActionLedgerHook actionLedger, String threadId) {
        this.guard = guard;
        this.planSignal = planSignal;
        this.actionLedger = actionLedger;
        this.threadId = threadId;
    }

    /** 链位=2：在计划闸（1）里面、权限闸 / 确认卡之前 */
    @Override
    public int order() {
        return 2;
    }

    @Override
    public Flux<AgentEvent> onActing(Agent agent, RuntimeContext ctx, ActingInput input,
                                     Function<ActingInput, Flux<AgentEvent>> next) {
        List<ToolUseBlock> calls = input.toolCalls();
        if (calls == null || calls.isEmpty()) {
            return next.apply(input);
        }
        List<ToolUseBlock> allowed = new ArrayList<>();
        Map<String, String> reasons = new LinkedHashMap<>();
        for (ToolUseBlock call : calls) {
            String reason = call == null ? null : guard.denyReason(threadId, call.getName(), call.getInput());
            if (reason == null) {
                allowed.add(call);
            } else {
                reasons.put(call.getId(), reason);
            }
        }
        if (reasons.isEmpty()) {
            return next.apply(input);
        }
        AgentState state = RuntimeContext.resolveAgentState(ctx, agent);
        String agentName = agent.getName();
        for (ToolUseBlock call : calls) {
            String reason = reasons.get(call.getId());
            if (reason == null) {
                continue;
            }
            String text = DENY_PREFIX + reason;
            ToolResultBlock result = ToolResultBlock.text(text)
                .withIdAndName(call.getId(), call.getName())
                .withState(ToolResultState.DENIED);
            state.contextMutable().add(ToolResultMessageBuilder.buildToolResultMsg(result, call, agentName));
            Map<String, Object> notice = new LinkedHashMap<>();
            notice.put("toolCallId", call.getId());
            notice.put("toolName", call.getName());
            notice.put("message", text);
            if (planSignal != null) {
                planSignal.submitDenied(threadId, notice);
            }
            if (actionLedger != null) {
                Long row = actionLedger.open(call.getName(), argsPreview(call));
                actionLedger.finish(row, false, text, null);
            }
        }
        // 不合成事件（框架不发布中间件事件）；DENIED 已入上下文，下一轮自然收敛
        return allowed.isEmpty() ? Flux.empty() : next.apply(new ActingInput(allowed));
    }

    /** 账本里的入参快照：只留路径 / 命令这类短字段的开头，不把整份文件内容塞进审计表 */
    private static String argsPreview(ToolUseBlock call) {
        Map<String, Object> in = call.getInput();
        if (in == null) {
            return "{}";
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : in.entrySet()) {
            if (e.getValue() instanceof String s) {
                out.put(e.getKey(), s.length() > 200 ? s.substring(0, 200) : s);
            } else if (e.getValue() instanceof Number || e.getValue() instanceof Boolean) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out.toString();
    }
}

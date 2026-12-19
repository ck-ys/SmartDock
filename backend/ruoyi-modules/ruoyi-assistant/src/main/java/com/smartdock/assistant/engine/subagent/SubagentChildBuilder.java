package com.smartdock.assistant.engine.subagent;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.Event;
import io.agentscope.core.agent.RuntimeContext;
import reactor.core.publisher.Flux;

import java.util.Set;

/**
 * 子体构建/流式执行抽象（生产实现 {@link SubagentChildFactory}；单测可用假实现验运行器队列/超时/取消）。
 */
public interface SubagentChildBuilder {

    /**
     * @param agent       子体 ReActAgent（测试假实现可给 null，但必须覆写 {@link #stream}）
     * @param usage       本次运行的用量旁路累加器
     * @param toolNames   实际挂进子体 Toolkit 的工具名（含子体专用 todo_write）
     * @param modelNote   指定模型不可用回退父模型时的说明（空串=未回退）
     * @param childKey    子体会话键（parentThreadId#sub:runId）
     * @param todoTarget  子体 todo 写入的投影器（测试可 null）
     */
    record BuiltChild(ReActAgent agent, SubagentUsageCollector usage, Set<String> toolNames,
                      String modelNote, String childKey, SubagentEventProjector todoTarget) {
    }

    /** 组装子体（模型链、工具交集、权限全 ALLOW、独立 in-memory state、sysPrompt） */
    BuiltChild create(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String runId,
                      SubagentEventProjector projector);

    /** 以子体 ReActAgent 流式执行任务；返回 AgentScope 2.1 的 agent Event 流（REASONING/TOOL_RESULT/AGENT_RESULT...） */
    Flux<Event> stream(BuiltChild child, String task, RuntimeContext ctx);
}

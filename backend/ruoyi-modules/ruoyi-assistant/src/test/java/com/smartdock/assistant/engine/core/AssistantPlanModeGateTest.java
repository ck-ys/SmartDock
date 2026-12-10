package com.smartdock.assistant.engine.core;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Q3-1（2026-12-10）：计划模式的闸——用户选了「计划」，没交计划、没确认之前，
 * 写类工具从给模型的清单里摘掉（只读照常）；用户确认过的那一轮续跑不再摘。
 */
@Tag("local")
class AssistantPlanModeGateTest {

    private static final String TH = "th-plan-mode";
    private static final Set<String> READ_ONLY = Set.of("read_file", "list_files");

    @AfterEach
    void reset() {
        AssistantAutonomyHolder.set(TH, null);
    }

    private static List<ToolSchema> schemas() {
        return List.of(
            ToolSchema.builder().name("write_file").description("写").build(),
            ToolSchema.builder().name("read_file").description("读").build(),
            ToolSchema.builder().name("list_files").description("列").build()
        );
    }

    private static ReasoningInput pass(AssistantPlanGateMiddleware mw, ReasoningInput in,
                                       AtomicReference<ReasoningInput> captured) {
        mw.onReasoning(null, RuntimeContext.builder().sessionId(TH).build(), in, received -> {
            captured.set(received);
            return Flux.empty();
        }).blockLast();
        return captured.get();
    }

    @Test
    void planModeStripsWriteToolsBeforeThePlanIsConfirmed() {
        AssistantAutonomyHolder.set(TH, "plan");
        AssistantPlanGateMiddleware mw = new AssistantPlanGateMiddleware(new AssistantPlanSignal(),
            READ_ONLY::contains, TH);
        ReasoningInput in = new ReasoningInput(
            List.of(Msg.builder().role(MsgRole.USER).textContent("把这张表按万元重算一下").build()), schemas(), null);
        AtomicReference<ReasoningInput> captured = new AtomicReference<>();

        ReasoningInput out = pass(mw, in, captured);

        assertNotNull(out);
        assertTrue(out.tools().size() < in.tools().size(), "计划模式没确认前要从清单里摘掉写类工具");
        assertFalse(out.tools().stream().anyMatch(s -> "write_file".equals(s.getName())), "写文件不出现");
        assertTrue(out.tools().stream().anyMatch(s -> "read_file".equals(s.getName())), "只读照常");
        assertTrue(out.tools().stream().anyMatch(s -> "list_files".equals(s.getName())), "列目录照常");
    }

    @Test
    void theConfirmedRoundIsNotGated() {
        AssistantAutonomyHolder.set(TH, "plan");
        AssistantAutonomyHolder.markPlanConfirmed(TH);
        AssistantPlanGateMiddleware mw = new AssistantPlanGateMiddleware(new AssistantPlanSignal(),
            READ_ONLY::contains, TH);
        ReasoningInput in = new ReasoningInput(
            List.of(Msg.builder().role(MsgRole.USER).textContent("（确认执行）把这张表按万元重算一下").build()),
            schemas(), null);
        AtomicReference<ReasoningInput> captured = new AtomicReference<>();

        ReasoningInput out = pass(mw, in, captured);

        assertSame(in, out, "确认后的那一轮不再重建清单（写操作放行）");
    }

    @Test
    void otherModesAreNotGatedByThePlanSwitch() {
        AssistantAutonomyHolder.set(TH, "ask");
        AssistantPlanGateMiddleware mw = new AssistantPlanGateMiddleware(new AssistantPlanSignal(),
            READ_ONLY::contains, TH);
        ReasoningInput in = new ReasoningInput(
            List.of(Msg.builder().role(MsgRole.USER).textContent("帮我改一下").build()), schemas(), null);
        AtomicReference<ReasoningInput> captured = new AtomicReference<>();

        assertSame(in, pass(mw, in, captured), "先问档由确认卡拦，不在清单层摘工具");
    }
}

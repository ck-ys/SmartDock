package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.engine.core.ToolScenePolicy.SceneFacts;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 场景裁剪中间件（运行环境与文档工具链板 R4-1，2026-12-08）：
 * <ul>
 *   <li>input.tools() 为 null / 空表：原样放行（与 {@code AssistantPlanGateMiddleware} 的短路同款）；</li>
 *   <li>纯聊天档：交出去的 schema 里没有 execute（也没有其余该摘的九件）；</li>
 *   <li>过滤后为空：退回原清单（模型一轮没有任何工具是不允许的），并 warn 留痕；</li>
 *   <li>场景事实每轮重算（Supplier 每次进 onReasoning 都要被调）；</li>
 *   <li>「上一轮调过 execute」：从 messages 里最近的工具调用段读出来，本轮 execute 不摘。</li>
 * </ul>
 */
@Tag("local")
class AssistantToolSceneMiddlewareTest {

    /** 16 项全量 schema（与 ToolRegistry.allToolNames() 同序同集） */
    private static List<ToolSchema> allSchemas() {
        return ToolRegistry.allToolNames().stream()
            .map(n -> ToolSchema.builder().name(n).description(n).build())
            .toList();
    }

    /** 纯聊天事实：无附件、无会话文件、运行环境未开、租户三开关全开 */
    private static SceneFacts chatFacts() {
        return new SceneFacts(false, 0, false, true, true, true, false, false);
    }

    private static ReasoningInput input(List<Msg> messages, List<ToolSchema> tools) {
        return new ReasoningInput(messages, tools, null);
    }

    /** 捕获 next 收到的 input；返回已完成的 Flux */
    private static ReasoningInput passThrough(AssistantToolSceneMiddleware mw, ReasoningInput in,
                                              AtomicReference<ReasoningInput> captured) {
        Function<ReasoningInput, Flux<io.agentscope.core.event.AgentEvent>> next = received -> {
            captured.set(received);
            return Flux.empty();
        };
        mw.onReasoning(null, RuntimeContext.builder().sessionId("t-scene").build(), in, next).blockLast();
        return captured.get();
    }

    @Test
    void nullToolsPassThroughUntouched() {
        AssistantToolSceneMiddleware mw = new AssistantToolSceneMiddleware(() -> chatFacts(), "t-null");
        ReasoningInput in = input(List.of(), null);
        AtomicReference<ReasoningInput> captured = new AtomicReference<>();
        assertSame(in, passThrough(mw, in, captured), "tools 为 null：原样放行（同一个对象，不重建）");
    }

    @Test
    void emptyToolsPassThroughUntouched() {
        AssistantToolSceneMiddleware mw = new AssistantToolSceneMiddleware(() -> chatFacts(), "t-empty");
        ReasoningInput in = input(List.of(), List.of());
        AtomicReference<ReasoningInput> captured = new AtomicReference<>();
        assertSame(in, passThrough(mw, in, captured), "tools 为空表：原样放行");
    }

    @Test
    void chatSceneStripsExecuteFromHandedList() {
        AssistantToolSceneMiddleware mw = new AssistantToolSceneMiddleware(() -> chatFacts(), "t-chat");
        Msg user = Msg.builder().role(MsgRole.USER).textContent("帮我写一首关于海的短诗").build();
        ReasoningInput in = input(List.of(user), allSchemas());
        AtomicReference<ReasoningInput> captured = new AtomicReference<>();
        ReasoningInput out = passThrough(mw, in, captured);
        assertNotNull(out);
        assertTrue(out.tools().size() < in.tools().size(), "纯聊天档要摘掉一部分工具");
        for (ToolSchema schema : out.tools()) {
            assertFalse(ToolScenePolicy.decide(chatFacts()).hidden().contains(schema.getName()),
                "交出去的 schema 里不该有该摘的工具：" + schema.getName());
        }
        assertTrue(out.tools().stream().noneMatch(s -> "execute".equals(s.getName())),
            "纯聊天里 execute 不出现（硬断言）");
    }

    @Test
    void keywordInUserTextGivesExecuteBack() {
        SceneFacts files = new SceneFacts(true, 1, true, true, true, true, false, false);
        AssistantToolSceneMiddleware mw = new AssistantToolSceneMiddleware(() -> files, "t-kw");
        Msg user = Msg.builder().role(MsgRole.USER).textContent("把这份表跑一下汇总").build();
        AtomicReference<ReasoningInput> captured = new AtomicReference<>();
        ReasoningInput out = passThrough(mw, input(List.of(user), allSchemas()), captured);
        assertNotNull(out);
        assertTrue(out.tools().stream().anyMatch(s -> "execute".equals(s.getName())),
            "用户说了「跑一下」：execute 不摘（漏判的代价是模型说没能力，宁可多给）");
    }

    @Test
    void executeCalledLastRoundCountsAsScriptIntent() {
        SceneFacts files = new SceneFacts(true, 1, true, true, true, true, false, false);
        AssistantToolSceneMiddleware mw = new AssistantToolSceneMiddleware(() -> files, "t-last");
        // 上一轮：assistant 调了 execute、tool 回了结果；本轮用户只说「继续」
        Msg user1 = Msg.builder().role(MsgRole.USER).textContent("跑一下清洗脚本").build();
        Msg call = Msg.builder().role(MsgRole.ASSISTANT)
            .content(ToolUseBlock.builder().id("c1").name("execute").input(java.util.Map.of("command", "python x.py")).build())
            .build();
        Msg toolResult = Msg.builder().role(MsgRole.TOOL).textContent("ok").build();
        Msg user2 = Msg.builder().role(MsgRole.USER).textContent("继续").build();
        ReasoningInput in = input(List.of(user1, call, toolResult, user2), allSchemas());
        AtomicReference<ReasoningInput> captured = new AtomicReference<>();
        ReasoningInput out = passThrough(mw, in, captured);
        assertNotNull(out);
        assertTrue(out.tools().stream().anyMatch(s -> "execute".equals(s.getName())),
            "上一轮调过 execute：本轮 execute 不摘");
    }

    @Test
    void emptyAfterFilterFallsBackToOriginalList() {
        // 手头没文件（chat 档）但清单里只有 execute：全被摘掉就空了——必须退回原清单
        AssistantToolSceneMiddleware mw = new AssistantToolSceneMiddleware(() -> chatFacts(), "t-fallback");
        Msg user = Msg.builder().role(MsgRole.USER).textContent("随便聊聊").build();
        ReasoningInput in = input(List.of(user),
            List.of(ToolSchema.builder().name("execute").description("execute").build()));
        AtomicReference<ReasoningInput> captured = new AtomicReference<>();
        ReasoningInput out = passThrough(mw, in, captured);
        assertNotNull(out);
        assertEquals(1, out.tools().size(), "过滤后为空：退回原清单（模型不能一轮没有任何工具）");
        assertEquals("execute", out.tools().get(0).getName());
    }

    @Test
    void factsAreRecomputedEveryReasoningRound() {
        AtomicInteger calls = new AtomicInteger();
        AssistantToolSceneMiddleware mw = new AssistantToolSceneMiddleware(() -> {
            calls.incrementAndGet();
            return chatFacts();
        }, "t-recompute");
        AtomicReference<ReasoningInput> captured = new AtomicReference<>();
        Msg user = Msg.builder().role(MsgRole.USER).textContent("你好").build();
        passThrough(mw, input(List.of(user), allSchemas()), captured);
        passThrough(mw, input(List.of(user), allSchemas()), captured);
        assertEquals(2, calls.get(), "场景事实每轮重算（Supplier 每次进 onReasoning 都被调，不许建一次缓存住）");
    }

    @Test
    void orderMatchesPlanGateAndFactsSupplierFailureIsFailOpen() {
        AssistantToolSceneMiddleware mw = new AssistantToolSceneMiddleware(() -> chatFacts(), "t-order");
        assertEquals(1, mw.order(), "order() 与 AssistantPlanGateMiddleware 同值（链位一致）");
        // Supplier 炸了不许拖垮推理：原样放行
        AssistantToolSceneMiddleware boom = new AssistantToolSceneMiddleware(() -> {
            throw new IllegalStateException("facts unavailable");
        }, "t-boom");
        ReasoningInput in = input(List.of(), allSchemas());
        AtomicReference<ReasoningInput> captured = new AtomicReference<>();
        assertSame(in, passThrough(boom, in, captured), "场景事实读不到：原样放行（fail-open）");
    }
}

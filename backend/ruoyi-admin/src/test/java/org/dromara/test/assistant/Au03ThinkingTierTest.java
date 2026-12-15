package org.dromara.test.assistant;

import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import com.smartdock.assistant.engine.core.AssistantThinkingTierHolder;
import com.smartdock.assistant.engine.core.ThinkingTierModelDecorator;
import com.smartdock.assistant.service.CapabilityService.CapabilityVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AU-03 思考档后端接线单测（纯逻辑，不起 Spring）。
 *
 * <p>链路口径：前端 forwardedProps.thinkTier(fast/balanced/deep) → Holder 会话级暂存 →
 * 装饰器 stream 时按能力目录产出补丁（2026-12-12 起 option-map 表达式任意键：
 * reasoning_effort 走框架原生字段，其余键走 additionalBodyParams）。</p>
 *
 * <p>2026-12-12 拍板后 BALANCED 从"不追加"改为"显式发自己的映射值"，本类原先的
 * balancedTierPassesThroughUntouched 已按新口径改写，改回去必红。</p>
 */
@Tag("p0probe")
class Au03ThinkingTierTest {

    /** 捕获装饰后 options 的桩模型 */
    private static class CapturingModel implements Model {
        final AtomicReference<GenerateOptions> captured = new AtomicReference<>();

        @Override
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            captured.set(options);
            return Flux.empty();
        }

        @Override
        public String getModelName() {
            return "stub-model";
        }

        @Override
        public int getContextWindowSize() {
            return 128000;
        }
    }

    @Test
    void holderNormalizeBadValuesFallToBalanced() {
        assertEquals("fast", AssistantThinkingTierHolder.normalize("FAST"));
        assertEquals("deep", AssistantThinkingTierHolder.normalize(" deep "));
        assertEquals("balanced", AssistantThinkingTierHolder.normalize("medium"));
        assertEquals("balanced", AssistantThinkingTierHolder.normalize(null));
        assertEquals("balanced", AssistantThinkingTierHolder.normalize(42));
    }

    /** TIERS 能力行（DS/GLM 同款语义映射，无表达式=C 走自动合成） */
    private static CapabilityVo tiers() {
        CapabilityVo c = new CapabilityVo();
        c.setTierKind("TIERS");
        c.setTierValues(List.of("low", "medium", "high", "max"));
        c.setSemanticMap(Map.of("FAST", "low", "BALANCED", "medium", "DEEP", "high"));
        return c;
    }

    @Test
    void fastTierInjectsLowEffort() {
        CapturingModel stub = new CapturingModel();
        ThinkingTierModelDecorator decorator = new ThinkingTierModelDecorator(stub, "th-au03-fast", tiers());
        AssistantThinkingTierHolder.set("th-au03-fast", "fast");
        decorator.stream(List.of(), List.of(), GenerateOptions.builder().temperature(0.3).build());
        assertEquals("low", stub.captured.get().getReasoningEffort());
        // 档位只动补丁——原 options 其余字段必须原样保留
        assertEquals(0.3, stub.captured.get().getTemperature());
        assertTrue(stub.captured.get().getAdditionalBodyParams() == null
            || stub.captured.get().getAdditionalBodyParams().isEmpty(), "TIERS 补丁只走原生字段");
    }

    @Test
    void deepTierInjectsHighEffort() {
        CapturingModel stub = new CapturingModel();
        // 独立 threadId：Holder 是进程级静态表，别染上其它用例的档位残留
        AssistantThinkingTierHolder.set("th-au03-deep", "deep");
        new ThinkingTierModelDecorator(stub, "th-au03-deep", tiers()).stream(List.of(), List.of(), null);
        assertEquals("high", stub.captured.get().getReasoningEffort());
    }

    /** 会话没切过档 = 默认 balanced；2026-12-12 起 balanced 也显式发自己的映射值 */
    @Test
    void unsetTierIsBalancedAndSendsIt() {
        CapturingModel stub = new CapturingModel();
        // 这个 threadId 从没 set 过（Holder 是进程级静态表）
        new ThinkingTierModelDecorator(stub, "th-au03-never-set", tiers()).stream(List.of(), List.of(), null);
        assertNotNull(stub.captured.get(), "默认档也会注入（不再整档跳过）");
        assertEquals("medium", stub.captured.get().getReasoningEffort());
    }

    /** 拍板 Q3-1 的行为变更点：BALANCED 显式发自己的映射值（不再什么都不发） */
    @Test
    void balancedTierNowSendsItsMappedValue() {
        CapturingModel stub = new CapturingModel();
        AssistantThinkingTierHolder.set("th-au03-balanced", "balanced");
        GenerateOptions original = GenerateOptions.builder().maxTokens(2048).build();
        new ThinkingTierModelDecorator(stub, "th-au03-balanced", tiers()).stream(List.of(), List.of(), original);
        assertEquals("medium", stub.captured.get().getReasoningEffort(), "balanced 发语义表里的 BALANCED 值");
        assertEquals(2048, stub.captured.get().getMaxTokens(), "档位不破坏原 options 其余字段");
    }

    /** SWITCH 能力行走 additionalBodyParams（框架把它展平进请求体，不是丢掉） */
    @Test
    void switchTierGoesThroughAdditionalBodyParams() {
        CapabilityVo switchVo = new CapabilityVo();
        switchVo.setTierKind("SWITCH");
        switchVo.setTierValues(List.of("adaptive", "disabled"));
        switchVo.setSemanticMap(Map.of("FAST", "disabled", "BALANCED", "adaptive", "DEEP", "adaptive"));

        CapturingModel stub = new CapturingModel();
        AssistantThinkingTierHolder.set("th-au03-switch", "fast");
        new ThinkingTierModelDecorator(stub, "th-au03-switch", switchVo)
            .stream(List.of(), List.of(), null);

        GenerateOptions captured = stub.captured.get();
        assertNotNull(captured);
        assertNull(captured.getReasoningEffort(), "SWITCH 不发 reasoning_effort");
        Map<String, Object> extra = captured.getAdditionalBodyParams() == null
            ? Map.of() : captured.getAdditionalBodyParams();
        assertEquals(Map.of("type", "disabled"), extra.get("thinking"), "thinking.type 要真正放进补丁");
    }

    /** option-map 表达式：一次可写多个键，effort 走原生、thinking 走 additionalBodyParams */
    @Test
    void optionMapExpressionSplitsNativeAndAdditionalKeys() {
        CapabilityVo exprVo = new CapabilityVo();
        exprVo.setTierKind("TIERS");
        exprVo.setTierValues(List.of("disabled", "low", "high", "max"));
        exprVo.setSemanticMap(Map.of("FAST", "low", "BALANCED", "high", "DEEP", "max"));
        exprVo.setOptionMap("reasoningLevel == \"disabled\" ? {\"thinking\": {\"type\": \"disabled\"}}"
            + " : {\"thinking\": {\"type\": \"enabled\"}, \"reasoning_effort\": reasoningLevel}");

        CapturingModel stub = new CapturingModel();
        AssistantThinkingTierHolder.set("th-au03-expr", "deep");
        new ThinkingTierModelDecorator(stub, "th-au03-expr", exprVo).stream(List.of(), List.of(), null);

        GenerateOptions captured = stub.captured.get();
        assertEquals("max", captured.getReasoningEffort());
        Map<String, Object> extra = captured.getAdditionalBodyParams() == null
            ? Map.of() : captured.getAdditionalBodyParams();
        assertEquals(Map.of("type", "enabled"), extra.get("thinking"));
        assertFalse(extra.containsKey("reasoning_effort"),
            "reasoning_effort 只走原生字段，不许在 additionalBodyParams 里重复一份");
    }

    @Test
    void nullThreadIdAlwaysBalanced() {
        CapturingModel stub = new CapturingModel();
        AssistantThinkingTierHolder.set("other-thread", "deep");
        new ThinkingTierModelDecorator(stub, null).stream(List.of(), List.of(), null);
        assertNull(stub.captured.get(), "无 threadId(单测/内部调用路径)不注入");
    }

    @Test
    void tierOverridesExistingEffort() {
        CapturingModel stub = new CapturingModel();
        AssistantThinkingTierHolder.set("th-au03-override", "deep");
        new ThinkingTierModelDecorator(stub, "th-au03-override", tiers()).stream(List.of(), List.of(),
            GenerateOptions.builder().reasoningEffort("low").build());
        assertEquals("high", stub.captured.get().getReasoningEffort(),
            "用户当次切档胜过既有 effort(mergeOptions 首参优先)");
    }
}

package org.dromara.test.assistant;

import com.smartdock.assistant.engine.core.AssistantThinkingTierHolder;
import com.smartdock.assistant.engine.core.SemanticThinkingParams;
import com.smartdock.assistant.service.CapabilityService.CapabilityVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 语义档→请求体补丁单测（批2，2026-10-09；2026-12-12 改为 Map 补丁契约）。
 *
 * <p>两条路径都要测实：①能力行带 option_map 表达式 → 求值出任意键；
 * ②表达式留空 → 按 tier_kind 自动合成（等价旧两通道：TIERS→reasoning_effort、
 * SWITCH→thinking.type、NONE→不发）。收口红线：GLM5.3 任何档都不得产出
 * {@code disabled}（官方传 disabled 直接 400）。</p>
 */
@Tag("dev")
class SemanticThinkingParamsTest {

    private static CapabilityVo vo(String kind, List<String> values, Map<String, String> map) {
        return vo(kind, values, map, null);
    }

    private static CapabilityVo vo(String kind, List<String> values, Map<String, String> map, String optionMap) {
        CapabilityVo v = new CapabilityVo();
        v.setTierKind(kind);
        v.setTierValues(values);
        v.setSemanticMap(map);
        v.setOptionMap(optionMap);
        return v;
    }

    private static Map<String, String> semantic(String fast, String balanced, String deep) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("FAST", fast);
        m.put("BALANCED", balanced);
        m.put("DEEP", deep);
        return m;
    }

    private static final String DEEPSEEK_EXPR =
        "reasoningLevel == \"disabled\" ? {\"thinking\": {\"type\": \"disabled\"}}"
            + " : {\"thinking\": {\"type\": \"enabled\"}, \"reasoning_effort\": reasoningLevel}";
    private static final String QWEN_EXPR = "{\"enable_thinking\": reasoningLevel == \"enabled\"}";
    private static final String STEP_EXPR = "{\"output_config\": {\"effort\": reasoningLevel}}";
    private static final String MINIMAX_EXPR =
        "{\"thinking\": {\"type\": \"adaptive\"}, \"output_config\": {\"effort\": reasoningLevel}}";
    private static final String OPENROUTER_EXPR =
        "reasoningLevel == \"disabled\" ? {\"reasoning\": {\"enabled\": false}}"
            + " : {\"reasoning\": {\"effort\": reasoningLevel}}";

    /** GLM5.3（seed 同值，无表达式）：TIERS low/high/max，FAST→low——结构上无 disabled */
    private static CapabilityVo glm() {
        return vo("TIERS", List.of("low", "high", "max"), semantic("low", "high", "max"));
    }

    /** DeepSeek v4（seed 带表达式）：原生档含 disabled，表达式按档换形状 */
    private static CapabilityVo deepseek() {
        return vo("TIERS", List.of("disabled", "low", "high", "max"),
            semantic("low", "high", "max"), DEEPSEEK_EXPR);
    }

    /** Qwen（seed 带表达式）：只发布尔 enable_thinking */
    private static CapabilityVo qwen() {
        return vo("SWITCH", List.of("enabled", "disabled"),
            semantic("disabled", "enabled", "enabled"), QWEN_EXPR);
    }

    /** Step（seed 带表达式）：effort 嵌在 output_config 下 */
    private static CapabilityVo step() {
        return vo("TIERS", List.of("low", "medium", "high"),
            semantic("low", "medium", "high"), STEP_EXPR);
    }

    /** MiniMax M3（seed 带表达式）：thinking adaptive + output_config.effort 两个键 */
    private static CapabilityVo minimax() {
        return vo("SWITCH", List.of("adaptive", "max", "disabled"),
            semantic("adaptive", "adaptive", "max"), MINIMAX_EXPR);
    }

    /** OpenRouter（seed 带表达式）：reasoning 对象 */
    private static CapabilityVo openrouter() {
        return vo("TIERS", List.of("low", "high", "max"),
            semantic("low", "high", "max"), OPENROUTER_EXPR);
    }

    // ---- 路径 ②：留空 → 自动合成（旧行为必须一比一不变）----

    /** RF①：GLM5.3 留空时按 TIERS 发 reasoning_effort，且永不出 disabled */
    @Test
    void glmNeverEmitsDisabled() {
        assertEquals(Map.of("reasoning_effort", "low"), SemanticThinkingParams.build(glm(), "fast"));
        assertEquals(Map.of("reasoning_effort", "max"), SemanticThinkingParams.build(glm(), "deep"));
        for (String tier : new String[]{"fast", "balanced", "deep"}) {
            Map<String, Object> patch = SemanticThinkingParams.build(glm(), tier);
            assertFalse(patch.containsValue("disabled"), tier);
            assertFalse(patch.containsKey("thinking"), "GLM 没有 SWITCH 语义");
        }
    }

    @Test
    void minimaxWithoutExpressionAutoComposesSwitchChannel() {
        CapabilityVo bare = vo("SWITCH", List.of("adaptive", "disabled"),
            semantic("disabled", "adaptive", "adaptive"));
        assertEquals(Map.of("thinking", Map.of("type", "disabled")),
            SemanticThinkingParams.build(bare, "fast"));
        assertEquals(Map.of("thinking", Map.of("type", "adaptive")),
            SemanticThinkingParams.build(bare, "deep"));
    }

    /** NONE（M2.x 强制开不可关）：任何档都不发参数 */
    @Test
    void noneNeverInjects() {
        CapabilityVo none = vo("NONE", List.of(), Map.of());
        for (String tier : new String[]{"fast", "balanced", "deep"}) {
            assertTrue(SemanticThinkingParams.build(none, tier).isEmpty());
        }
    }

    /** capability=null（未解析）与语义缺键：保守不注入 */
    @Test
    void nullCapabilityOrMissingKeyInjectsNothing() {
        assertTrue(SemanticThinkingParams.build(null, "fast").isEmpty());
        CapabilityVo missing = vo("TIERS", List.of("low", "high"), Map.of());
        assertTrue(SemanticThinkingParams.build(missing, "fast").isEmpty());
        assertTrue(SemanticThinkingParams.build(missing, "deep").isEmpty());
    }

    // ---- 路径 ①：有表达式 → 任意键补丁 ----

    @Test
    void deepseekExpressionEmitsThinkingEnabledAndEffort() {
        assertEquals(Map.of("thinking", Map.of("type", "enabled"), "reasoning_effort", "low"),
            SemanticThinkingParams.build(deepseek(), "fast"));
        assertEquals(Map.of("thinking", Map.of("type", "enabled"), "reasoning_effort", "max"),
            SemanticThinkingParams.build(deepseek(), "deep"));
    }

    /** 表达式里 disabled 分支：语义表把 FAST 映射成 disabled 时必须换形状 */
    @Test
    void deepseekExpressionDisabledBranch() {
        CapabilityVo c = vo("TIERS", List.of("disabled", "low", "high", "max"),
            semantic("disabled", "high", "max"), DEEPSEEK_EXPR);
        assertEquals(Map.of("thinking", Map.of("type", "disabled")),
            SemanticThinkingParams.build(c, "fast"));
    }

    @Test
    void qwenExpressionEmitsBooleanOnly() {
        assertEquals(Map.of("enable_thinking", Boolean.FALSE),
            SemanticThinkingParams.build(qwen(), "fast"));
        assertEquals(Map.of("enable_thinking", Boolean.TRUE),
            SemanticThinkingParams.build(qwen(), "deep"));
    }

    @Test
    void stepExpressionNestsEffortUnderOutputConfig() {
        assertEquals(Map.of("output_config", Map.of("effort", "high")),
            SemanticThinkingParams.build(step(), "deep"));
        assertEquals(Map.of("output_config", Map.of("effort", "low")),
            SemanticThinkingParams.build(step(), "fast"));
    }

    @Test
    void minimaxExpressionEmitsBothKeys() {
        assertEquals(Map.of("thinking", Map.of("type", "adaptive"),
                "output_config", Map.of("effort", "max")),
            SemanticThinkingParams.build(minimax(), "deep"));
    }

    @Test
    void openrouterExpressionUsesReasoningObject() {
        assertEquals(Map.of("reasoning", Map.of("effort", "max")),
            SemanticThinkingParams.build(openrouter(), "deep"));
    }

    /**
     * 拍板 Q3-1：BALANCED 不再"什么都不发"——语义表里有就照发。
     * 这里是本批 behavior change 的唯一断言点，改回去必红。
     */
    @Test
    void balancedNowSendsItsMappedValue() {
        assertEquals(Map.of("reasoning_effort", "high"), SemanticThinkingParams.build(glm(), "balanced"));
        assertEquals(Map.of("thinking", Map.of("type", "enabled"), "reasoning_effort", "high"),
            SemanticThinkingParams.build(deepseek(), "balanced"));
        assertEquals(Map.of("enable_thinking", Boolean.TRUE),
            SemanticThinkingParams.build(qwen(), "balanced"));
    }

    /** 坏表达式不许打断对话：WARN 后按 tier_kind 自动合成 */
    @Test
    void brokenExpressionFallsBackToAutoCompose() {
        CapabilityVo broken = vo("TIERS", List.of("low", "high", "max"),
            semantic("low", "high", "max"), "{\"a\": reasoningLevel + 1}");
        assertEquals(Map.of("reasoning_effort", "low"), SemanticThinkingParams.build(broken, "fast"));
    }

    @Test
    void autoComposeIsWrittenDownAndTestable() {
        assertEquals(Map.of("reasoning_effort", "high"), SemanticThinkingParams.autoCompose("TIERS", "high"));
        assertEquals(Map.of("thinking", Map.of("type", "enabled")),
            SemanticThinkingParams.autoCompose("SWITCH", "enabled"));
        assertTrue(SemanticThinkingParams.autoCompose("NONE", "whatever").isEmpty());
        assertTrue(SemanticThinkingParams.autoCompose(null, "high").isEmpty());
    }

    /** 语义键归一：holder fast/balanced/deep → FAST/BALANCED/DEEP；未知值按 BALANCED */
    @Test
    void semanticKeyNormalization() {
        assertEquals("FAST", SemanticThinkingParams.semanticKey(AssistantThinkingTierHolder.TIER_FAST));
        assertEquals("DEEP", SemanticThinkingParams.semanticKey(AssistantThinkingTierHolder.TIER_DEEP));
        assertEquals("BALANCED", SemanticThinkingParams.semanticKey(AssistantThinkingTierHolder.TIER_BALANCED));
        assertEquals("BALANCED", SemanticThinkingParams.semanticKey("whatever"));
        assertEquals("BALANCED", SemanticThinkingParams.semanticKey(null));
    }
}

package org.dromara.test.assistant;

import com.smartdock.assistant.engine.core.SemanticThinkingParams;
import com.smartdock.assistant.service.CapabilityService.CapabilityVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 请求体补丁快照（2026-12-12，拍板 Q5-1：种子只填 9 行）。
 *
 * <p>把 baseline 02_reference.sql 里这 9 条 SEED 行的能力列原样搬成夹具，
 * 逐行 × 三档断言"发出去的补丁到底长什么样"。任何一条种子的 option_map /
 * semantic_map / tier_kind 被改动，这份快照都会红——它就是种子内容的活文档。</p>
 *
 * <p>覆盖边界（如实写明）：本测试钉的是"能力目录 → 补丁"这一层；
 * 补丁经 AgentScope additionalBodyParams / Spring AI extraBody 展平进 HTTP 请求体
 * 属框架行为，由活体验证核实，不在本测试范围内。</p>
 */
@Tag("local")
class ThinkingPatchSnapshotTest {

    /** 允许出现的顶层键（安全白名单：补丁只能改思考相关字段） */
    private static final Set<String> ALLOWED_TOP_KEYS =
        Set.of("reasoning_effort", "thinking", "enable_thinking", "output_config", "reasoning");

    private static final String DEEPSEEK_EXPR =
        "reasoningLevel == \"disabled\" ? {\"thinking\":{\"type\":\"disabled\"}}"
            + " : {\"thinking\":{\"type\":\"enabled\"},\"reasoning_effort\":reasoningLevel}";
    private static final String MINIMAX_EXPR =
        "{\"thinking\": {\"type\": \"adaptive\"}, \"output_config\": {\"effort\": reasoningLevel}}";
    private static final String OPENROUTER_EXPR =
        "reasoningLevel == \"disabled\" ? {\"reasoning\":{\"enabled\":false}}"
            + " : {\"reasoning\":{\"effort\":reasoningLevel}}";
    private static final String QWEN_EXPR = "{\"enable_thinking\": reasoningLevel == \"enabled\"}";
    private static final String STEP_EXPR = "{\"output_config\": {\"effort\": reasoningLevel}}";

    private static Map<String, String> semantic(String fast, String balanced, String deep) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("FAST", fast);
        m.put("BALANCED", balanced);
        m.put("DEEP", deep);
        return m;
    }

    private static CapabilityVo row(String kind, List<String> values, Map<String, String> semantic, String expr) {
        CapabilityVo v = new CapabilityVo();
        v.setTierKind(kind);
        v.setTierValues(values);
        v.setSemanticMap(semantic);
        v.setOptionMap(expr);
        return v;
    }

    /** 9 条 SEED 行（id 见注释；与 02_reference.sql 一一对应） */
    private static Map<String, CapabilityVo> seeds() {
        Map<String, CapabilityVo> m = new LinkedHashMap<>();
        m.put("DEEPSEEK ^deepseek-v4.* (id ..101)",
            row("TIERS", List.of("disabled", "low", "high", "max"),
                semantic("low", "high", "max"), DEEPSEEK_EXPR));
        m.put("MINIMAX ^MiniMax-M3.1-Flash.* (id ..121)",
            row("TIERS", List.of("low", "medium", "high", "xhigh", "max"),
                semantic("low", "high", "max"), MINIMAX_EXPR));
        m.put("OPENROUTER ^deepseek/.* (id ..161)",
            row("TIERS", List.of("disabled", "low", "high", "max"),
                semantic("low", "high", "max"), OPENROUTER_EXPR));
        m.put("QWEN ^qwen3.7.* (id ..141)",
            row("SWITCH", List.of("enabled", "disabled"),
                semantic("disabled", "enabled", "enabled"), QWEN_EXPR));
        m.put("DEEPSEEK ^deepseek.* (id ..102)",
            row("TIERS", List.of("disabled", "low", "high", "max"),
                semantic("low", "high", "max"), DEEPSEEK_EXPR));
        m.put("QWEN ^qwen.* (id ..142)",
            row("SWITCH", List.of("enabled", "disabled"),
                semantic("disabled", "enabled", "enabled"), QWEN_EXPR));
        m.put("STEPFUN ^step-5.* (id ..151)",
            row("TIERS", List.of("low", "medium", "high"),
                semantic("low", "medium", "high"), STEP_EXPR));
        m.put("OPENCODE ^step-5.* (id ..152)",
            row("TIERS", List.of("low", "medium", "high"),
                semantic("low", "medium", "high"), STEP_EXPR));
        m.put("OPENCODE ^deepseek-v4.* (id ..153)",
            row("TIERS", List.of("disabled", "low", "high", "max"),
                semantic("low", "high", "max"), DEEPSEEK_EXPR));
        return m;
    }

    private static Map<String, Object> patch(String key, String tier) {
        return SemanticThinkingParams.build(seeds().get(key), tier);
    }

    private static Map<String, Object> deepseekEnabled(String level) {
        return Map.of("thinking", Map.of("type", "enabled"), "reasoning_effort", level);
    }

    @Test
    void deepseekRowsSnapshot() {
        for (String key : List.of("DEEPSEEK ^deepseek-v4.* (id ..101)", "DEEPSEEK ^deepseek.* (id ..102)",
            "OPENCODE ^deepseek-v4.* (id ..153)")) {
            assertEquals(deepseekEnabled("low"), patch(key, "fast"), key);
            assertEquals(deepseekEnabled("high"), patch(key, "balanced"), key);
            assertEquals(deepseekEnabled("max"), patch(key, "deep"), key);
        }
    }

    @Test
    void minimaxRowSnapshot() {
        String key = "MINIMAX ^MiniMax-M3.1-Flash.* (id ..121)";
        assertEquals(Map.of("thinking", Map.of("type", "adaptive"),
            "output_config", Map.of("effort", "low")), patch(key, "fast"));
        assertEquals(Map.of("thinking", Map.of("type", "adaptive"),
            "output_config", Map.of("effort", "high")), patch(key, "balanced"));
        assertEquals(Map.of("thinking", Map.of("type", "adaptive"),
            "output_config", Map.of("effort", "max")), patch(key, "deep"));
    }

    @Test
    void openrouterRowSnapshot() {
        String key = "OPENROUTER ^deepseek/.* (id ..161)";
        assertEquals(Map.of("reasoning", Map.of("effort", "low")), patch(key, "fast"));
        assertEquals(Map.of("reasoning", Map.of("effort", "high")), patch(key, "balanced"));
        assertEquals(Map.of("reasoning", Map.of("effort", "max")), patch(key, "deep"));
    }

    @Test
    void qwenRowsSnapshot() {
        for (String key : List.of("QWEN ^qwen3.7.* (id ..141)", "QWEN ^qwen.* (id ..142)")) {
            assertEquals(Map.of("enable_thinking", Boolean.FALSE), patch(key, "fast"), key);
            assertEquals(Map.of("enable_thinking", Boolean.TRUE), patch(key, "balanced"), key);
            assertEquals(Map.of("enable_thinking", Boolean.TRUE), patch(key, "deep"), key);
        }
    }

    @Test
    void stepRowsSnapshot() {
        for (String key : List.of("STEPFUN ^step-5.* (id ..151)", "OPENCODE ^step-5.* (id ..152)")) {
            assertEquals(Map.of("output_config", Map.of("effort", "low")), patch(key, "fast"), key);
            assertEquals(Map.of("output_config", Map.of("effort", "medium")), patch(key, "balanced"), key);
            assertEquals(Map.of("output_config", Map.of("effort", "high")), patch(key, "deep"), key);
        }
    }

    /** 安全白名单：9 行 × 3 档，补丁顶层键只能是思考相关字段 */
    @Test
    void noSeedRowEmitsUnexpectedTopLevelKeys() {
        for (String key : seeds().keySet()) {
            for (String tier : new String[]{"fast", "balanced", "deep"}) {
                Map<String, Object> p = patch(key, tier);
                assertTrue(ALLOWED_TOP_KEYS.containsAll(p.keySet()),
                    key + " / " + tier + " 出现意外顶层键: " + p.keySet());
            }
        }
    }
}

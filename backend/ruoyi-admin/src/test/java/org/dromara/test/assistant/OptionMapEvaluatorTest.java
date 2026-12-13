package org.dromara.test.assistant;

import com.smartdock.assistant.engine.core.optionmap.OptionMap;
import com.smartdock.assistant.engine.core.optionmap.OptionMapException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 受限补丁表达式求值器单测（2026-12-12，拍板 Q2-1/Q9-1）。
 *
 * <p>① 把 ZCode zcode-builtin.json 里实际出现过的表达式形状（去重后 19 段）逐条搬进夹具，
 * 断言"能编译 + 在两个代表档位上都能算出对象"——文法面不缺口；② 非法集逐条必须拒
 * （函数调用/成员访问/算术/未知变量/未闭合/重复键/非对象结果/类型不一致）；
 * ③ 逐条断言几条真正要发出去的补丁内容。</p>
 */
@Tag("local")
class OptionMapEvaluatorTest {

    /** ZCode 实际出现过的补丁表达式形状（去重；顺序无关）。空对象也照收。 */
    private static final List<String> ZCODE_SHAPES = List.of(
        "{}",
        "{\"reasoning_effort\": reasoningLevel}",
        "{\"thinking\": {\"type\": reasoningLevel == \"disabled\" || reasoningLevel == \"none\" ? \"disabled\" : \"enabled\"},"
            + " \"enable_thinking\": reasoningLevel != \"disabled\" && reasoningLevel != \"none\","
            + " \"reasoning_effort\": reasoningLevel == \"disabled\" ? \"none\" : reasoningLevel == \"enabled\" ? \"high\" : reasoningLevel,"
            + " \"reasoning\": {\"effort\": reasoningLevel == \"disabled\" ? \"none\" : reasoningLevel == \"enabled\" ? \"high\" : reasoningLevel}}",
        "{\"thinking\": {\"type\": reasoningLevel == \"disabled\" ? \"disabled\" : \"enabled\"}}",
        "{\"thinking\": {\"type\": reasoningLevel == \"enabled\" ? \"enabled\" : \"disabled\"}}",
        "reasoningLevel == \"disabled\" ? {\"thinking\": {\"type\": \"disabled\"}}"
            + " : {\"thinking\": {\"type\": \"enabled\"}, \"reasoning_effort\": reasoningLevel}",
        "{\"enable_thinking\": reasoningLevel == \"enabled\"}",
        "{\"reasoning\": {\"effort\": reasoningLevel}}",
        "{\"thinking\": {\"type\": \"adaptive\"}, \"output_config\": {\"effort\": reasoningLevel}}",
        "{\"output_config\": {\"effort\": reasoningLevel}}",
        "{\"enable_thinking\": true}",
        "reasoningLevel == \"disabled\" ? {\"enable_thinking\": false}"
            + " : {\"enable_thinking\": true, \"reasoning_effort\": reasoningLevel}",
        "{\"thinking\": {\"type\": \"enabled\"}}",
        "reasoningLevel == \"none\" ? {\"thinking\": {\"type\": \"disabled\"}}"
            + " : {\"output_config\": {\"effort\": reasoningLevel}}",
        "{\"thinking\": {\"type\": reasoningLevel}}",
        "reasoningLevel == \"disabled\" ? {\"reasoning\": {\"enabled\": false}}"
            + " : {\"reasoning\": {\"effort\": reasoningLevel}}",
        "{\"reasoning\": {\"enabled\": reasoningLevel == \"enabled\"}}",
        "reasoningLevel == \"none\" ? {\"thinking\": {\"type\": \"disabled\"}}"
            + " : {\"reasoning\": {\"effort\": reasoningLevel}}"
    );

    @Test
    void everyZcodeShapeCompilesAndEvaluatesToObject() {
        for (String expr : ZCODE_SHAPES) {
            for (String level : new String[]{"low", "high", "max", "disabled", "none", "enabled", "adaptive"}) {
                Map<String, Object> patch = OptionMap.evaluate(expr, level);
                assertTrue(patch != null, expr);
            }
        }
    }

    @Test
    void deepseekTernaryPicksShapeByLevel() {
        String expr = "reasoningLevel == \"disabled\" ? {\"thinking\": {\"type\": \"disabled\"}}"
            + " : {\"thinking\": {\"type\": \"enabled\"}, \"reasoning_effort\": reasoningLevel}";
        assertEquals(Map.of("thinking", Map.of("type", "disabled")), OptionMap.evaluate(expr, "disabled"));
        assertEquals(Map.of("thinking", Map.of("type", "enabled"), "reasoning_effort", "low"),
            OptionMap.evaluate(expr, "low"));
    }

    @Test
    void qwenEmitsBooleanEnableThinking() {
        assertEquals(Map.of("enable_thinking", Boolean.FALSE),
            OptionMap.evaluate("{\"enable_thinking\": reasoningLevel == \"enabled\"}", "disabled"));
        assertEquals(Map.of("enable_thinking", Boolean.TRUE),
            OptionMap.evaluate("{\"enable_thinking\": reasoningLevel == \"enabled\"}", "enabled"));
    }

    @Test
    void stepAndMinimaxNestEffortUnderOutputConfig() {
        assertEquals(Map.of("output_config", Map.of("effort", "high")),
            OptionMap.evaluate("{\"output_config\": {\"effort\": reasoningLevel}}", "high"));
        assertEquals(Map.of("thinking", Map.of("type", "adaptive"),
                "output_config", Map.of("effort", "max")),
            OptionMap.evaluate("{\"thinking\": {\"type\": \"adaptive\"},"
                + " \"output_config\": {\"effort\": reasoningLevel}}", "max"));
    }

    @Test
    void openrouterUsesReasoningObject() {
        String expr = "reasoningLevel == \"disabled\" ? {\"reasoning\": {\"enabled\": false}}"
            + " : {\"reasoning\": {\"effort\": reasoningLevel}}";
        assertEquals(Map.of("reasoning", Map.of("enabled", Boolean.FALSE)),
            OptionMap.evaluate(expr, "disabled"));
        assertEquals(Map.of("reasoning", Map.of("effort", "max")), OptionMap.evaluate(expr, "max"));
    }

    @Test
    void logicalOperatorsAndNotWork() {
        assertEquals(Map.of("on", Boolean.TRUE),
            OptionMap.evaluate("{\"on\": reasoningLevel != \"disabled\" && reasoningLevel != \"none\"}", "low"));
        assertEquals(Map.of("on", Boolean.FALSE),
            OptionMap.evaluate("{\"on\": reasoningLevel != \"disabled\" && reasoningLevel != \"none\"}", "none"));
        assertEquals(Map.of("on", Boolean.TRUE),
            OptionMap.evaluate("{\"on\": !(reasoningLevel == \"disabled\")}", "high"));
    }

    /** 非法集：词法/语法上就不存在的东西必须被拒，而不是求值成 null */
    @Test
    void illegalExpressionsAreRejected() {
        List<String> bad = List.of(
            "{\"a\": foo()}",                      // 函数调用
            "{\"a\": reasoningLevel.type}",        // 成员访问
            "{\"a\": 1 + 1}",                      // 算术
            "{\"a\": otherVar}",                   // 未知变量
            "{\"a\": \"unclosed}",                 // 字符串没闭合
            "{\"a\": 1, \"a\": 2}",                // 对象里重复键
            "{\"a\": reasoningLevel",              // 对象没闭合
            "reasoningLevel",                      // 结果不是对象
            "[\"x\"]",                             // 结果不是对象
            "{\"a\": reasoningLevel == 1}",        // 类型不一致（字符串 vs 数字）
            "{\"a\": reasoningLevel && true}",     // 逻辑运算两边不是布尔
            "{\"a\": reasoningLevel ? 1 : 2}",     // 三元条件是字符串
            ""                                     // 空表达式
        );
        for (String expr : bad) {
            assertThrows(OptionMapException.class, () -> OptionMap.evaluate(expr, "low"), expr);
        }
    }

    @Test
    void validateAcceptsGoodAndRejectsBad() {
        OptionMap.validate("{\"a\": reasoningLevel}");
        // 种子里的根形状是三元，两分支都是对象——必须照收
        OptionMap.validate("reasoningLevel == \"disabled\" ? {\"thinking\": {\"type\": \"disabled\"}}"
            + " : {\"thinking\": {\"type\": \"enabled\"}, \"reasoning_effort\": reasoningLevel}");
        OptionMapException e = assertThrows(OptionMapException.class,
            () -> OptionMap.validate("{\"a\": reasoningLevel + 1}"));
        assertTrue(e.getOffset() >= 0, "语法错要带字符位置");
        assertFalse(e.getMessage() == null || e.getMessage().isBlank(), "错误信息要能看懂");
        // 形状错（算出来不是对象）保存期就要拒，别留给运行时每次请求降级
        assertThrows(OptionMapException.class, () -> OptionMap.validate("reasoningLevel"));
        assertThrows(OptionMapException.class, () -> OptionMap.validate("[\"x\"]"));
        assertThrows(OptionMapException.class,
            () -> OptionMap.validate("reasoningLevel == \"a\" ? {\"x\": 1} : reasoningLevel"));
    }

    @Test
    void numberAndBooleanLiteralsSurviveRoundTrip() {
        Map<String, Object> patch = OptionMap.evaluate(
            "{\"n\": 8, \"f\": 0.5, \"t\": true, \"arr\": [1, \"x\", false], \"nested\": {\"k\": \"v\"}}", "low");
        assertEquals(8L, patch.get("n"));
        assertEquals(0.5, patch.get("f"));
        assertEquals(Boolean.TRUE, patch.get("t"));
        assertEquals(List.of(1L, "x", Boolean.FALSE), patch.get("arr"));
        assertEquals(Map.of("k", "v"), patch.get("nested"));
    }
}

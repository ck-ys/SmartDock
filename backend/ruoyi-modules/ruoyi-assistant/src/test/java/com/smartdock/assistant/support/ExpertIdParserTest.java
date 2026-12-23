package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * forwardedProps / REST body 中 expertId 的解析边界（专家模式一期收紧后的漏网输入）：
 * 只认正整数：正整数字符串，或数值上等于整数的数（88.0 / 88.00 这类整数值的浮点写法也算）；
 * null / 空白 = 未携带（不算非法）；带了却解析不出（非数字 / 非正 / 带小数部分的数 / 溢出 / 数组 / 对象 / 布尔）
 * 必须判非法（调用方 400），不得静默当普通会话。
 */
@Tag("local")
class ExpertIdParserTest {

    @Test
    void 合法输入_正整数字符串与整数数值_含首尾空白() {
        assertThat(ExpertIdParser.parse("88")).isEqualTo(88L);
        assertThat(ExpertIdParser.parse(" 88 ")).isEqualTo(88L);
        assertThat(ExpertIdParser.parse(88)).isEqualTo(88L);
        assertThat(ExpertIdParser.parse(88L)).isEqualTo(88L);
        assertThat(ExpertIdParser.parse((short) 88)).isEqualTo(88L);
        assertThat(ExpertIdParser.parse((byte) 88)).isEqualTo(88L);
        assertThat(ExpertIdParser.parse(88.0d)).isEqualTo(88L);
        assertThat(ExpertIdParser.parse(88.0f)).isEqualTo(88L);
        assertThat(ExpertIdParser.parse(new BigDecimal("88.00"))).isEqualTo(88L);
        assertThat(ExpertIdParser.parse(String.valueOf(Long.MAX_VALUE))).isEqualTo(Long.MAX_VALUE);
        assertThat(ExpertIdParser.isInvalid("88")).isFalse();
        assertThat(ExpertIdParser.isInvalid(88L)).isFalse();
    }

    @Test
    void 未携带_null与空白串_不算非法() {
        assertThat(ExpertIdParser.parse(null)).isNull();
        assertThat(ExpertIdParser.parse("")).isNull();
        assertThat(ExpertIdParser.parse("   ")).isNull();
        assertThat(ExpertIdParser.isInvalid(null)).isFalse();
        assertThat(ExpertIdParser.isInvalid("")).isFalse();
        assertThat(ExpertIdParser.isInvalid("  ")).isFalse();
    }

    @Test
    void 非正与小数与溢出串_一律解析失败且判非法() {
        for (Object bad : List.of("0", "-1", "-88", "1.5", 88.5d, new BigDecimal("1.5"),
            0, -1, Long.MIN_VALUE, 0.0d)) {
            assertThat(ExpertIdParser.parse(bad)).as("输入=%s", bad).isNull();
            assertThat(ExpertIdParser.isInvalid(bad)).as("输入=%s", bad).isTrue();
        }
        // 超出 long 范围：不得静默截断成另一个 id
        assertThat(ExpertIdParser.parse("9223372036854775808")).isNull();
        assertThat(ExpertIdParser.isInvalid("9223372036854775808")).isTrue();
        assertThat(ExpertIdParser.parse(new BigDecimal("9223372036854775808"))).isNull();
        assertThat(ExpertIdParser.isInvalid(new BigDecimal("9223372036854775808"))).isTrue();
    }

    @Test
    void 科学计数法字符串与其它数字字面量_一律解析失败() {
        for (String bad : List.of("1e3", "1E3", "88e0", "0x58", "88d", "88L", "NaN", "Infinity", "+", "-")) {
            assertThat(ExpertIdParser.parse(bad)).as("输入=%s", bad).isNull();
            assertThat(ExpertIdParser.isInvalid(bad)).as("输入=%s", bad).isTrue();
        }
    }

    @Test
    void 非字符串非数值类型_数组对象布尔一律解析失败且判非法() {
        for (Object bad : List.of(true, false, List.of(88L), Map.of("id", 88L), new Object(), new int[] {88})) {
            assertThat(ExpertIdParser.parse(bad)).as("输入=%s", bad).isNull();
            assertThat(ExpertIdParser.isInvalid(bad)).as("输入=%s", bad).isTrue();
        }
    }

    @Test
    void 带正号与前导零按宽松正整数字符串解析_落到同一个正整数id() {
        // Java Long.parseLong 口径：前导 + 与前导 0 解析到同一个正整数 id，不会越权成别的 id；
        // 与 forwardedProps.folderId 的严格正则口径（无前导 0 / 正号）不同，见报告观察项。
        assertThat(ExpertIdParser.parse("+5")).isEqualTo(5L);
        assertThat(ExpertIdParser.parse("088")).isEqualTo(88L);
        assertThat(ExpertIdParser.parse("000088")).isEqualTo(88L);
        assertThat(ExpertIdParser.isInvalid("+5")).isFalse();
        assertThat(ExpertIdParser.isInvalid("088")).isFalse();
    }

    @Test
    void 浮点非整数与特殊浮点值_不静默截断() {
        assertThat(ExpertIdParser.parse(88.0000001d)).isNull();
        assertThat(ExpertIdParser.parse(Double.NaN)).isNull();
        assertThat(ExpertIdParser.parse(Double.POSITIVE_INFINITY)).isNull();
        assertThat(ExpertIdParser.parse(Float.NEGATIVE_INFINITY)).isNull();
        assertThat(ExpertIdParser.isInvalid(88.0000001d)).isTrue();
        assertThat(ExpertIdParser.isInvalid(Double.NaN)).isTrue();
    }
}

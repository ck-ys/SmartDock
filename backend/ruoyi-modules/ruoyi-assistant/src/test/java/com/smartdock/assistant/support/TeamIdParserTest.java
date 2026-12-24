package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * forwardedProps.teamId 严格解析（专家团，2026-12-24）：与 ExpertIdParser 同口径——
 * 只认正整数；空白视同未携带；带了却解析不出必须明确判非法（400），不能静默按普通会话跑。
 */
@Tag("local")
class TeamIdParserTest {

    @Test
    void 合法正整数_字符串与整数与整数值浮点都认() {
        assertThat(TeamIdParser.parse("123")).isEqualTo(123L);
        assertThat(TeamIdParser.parse(" 456 ")).isEqualTo(456L);
        assertThat(TeamIdParser.parse(789L)).isEqualTo(789L);
        assertThat(TeamIdParser.parse(88)).isEqualTo(88L);
        assertThat(TeamIdParser.parse(88.0d)).isEqualTo(88L);
        assertThat(TeamIdParser.parse(new BigDecimal("88.00"))).isEqualTo(88L);
        assertThat(TeamIdParser.isInvalid("123")).isFalse();
        assertThat(TeamIdParser.isInvalid(123L)).isFalse();
    }

    @Test
    void 未携带_null与空白串都不算非法() {
        assertThat(TeamIdParser.parse(null)).isNull();
        assertThat(TeamIdParser.parse("")).isNull();
        assertThat(TeamIdParser.parse("   ")).isNull();
        assertThat(TeamIdParser.isInvalid(null)).isFalse();
        assertThat(TeamIdParser.isInvalid("")).isFalse();
        assertThat(TeamIdParser.isInvalid("   ")).isFalse();
    }

    @Test
    void 非法值_非数字负数小数溢出布尔对象数组全部判非法() {
        for (Object bad : new Object[] {"abc", "0", "-1", "12.5", "1e3", 0L, -5L, 12.5d,
            true, new Object(), new String[] {"1"}, "12345678901234567890"}) {
            assertThat(TeamIdParser.isInvalid(bad)).as("非法输入应判非法: " + bad).isTrue();
            assertThat(TeamIdParser.parse(bad)).as("非法输入解析结果应为 null: " + bad).isNull();
        }
    }
}

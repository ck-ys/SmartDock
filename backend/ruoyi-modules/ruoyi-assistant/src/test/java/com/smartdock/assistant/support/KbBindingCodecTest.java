package com.smartdock.assistant.support;

import com.smartdock.assistant.domain.model.KbBinding;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 知识来源绑定 JSON 解析与校验单测（WP2 提供、WP3 消费）：
 * 默认值 topK=5 / scoreThreshold=0.3 / failurePolicy=DEGRADE / enabled=true；越界与非法值一律 400。
 */
@Tag("local")
class KbBindingCodecTest {

    @Test
    void nullOrBlankMeansNoBinding() {
        assertThat(KbBindingCodec.parse(null)).isNull();
        assertThat(KbBindingCodec.parse("  ")).isNull();
    }

    @Test
    void parsesFrozenShapeAndAppliesDefaults() {
        KbBinding full = KbBindingCodec.parse(
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\",\"kb-2\"],\"topK\":7,"
                + "\"scoreThreshold\":0.45,\"failurePolicy\":\"BLOCK\",\"enabled\":true}");
        assertThat(full).isNotNull();
        assertThat(full.connectionId()).isEqualTo(123L);
        assertThat(full.kbIds()).containsExactly("kb-1", "kb-2");
        assertThat(full.topK()).isEqualTo(7);
        assertThat(full.scoreThreshold()).isEqualTo(0.45);
        assertThat(full.failurePolicy()).isEqualTo("BLOCK");
        assertThat(full.enabled()).isTrue();
        assertThat(full.effective()).isTrue();

        KbBinding minimal = KbBindingCodec.parse("{\"connectionId\":5,\"kbIds\":[\"kb-1\"]}");
        assertThat(minimal.topK()).isEqualTo(5);
        assertThat(minimal.scoreThreshold()).isEqualTo(0.3);
        assertThat(minimal.failurePolicy()).isEqualTo("DEGRADE");
        assertThat(minimal.enabled()).isTrue();
    }

    @Test
    void connectionIdAcceptsSnowflakeStringFromFrontend() {
        // 雪花 ID 超出 JS 安全整数范围，前端以字符串传回；不能丢精度，必须按字符串解析后精确落成 Long
        KbBinding binding = KbBindingCodec.parse(
            "{\"connectionId\":\"2135441719117979649\",\"kbIds\":[\"kb-1\"]}");
        assertThat(binding.connectionId()).isEqualTo(2135441719117979649L);
        // 规范化输出为数字文本，回读一致（不经过 double）
        String json = KbBindingCodec.toCanonicalJson(binding);
        assertThat(json).startsWith("{\"connectionId\":2135441719117979649,");
        assertThat(KbBindingCodec.parse(json).connectionId()).isEqualTo(2135441719117979649L);
    }

    @Test
    void connectionIdRejectsNonDigitsAndOverflowStrings() {
        String[] bad = {
            "{\"connectionId\":\"\",\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":\"  \",\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":\"-1\",\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":\"0\",\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":\"1.5\",\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":\"12a\",\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":\"+12\",\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":\"9223372036854775808\",\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":\"99999999999999999999\",\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":1.5,\"kbIds\":[\"kb-1\"]}"
        };
        for (String json : bad) {
            assertThatThrownBy(() -> KbBindingCodec.parse(json))
                .as("非法 connectionId 必须拒绝: %s", json)
                .isInstanceOf(ServiceException.class);
        }
    }

    @Test
    void disabledOrEmptyKbIdsIsNotEffective() {
        KbBinding disabled = KbBindingCodec.parse("{\"connectionId\":5,\"kbIds\":[\"kb-1\"],\"enabled\":false}");
        assertThat(disabled.effective()).isFalse();
        KbBinding empty = KbBindingCodec.parse("{\"connectionId\":5,\"kbIds\":[]}");
        assertThat(empty.effective()).isFalse();
    }

    @Test
    void invalidInputsRejected() {
        String[] bad = {
            "not-json",
            "[]",
            "{}",
            "{\"connectionId\":0,\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":\"x\",\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":1,\"kbIds\":\"kb-1\"}",
            "{\"connectionId\":1,\"kbIds\":[1]}",
            "{\"connectionId\":1,\"kbIds\":[\"kb-1\"],\"topK\":0}",
            "{\"connectionId\":1,\"kbIds\":[\"kb-1\"],\"topK\":11}",
            "{\"connectionId\":1,\"kbIds\":[\"kb-1\"],\"scoreThreshold\":-0.1}",
            "{\"connectionId\":1,\"kbIds\":[\"kb-1\"],\"scoreThreshold\":1.1}",
            "{\"connectionId\":1,\"kbIds\":[\"kb-1\"],\"failurePolicy\":\"IGNORE\"}",
            "{\"connectionId\":1,\"kbIds\":[\"kb-1\"],\"enabled\":\"yes\"}"
        };
        for (String json : bad) {
            assertThatThrownBy(() -> KbBindingCodec.parse(json))
                .as("非法绑定必须拒绝: %s", json)
                .isInstanceOf(ServiceException.class);
        }
    }

    @Test
    void requireWithinAllowedRejectsOutOfScope() {
        KbBinding binding = KbBindingCodec.parse("{\"connectionId\":1,\"kbIds\":[\"kb-1\",\"kb-2\"]}");
        KbBindingCodec.requireWithinAllowed(binding, List.of("kb-1", "kb-2", "kb-3"));
        assertThatThrownBy(() -> KbBindingCodec.requireWithinAllowed(binding, List.of("kb-1")))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> KbBindingCodec.requireWithinAllowed(binding, List.of()))
            .isInstanceOf(ServiceException.class);
        // 非生效绑定（空库 / 停用）不校验范围
        KbBindingCodec.requireWithinAllowed(KbBindingCodec.parse("{\"connectionId\":1,\"kbIds\":[]}"), List.of());
    }

    @Test
    void canonicalJsonRoundtrips() {
        KbBinding binding = KbBindingCodec.parse(
            "{\"connectionId\":9,\"kbIds\":[\"kb-2\",\"kb-1\"],\"topK\":3,"
                + "\"scoreThreshold\":0.25,\"failurePolicy\":\"DEGRADE\",\"enabled\":true}");
        String json = KbBindingCodec.toCanonicalJson(binding);
        KbBinding again = KbBindingCodec.parse(json);
        assertThat(again).isEqualTo(binding);
        assertThat(json).startsWith("{\"connectionId\":9,\"kbIds\":[\"kb-2\",\"kb-1\"]");
    }

    @Test
    void topKAndScoreThresholdBoundariesAreAccepted() {
        KbBinding min = KbBindingCodec.parse(
            "{\"connectionId\":1,\"kbIds\":[\"kb-1\"],\"topK\":1,\"scoreThreshold\":0}");
        assertThat(min.topK()).isEqualTo(1);
        assertThat(min.scoreThreshold()).isEqualTo(0.0);

        KbBinding max = KbBindingCodec.parse(
            "{\"connectionId\":1,\"kbIds\":[\"kb-1\"],\"topK\":10,\"scoreThreshold\":1}");
        assertThat(max.topK()).isEqualTo(10);
        assertThat(max.scoreThreshold()).isEqualTo(1.0);

        KbBinding defaults = KbBindingCodec.parse(
            "{\"connectionId\":1,\"kbIds\":[\"kb-1\"],\"failurePolicy\":\"  \",\"enabled\":null}");
        assertThat(defaults.failurePolicy()).isEqualTo("DEGRADE");
        assertThat(defaults.enabled()).isTrue();

        KbBinding lower = KbBindingCodec.parse(
            "{\"connectionId\":1,\"kbIds\":[\"kb-1\"],\"failurePolicy\":\" block \"}");
        assertThat(lower.failurePolicy()).isEqualTo("BLOCK");

        for (String huge : List.of("4294967297", "-4294967295", "2147483648", "999999999999999999999")) {
            assertThatThrownBy(() -> KbBindingCodec.parse(
                "{\"connectionId\":1,\"kbIds\":[\"kb-1\"],\"topK\":" + huge + "}"))
                .as("topK 溢出/截断值必须拒绝：" + huge)
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("1–10");
        }
    }

    @Test
    void connectionIdAcceptsLongMaxAsNumberOrStringAndRejectsNumericOverflow() {
        long max = Long.MAX_VALUE;
        KbBinding asNumber = KbBindingCodec.parse(
            "{\"connectionId\":" + max + ",\"kbIds\":[\"kb-1\"]}");
        assertThat(asNumber.connectionId()).isEqualTo(max);

        KbBinding asString = KbBindingCodec.parse(
            "{\"connectionId\":\"" + max + "\",\"kbIds\":[\"kb-1\"]}");
        assertThat(asString.connectionId()).isEqualTo(max);

        assertThatThrownBy(() -> KbBindingCodec.parse(
            "{\"connectionId\":9223372036854775808,\"kbIds\":[\"kb-1\"]}"))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> KbBindingCodec.parse(
            "{\"connectionId\":\"9223372036854775808\",\"kbIds\":[\"kb-1\"]}"))
            .isInstanceOf(ServiceException.class);
    }

    @Test
    void kbIdsAreTrimmedDedupedAndLimitedTo50() {
        KbBinding trimmed = KbBindingCodec.parse(
            "{\"connectionId\":1,\"kbIds\":[\" kb-1 \",\"kb-1\",\"\",\"  \",\"kb-2\"]}");
        assertThat(trimmed.kbIds()).containsExactly("kb-1", "kb-2");

        StringBuilder ids = new StringBuilder();
        for (int i = 0; i < 50; i++) {
            if (i > 0) {
                ids.append(',');
            }
            ids.append("\"kb-").append(i).append('"');
        }
        KbBinding fifty = KbBindingCodec.parse(
            "{\"connectionId\":1,\"kbIds\":[" + ids + "]}");
        assertThat(fifty.kbIds()).hasSize(50);

        assertThatThrownBy(() -> KbBindingCodec.parse(
            "{\"connectionId\":1,\"kbIds\":[" + ids + ",\"kb-50\"]}"))
            .isInstanceOf(ServiceException.class);
    }
}

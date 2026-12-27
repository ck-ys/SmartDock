package com.smartdock.assistant.support;

import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 分享标题规则（§5 Q8-S）：显式标题优先（trim 后 ≤200 码点，超长 400）；空标题回落会话标题；均空回落「未命名会话」；
 * 导入标题 = 原标题 +「（来自分享）」，总长不超过 200。
 */
@Tag("local")
class ShareTitleTest {

    @Test
    void 显式标题先trim再校验200码点() {
        assertThat(ShareTitle.resolve("  我的分享  ", "旧会话标题")).isEqualTo("我的分享");
        assertThat(ShareTitle.resolve("字".repeat(200), "x")).hasSize(200);
        assertThatThrownBy(() -> ShareTitle.resolve("字".repeat(201), "x"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThat(ShareTitle.resolve("😀".repeat(200), "x")).isEqualTo("😀".repeat(200));
        assertThatThrownBy(() -> ShareTitle.resolve("😀".repeat(201), "x"))
            .isInstanceOf(ServiceException.class);
    }

    @Test
    void 显式标题为空回落会话标题_二者皆空回落未命名() {
        assertThat(ShareTitle.resolve(null, "  原会话标题  ")).isEqualTo("原会话标题");
        assertThat(ShareTitle.resolve("   ", "原会话标题")).isEqualTo("原会话标题");
        assertThat(ShareTitle.resolve(null, null)).isEqualTo("未命名会话");
        assertThat(ShareTitle.resolve(" ", " ")).isEqualTo("未命名会话");
    }

    @Test
    void 会话标题超长截断到200码点不劈开emoji() {
        String emoji201 = "😀".repeat(201);
        String resolved = ShareTitle.resolve(null, emoji201);
        assertThat(resolved.codePointCount(0, resolved.length())).isEqualTo(200);
        assertThat(resolved).isEqualTo("😀".repeat(200));
    }

    @Test
    void 导入标题加后缀且总长不超200() {
        assertThat(ShareTitle.forImport("我的分享")).isEqualTo("我的分享（来自分享）");
        assertThat(ShareTitle.forImport(null)).isEqualTo("未命名会话（来自分享）");
        assertThat(ShareTitle.forImport("  ")).isEqualTo("未命名会话（来自分享）");

        String longTitle = "字".repeat(200);
        String imported = ShareTitle.forImport(longTitle);
        assertThat(imported.codePointCount(0, imported.length())).isEqualTo(200);
        assertThat(imported).endsWith("（来自分享）");
        assertThat(imported).startsWith("字".repeat(194));

        String emoji = ShareTitle.forImport("😀".repeat(200));
        assertThat(emoji.codePointCount(0, emoji.length())).isEqualTo(200);
        assertThat(emoji).isEqualTo("😀".repeat(194) + "（来自分享）");
    }
}

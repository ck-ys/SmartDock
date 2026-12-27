package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 会话列表排序契约（§5 Q6）：六值一一映射；空/非法值回落默认 lastMsgDesc，不报错。
 */
@Tag("local")
class ConversationSortTest {

    @Test
    void 六种合法排序逐字解析() {
        assertThat(ConversationSort.parse("lastMsgDesc")).isEqualTo(ConversationSort.LAST_MSG_DESC);
        assertThat(ConversationSort.parse("lastMsgAsc")).isEqualTo(ConversationSort.LAST_MSG_ASC);
        assertThat(ConversationSort.parse("createDesc")).isEqualTo(ConversationSort.CREATE_DESC);
        assertThat(ConversationSort.parse("createAsc")).isEqualTo(ConversationSort.CREATE_ASC);
        assertThat(ConversationSort.parse("archivedDesc")).isEqualTo(ConversationSort.ARCHIVED_DESC);
        assertThat(ConversationSort.parse("archivedAsc")).isEqualTo(ConversationSort.ARCHIVED_ASC);
    }

    @Test
    void 空值与未知值回落默认() {
        assertThat(ConversationSort.parse(null)).isEqualTo(ConversationSort.LAST_MSG_DESC);
        assertThat(ConversationSort.parse("")).isEqualTo(ConversationSort.LAST_MSG_DESC);
        assertThat(ConversationSort.parse("   ")).isEqualTo(ConversationSort.LAST_MSG_DESC);
        assertThat(ConversationSort.parse("created")).isEqualTo(ConversationSort.LAST_MSG_DESC);
        assertThat(ConversationSort.parse("LASTMSGDESC")).isEqualTo(ConversationSort.LAST_MSG_DESC);
    }

    @Test
    void 前后空白被忽略且wire值保持camelCase() {
        assertThat(ConversationSort.parse("  createAsc  ")).isEqualTo(ConversationSort.CREATE_ASC);
        assertThat(ConversationSort.CREATE_ASC.wireValue()).isEqualTo("createAsc");
    }
}

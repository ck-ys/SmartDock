package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q10 未读判定纯函数（契约 §5 Q10）：仅「最后消息晚于已读时间」且「最后一轮是后台自动跑完」才算未读；
 * 从未标记已读（last_read_at 为空）不算未读，与前端本地口径一致。
 */
@Tag("local")
class UnreadRulesTest {

    private static final long T0 = 1_800_000_000_000L;

    @Test
    void 最后消息晚于已读且最后一轮是后台自动化_才算未读() {
        assertThat(UnreadRules.isUnread(new Date(T0 + 1000), new Date(T0), "auto-run-1", "th-1"))
            .as("后台 run 完成晚于已读时间 → 未读").isTrue();
        assertThat(UnreadRules.isUnread(new Date(T0 + 1000), new Date(T0), null, "auto-legacy-thread"))
            .as("无 run 记录时按 thread 前缀 auto- 兜底识别后台轮次").isTrue();
    }

    @Test
    void 用户自己触发的轮次不算未读() {
        assertThat(UnreadRules.isUnread(new Date(T0 + 1000), new Date(T0), "6d8ef9b0-1", "th-1"))
            .isFalse();
        assertThat(UnreadRules.isUnread(new Date(T0 + 1000), new Date(T0), null, "normal-thread"))
            .isFalse();
        assertThat(UnreadRules.isUnread(new Date(T0 + 1000), new Date(T0), "  ", "th-1"))
            .isFalse();
    }

    @Test
    void 最新runId优先于thread前缀() {
        assertThat(UnreadRules.isBackgroundTurn("auto-9", "normal-thread")).isTrue();
        assertThat(UnreadRules.isBackgroundTurn("user-run", "auto-thread")).isFalse();
        assertThat(UnreadRules.isBackgroundTurn("  auto-9  ", "normal-thread")).isTrue();
        assertThat(UnreadRules.isBackgroundTurn(null, "  auto-7 ")).isTrue();
    }

    @Test
    void 时间相等或未晚于已读或缺少任一时间均不算未读() {
        assertThat(UnreadRules.isUnread(new Date(T0), new Date(T0), "auto-1", "th-1"))
            .as("同一时刻（消息刚写完就读）不算未读").isFalse();
        assertThat(UnreadRules.isUnread(new Date(T0 - 1000), new Date(T0), "auto-1", "th-1"))
            .isFalse();
        assertThat(UnreadRules.isUnread(null, new Date(T0), "auto-1", "th-1"))
            .as("最后消息时间为空不算未读").isFalse();
        assertThat(UnreadRules.isUnread(new Date(T0 + 1000), null, "auto-1", "th-1"))
            .as("从未已读（无 last_read_at）不算未读").isFalse();
        assertThat(UnreadRules.isUnread(new Date(T0 + 1000), new Date(T0), "auto-1", null))
            .isFalse();
        assertThat(UnreadRules.isUnread(null, null, null, null)).isFalse();
    }
}

package com.smartdock.assistant.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q5（2026-12-27 对齐 ZCode）每日工作摘要口径钉死：有活动判定 / 标题 / 正文 / 幂等键。
 * 纯函数层——定时任务与租户遍历的集成行为靠 {@code AssistantDailyDigestJobGateTest} 与活体验收。
 */
@Tag("local")
class AssistantDailyDigestJobTest {

    private static AssistantDailyDigestJob.DigestStats stats(long conversations, long messages, long activeUsers,
                                                             long runs, long success, long failed, long planned) {
        return new AssistantDailyDigestJob.DigestStats(conversations, messages, activeUsers, runs, success, failed, planned);
    }

    @Test
    void dedupKeyPerTenantPerUserPerDay() {
        String key = AssistantDailyDigestJob.dedupKey("000000", 1L, LocalDate.of(2026, 11, 3));
        assertThat(key).isEqualTo("digest:000000:1:20261103");
        // 不同日不同键（次日还会发）; 同日同键（锁漂移重跑不重复落通知）
        assertThat(AssistantDailyDigestJob.dedupKey("000000", 1L, LocalDate.of(2026, 11, 4)))
            .isNotEqualTo(key);
        assertThat(AssistantDailyDigestJob.dedupKey("000000", 1L, LocalDate.of(2026, 11, 3)))
            .isEqualTo(key);
    }

    @Test
    void hasActivity_OnlyWhenYesterdayHadConversationsMessagesOrRuns() {
        assertThat(AssistantDailyDigestJob.hasActivity(stats(0, 0, 0, 0, 0, 0, 0))).isFalse();
        // 只有今天计划运行、昨天没活动 → 安静日（不拿「计划」当活动）
        assertThat(AssistantDailyDigestJob.hasActivity(stats(0, 0, 0, 0, 0, 0, 3))).isFalse();
        assertThat(AssistantDailyDigestJob.hasActivity(stats(1, 0, 0, 0, 0, 0, 0))).isTrue();
        assertThat(AssistantDailyDigestJob.hasActivity(stats(0, 5, 2, 0, 0, 0, 0))).isTrue();
        assertThat(AssistantDailyDigestJob.hasActivity(stats(0, 0, 0, 1, 0, 1, 0))).isTrue();
    }

    @Test
    void titleOf_IsYesterdayInChineseMonthDay() {
        assertThat(AssistantDailyDigestJob.titleOf(LocalDate.of(2026, 12, 27))).isEqualTo("昨日工作摘要（12月27日）");
        assertThat(AssistantDailyDigestJob.titleOf(LocalDate.of(2027, 1, 1))).isEqualTo("昨日工作摘要（1月1日）");
    }

    @Test
    void contentOf_ListsAssistantUsageAndAutomationRuns() {
        String text = AssistantDailyDigestJob.contentOf(stats(3, 12, 2, 5, 4, 1, 2));
        assertThat(text).isEqualTo(
            "助手：新增会话 3 个，消息 12 条，活跃成员 2 人\n"
                + "自建任务：昨天运行 5 次（成功 4，失败 1 次）；今天计划运行 2 条");
        assertThat(text).doesNotContain("dcs").doesNotContain("SLA").doesNotContain("DEDUCT")
            .doesNotContain("error").doesNotContain("{");
    }
}

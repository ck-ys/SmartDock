package com.smartdock.profile.config;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 题4 站内通知人话化：复核超时提醒的正文逐字钉死（2026-10-30）。
 *
 * <p>原来的坑：正文直接拼 {@code Date} 对象，用户看到的是
 * 「最早一条入队于 Mon Oct 19 23:08:19 GMT+08:00 2026。」——中文通知里嵌英文长日期。</p>
 *
 * <p>2026-12-27（板 Q7 MSG-01）：去掉内部代号 {@code dcs} 与术语 {@code SLA}／「业务源」，
 * 历史源 dcs 显示为「业务事件」，其它源显示「数据源「X」」；健康告警正文同样换显示名。</p>
 */
@Tag("local")
class ProfileOpsJobTextTest {

    @Test
    void slaReminderUsesHumanReadableDate() {
        // 2026-10-19 23:08:19 GMT+8（现网那条旧通知的入队时间）
        Date earliest = new Date(1792422499000L);
        String content = ProfileOpsJob.slaReminderContent("dcs", 1, 7, earliest);
        assertThat(content).isEqualTo(
            "业务事件有 1 条低分复核已超过 7 天未处理，请尽快处理。最早一条入队于 2026-10-19 23:08。");
        // 英文星期/时区表述不许再出现；内部代号与术语不许出现
        assertThat(content).doesNotContain("GMT").doesNotContain("Mon ")
            .doesNotContain("dcs").doesNotContain("SLA").doesNotContain("业务源")
            .doesNotContain("DEDUCT").doesNotContain("error").doesNotContain("{");
    }

    @Test
    void slaReminderKeepsTrueCountAndRomansWithoutDate() {
        // 积压 300 条时正文必须是 300（旧实现 LIMIT 100 后数长度，会报「有 100 条」）
        String content = ProfileOpsJob.slaReminderContent("dcs", 300, 7, null);
        assertThat(content).isEqualTo("业务事件有 300 条低分复核已超过 7 天未处理，请尽快处理。");
        assertThat(content).doesNotContain("dcs").doesNotContain("SLA");
    }

    @Test
    void slaReminderShowsOtherSourceAsDisplayName() {
        String content = ProfileOpsJob.slaReminderContent("web", 2, 3, null);
        assertThat(content).isEqualTo("数据源「web」有 2 条低分复核已超过 3 天未处理，请尽快处理。");
        assertThat(content).doesNotContain("业务源").doesNotContain("SLA");
    }

    @Test
    void healthAlertUsesDisplayNameWithoutInternalCode() {
        String text = ProfileOpsJob.healthAlertContent("dcs", "任务失败率 6.25% 超过阈值 5%");
        assertThat(text).isEqualTo("业务事件 任务失败率 6.25% 超过阈值 5%");
        assertThat(text).doesNotContain("dcs").doesNotContain("SLA").doesNotContain("业务源")
            .doesNotContain("DEDUCT").doesNotContain("error").doesNotContain("{");

        String other = ProfileOpsJob.healthAlertContent("web", "去抖队列积压 5000 条 超过阈值 1000 条");
        assertThat(other).isEqualTo("数据源「web」 去抖队列积压 5000 条 超过阈值 1000 条");
    }
}

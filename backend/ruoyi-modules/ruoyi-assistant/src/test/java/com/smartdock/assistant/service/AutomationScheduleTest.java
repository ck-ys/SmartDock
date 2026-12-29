package com.smartdock.assistant.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 自动化日程纯函数单测（2026-11-05 自动化批·题4 乙）。
 *
 * <p>覆盖：每天/每周几的下一次计算（严格晚于基准）、未来 5 次预览、非法输入、
 * 每周几解析与去重、内置项不参与扫描。无 Spring 依赖，{@code -P local} 直跑。</p>
 */
@Tag("local")
class AutomationScheduleTest {

    // 2026-11-05 是周四
    private static final LocalDateTime THU_1000 = LocalDateTime.of(2026, 11, 5, 10, 0);

    @Test
    void dailyNextIsSameDayWhenTimeStillAhead() {
        assertThat(AutomationSchedule.next(THU_1000, "DAILY", "11:30", null))
            .isEqualTo(LocalDateTime.of(2026, 11, 5, 11, 30));
    }

    @Test
    void dailyNextRollsToTomorrowWhenTimePassed() {
        assertThat(AutomationSchedule.next(THU_1000, "DAILY", "09:00", null))
            .isEqualTo(LocalDateTime.of(2026, 11, 6, 9, 0));
    }

    @Test
    void nextIsStrictlyAfterBaseline() {
        LocalDateTime exactly = LocalDateTime.of(2026, 11, 5, 9, 0);
        assertThat(AutomationSchedule.next(exactly, "DAILY", "09:00", null))
            .isEqualTo(LocalDateTime.of(2026, 11, 6, 9, 0));
    }

    @Test
    void weeklyPicksConfiguredDay() {
        // 周四 10:00 起，下一个周一 = 11-09
        assertThat(AutomationSchedule.next(THU_1000, "WEEKLY", "09:00", "1"))
            .isEqualTo(LocalDateTime.of(2026, 11, 9, 9, 0));
    }

    @Test
    void weeklyPicksNearestConfiguredDay() {
        // 一三五：周四之后的第一个是周五 11-06
        assertThat(AutomationSchedule.next(THU_1000, "WEEKLY", "09:00", "1,3,5"))
            .isEqualTo(LocalDateTime.of(2026, 11, 6, 9, 0));
    }

    @Test
    void weeklyOnSameWeekdayRollsToNextWeek() {
        LocalDateTime mondayAt9 = LocalDateTime.of(2026, 11, 9, 9, 0);
        assertThat(AutomationSchedule.next(mondayAt9, "WEEKLY", "09:00", "1"))
            .isEqualTo(LocalDateTime.of(2026, 11, 16, 9, 0));
    }

    @Test
    void previewReturnsFiveUpcoming() {
        List<LocalDateTime> out = AutomationSchedule.preview(THU_1000, "WEEKLY", "09:00", "1,3,5", 5);
        assertThat(out).containsExactly(
            LocalDateTime.of(2026, 11, 6, 9, 0),
            LocalDateTime.of(2026, 11, 9, 9, 0),
            LocalDateTime.of(2026, 11, 11, 9, 0),
            LocalDateTime.of(2026, 11, 13, 9, 0),
            LocalDateTime.of(2026, 11, 16, 9, 0));
    }

    @Test
    void builtinNeverScheduledByScanner() {
        assertThat(AutomationSchedule.next(THU_1000, "BUILTIN", "08:00", null)).isNull();
    }

    @Test
    void validateRejectsBadTimeAndEmptyWeekdays() {
        assertThatThrownBy(() -> AutomationSchedule.validate("DAILY", "9:00", null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AutomationSchedule.validate("DAILY", "24:00", null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AutomationSchedule.validate("WEEKLY", "09:00", ""))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AutomationSchedule.validate("CRON", "09:00", null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parseWeekdaysDedupesAndSorts() {
        assertThat(AutomationSchedule.parseWeekdays("5,1,3,3,9,x"))
            .containsExactly(1, 3, 5);
    }

    @Test
    void describeInPlainLanguage() {
        assertThat(AutomationSchedule.describe("DAILY", "09:00", null)).isEqualTo("每天 09:00");
        assertThat(AutomationSchedule.describe("WEEKLY", "09:00", "1,3,5")).isEqualTo("每周一、三、五 09:00");
        assertThat(AutomationSchedule.describe("BUILTIN", null, null)).isEqualTo("每天 08:00");
    }

    // ── Q5（2026-12-27 对齐 ZCode）：每 N 分钟 / 小时 / 天 / 周 / 月 / 年 ──

    @Test
    void intervalValidateRequiresOneToTwoHundred() {
        for (String type : List.of("MINUTE", "HOUR", "DAY", "WEEK", "MONTH", "YEAR")) {
            String weekdays = "WEEK".equals(type) ? "1" : null;
            assertThatThrownBy(() -> AutomationSchedule.validate(type, "09:00", weekdays, null))
                .as(type + " 缺间隔").isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> AutomationSchedule.validate(type, "09:00", weekdays, 0))
                .as(type + " 0").isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> AutomationSchedule.validate(type, "09:00", weekdays, 201))
                .as(type + " 201").isInstanceOf(IllegalArgumentException.class);
            AutomationSchedule.validate(type, "09:00", weekdays, 1);
            AutomationSchedule.validate(type, "09:00", weekdays, 200);
        }
        // 每天 / 每周不带间隔
        AutomationSchedule.validate("DAILY", "09:00", null, null);
        AutomationSchedule.validate("WEEKLY", "09:00", "1", null);
        assertThatThrownBy(() -> AutomationSchedule.validate("HOUR", "9:00", null, 2))
            .as("间隔类型时间仍要 HH:mm").isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void minuteGridIsAlignedToAnchorTimeAndStrictlyAfter() {
        // 09:00 起每 15 分钟：10:07:30 之后的第一格是 10:15；正好落在格子上取下一格
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 10, 7, 30), "MINUTE", "09:00", null, 15, null))
            .isEqualTo(LocalDateTime.of(2026, 11, 5, 10, 15));
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 10, 15), "MINUTE", "09:00", null, 15, null))
            .isEqualTo(LocalDateTime.of(2026, 11, 5, 10, 30));
        // 09:05 起每 7 分钟：格子是 :05 :12 :19 …（相位跟锚点时间走）
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 10, 0), "MINUTE", "09:05", null, 7, null))
            .isEqualTo(LocalDateTime.of(2026, 11, 5, 10, 1));
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 10, 6), "MINUTE", "09:05", null, 7, null))
            .isEqualTo(LocalDateTime.of(2026, 11, 5, 10, 8));
        // 迟到 40 分钟再算下一格，仍落在同一套格子上（不按「上次 + N」漂移）
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 10, 55), "MINUTE", "09:00", null, 15, null))
            .isEqualTo(LocalDateTime.of(2026, 11, 5, 11, 0));
    }

    @Test
    void hourGridIsAlignedToAnchorTimeAndRestartsNextDay() {
        // 每天 09:00 起每 2 小时：09 11 … 21 23，之后到第二天 09:00
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 10, 30), "HOUR", "09:00", null, 2, null))
            .isEqualTo(LocalDateTime.of(2026, 11, 5, 11, 0));
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 22, 59), "HOUR", "09:00", null, 2, null))
            .isEqualTo(LocalDateTime.of(2026, 11, 5, 23, 0));
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 23, 0), "HOUR", "09:00", null, 2, null))
            .isEqualTo(LocalDateTime.of(2026, 11, 6, 9, 0));
        // 当天起点还没到 → 当天起点那一格
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 7, 0), "HOUR", "09:00", null, 5, null))
            .isEqualTo(LocalDateTime.of(2026, 11, 5, 9, 0));
    }

    @Test
    void bigIntervalNeverSpillsPastMidnight() {
        // 每 200 分钟 09:00 起：09:00 / 12:20 / 15:40 / 19:00 / 22:20，再下一格跨天 → 第二天 09:00
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 23, 50), "MINUTE", "09:00", null, 200, null))
            .isEqualTo(LocalDateTime.of(2026, 11, 6, 9, 0));
        assertThat(AutomationSchedule.preview(LocalDateTime.of(2026, 11, 5, 8, 0), "MINUTE", "09:00", null, 200, 6))
            .containsExactly(
                LocalDateTime.of(2026, 11, 5, 9, 0),
                LocalDateTime.of(2026, 11, 5, 12, 20),
                LocalDateTime.of(2026, 11, 5, 15, 40),
                LocalDateTime.of(2026, 11, 5, 19, 0),
                LocalDateTime.of(2026, 11, 5, 22, 20),
                LocalDateTime.of(2026, 11, 6, 9, 0));
    }

    @Test
    void dayIntervalFollowsAnchorDateCadence() {
        LocalDate anchor = LocalDate.of(2026, 11, 1);
        // 节奏日 11-01 / 11-04 / 11-07 …
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 10, 0), "DAY", "09:00", null, 3, anchor))
            .isEqualTo(LocalDateTime.of(2026, 11, 7, 9, 0));
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 4, 10, 0), "DAY", "09:00", null, 3, anchor))
            .isEqualTo(LocalDateTime.of(2026, 11, 7, 9, 0));
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 4, 8, 0), "DAY", "09:00", null, 3, anchor))
            .isEqualTo(LocalDateTime.of(2026, 11, 4, 9, 0));
        // 锚点缺省 = after 当天
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 8, 0), "DAY", "09:00", null, 1, null))
            .isEqualTo(LocalDateTime.of(2026, 11, 5, 9, 0));
    }

    @Test
    void weekIntervalRequiresSelectedWeekdays() {
        // Q1.6：每 N 周必须选周几，否则保存后永远不跑
        assertThatThrownBy(() -> AutomationSchedule.validate("WEEK", "09:00", null, 2))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("每 2 周");
        assertThatThrownBy(() -> AutomationSchedule.validate("WEEK", "09:00", "", 2))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AutomationSchedule.validate("WEEK", "09:00", "x,9", 2))
            .isInstanceOf(IllegalArgumentException.class);
        AutomationSchedule.validate("WEEK", "09:00", "1,3", 2);

        // 选了周几后，节奏周内只落在所选周几上
        LocalDate anchor = LocalDate.of(2026, 11, 2);
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 10, 0), "WEEK", "09:00", "1,3", 2, anchor))
            .isEqualTo(LocalDateTime.of(2026, 11, 16, 9, 0));
    }

    @Test
    void weekIntervalUsesAnchorWeekdayWhenNoneSelected() {
        // 锚点 2026-11-02（周一）、每 2 周、没选周几 → 隔周的周一
        LocalDate anchor = LocalDate.of(2026, 11, 2);
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 10, 0), "WEEK", "09:00", null, 2, anchor))
            .isEqualTo(LocalDateTime.of(2026, 11, 16, 9, 0));
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 16, 10, 0), "WEEK", "09:00", null, 2, anchor))
            .isEqualTo(LocalDateTime.of(2026, 11, 30, 9, 0));
        // 选了周三、周五：只落在节奏周（11-02 那周 / 11-16 那周）里的周三或周五
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 9, 10, 0), "WEEK", "09:00", "3,5", 2, anchor))
            .isEqualTo(LocalDateTime.of(2026, 11, 18, 9, 0));
    }

    @Test
    void monthIntervalClampsDayToEndOfMonth() {
        // 锚点 1-31、每月：2 月落到 28 日（2026 非闰年），3 月回到 31 日
        LocalDate anchor = LocalDate.of(2026, 1, 31);
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 1, 31, 10, 0), "MONTH", "09:00", null, 1, anchor))
            .isEqualTo(LocalDateTime.of(2026, 2, 28, 9, 0));
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 2, 28, 10, 0), "MONTH", "09:00", null, 1, anchor))
            .isEqualTo(LocalDateTime.of(2026, 3, 31, 9, 0));
        // 每 2 个月：节奏月 1 月 / 3 月 / 5 月 …
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 3, 15, 10, 0), "MONTH", "09:00", null, 2, anchor))
            .isEqualTo(LocalDateTime.of(2026, 3, 31, 9, 0));
    }

    @Test
    void yearIntervalFollowsAnchorDate() {
        LocalDate anchor = LocalDate.of(2025, 3, 10);
        assertThat(AutomationSchedule.next(LocalDateTime.of(2026, 11, 5, 10, 0), "YEAR", "09:00", null, 2, anchor))
            .isEqualTo(LocalDateTime.of(2027, 3, 10, 9, 0));
        assertThat(AutomationSchedule.next(LocalDateTime.of(2027, 3, 10, 8, 0), "YEAR", "09:00", null, 2, anchor))
            .isEqualTo(LocalDateTime.of(2027, 3, 10, 9, 0));
    }

    @Test
    void intervalWithoutValidIntervalOrAnchorNeverSchedules() {
        // 间隔非法：算不出下次（validate 早已挡在入口，这里是兜底，不许静默当成每 1）
        assertThat(AutomationSchedule.next(THU_1000, "DAY", "09:00", null, null, LocalDate.of(2026, 11, 1))).isNull();
        assertThat(AutomationSchedule.next(THU_1000, "DAY", "09:00", null, 0, LocalDate.of(2026, 11, 1))).isNull();
    }

    @Test
    void previewForIntervalTypesIsMonotonic() {
        assertThat(AutomationSchedule.preview(THU_1000, "MINUTE", "09:00", null, 20, 3))
            .containsExactly(
                LocalDateTime.of(2026, 11, 5, 10, 20),
                LocalDateTime.of(2026, 11, 5, 10, 40),
                LocalDateTime.of(2026, 11, 5, 11, 0));
        assertThat(AutomationSchedule.preview(THU_1000, "DAY", "09:00", null, 2, LocalDate.of(2026, 11, 4), 3))
            .containsExactly(
                LocalDateTime.of(2026, 11, 6, 9, 0),
                LocalDateTime.of(2026, 11, 8, 9, 0),
                LocalDateTime.of(2026, 11, 10, 9, 0));
    }

    @Test
    void describeIntervalInPlainLanguage() {
        assertThat(AutomationSchedule.describe("MINUTE", "09:05", null, 15)).isEqualTo("每 15 分钟（09:05 起）");
        assertThat(AutomationSchedule.describe("HOUR", "09:00", null, 2)).isEqualTo("每 2 小时（09:00 起）");
        assertThat(AutomationSchedule.describe("DAY", "09:00", null, 3)).isEqualTo("每 3 天 09:00");
        assertThat(AutomationSchedule.describe("WEEK", "09:00", null, 2)).isEqualTo("每 2 周 09:00");
        assertThat(AutomationSchedule.describe("WEEK", "09:00", "1,3", 2)).isEqualTo("每 2 周 周一、周三 09:00");
        assertThat(AutomationSchedule.describe("MONTH", "09:00", null, 6)).isEqualTo("每 6 个月 09:00");
        assertThat(AutomationSchedule.describe("MONTH", "09:00", null, 1)).isEqualTo("每月 09:00");
        assertThat(AutomationSchedule.describe("YEAR", "09:00", null, 1)).isEqualTo("每年 09:00");
    }
}

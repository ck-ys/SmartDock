package com.smartdock.assistant.service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 自动化日程纯函数（2026-11-05 拍板 题4 乙：每天/每周几 + 时刻，不碰 cron；
 * 2026-12-27 对齐 ZCode Q5：补「每 N 分钟 / 小时 / 天 / 周 / 月 / 年」，间隔 1–200）。
 *
 * <p>全部按 {@code Asia/Shanghai} 墙上时间算（该时区无夏令时，LocalDateTime 直接加减安全）；
 * 「下次」一律严格晚于给定时刻——创建时传 now，到点那一刻不会自己又算成同一时刻。</p>
 *
 * <p>间隔类型（Q5）：分钟 / 小时是「每天 HH:mm 起、每 N 一格，到当天结束」（从给的时刻数起，
 * 不随某次迟到漂移）；天 / 周 / 月 / 年以 {@code anchorDate}（新建当天；改了调度 = 改的那天）为第 0 期，
 * 按 N 的整数倍落在锚点节奏上——每次重算都从同一个锚点数起，不会因为「从 now 起找下一个时刻」退化成每天都跑。</p>
 *
 * <p>无 Spring 依赖，{@code @Tag("local")} 单测直调。</p>
 */
public final class AutomationSchedule {

    public static final String DAILY = "DAILY";
    public static final String WEEKLY = "WEEKLY";
    public static final String BUILTIN = "BUILTIN";
    /** Q5 间隔类型（2026-12-27 对齐 ZCode）：每 N 分钟 / 小时 / 天 / 周 / 月 / 年 */
    public static final String MINUTE = "MINUTE";
    public static final String HOUR = "HOUR";
    public static final String DAY = "DAY";
    public static final String WEEK = "WEEK";
    public static final String MONTH = "MONTH";
    public static final String YEAR = "YEAR";

    /** 每人自建条数上限（题3 甲） */
    public static final int MAX_PER_USER = 5;
    /** 连续失败达到此次数自动停用（题6 甲） */
    public static final int FAILURE_LIMIT = 3;
    /** 补跑窗口：迟到超过 6 小时记 MISSED 不补跑 */
    public static final Duration CATCH_UP_WINDOW = Duration.ofHours(6);
    /** 运行超时（悬挂 RUNNING 收口阈值） */
    public static final Duration RUN_TIMEOUT = Duration.ofMinutes(15);
    /** Q5：间隔取值范围（含两端） */
    public static final int INTERVAL_MIN = 1;
    public static final int INTERVAL_MAX = 200;

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final char[] WEEK_CN = {'一', '二', '三', '四', '五', '六', '日'};
    private static final Set<String> INTERVAL_TYPES = Set.of(MINUTE, HOUR, DAY, WEEK, MONTH, YEAR);

    private AutomationSchedule() {
    }

    /** 是否 Q5 间隔类型 */
    public static boolean isInterval(String type) {
        return type != null && INTERVAL_TYPES.contains(type);
    }

    /** 校验日程配置；不合法抛 IllegalArgumentException（service 转 400） */
    public static void validate(String type, String time, String weekdays) {
        validate(type, time, weekdays, null);
    }

    /** 校验日程配置（Q5：间隔类型必须带 1–200 的整数间隔）；不合法抛 IllegalArgumentException */
    public static void validate(String type, String time, String weekdays, Integer interval) {
        if (BUILTIN.equals(type)) {
            return;
        }
        if (!DAILY.equals(type) && !WEEKLY.equals(type) && !isInterval(type)) {
            throw new IllegalArgumentException("日程类型只能是每天、每周或每 N（分钟 / 小时 / 天 / 周 / 月 / 年）");
        }
        if (time == null || !time.matches("^([01]\\d|2[0-3]):[0-5]\\d$")) {
            throw new IllegalArgumentException("执行时间格式须为 HH:mm");
        }
        if (isInterval(type) && !intervalOk(interval)) {
            throw new IllegalArgumentException("间隔要填 " + INTERVAL_MIN + "–" + INTERVAL_MAX + " 的整数");
        }
        if (WEEKLY.equals(type) && parseWeekdays(weekdays).isEmpty()) {
            throw new IllegalArgumentException("每周执行至少要选一天");
        }
        // Q1.6：每 N 周和每周一样必须选周几，否则保存后永远不跑
        if (WEEK.equals(type) && parseWeekdays(weekdays).isEmpty()) {
            throw new IllegalArgumentException("每 " + interval + " 周执行至少要选一天");
        }
    }

    /** Q1.6：周类型（每周 / 每 N 周）要保留并校验周几 */
    public static boolean needsWeekdays(String type) {
        return WEEKLY.equals(type) || WEEK.equals(type);
    }

    /** Q5：间隔是否合法（1–200 的整数） */
    public static boolean intervalOk(Integer interval) {
        return interval != null && interval >= INTERVAL_MIN && interval <= INTERVAL_MAX;
    }

    /** Q5：天 / 周 / 月 / 年按「锚点日 + N 的整数倍」数节奏；分钟 / 小时是固定格子，不需要锚点 */
    public static boolean needsAnchor(String type) {
        return DAY.equals(type) || WEEK.equals(type) || MONTH.equals(type) || YEAR.equals(type);
    }

    /**
     * 下一次执行时刻（严格晚于 {@code after}）；每天 / 每周 / 内置走这条。
     *
     * @return BUILTIN 或配置为空时返回 null（内置项走自己的 08:00 任务，不参与扫描）
     */
    public static LocalDateTime next(LocalDateTime after, String type, String time, String weekdays) {
        return next(after, type, time, weekdays, null, null);
    }

    /**
     * 下一次执行时刻（严格晚于 {@code after}）。
     *
     * @param interval   Q5 间隔（仅间隔类型用）
     * @param anchorDate Q5 锚点日（天 / 周 / 月 / 年按锚点数节奏；null 用 {@code after} 当天）
     */
    public static LocalDateTime next(LocalDateTime after, String type, String time, String weekdays,
                                     Integer interval, LocalDate anchorDate) {
        if (after == null || BUILTIN.equals(type) || time == null) {
            return null;
        }
        LocalTime at;
        try {
            at = LocalTime.parse(time, HH_MM);
        } catch (RuntimeException e) {
            return null;
        }
        if (DAILY.equals(type)) {
            LocalDateTime candidate = after.toLocalDate().atTime(at);
            return candidate.isAfter(after) ? candidate : candidate.plusDays(1);
        }
        if (WEEKLY.equals(type)) {
            Set<Integer> days = parseWeekdays(weekdays);
            if (days.isEmpty()) {
                return null;
            }
            for (int i = 0; i <= 7; i++) {
                LocalDate date = after.toLocalDate().plusDays(i);
                if (!days.contains(date.getDayOfWeek().getValue())) {
                    continue;
                }
                LocalDateTime candidate = date.atTime(at);
                if (candidate.isAfter(after)) {
                    return candidate;
                }
            }
            return null;
        }
        if (isInterval(type) && intervalOk(interval)) {
            return nextInterval(after, type, at, interval, weekdays, anchorDate == null ? after.toLocalDate() : anchorDate);
        }
        return null;
    }

    /**
     * Q5 间隔类型的下一次：分钟 / 小时是「每天 HH:mm 起、每 N 一格，到当天结束」的格子（从给的时刻数起，
     * 不随某次迟到漂移；过了当天的最后一格就到第二天的 HH:mm）；天 / 周 / 月 / 年按锚点数节奏。
     */
    private static LocalDateTime nextInterval(LocalDateTime after, String type, LocalTime at, int n,
                                              String weekdays, LocalDate anchor) {
        if (MINUTE.equals(type)) {
            return nextDailyGrid(after, at, n, ChronoUnit.MINUTES);
        }
        if (HOUR.equals(type)) {
            return nextDailyGrid(after, at, n, ChronoUnit.HOURS);
        }
        if (DAY.equals(type)) {
            long elapsed = ChronoUnit.DAYS.between(anchor, after.toLocalDate());
            long base = Math.floorDiv(elapsed, n) * n;
            LocalDateTime candidate = anchor.plusDays(base).atTime(at);
            return candidate.isAfter(after) ? candidate : anchor.plusDays(base + n).atTime(at);
        }
        if (WEEK.equals(type)) {
            Set<Integer> days = parseWeekdays(weekdays);
            if (days.isEmpty()) {
                // 没选周几：以锚点当天所在周几为准
                days = Set.of(anchor.getDayOfWeek().getValue());
            }
            long elapsed = ChronoUnit.WEEKS.between(anchor, after.toLocalDate());
            LocalDate weekStart = anchor.plusWeeks(Math.floorDiv(elapsed, n) * n);
            for (int cycle = 0; cycle < 2; cycle++) {
                LocalDate base = weekStart.plusWeeks((long) cycle * n);
                for (int off = 0; off < 7; off++) {
                    LocalDate date = base.plusDays(off);
                    if (!days.contains(date.getDayOfWeek().getValue())) {
                        continue;
                    }
                    LocalDateTime candidate = date.atTime(at);
                    if (candidate.isAfter(after)) {
                        return candidate;
                    }
                }
            }
            return null;
        }
        if (MONTH.equals(type)) {
            long elapsed = ChronoUnit.MONTHS.between(anchor.withDayOfMonth(1), after.toLocalDate().withDayOfMonth(1));
            long base = Math.floorDiv(elapsed, n) * n;
            LocalDateTime candidate = plusMonthsClamped(anchor, base).atTime(at);
            return candidate.isAfter(after) ? candidate : plusMonthsClamped(anchor, base + n).atTime(at);
        }
        if (YEAR.equals(type)) {
            long elapsed = after.getYear() - anchor.getYear();
            long base = Math.floorDiv(elapsed, n) * n;
            LocalDateTime candidate = anchor.plusYears(base).atTime(at);
            return candidate.isAfter(after) ? candidate : anchor.plusYears(base + n).atTime(at);
        }
        return null;
    }

    /** 锚点日加 N 个月，日超出目标月时取月末（1-31 → 2 月 28 / 29 日） */
    private static LocalDate plusMonthsClamped(LocalDate anchor, long months) {
        LocalDate monthStart = anchor.withDayOfMonth(1).plusMonths(months);
        int last = YearMonth.from(monthStart).lengthOfMonth();
        return monthStart.withDayOfMonth(Math.min(anchor.getDayOfMonth(), last));
    }

    /**
     * 当天 {@code at} 起每 {@code n} 个 {@code unit} 一格，取严格晚于 {@code after} 的第一格；
     * 当天已经没有格子（最后一格已过或下一格跨到第二天）就取第二天 {@code at}。
     */
    private static LocalDateTime nextDailyGrid(LocalDateTime after, LocalTime at, int n, ChronoUnit unit) {
        LocalDate start = after.toLocalDate();
        for (int day = 0; day < 2; day++) {
            LocalDateTime first = start.plusDays(day).atTime(at);
            long passed = unit.between(first, after);
            LocalDateTime candidate = first.plus(passed < 0 ? 0 : (passed / n + 1) * n, unit);
            if (candidate.toLocalDate().equals(first.toLocalDate())) {
                return candidate;
            }
        }
        return null;
    }

    /** 未来 N 次预览（新建/编辑页展示，题1 乙「先跑一次 + 预览」） */
    public static List<LocalDateTime> preview(LocalDateTime after, String type, String time,
                                              String weekdays, int count) {
        return preview(after, type, time, weekdays, null, count);
    }

    /** 未来 N 次预览（新建页：锚点 = 预览当天） */
    public static List<LocalDateTime> preview(LocalDateTime after, String type, String time,
                                              String weekdays, Integer interval, int count) {
        return preview(after, type, time, weekdays, interval, after.toLocalDate(), count);
    }

    /** 未来 N 次预览（Q5：天 / 周 / 月 / 年按同一锚点数节奏；{@code anchorDate} null = 预览当天） */
    public static List<LocalDateTime> preview(LocalDateTime after, String type, String time,
                                              String weekdays, Integer interval, LocalDate anchorDate, int count) {
        List<LocalDateTime> out = new ArrayList<>();
        if (count <= 0) {
            return out;
        }
        LocalDateTime cursor = after;
        LocalDate anchor = anchorDate == null ? after.toLocalDate() : anchorDate;
        for (int i = 0; i < count; i++) {
            LocalDateTime n = next(cursor, type, time, weekdays, interval, anchor);
            if (n == null) {
                break;
            }
            out.add(n);
            cursor = n;
        }
        return out;
    }

    /** 人话日程（通知标题/卡片兜底用）：每天 09:00 / 每周一、三 09:00 */
    public static String describe(String type, String time, String weekdays) {
        return describe(type, time, weekdays, null);
    }

    /** 人话日程（Q5：每 2 小时 / 每 3 天 09:00 …） */
    public static String describe(String type, String time, String weekdays, Integer interval) {
        if (BUILTIN.equals(type)) {
            return "每天 08:00";
        }
        if (isInterval(type)) {
            int n = interval == null ? 1 : interval;
            String unit = switch (type) {
                case MINUTE -> "分钟";
                case HOUR -> "小时";
                case DAY -> "天";
                case WEEK -> "周";
                case MONTH -> n == 1 ? "月" : "个月";
                case YEAR -> "年";
                default -> "";
            };
            String head = n == 1 ? "每" + unit : "每 " + n + " " + unit;
            if (MINUTE.equals(type) || HOUR.equals(type)) {
                return time == null ? head : head + "（" + time + " 起）";
            }
            if (WEEK.equals(type)) {
                Set<Integer> days = parseWeekdays(weekdays);
                if (!days.isEmpty()) {
                    StringBuilder sb = new StringBuilder(head).append(' ');
                    boolean first = true;
                    for (int d : days) {
                        if (!first) {
                            sb.append('、');
                        }
                        sb.append("周").append(WEEK_CN[d - 1]);
                        first = false;
                    }
                    return sb.append(' ').append(time).toString();
                }
            }
            return head + " " + time;
        }
        if (time == null) {
            return "未设置时间";
        }
        if (DAILY.equals(type)) {
            return "每天 " + time;
        }
        Set<Integer> days = parseWeekdays(weekdays);
        if (days.isEmpty()) {
            return "每周 " + time;
        }
        StringBuilder sb = new StringBuilder("每周");
        boolean first = true;
        for (int d : days) {
            if (!first) {
                sb.append('、');
            }
            sb.append(WEEK_CN[d - 1]);
            first = false;
        }
        return sb.append(' ').append(time).toString();
    }

    /** 解析每周几；忽略非法片段，去重升序 */
    public static Set<Integer> parseWeekdays(String raw) {
        Set<Integer> out = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        List<Integer> parsed = new ArrayList<>();
        for (String part : raw.split("[,，\\s]+")) {
            if (part.isBlank()) {
                continue;
            }
            try {
                int d = Integer.parseInt(part.trim());
                if (d >= 1 && d <= 7 && !parsed.contains(d)) {
                    parsed.add(d);
                }
            } catch (NumberFormatException ignore) {
                // 非法片段直接丢弃，不阻断保存（前端只可能传 1-7）
            }
        }
        parsed.sort(Integer::compareTo);
        out.addAll(parsed);
        return out;
    }
}

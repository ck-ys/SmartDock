package com.smartdock.analytics.engine;

import com.smartdock.analytics.mapper.AnalyticsDailyMapper;
import com.smartdock.analytics.mapper.AnalyticsEventMapper;
import com.smartdock.profile.event.ProfileSources;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 活跃分析范围口径：显示区间按所选天数裁剪，但滚动周活/月活必须能回看区间前 29 天。
 * 固定相对日期验证 7 / 30 / 90 天共有点一致与边界日期。
 */
@Tag("local")
class AnalyticsActivityRangeTest {

    private AnalyticsEventMapper eventMapper;
    private AnalyticsDailyMapper dailyMapper;
    private AnalyticsService service;
    private MockedStatic<TenantHelper> tenantStatic;

    @BeforeEach
    void setUp() {
        eventMapper = mock(AnalyticsEventMapper.class);
        dailyMapper = mock(AnalyticsDailyMapper.class);
        service = new AnalyticsService(
            eventMapper, null, dailyMapper, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null);
        tenantStatic = mockStatic(TenantHelper.class);
        tenantStatic.when(TenantHelper::getTenantId).thenReturn("t-test");
    }

    @AfterEach
    void tearDown() {
        tenantStatic.close();
    }

    private static Map<String, Object> row(LocalDate day, String visitor) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("day", day.toString());
        m.put("visitorKey", visitor);
        return m;
    }

    private void stubRows(List<Map<String, Object>> all) {
        when(eventMapper.selectDailyActiveVisitors(eq("t-test"), eq(ProfileSources.UNIFIED), any(Date.class), any(Date.class)))
            .thenAnswer(inv -> {
                Date from = inv.getArgument(2);
                Date to = inv.getArgument(3);
                LocalDate f = from.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
                LocalDate t = to.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
                List<Map<String, Object>> out = new ArrayList<>();
                for (Map<String, Object> r : all) {
                    LocalDate d = LocalDate.parse(String.valueOf(r.get("day")));
                    if (!d.isBefore(f) && d.isBefore(t)) {
                        out.add(r);
                    }
                }
                return out;
            });
        when(dailyMapper.selectTrend(eq("t-test"), eq(ProfileSources.UNIFIED), any(Date.class), any(Date.class)))
            .thenReturn(new ArrayList<>());
    }

    @Test
    void fetchesTwentyNineExtraDaysAndTrimsSeriesToDisplayWindow() {
        LocalDate today = LocalDate.now();
        LocalDate displayFrom = today.minusDays(6);
        LocalDate historyFrom = displayFrom.minusDays(29);
        LocalDate farther = displayFrom.minusDays(30);

        List<Map<String, Object>> rows = List.of(
            row(farther, "far"),
            row(historyFrom, "edge"),
            row(displayFrom.minusDays(6), "weekEdge"),
            row(displayFrom, "v1"),
            row(displayFrom, "v1"),
            row(today.minusDays(1), "v2"),
            row(today, "v1"));
        stubRows(rows);

        List<Map<String, Object>> trend = new ArrayList<>();
        Map<String, Object> zeroTail = new LinkedHashMap<>();
        zeroTail.put("statDate", today.toString());
        zeroTail.put("newVisitors", 0L);
        zeroTail.put("returningVisitors", 0L);
        Map<String, Object> mixDay = new LinkedHashMap<>();
        mixDay.put("statDate", today.minusDays(1).toString());
        mixDay.put("newVisitors", 3L);
        mixDay.put("returningVisitors", 18L);
        trend.add(mixDay);
        trend.add(zeroTail);
        when(dailyMapper.selectTrend(eq("t-test"), eq(ProfileSources.UNIFIED), any(Date.class), any(Date.class)))
            .thenReturn(trend);

        Map<String, Object> out = service.activity(ProfileSources.UNIFIED, 7);

        ArgumentCaptor<Date> fromCap = ArgumentCaptor.forClass(Date.class);
        ArgumentCaptor<Date> toCap = ArgumentCaptor.forClass(Date.class);
        verify(eventMapper).selectDailyActiveVisitors(eq("t-test"), eq(ProfileSources.UNIFIED), fromCap.capture(), toCap.capture());
        Date expectedHistoryFrom = Date.from(historyFrom.atStartOfDay(ZoneId.systemDefault()).toInstant());
        assertThat(fromCap.getValue()).isEqualTo(expectedHistoryFrom);
        assertThat(toCap.getValue()).isEqualTo(Date.from(today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant()));

        @SuppressWarnings("unchecked")
        List<String> dayListOut = (List<String>) out.get("dayList");
        assertThat(dayListOut)
            .containsExactly(displayFrom.toString(), today.minusDays(1).toString(), today.toString());
        assertThat(out.get("from")).isEqualTo(displayFrom.toString());
        assertThat(out.get("to")).isEqualTo(today.toString());
        assertThat(out.get("days")).isEqualTo(7);

        @SuppressWarnings("unchecked")
        List<Long> wau = (List<Long>) out.get("wau");
        @SuppressWarnings("unchecked")
        List<Long> mau = (List<Long>) out.get("mau");
        @SuppressWarnings("unchecked")
        List<Double> sticky = (List<Double>) out.get("sticky");
        assertThat(wau).containsExactly(2L, 2L, 2L);
        assertThat(mau).containsExactly(3L, 3L, 3L);
        assertThat(sticky).containsExactly(33.3, 33.3, 33.3);

        Map<?, ?> latest = (Map<?, ?>) out.get("latest");
        assertThat(latest.get("dau")).isEqualTo(1L);
        assertThat(latest.get("wau")).isEqualTo(2L);
        assertThat(latest.get("mau")).isEqualTo(3L);
        assertThat(latest.get("sticky")).isEqualTo(33.3);

        Map<?, ?> mixOut = (Map<?, ?>) out.get("newVsReturning");
        assertThat(mixOut.get("statDate")).isEqualTo(today.minusDays(1).toString());
        assertThat(mixOut.get("newVisitors")).isEqualTo(3L);
        assertThat(mixOut.get("returningVisitors")).isEqualTo(18L);

        ArgumentCaptor<Date> trendFrom = ArgumentCaptor.forClass(Date.class);
        ArgumentCaptor<Date> trendTo = ArgumentCaptor.forClass(Date.class);
        verify(dailyMapper).selectTrend(eq("t-test"), eq(ProfileSources.UNIFIED), trendFrom.capture(), trendTo.capture());
        assertThat(trendFrom.getValue()).isEqualTo(Date.from(displayFrom.atStartOfDay(ZoneId.systemDefault()).toInstant()));
        // 日汇总 SQL 使用 BETWEEN，结束日期也会计入。
        assertThat(trendTo.getValue()).isEqualTo(Date.from(today.atStartOfDay(ZoneId.systemDefault()).toInstant()));
    }

    @Test
    void historyAloneDoesNotProduceLatestOrChartPoints() {
        stubRows(List.of(row(LocalDate.now().minusDays(7), "previous")));
        Map<String, Object> out = service.activity(ProfileSources.UNIFIED, 7);

        for (String key : List.of("dayList", "dau", "wau", "mau", "sticky")) {
            assertThat((List<?>) out.get(key)).as(key).isEmpty();
        }
        assertThat(((Map<?, ?>) out.get("latest")).values()).hasSize(4).containsOnlyNulls();
        assertThat((Map<?, ?>) out.get("newVsReturning")).isEmpty();
    }

    @Test
    void sevenThirtyNinetyAnd365ShareSameDayValuesAndRespectBoundaryHistory() {
        LocalDate today = LocalDate.now();
        List<Map<String, Object>> all = new ArrayList<>();
        for (int i = 0; i <= 118; i++) {
            all.add(row(today.minusDays(i), "base"));
        }
        all.add(row(today.minusDays(118), "edge90"));
        all.add(row(today.minusDays(90), "mid90"));
        all.add(row(today.minusDays(58), "edge30"));
        all.add(row(today.minusDays(35), "edge7"));
        all.add(row(today.minusDays(10), "mid"));
        all.add(row(today.minusDays(1), "recent"));
        all.add(row(today, "todayOnly"));
        stubRows(all);

        Map<String, Object> r7 = service.activity(ProfileSources.UNIFIED, 7);
        Map<String, Object> r30 = service.activity(ProfileSources.UNIFIED, 30);
        Map<String, Object> r90 = service.activity(ProfileSources.UNIFIED, 90);
        Map<String, Object> r365 = service.activity(ProfileSources.UNIFIED, 365);

        assertThat(r365.get("days")).isEqualTo(90);
        assertThat(r365.get("from")).isEqualTo(today.minusDays(89).toString());
        assertThat(r365.get("to")).isEqualTo(today.toString());

        // 同一天（today-6）在 7 / 30 / 90 三个窗口里 DAU/WAU/MAU/粘性完全一致
        @SuppressWarnings("unchecked")
        List<String> dayList7 = (List<String>) r7.get("dayList");
        @SuppressWarnings("unchecked")
        List<String> dayList30 = (List<String>) r30.get("dayList");
        @SuppressWarnings("unchecked")
        List<String> dayList90 = (List<String>) r90.get("dayList");
        assertThat(dayList7).containsExactly(
            today.minusDays(6).toString(), today.minusDays(5).toString(), today.minusDays(4).toString(),
            today.minusDays(3).toString(), today.minusDays(2).toString(), today.minusDays(1).toString(),
            today.toString());
        assertThat(dayList30).hasSize(30);
        assertThat(dayList90).hasSize(90);
        assertThat(dayList30.get(0)).isEqualTo(today.minusDays(29).toString());
        assertThat(dayList90.get(0)).isEqualTo(today.minusDays(89).toString());

        @SuppressWarnings("unchecked")
        List<Long> wau7 = (List<Long>) r7.get("wau");
        @SuppressWarnings("unchecked")
        List<Long> mau7 = (List<Long>) r7.get("mau");
        @SuppressWarnings("unchecked")
        List<Double> sticky7 = (List<Double>) r7.get("sticky");
        @SuppressWarnings("unchecked")
        List<Long> wau30 = (List<Long>) r30.get("wau");
        @SuppressWarnings("unchecked")
        List<Long> mau30 = (List<Long>) r30.get("mau");
        @SuppressWarnings("unchecked")
        List<Double> sticky30 = (List<Double>) r30.get("sticky");
        @SuppressWarnings("unchecked")
        List<Long> wau90 = (List<Long>) r90.get("wau");
        @SuppressWarnings("unchecked")
        List<Long> mau90 = (List<Long>) r90.get("mau");
        @SuppressWarnings("unchecked")
        List<Double> sticky90 = (List<Double>) r90.get("sticky");

        // today-6 在三个窗口的索引：7 天为 0；30 天为 23；90 天为 83
        assertThat(wau7.get(0)).isEqualTo(wau30.get(23)).isEqualTo(wau90.get(83));
        assertThat(mau7.get(0)).isEqualTo(mau30.get(23)).isEqualTo(mau90.get(83));
        assertThat(sticky7.get(0)).isEqualTo(sticky30.get(23)).isEqualTo(sticky90.get(83));

        // 最早显示日必须能回看满 29 天：7 天含 edge7，30 天含 edge30，90 天含 edge90
        assertThat(mau7.get(0)).isEqualTo(3L);   // base + edge7 + mid
        assertThat(mau30.get(23)).isEqualTo(3L);
        assertThat(mau90.get(83)).isEqualTo(3L);
        assertThat(sticky7.get(0)).isEqualTo(33.3);
        assertThat(sticky30.get(23)).isEqualTo(33.3);
        assertThat(sticky90.get(83)).isEqualTo(33.3);

        // 最早显示日必须能回看满 29 天：30 天最早含 edge30，90 天最早含 edge90
        assertThat(mau30.get(0)).isEqualTo(3L);
        assertThat(mau90.get(0)).isEqualTo(3L);
        assertThat(wau30.get(0)).isEqualTo(2L);
        assertThat(wau90.get(0)).isEqualTo(2L);
        assertThat(sticky30.get(0)).isEqualTo(33.3);
        assertThat(sticky90.get(0)).isEqualTo(33.3);

        // 最新一天在 7/30/90/365 下一致
        for (Map<String, Object> r : List.of(r7, r30, r90, r365)) {
            Map<?, ?> latest = (Map<?, ?>) r.get("latest");
            assertThat(latest.get("dau")).isEqualTo(2L);
            assertThat(latest.get("wau")).isEqualTo(3L);
            assertThat(latest.get("mau")).isEqualTo(4L);
            assertThat(latest.get("sticky")).isEqualTo(50.0);
        }
    }
}

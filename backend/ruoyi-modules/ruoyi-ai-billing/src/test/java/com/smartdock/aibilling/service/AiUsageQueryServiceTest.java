package com.smartdock.aibilling.service;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.domain.AiUsage;
import com.smartdock.domain.bo.AiUsageQueryBo;
import com.smartdock.domain.vo.AiUsageVo;
import com.smartdock.mapper.AiUsageMapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("local")
class AiUsageQueryServiceTest {

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), "ai-usage-query-test"), AiUsage.class);
    }

    @SuppressWarnings("unchecked")
    private final AiUsageMapper usageMapper = mock(AiUsageMapper.class);
    private final AiUsageQueryService service = new AiUsageQueryService(usageMapper);

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void exportRowsFilterByExplicitTenantAndIgnoreBoTenant() {
        when(usageMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());
        AiUsageQueryBo bo = new AiUsageQueryBo();
        bo.setTenantId("t-a");
        bo.setCaller("ASSISTANT_CHAT");

        service.usageExportList("t-b", bo);

        ArgumentCaptor<LambdaQueryWrapper<AiUsage>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(usageMapper).selectList(captor.capture());
        captor.getValue().getSqlSegment();
        assertThat(captor.getValue().getParamNameValuePairs().values()).contains("t-b");
        assertThat(captor.getValue().getParamNameValuePairs().values()).doesNotContain("t-a");
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void summaryFiltersByExplicitTenantAndKeepsAggregation() {
        when(usageMapper.summarizeUsage("t-b"))
            .thenReturn(totals(1L, 1L, new BigDecimal("0.50"), 0L));
        when(usageMapper.summarizeUsageByCaller("t-b"))
            .thenReturn(List.of(callerRow("ASSISTANT_CHAT", 1L, new BigDecimal("0.50"), 1L, 0L)));
        when(usageMapper.summarizeUsageDailySince(eq("t-b"), any(LocalDateTime.class))).thenReturn(List.of());

        Map<String, Object> result = service.usageSummary("t-b");

        verify(usageMapper).summarizeUsage("t-b");
        verify(usageMapper).summarizeUsageByCaller("t-b");
        verify(usageMapper).summarizeUsageDailySince(eq("t-b"), any(LocalDateTime.class));
        verify(usageMapper, never()).selectList(any(LambdaQueryWrapper.class));
        assertThat(result).containsEntry("totalCalls", 1L);
        assertThat(result).containsEntry("successCalls", 1L);
        assertThat((BigDecimal) result.get("totalCost")).isEqualByComparingTo("0.5000");
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void usagePageFillsCostKnownPerRow() {
        AiUsageVo normal = new AiUsageVo();
        normal.setCostAmount(new BigDecimal("0.50"));
        normal.setCurrency("CNY");
        normal.setPricingSnapshot("{\"currency\":\"CNY\"}");
        AiUsageVo marked = new AiUsageVo();
        marked.setCostAmount(new BigDecimal("0.00"));
        marked.setCurrency("CNY");
        marked.setPricingSnapshot("{\"priceMissing\":true}");
        AiUsageVo nullAmount = new AiUsageVo();
        nullAmount.setCurrency("CNY");

        Page<AiUsageVo> page = new Page<>(1, 10, 3);
        page.setRecords(List.of(normal, marked, nullAmount));
        when(usageMapper.selectVoPage(any(Page.class), any(LambdaQueryWrapper.class))).thenReturn(page);

        TableDataInfo<AiUsageVo> result = service.usagePage("t-b", null, new PageQuery(1, 10));

        assertThat(result.getRows()).hasSize(3);
        assertThat(result.getRows().get(0)).extracting("costKnown").isEqualTo(true);
        assertThat(result.getRows().get(1)).extracting("costKnown").isEqualTo(false);
        assertThat(result.getRows().get(2)).extracting("costKnown").isEqualTo(false);
    }

    @Test
    void usageSummaryOnlyAggregatesCnyCosts() {
        when(usageMapper.summarizeUsage("t-b"))
            .thenReturn(totals(2L, 2L, new BigDecimal("1.00"), 0L));
        when(usageMapper.summarizeUsageByCaller("t-b"))
            .thenReturn(List.of(callerRow("ASSISTANT_CHAT", 2L, new BigDecimal("1.00"), 1L, 0L)));
        when(usageMapper.summarizeUsageDailySince(eq("t-b"), any(LocalDateTime.class))).thenReturn(List.of());

        Map<String, Object> result = service.usageSummary("t-b");

        assertThat(result).containsEntry("currency", "CNY");
        assertThat(result).containsEntry("costKnown", true);
        assertThat((BigDecimal) result.get("totalCost")).isEqualByComparingTo("1.0000");
        Map<String, BigDecimal> costByCaller = (Map<String, BigDecimal>) result.get("costByCaller");
        assertThat(costByCaller.get("ASSISTANT_CHAT")).isEqualByComparingTo("1.00");
    }

    @Test
    void usageSummaryMarksMissingPriceCostUnknown() {
        when(usageMapper.summarizeUsage("t-b"))
            .thenReturn(totals(2L, 2L, new BigDecimal("0.40"), 1L));
        when(usageMapper.summarizeUsageByCaller("t-b"))
            .thenReturn(List.of(callerRow("ASSISTANT_CHAT", 2L, new BigDecimal("0.40"), 1L, 1L)));
        when(usageMapper.summarizeUsageDailySince(eq("t-b"), any(LocalDateTime.class))).thenReturn(List.of());

        Map<String, Object> result = service.usageSummary("t-b");

        assertThat(result).containsEntry("currency", "CNY");
        assertThat(result).containsEntry("costKnown", false);
        assertThat(result.get("totalCost")).isNull();
        Map<String, BigDecimal> costByCaller = (Map<String, BigDecimal>) result.get("costByCaller");
        assertThat(costByCaller.get("ASSISTANT_CHAT")).isNull();
    }

    @Test
    void usageSummaryEmptyDataReturnsZerosAndEmptyMaps() {
        when(usageMapper.summarizeUsage("t-b"))
            .thenReturn(totals(0L, 0L, BigDecimal.ZERO, 0L));
        when(usageMapper.summarizeUsageByCaller("t-b")).thenReturn(List.of());
        when(usageMapper.summarizeUsageDailySince(eq("t-b"), any(LocalDateTime.class))).thenReturn(List.of());

        Map<String, Object> result = service.usageSummary("t-b");

        assertThat(result).containsEntry("totalCalls", 0L);
        assertThat(result).containsEntry("successCalls", 0L);
        assertThat(result).containsEntry("costKnown", true);
        assertThat(result).containsEntry("currency", "CNY");
        assertThat(result).containsEntry("successRate", 0.0);
        assertThat((BigDecimal) result.get("totalCost")).isEqualByComparingTo("0.0000");
        assertThat((Map<?, ?>) result.get("byCaller")).isEmpty();
        assertThat((Map<?, ?>) result.get("costByCaller")).isEmpty();
        assertThat((Map<?, ?>) result.get("dailyCost")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void usageSummaryMultiCallerKeepsPerCallerCostKnownRules() {
        when(usageMapper.summarizeUsage("t-b"))
            .thenReturn(totals(4L, 3L, new BigDecimal("2.50"), 1L));
        when(usageMapper.summarizeUsageByCaller("t-b")).thenReturn(List.of(
            callerRow("A", 2L, new BigDecimal("2.50"), 2L, 0L),
            callerRow("B", 1L, BigDecimal.ZERO, 0L, 0L),
            callerRow(null, 1L, new BigDecimal("9.00"), 1L, 1L)));
        when(usageMapper.summarizeUsageDailySince(eq("t-b"), any(LocalDateTime.class))).thenReturn(List.of());

        Map<String, Object> result = service.usageSummary("t-b");

        Map<String, Long> byCaller = (Map<String, Long>) result.get("byCaller");
        assertThat(byCaller).containsEntry("A", 2L).containsEntry("B", 1L).containsEntry("UNKNOWN", 1L);
        Map<String, BigDecimal> costByCaller = (Map<String, BigDecimal>) result.get("costByCaller");
        assertThat(costByCaller.get("A")).isEqualByComparingTo("2.50");
        assertThat(costByCaller).containsKey("B");
        assertThat(costByCaller.get("B")).isNull();
        assertThat(costByCaller).containsKey("UNKNOWN");
        assertThat(costByCaller.get("UNKNOWN")).isNull();
        assertThat(result).containsEntry("costKnown", false);
        assertThat(result.get("totalCost")).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void usageSummaryDailyRowsUnknownPriceAndNonCnyBecomeNull() {
        when(usageMapper.summarizeUsage("t-b")).thenReturn(totals(0L, 0L, BigDecimal.ZERO, 0L));
        when(usageMapper.summarizeUsageByCaller("t-b")).thenReturn(List.of());
        when(usageMapper.summarizeUsageDailySince(eq("t-b"), any(LocalDateTime.class))).thenReturn(List.of(
            dayRow("2026-12-15", new BigDecimal("1.20"), 1L, 0L),
            dayRow("2026-12-16", new BigDecimal("0.80"), 1L, 1L),
            dayRow("2026-12-17", BigDecimal.ZERO, 0L, 0L)));

        Map<String, Object> result = service.usageSummary("t-b");

        Map<String, BigDecimal> daily = (Map<String, BigDecimal>) result.get("dailyCost");
        assertThat(daily).hasSize(3);
        assertThat(daily.get("2026-12-15")).isEqualByComparingTo("1.20");
        assertThat(daily).containsKey("2026-12-16");
        assertThat(daily.get("2026-12-16")).isNull();
        assertThat(daily).containsKey("2026-12-17");
        assertThat(daily.get("2026-12-17")).isNull();
    }

    /**
     * Q22-1：日汇总的日期键由数据库按 create_time 的上海墙上日期切分（to_char），
     * 不做 UTC 转换；服务层只透传聚合结果。
     */
    @Test
    @SuppressWarnings("unchecked")
    void usageSummaryDailyCostUsesShanghaiCalendarDayNotUtc() {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        LocalDate localToday = LocalDate.now(zone);
        Date localMidnight = Date.from(localToday.atStartOfDay(zone).toInstant());
        String utcDay = localMidnight.toInstant().toString().substring(0, 10);
        when(usageMapper.summarizeUsage("t-b")).thenReturn(totals(0L, 0L, BigDecimal.ZERO, 0L));
        when(usageMapper.summarizeUsageByCaller("t-b")).thenReturn(List.of());
        when(usageMapper.summarizeUsageDailySince(eq("t-b"), any(LocalDateTime.class)))
            .thenReturn(List.of(dayRow(localToday.toString(), new BigDecimal("1.00"), 1L, 0L)));

        Map<String, Object> result = service.usageSummary("t-b");

        Map<String, BigDecimal> daily = (Map<String, BigDecimal>) result.get("dailyCost");
        assertThat(daily).containsKey(localToday.toString());
        assertThat(daily.get(localToday.toString())).isEqualByComparingTo("1.00");
        assertThat(localToday.toString()).isNotEqualTo(utcDay);
        assertThat(daily).doesNotContainKey(utcDay);
    }

    @Test
    @SuppressWarnings("unchecked")
    void usageSummaryDailyWindowUsesSevenShanghaiCalendarDaysNotRollingHours() {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        LocalDate todayBefore = LocalDate.now(zone);
        when(usageMapper.summarizeUsage("t-b"))
            .thenReturn(totals(1L, 1L, new BigDecimal("5.00"), 0L));
        when(usageMapper.summarizeUsageByCaller("t-b"))
            .thenReturn(List.of(callerRow("ASSISTANT_CHAT", 1L, new BigDecimal("5.00"), 1L, 0L)));
        when(usageMapper.summarizeUsageDailySince(eq("t-b"), any(LocalDateTime.class))).thenReturn(List.of());

        Map<String, Object> result = service.usageSummary("t-b");
        LocalDate todayAfter = LocalDate.now(zone);

        ArgumentCaptor<LocalDateTime> sinceCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(usageMapper).summarizeUsageDailySince(eq("t-b"), sinceCaptor.capture());
        LocalDateTime since = sinceCaptor.getValue();
        assertThat(since.getHour()).isEqualTo(0);
        assertThat(since.getMinute()).isEqualTo(0);
        assertThat(since.getSecond()).isEqualTo(0);
        assertThat(since.toLocalTime()).isEqualTo(LocalTime.MIDNIGHT);
        assertThat(since.toLocalDate()).isBetween(todayBefore.minusDays(6), todayAfter.minusDays(6));
        Map<String, BigDecimal> daily = (Map<String, BigDecimal>) result.get("dailyCost");
        assertThat(daily).isEmpty();
        assertThat((BigDecimal) result.get("totalCost")).isEqualByComparingTo("5.0000");
    }

    @Test
    void usageSummaryQueriesPushAggregationToDatabaseWithSameRules() throws Exception {
        String totalSql = AiUsageMapper.class
            .getMethod("summarizeUsage", String.class)
            .getAnnotation(Select.class).value()[0];
        String callerSql = AiUsageMapper.class
            .getMethod("summarizeUsageByCaller", String.class)
            .getAnnotation(Select.class).value()[0];
        String dailySql = AiUsageMapper.class
            .getMethod("summarizeUsageDailySince", String.class, LocalDateTime.class)
            .getAnnotation(Select.class).value()[0];

        assertThat(totalSql).contains("WHERE tenant_id = #{tenantId}")
            .contains("FILTER (WHERE success = '1')")
            .contains("priceMissing")
            .contains("currency");
        assertThat(callerSql).contains("WHERE tenant_id = #{tenantId}")
            .contains("GROUP BY 1")
            .contains("priceMissing");
        assertThat(dailySql).contains("to_char(create_time, 'YYYY-MM-DD')")
            .contains("create_time >= #{since}")
            .contains("WHERE tenant_id = #{tenantId}")
            .contains("priceMissing");
        assertThat(totalSql + callerSql + dailySql).doesNotContain("AT TIME ZONE 'UTC'");
    }

    @Test
    void usageAnalysisParsesNaturalDayInShanghaiZone() {
        var r = com.smartdock.service.support.AiUsageAnalysisService.parseRange("2026-01-01", "2026-01-01");
        assertThat(r.beginAt().toInstant()).isEqualTo(java.time.Instant.parse("2025-12-31T16:00:00Z"));
        assertThat(r.endExclAt().toInstant()).isEqualTo(java.time.Instant.parse("2026-01-01T16:00:00Z"));
    }

    @Test
    void usageAnalysisZoneIsShanghai() throws Exception {
        var f = com.smartdock.service.support.AiUsageAnalysisService.class.getDeclaredField("ZONE");
        f.setAccessible(true);
        assertThat(f.get(null)).isEqualTo(ZoneId.of("Asia/Shanghai"));
    }

    @Test
    void usageMapperIgnoresTenantLineSoExplicitSelectedTenantIsNotRewritten() {
        InterceptorIgnore ignore = AiUsageMapper.class.getAnnotation(InterceptorIgnore.class);
        assertThat(ignore)
            .as("AiUsageMapper 必须类级 @InterceptorIgnore(tenantLine=\"true\")，租户隔离由显式 tenant_id 条件自带")
            .isNotNull();
        assertThat(ignore.tenantLine()).isEqualTo("true");
    }

    private static Map<String, Object> totals(long totalCalls, long successCalls,
                                              BigDecimal knownCost, long unknownCount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("total_calls", totalCalls);
        row.put("success_calls", successCalls);
        row.put("known_cost", knownCost);
        row.put("unknown_count", unknownCount);
        return row;
    }

    private static Map<String, Object> callerRow(String caller, long calls, BigDecimal knownCost,
                                                 long knownCount, long unknownCount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("caller", caller);
        row.put("calls", calls);
        row.put("known_cost", knownCost);
        row.put("known_count", knownCount);
        row.put("unknown_count", unknownCount);
        return row;
    }

    private static Map<String, Object> dayRow(String day, BigDecimal knownCost,
                                              long knownCount, long unknownCount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("day", day);
        row.put("known_cost", knownCost);
        row.put("known_count", knownCount);
        row.put("unknown_count", unknownCount);
        return row;
    }
}

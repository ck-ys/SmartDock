package com.smartdock.aibilling.service;

import com.smartdock.mapper.AiUsageAnalysisMapper;
import com.smartdock.service.support.AiUsageAnalysisService;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 03C #14：用量分析汇总必须带 currency/costKnown，缺价格行不冒充已知成本；SQL 只聚合 CNY。
 */
@Tag("local")
class AiUsageAnalysisCostKnownTest {

    private final AiUsageAnalysisMapper mapper = mock(AiUsageAnalysisMapper.class);
    private final AiUsageAnalysisService service = new AiUsageAnalysisService(mapper);

    private static Map<String, Object> summaryRow(Long calls, Long successCalls, String cost, Long unknownCount) {
        Map<String, Object> row = new HashMap<>();
        row.put("calls", calls);
        row.put("success_calls", successCalls);
        row.put("avg_latency_ms", BigDecimal.valueOf(120));
        row.put("cost", new BigDecimal(cost));
        row.put("unknown_count", unknownCount);
        return row;
    }

    private void stubEmptyCharts() {
        when(mapper.trend(any(), any(), any())).thenReturn(List.of());
        when(mapper.modelShare(any(), any(), any())).thenReturn(List.of());
        when(mapper.topUsers(any(), any(), any())).thenReturn(List.of());
        when(mapper.deptShare(any(), any(), any())).thenReturn(List.of());
    }

    @Test
    @SuppressWarnings("unchecked")
    void analysisSummaryKnownCostCarriesCurrencyAndCostKnown() {
        stubEmptyCharts();
        when(mapper.summaryRow(any(), any(), any()))
            .thenReturn(summaryRow(3L, 2L, "1.2345", 0L));

        Map<String, Object> out = service.analysis("t-a", "2026-01-01", "2026-01-03");

        Map<String, Object> summary = (Map<String, Object>) out.get("summary");
        assertThat(summary).containsEntry("currency", "CNY");
        assertThat(summary).containsEntry("costKnown", true);
        assertThat((BigDecimal) summary.get("totalCost")).isEqualByComparingTo("1.2345");
    }

    @Test
    @SuppressWarnings("unchecked")
    void analysisSummaryUnknownCostReturnsNullAndCostKnownFalse() {
        stubEmptyCharts();
        when(mapper.summaryRow(any(), any(), any()))
            .thenReturn(summaryRow(2L, 2L, "0.5000", 1L));

        Map<String, Object> out = service.analysis("t-a", "2026-01-01", "2026-01-03");

        Map<String, Object> summary = (Map<String, Object>) out.get("summary");
        assertThat(summary).containsEntry("currency", "CNY");
        assertThat(summary).containsEntry("costKnown", false);
        assertThat(summary.get("totalCost")).isNull();
    }

    @Test
    void analysisSqlOnlyAggregatesCnyCostsAcrossQueriesAndCountsUnknown() throws Exception {
        for (String methodName : List.of("trend", "modelShare", "topUsers", "deptShare",
            "summaryRow", "dailyModelRows", "selectUsageOverview", "selectUsageByOperator")) {
            Method method = Arrays.stream(AiUsageAnalysisMapper.class.getMethods())
                .filter(m -> m.getName().equals(methodName))
                .findFirst()
                .orElseThrow();
            String sql = String.join("\n", method.getAnnotation(Select.class).value());
            assertThat(sql)
                .as(methodName + " 的成本聚合必须限定 CNY，否则多币种直接相加")
                .containsPattern("COALESCE\\(\\s*(?:u\\.)?currency\\s*,\\s*'CNY'\\s*\\)\\s*=\\s*'CNY'");
        }

        Method summaryRow = AiUsageAnalysisMapper.class.getMethod(
            "summaryRow", String.class, Date.class, Date.class);
        String summarySql = String.join("\n", summaryRow.getAnnotation(Select.class).value());
        assertThat(summarySql)
            .as("用量分析汇总必须返回缺价行计数，服务层据此置 costKnown=false / totalCost=null")
            .contains("unknown_count")
            .contains("\"priceMissing\":true");
    }
}

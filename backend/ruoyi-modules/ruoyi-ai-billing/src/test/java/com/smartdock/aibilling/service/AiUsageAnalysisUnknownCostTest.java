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
 * Q7-1（D07）：用量分析在缺价时同时输出已知消耗、已知次数与缺价次数；
 * 纯未知组不得写成 ¥0.00，真零价与未知必须能区分。
 */
@Tag("local")
class AiUsageAnalysisUnknownCostTest {

    private final AiUsageAnalysisMapper mapper = mock(AiUsageAnalysisMapper.class);
    private final AiUsageAnalysisService service = new AiUsageAnalysisService(mapper);

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private void stubCharts(List<Map<String, Object>> trend,
                            List<Map<String, Object>> modelShare,
                            List<Map<String, Object>> topUsers,
                            List<Map<String, Object>> deptShare) {
        when(mapper.trend(any(), any(), any())).thenReturn(trend);
        when(mapper.modelShare(any(), any(), any())).thenReturn(modelShare);
        when(mapper.topUsers(any(), any(), any())).thenReturn(topUsers);
        when(mapper.deptShare(any(), any(), any())).thenReturn(deptShare);
    }

    @Test
    @SuppressWarnings("unchecked")
    void oneKnownOneUnknown_exposesKnownCostAndUnknownCount_andPureUnknownGroupIsNotZero() {
        stubCharts(
            List.of(map("day", "2026-12-31", "calls", 2L, "cost", new BigDecimal("1.0000"),
                "known_count", 1L, "unknown_count", 1L)),
            List.of(
                map("provider", "p", "model_name", "有单价", "calls", 1L, "cost", new BigDecimal("1.0000"),
                    "known_count", 1L, "unknown_count", 0L),
                map("provider", "p", "model_name", "缺单价", "calls", 1L, "cost", BigDecimal.ZERO,
                    "known_count", 0L, "unknown_count", 1L)),
            List.of(
                map("operator_id", null, "user_name", "系统", "dept_name", "未分配部门", "calls", 1L,
                    "cost", BigDecimal.ZERO, "known_count", 0L, "unknown_count", 1L)),
            List.of(
                map("dept_name", "未分配部门", "calls", 1L, "cost", BigDecimal.ZERO,
                    "known_count", 0L, "unknown_count", 1L)));
        when(mapper.summaryRow(any(), any(), any()))
            .thenReturn(map("calls", 2L, "success_calls", 2L, "avg_latency_ms", new BigDecimal("241"),
                "cost", new BigDecimal("1.0000"), "known_count", 1L, "unknown_count", 1L));

        Map<String, Object> out = service.analysis("t-a", "2026-12-31", "2026-12-31");

        Map<String, Object> summary = (Map<String, Object>) out.get("summary");
        assertThat(summary.get("totalCost")).isNull();
        assertThat(summary).containsEntry("costKnown", false);
        assertThat((BigDecimal) summary.get("knownCost")).isEqualByComparingTo("1.0000");
        assertThat(((Number) summary.get("unknownCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) summary.get("knownCount")).longValue()).isEqualTo(1L);

        List<Map<String, Object>> trend = (List<Map<String, Object>>) out.get("trend");
        assertThat(trend).hasSize(1);
        assertThat((BigDecimal) trend.get(0).get("cost")).isEqualByComparingTo("1.0000");
        assertThat(((Number) trend.get(0).get("knownCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) trend.get(0).get("unknownCount")).longValue()).isEqualTo(1L);

        List<Map<String, Object>> models = (List<Map<String, Object>>) out.get("modelShare");
        Map<String, Object> knownModel = models.get(0);
        Map<String, Object> unknownModel = models.get(1);
        assertThat((BigDecimal) knownModel.get("cost")).isEqualByComparingTo("1.0000");
        assertThat(((Number) knownModel.get("knownCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) knownModel.get("unknownCount")).longValue()).isEqualTo(0L);
        assertThat(unknownModel.get("cost")).as("纯未知模型组不能输出 0 元").isNull();
        assertThat(((Number) unknownModel.get("knownCount")).longValue()).isEqualTo(0L);
        assertThat(((Number) unknownModel.get("unknownCount")).longValue()).isEqualTo(1L);

        List<Map<String, Object>> users = (List<Map<String, Object>>) out.get("topUsers");
        assertThat(users.get(0).get("cost")).isNull();
        assertThat(((Number) users.get(0).get("unknownCount")).longValue()).isEqualTo(1L);
        List<Map<String, Object>> depts = (List<Map<String, Object>>) out.get("deptShare");
        assertThat(depts.get(0).get("cost")).isNull();
        assertThat(((Number) depts.get(0).get("unknownCount")).longValue()).isEqualTo(1L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void allUnknown_summaryKeepsDoubleDash_andDoesNotPretendZeroIsFree() {
        stubCharts(
            List.of(map("day", "2026-12-31", "calls", 2L, "cost", BigDecimal.ZERO,
                "known_count", 0L, "unknown_count", 2L)),
            List.of(map("provider", "p", "model_name", "缺单价", "calls", 2L, "cost", BigDecimal.ZERO,
                "known_count", 0L, "unknown_count", 2L)),
            List.of(),
            List.of());
        when(mapper.summaryRow(any(), any(), any()))
            .thenReturn(map("calls", 2L, "success_calls", 2L, "avg_latency_ms", new BigDecimal("120"),
                "cost", BigDecimal.ZERO, "known_count", 0L, "unknown_count", 2L));

        Map<String, Object> out = service.analysis("t-a", "2026-12-31", "2026-12-31");

        Map<String, Object> summary = (Map<String, Object>) out.get("summary");
        assertThat(summary.get("totalCost")).isNull();
        assertThat(summary).containsEntry("costKnown", false);
        assertThat((BigDecimal) summary.get("knownCost")).isEqualByComparingTo("0.0000");
        assertThat(((Number) summary.get("unknownCount")).longValue()).isEqualTo(2L);
        assertThat(((Number) summary.get("knownCount")).longValue()).isEqualTo(0L);

        List<Map<String, Object>> trend = (List<Map<String, Object>>) out.get("trend");
        assertThat(trend.get(0).get("cost")).isNull();
        assertThat(((Number) trend.get(0).get("unknownCount")).longValue()).isEqualTo(2L);
        List<Map<String, Object>> models = (List<Map<String, Object>>) out.get("modelShare");
        assertThat(models.get(0).get("cost")).isNull();
        assertThat(((Number) models.get(0).get("knownCount")).longValue()).isEqualTo(0L);
        assertThat(((Number) models.get(0).get("unknownCount")).longValue()).isEqualTo(2L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void allKnownAndTrueZeroPrice_keepPrecisionAndAreNotUnknown() {
        stubCharts(
            List.of(map("day", "2026-12-31", "calls", 2L, "cost", BigDecimal.ZERO,
                "known_count", 2L, "unknown_count", 0L)),
            List.of(map("provider", "p", "model_name", "免费模型", "calls", 2L, "cost", BigDecimal.ZERO,
                "known_count", 2L, "unknown_count", 0L)),
            List.of(),
            List.of());
        when(mapper.summaryRow(any(), any(), any()))
            .thenReturn(map("calls", 2L, "success_calls", 2L, "avg_latency_ms", new BigDecimal("88"),
                "cost", new BigDecimal("1.2345"), "known_count", 2L, "unknown_count", 0L));

        Map<String, Object> out = service.analysis("t-a", "2026-12-31", "2026-12-31");

        Map<String, Object> summary = (Map<String, Object>) out.get("summary");
        assertThat(summary).containsEntry("costKnown", true);
        assertThat((BigDecimal) summary.get("totalCost")).isEqualByComparingTo("1.2345");
        assertThat((BigDecimal) summary.get("knownCost")).isEqualByComparingTo("1.2345");
        assertThat(((Number) summary.get("unknownCount")).longValue()).isEqualTo(0L);
        assertThat(((Number) summary.get("knownCount")).longValue()).isEqualTo(2L);

        List<Map<String, Object>> models = (List<Map<String, Object>>) out.get("modelShare");
        assertThat(models.get(0).get("cost")).as("真零价组是已知 0 元，不能置空").isNotNull();
        assertThat((BigDecimal) models.get(0).get("cost")).isEqualByComparingTo("0.0000");
        assertThat(((Number) models.get(0).get("knownCount")).longValue()).isEqualTo(2L);
        assertThat(((Number) models.get(0).get("unknownCount")).longValue()).isEqualTo(0L);

        // 全未知与真零价必须能区分：未知组 cost=null/knownCount=0，零价组 cost=0/knownCount>0
        assertThat(summary.get("totalCost")).isNotNull();
    }

    @Test
    void analysisSqlReturnsKnownAndUnknownCountsForEveryChartGroup() throws Exception {
        for (String methodName : List.of("trend", "modelShare", "topUsers", "deptShare", "summaryRow")) {
            Method method = Arrays.stream(AiUsageAnalysisMapper.class.getMethods())
                .filter(m -> m.getName().equals(methodName))
                .findFirst()
                .orElseThrow();
            String sql = String.join("\n", method.getAnnotation(Select.class).value());
            assertThat(sql)
                .as(methodName + " 必须同时返回 known_count 与 unknown_count")
                .contains("known_count")
                .contains("unknown_count")
                .contains("\"priceMissing\":true");
        }
        for (String methodName : List.of("trend", "modelShare", "topUsers", "deptShare")) {
            Method method = Arrays.stream(AiUsageAnalysisMapper.class.getMethods())
                .filter(m -> m.getName().equals(methodName))
                .findFirst()
                .orElseThrow();
            String sql = String.join("\n", method.getAnnotation(Select.class).value());
            assertThat(sql)
                .as(methodName + " 成本聚合必须限定 CNY，否则多币种直接相加")
                .containsPattern("COALESCE\\(\\s*(?:u\\.)?currency\\s*,\\s*'CNY'\\s*\\)\\s*=\\s*'CNY'");
        }
    }
}

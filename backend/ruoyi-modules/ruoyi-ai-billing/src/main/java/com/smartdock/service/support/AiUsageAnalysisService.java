package com.smartdock.service.support;

import lombok.RequiredArgsConstructor;
import com.smartdock.mapper.AiUsageAnalysisMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 用量分析服务（AI 缺口批 Q5/Q6，拍板全A，2026-10-14）。
 *
 * <p>「用量分析」页签数据源：近 30 天消耗趋势 / 模型占比 / Top10 用户（含部门）/
 * 部门占比 / 汇总卡（成功率·平均耗时）。日期轴由本层补零——库里没调用的日子也要
 * 出现在趋势图上（断档轴会误导"那天没图"和"那天没数据"）。非法/缺省日期回退默认
 * 近 30 天，不抛错（管理台筛选手滑不炸页面）。</p>
 *
 * @author smartdock
 */
@Service
@RequiredArgsConstructor
public class AiUsageAnalysisService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final AiUsageAnalysisMapper analysisMapper;

    /** 解析后的分析窗口（begin 当日 00:00 起，endExcl 为 end 次日 00:00 半开上界） */
    public record Range(LocalDate begin, LocalDate end, Date beginAt, Date endExclAt) {
    }

    /** 日期入参解析：非法/缺失回退默认近 30 天；begin&gt;end 时对调（容错不炸图） */
    public static Range parseRange(String beginDate, String endDate) {
        LocalDate begin = parseDay(beginDate);
        LocalDate end = parseDay(endDate);
        LocalDate today = LocalDate.now(ZONE);
        if (end == null) {
            end = today;
        }
        if (begin == null) {
            begin = end.minusDays(29);
        }
        if (begin.isAfter(end)) {
            LocalDate t = begin;
            begin = end;
            end = t;
        }
        return new Range(begin, end,
            Date.from(begin.atStartOfDay(ZONE).toInstant()),
            Date.from(end.plusDays(1).atStartOfDay(ZONE).toInstant()));
    }

    private static LocalDate parseDay(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(s.trim().substring(0, Math.min(10, s.trim().length())));
        } catch (Exception e) {
            return null;
        }
    }

    /** 分析载荷：trend(补零)/modelShare/topUsers/deptShare/summary */
    public Map<String, Object> analysis(String tenantId, String beginDate, String endDate) {
        Range r = parseRange(beginDate, endDate);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("beginDate", r.begin().toString());
        out.put("endDate", r.end().toString());
        out.put("trend", trendZeroFilled(tenantId, r));
        out.put("modelShare", normalizeGroupRows(analysisMapper.modelShare(tenantId, r.beginAt(), r.endExclAt())));
        out.put("topUsers", normalizeGroupRows(analysisMapper.topUsers(tenantId, r.beginAt(), r.endExclAt())));
        out.put("deptShare", normalizeGroupRows(analysisMapper.deptShare(tenantId, r.beginAt(), r.endExclAt())));
        Map<String, Object> row = analysisMapper.summaryRow(tenantId, r.beginAt(), r.endExclAt());
        Map<String, Object> summary = new LinkedHashMap<>();
        long calls = row == null ? 0 : toLong(row.get("calls"));
        long successCalls = row == null ? 0 : toLong(row.get("success_calls"));
        long unknownCount = row == null ? 0 : toLong(row.get("unknown_count"));
        long knownCount = row == null ? 0 : knownCountOf(row, calls, unknownCount);
        summary.put("calls", calls);
        summary.put("successCalls", successCalls);
        summary.put("successRate", calls == 0 ? 0
            : BigDecimal.valueOf(successCalls * 100.0 / calls).setScale(1, RoundingMode.HALF_UP));
        summary.put("avgLatencyMs", row == null ? 0
            : BigDecimal.valueOf(toLong(row.get("avg_latency_ms"))).longValue());
        boolean costKnown = row == null || unknownCount <= 0;
        BigDecimal knownCost = row == null
            ? BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP)
            : scaledCost(row.get("cost"));
        summary.put("totalCost", costKnown ? knownCost : null);
        summary.put("currency", "CNY");
        summary.put("costKnown", costKnown);
        summary.put("knownCost", knownCost);
        summary.put("knownCount", knownCount);
        summary.put("unknownCount", unknownCount);
        out.put("summary", summary);
        return out;
    }

    /** 分析报表导出行（按日×模型聚合），复用同一窗口解析 */
    public List<Map<String, Object>> dailyModelRows(String tenantId, String beginDate, String endDate) {
        Range r = parseRange(beginDate, endDate);
        return analysisMapper.dailyModelRows(tenantId, r.beginAt(), r.endExclAt());
    }

    /** 趋势补零：窗口内每个日历日一行（无调用=calls 0/cost 0） */
    private List<Map<String, Object>> trendZeroFilled(String tenantId, Range r) {
        Map<String, Map<String, Object>> byDay = new LinkedHashMap<>();
        for (Map<String, Object> row : analysisMapper.trend(tenantId, r.beginAt(), r.endExclAt())) {
            byDay.put(String.valueOf(row.get("day")), row);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (LocalDate d = r.begin(); !d.isAfter(r.end()); d = d.plusDays(1)) {
            String key = d.toString();
            Map<String, Object> row = byDay.get(key);
            long calls = row == null ? 0 : toLong(row.get("calls"));
            long unknownCount = row == null ? 0 : toLong(row.get("unknown_count"));
            long knownCount = row == null ? 0 : knownCountOf(row, calls, unknownCount);
            BigDecimal cost = row == null
                ? BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP)
                : scaledCost(row.get("cost"));
            Map<String, Object> day = new LinkedHashMap<>();
            day.put("day", key);
            day.put("calls", calls);
            day.put("cost", knownCount <= 0 && unknownCount > 0 ? null : cost);
            day.put("knownCount", knownCount);
            day.put("unknownCount", unknownCount);
            out.add(day);
        }
        return out;
    }

    /**
     * 分组行统一口径：保留原字段（含 snake_case），补 camelCase 计数字段；
     * 纯未知组（knownCount=0 且 unknownCount>0）金额置空，不能拿 0 元冒充免费。
     */
    private static List<Map<String, Object>> normalizeGroupRows(List<Map<String, Object>> rows) {
        if (rows == null) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            if (row == null) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>(row);
            long calls = toLong(row.get("calls"));
            long unknownCount = toLong(row.get("unknown_count"));
            long knownCount = knownCountOf(row, calls, unknownCount);
            BigDecimal cost = scaledCost(row.get("cost"));
            item.put("cost", knownCount <= 0 && unknownCount > 0 ? null : cost);
            item.put("knownCount", knownCount);
            item.put("unknownCount", unknownCount);
            out.add(item);
        }
        return out;
    }

    /** 汇总 / 分组行的已知行数：新 SQL 返回 known_count；旧响应没有该列时按 calls - unknown_count 兜底 */
    private static long knownCountOf(Map<String, Object> row, long calls, long unknownCount) {
        if (row != null && row.get("known_count") != null) {
            return toLong(row.get("known_count"));
        }
        return Math.max(0L, calls - unknownCount);
    }

    private static BigDecimal scaledCost(Object value) {
        if (value == null) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        return new BigDecimal(String.valueOf(value)).setScale(4, RoundingMode.HALF_UP);
    }

    /** PG 数值列类型随驱动漂移（Long/BigDecimal/Integer）——统一转 long */
    static long toLong(Object v) {
        if (v == null) {
            return 0L;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            return new BigDecimal(String.valueOf(v)).longValue();
        } catch (Exception e) {
            return 0L;
        }
    }
}

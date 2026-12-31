package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.bo.KbCallLogQueryBo;
import com.smartdock.assistant.domain.model.KbCallLog;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.KbCallLogPageVo;
import com.smartdock.assistant.domain.vo.KbCallLogSummaryVo;
import com.smartdock.assistant.domain.vo.KbCallLogVo;
import com.smartdock.assistant.mapper.KbCallLogMapper;
import com.smartdock.assistant.mapper.KbCallLogMapper.SummaryRow;
import com.smartdock.assistant.mapper.KbConnectionMapper;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 知识库检索日志查询服务（Q4-1）：分页与统计组装、参数校验、租户隔离（tenantId 只认入参）、
 * 最近 30 天引用命中率、classpath 检索验收结果读取。
 *
 * <p>不做跨租户合并：tenantId 由控制器从登录态取，SQL 必带 {@code tenant_id}；
 * 连接名称补全失败只置空不回滚整页。</p>
 */
@Slf4j
@Service
public class AssistantKbCallLogService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;
    public static final int MAX_PAGE_NUM = 10000;
    public static final int MAX_KEYWORD_CHARS = 200;
    public static final int RETENTION_DAYS = 90;
    public static final int SUMMARY_DAYS = 30;
    public static final String ACCEPTANCE_RESOURCE = "assistant/kb-acceptance-result.json";

    private static final Set<String> STATUSES = Set.of("OK", "EMPTY", "DEGRADED", "BLOCKED", "ERROR");
    private static final DateTimeFormatter DATE_ONLY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final KbCallLogMapper callLogMapper;
    private final KbConnectionMapper connectionMapper;

    public AssistantKbCallLogService(KbCallLogMapper callLogMapper, KbConnectionMapper connectionMapper) {
        this.callLogMapper = callLogMapper;
        this.connectionMapper = connectionMapper;
    }

    /** 分页查询检索日志 + 汇总（时间基准为当前时刻） */
    public KbCallLogPageVo page(String tenantId, KbCallLogQueryBo bo) {
        return page(tenantId, bo, LocalDateTime.now());
    }

    /** 分页查询检索日志 + 汇总（now 可注入，纯单测用） */
    public KbCallLogPageVo page(String tenantId, KbCallLogQueryBo bo, LocalDateTime now) {
        String tenant = requireTenant(tenantId);
        KbCallLogQueryBo query = bo == null
            ? new KbCallLogQueryBo(null, null, null, null, null, null, null) : bo;
        int pageNum = query.pageNum() == null || query.pageNum() < 1 ? 1 : query.pageNum();
        if (pageNum > MAX_PAGE_NUM) {
            throw new ServiceException("页码过大，请缩小筛选范围", 400);
        }
        int pageSize = query.pageSize() == null || query.pageSize() < 1
            ? DEFAULT_PAGE_SIZE : Math.min(query.pageSize(), MAX_PAGE_SIZE);
        String status = normalizeStatus(query.status());
        Long connectionId = query.connectionId();
        String keyword = normalizeKeyword(query.keyword());
        LocalDateTime from = parseTime(query.from(), false);
        LocalDateTime to = parseTime(query.to(), true);
        long offset = (long) (pageNum - 1) * pageSize;

        long total = callLogMapper.countByQuery(tenant, status, connectionId, keyword, from, to);
        List<KbCallLog> rows = callLogMapper.selectPage(tenant, status, connectionId, keyword, from, to,
            offset, pageSize);
        if (rows == null) {
            rows = List.of();
        }
        Map<Long, String> names = loadConnectionNames(tenant, rows);
        List<KbCallLogVo> items = new ArrayList<>(rows.size());
        for (KbCallLog row : rows) {
            if (row != null) {
                items.add(toVo(row, names));
            }
        }
        return new KbCallLogPageVo(total, pageNum, pageSize, RETENTION_DAYS, items, summary(tenant, now));
    }

    /** 最近 30 天汇总（时间基准为当前时刻） */
    public KbCallLogSummaryVo summary(String tenantId) {
        return summary(tenantId, LocalDateTime.now());
    }

    /** 最近 30 天汇总（now 可注入，纯单测用） */
    public KbCallLogSummaryVo summary(String tenantId, LocalDateTime now) {
        String tenant = requireTenant(tenantId);
        SummaryRow row = callLogMapper.selectSummary(tenant, now.minusDays(SUMMARY_DAYS));
        long totalCalls = row == null || row.getTotalCalls() == null ? 0L : row.getTotalCalls();
        long citationHitCount = row == null || row.getCitationHitCount() == null
            ? 0L : row.getCitationHitCount();
        if (totalCalls < 0) {
            totalCalls = 0L;
        }
        if (citationHitCount < 0) {
            citationHitCount = 0L;
        }
        double rate = citationHitRate(citationHitCount, totalCalls);
        Acceptance acceptance = readAcceptance();
        return new KbCallLogSummaryVo(totalCalls, citationHitCount, rate, acceptance.passed(),
            acceptance.total(), acceptance.checkedAt(), acceptance.method());
    }

    /**
     * 引用命中率：最近 30 天 hit_count &gt; 0 的调用数 / 全部调用数 × 100，
     * 0–100 一位小数（四舍五入），分母为 0 时 0.0；命中数超过总数按 100.0 封顶。
     */
    static double citationHitRate(long citationHitCount, long totalCalls) {
        if (totalCalls <= 0 || citationHitCount <= 0) {
            return 0.0;
        }
        long hit = Math.min(citationHitCount, totalCalls);
        return BigDecimal.valueOf(hit).multiply(BigDecimal.valueOf(100L))
            .divide(BigDecimal.valueOf(totalCalls), 1, RoundingMode.HALF_UP)
            .doubleValue();
    }

    private static String requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("租户上下文缺失，无法查询检索日志", 403);
        }
        return tenantId;
    }

    private static String normalizeStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(value)) {
            throw new ServiceException("检索状态只支持 OK / EMPTY / DEGRADED / BLOCKED / ERROR", 400);
        }
        return value;
    }

    private static String normalizeKeyword(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (value.length() > MAX_KEYWORD_CHARS) {
            throw new ServiceException("关键词最多 200 个字符", 400);
        }
        return value;
    }

    /**
     * 解析 from / to：支持 {@code yyyy-MM-dd}（from 取当天 00:00:00，to 取当天 23:59:59.999999999）
     * 与 ISO 本地时间（如 {@code 2026-12-28T10:30:00}）；空串按未传，非法格式 400。
     */
    private static LocalDateTime parseTime(String raw, boolean endOfDay) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        try {
            if (value.length() == 10) {
                LocalDate date = LocalDate.parse(value, DATE_ONLY);
                return endOfDay ? date.atTime(LocalTime.MAX) : date.atStartOfDay();
            }
            return LocalDateTime.parse(value, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        } catch (DateTimeParseException e) {
            throw new ServiceException("时间参数格式非法，请使用 yyyy-MM-dd 或 ISO 本地时间", 400);
        }
    }

    private Map<Long, String> loadConnectionNames(String tenantId, List<KbCallLog> rows) {
        Set<Long> ids = new HashSet<>();
        for (KbCallLog row : rows) {
            if (row != null && row.getConnectionId() != null) {
                ids.add(row.getConnectionId());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        try {
            List<KbConnection> connections = connectionMapper.selectByTenant(tenantId);
            if (connections == null || connections.isEmpty()) {
                return Map.of();
            }
            Map<Long, String> names = new HashMap<>();
            for (KbConnection conn : connections) {
                if (conn != null && conn.getId() != null && ids.contains(conn.getId())
                    && conn.getDisplayName() != null) {
                    names.put(conn.getId(), conn.getDisplayName());
                }
            }
            return names;
        } catch (RuntimeException e) {
            log.warn("知识库调用日志连接名称补全失败：{}", e.getClass().getSimpleName());
            return Map.of();
        }
    }

    private static KbCallLogVo toVo(KbCallLog row, Map<Long, String> names) {
        String connectionName = row.getConnectionId() == null ? null : names.get(row.getConnectionId());
        return new KbCallLogVo(row.getId(), row.getConnectionId(), connectionName, row.getExpertId(),
            row.getQueryText(), row.getQueryHash(), row.getHitCount(), row.getDurationMs(),
            row.getStatus(), row.getErrorType(), row.getCreateTime(), row.getTriggerType());
    }

    private record Acceptance(Integer passed, Integer total, String checkedAt, String method) {
        private static final Acceptance EMPTY = new Acceptance(null, null, null, null);
    }

    private static Acceptance readAcceptance() {
        try (InputStream in = openResource(ACCEPTANCE_RESOURCE)) {
            if (in == null) {
                return Acceptance.EMPTY;
            }
            JsonNode node = JSON.readTree(in);
            return new Acceptance(intOrNull(node, "passed"), intOrNull(node, "total"),
                textOrNull(node, "checkedAt"), textOrNull(node, "method"));
        } catch (IOException | RuntimeException e) {
            log.warn("知识库检索验收结果读取失败：{}", e.getClass().getSimpleName());
            return Acceptance.EMPTY;
        }
    }

    private static InputStream openResource(String name) {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        InputStream in = loader == null ? null : loader.getResourceAsStream(name);
        if (in == null) {
            loader = AssistantKbCallLogService.class.getClassLoader();
            in = loader == null ? null : loader.getResourceAsStream(name);
        }
        return in;
    }

    private static Integer intOrNull(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isNumber() ? value.asInt() : null;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }
}

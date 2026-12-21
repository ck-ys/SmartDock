package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.CleanupReport;
import com.smartdock.assistant.domain.vo.CleanupReportVo;
import com.smartdock.assistant.mapper.CleanupReportMapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/** 清理报告服务（Q20-1）：记录、本人/审计分页查询、CSV 导出。 */
@Service
@RequiredArgsConstructor
public class CleanupReportService {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final CleanupReportMapper mapper;

    public record ReportPage(List<CleanupReportVo> rows, long total) {
    }

    public String countsJson(PurgeService.CleanupCounts c) {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("assistant_message", c.messages());
        m.put("assistant_conversation", c.conversations());
        m.put("assistant_attachment", c.attachments());
        m.put("assistant_compaction", c.compactions());
        m.put("assistant_run_issue", c.issues());
        m.put("assistant_memory", c.memories());
        m.put("assistant_memory_auto_task", c.memoryAutoTasks());
        m.put("assistant_memory_consolidation_batch", c.memoryBatches());
        m.put("assistant_memory_pref", c.memoryPrefs());
        m.put("assistant_user_pref", c.userPrefs());
        m.put("notice", c.notices());
        m.put("automation", c.automations());
        m.put("automation_run", c.automationRuns());
        // 2026-12-19 子智能体批：三张新表清人计数（90 天保留/个人清除）
        m.put("assistant_subagent_run", c.subagentRuns());
        m.put("assistant_subagent_event", c.subagentEvents());
        m.put("assistant_web_search_log", c.webSearchLogs());
        m.put("assistant_action_anonymized", c.actionsAnonymized());
        m.put("assistant_run_anonymized", c.runsAnonymized());
        try {
            return JSON.writeValueAsString(m);
        } catch (Exception e) {
            return "{}";
        }
    }

    public CleanupReportVo recordReport(String tenantId, Long userId, Long requestedBy, String mode,
                                        String tableCounts, int fileCount, int transferred, int cancelled,
                                        Date retentionUntil) {
        CleanupReport r = new CleanupReport();
        r.setId(IdWorker.getId());
        r.setTenantId(tenantId);
        r.setUserId(userId);
        r.setRequestedBy(requestedBy);
        r.setMode(mode);
        r.setTableCounts(tableCounts);
        r.setFileCount(fileCount);
        r.setTransferredAutomations(transferred);
        r.setCancelledAutomations(cancelled);
        r.setRetentionUntil(retentionUntil);
        r.setCreateTime(new Date());
        mapper.insertOne(r);
        return toVo(r);
    }

    /**
     * afterCommit 专用写入口：用 REQUIRES_NEW 独立事务落报告，失败不污染外层已提交的
     * 用户删除/生命周期事务（afterCommit 仍绑定原连接，必须显式开新事务）。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public CleanupReportVo recordReportAfterCommit(String tenantId, Long userId, Long requestedBy, String mode,
                                                   String tableCounts, int fileCount, int transferred,
                                                   int cancelled, Date retentionUntil) {
        return recordReport(tenantId, userId, requestedBy, mode, tableCounts, fileCount,
            transferred, cancelled, retentionUntil);
    }

    public List<CleanupReportVo> listOwned(String tenantId, Long userId, int limit) {
        int safe = Math.min(Math.max(limit, 1), 100);
        List<CleanupReportVo> out = new ArrayList<>();
        for (CleanupReport r : mapper.listOwned(tenantId, userId, safe)) {
            out.add(toVo(r));
        }
        return out;
    }

    public List<CleanupReportVo> listAllOwned(String tenantId, Long userId) {
        List<CleanupReportVo> out = new ArrayList<>();
        for (CleanupReport r : mapper.listAllOwned(tenantId, userId)) {
            out.add(toVo(r));
        }
        return out;
    }

    public CleanupReportVo getOwned(String tenantId, Long userId, Long id) {
        CleanupReport r = mapper.selectOne(tenantId, id);
        if (r == null || !userId.equals(r.getUserId())) {
            throw new ServiceException("清理报告不存在或无权查看", 404);
        }
        return toVo(r);
    }

    /** 审计页分页（管理员）：按租户全部成员清理报告，支持时间窗。 */
    public ReportPage pageReports(String tenantId, int pageNum, int pageSize, String beginTime, String endTime) {
        int safePage = Math.max(1, pageNum);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        Date begin = parseTime(beginTime, false);
        Date end = parseTime(endTime, true);
        List<CleanupReport> rows = mapper.selectPage(tenantId, begin, end, safeSize, (safePage - 1) * safeSize);
        long total = mapper.countPage(tenantId, begin, end);
        List<CleanupReportVo> vos = new ArrayList<>(rows.size());
        for (CleanupReport r : rows) {
            vos.add(toVo(r));
        }
        return new ReportPage(vos, total);
    }

    /** 审计页导出（与列表同筛选口径；最多 5000 行）。 */
    public byte[] exportReportsCsv(String tenantId, String beginTime, String endTime) {
        Date begin = parseTime(beginTime, false);
        Date end = parseTime(endTime, true);
        List<CleanupReport> rows = mapper.selectForExport(tenantId, begin, end, 5001);
        if (rows.size() > 5000) {
            throw new ServiceException("超过 5,000 行，请缩小时间范围后再导出", 400);
        }
        StringBuilder sb = new StringBuilder(rows.size() * 160 + 256);
        sb.append((char) 0xFEFF);
        sb.append("id,tenantId,tableCounts,fileCount,automationTransferredCount,automationCancelledCount,"
            + "retentionDeadline,operatorName,createTime").append((char) 10);
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        fmt.setTimeZone(TimeZone.getTimeZone(ZONE));
        for (CleanupReport r : rows) {
            CleanupReportVo v = toVo(r);
            sb.append(cell(v.getId())).append(',')
                .append(cell(v.getTenantId())).append(',')
                .append(cell(v.getTableCounts())).append(',')
                .append(cell(v.getFileCount())).append(',')
                .append(cell(v.getAutomationTransferredCount())).append(',')
                .append(cell(v.getAutomationCancelledCount())).append(',')
                .append(cell(v.getRetentionDeadline())).append(',')
                .append(cell(v.getOperatorName())).append(',')
                .append(cell(v.getCreateTime() == null ? null : fmt.format(v.getCreateTime())))
                .append((char) 10);
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public byte[] exportCsv(String tenantId, Long userId, Long id) {
        CleanupReportVo r = getOwned(tenantId, userId, id);
        StringBuilder sb = new StringBuilder(256);
        sb.append("id,userId,requestedBy,mode,tableCounts,fileCount,automationTransferredCount,"
            + "automationCancelledCount,retentionDeadline,createTime").append((char) 10);
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        fmt.setTimeZone(TimeZone.getTimeZone(ZONE));
        sb.append(cell(r.getId())).append(',')
            .append(cell(r.getUserId())).append(',')
            .append(cell(r.getRequestedBy())).append(',')
            .append(cell(r.getMode())).append(',')
            .append(cell(r.getTableCounts())).append(',')
            .append(cell(r.getFileCount())).append(',')
            .append(cell(r.getAutomationTransferredCount())).append(',')
            .append(cell(r.getAutomationCancelledCount())).append(',')
            .append(cell(r.getRetentionDeadline())).append(',')
            .append(cell(r.getCreateTime() == null ? null : fmt.format(r.getCreateTime())))
            .append((char) 10);
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** 成员本人报告分页：同一 GET /reports 端点非审计身份只返回本人报告。 */
    public ReportPage pageOwnedReports(String tenantId, Long userId, int pageNum, int pageSize,
                                       String beginTime, String endTime) {
        int safePage = Math.max(1, pageNum);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        Date begin = parseTime(beginTime, false);
        Date end = parseTime(endTime, true);
        List<CleanupReportVo> all = filterByTime(listAllOwned(tenantId, userId), begin, end);
        long total = all.size();
        int from = Math.min((safePage - 1) * safeSize, all.size());
        int to = Math.min(from + safeSize, all.size());
        return new ReportPage(new ArrayList<>(all.subList(from, to)), total);
    }

    public byte[] exportOwnedReportsCsv(String tenantId, Long userId, String beginTime, String endTime) {
        Date begin = parseTime(beginTime, false);
        Date end = parseTime(endTime, true);
        return renderCsv(filterByTime(listAllOwned(tenantId, userId), begin, end));
    }

    private static List<CleanupReportVo> filterByTime(List<CleanupReportVo> rows, Date begin, Date end) {
        List<CleanupReportVo> out = new ArrayList<>();
        for (CleanupReportVo v : rows) {
            Date d = v.getCreateTime();
            if (begin != null && (d == null || d.before(begin))) {
                continue;
            }
            if (end != null && (d == null || !d.before(end))) {
                continue;
            }
            out.add(v);
        }
        return out;
    }

    private static byte[] renderCsv(List<CleanupReportVo> rows) {
        StringBuilder sb = new StringBuilder(rows.size() * 160 + 256);
        sb.append((char) 0xFEFF);
        sb.append("id,tenantId,tableCounts,fileCount,automationTransferredCount,automationCancelledCount,"
            + "retentionDeadline,operatorName,createTime").append((char) 10);
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        fmt.setTimeZone(TimeZone.getTimeZone(ZONE));
        for (CleanupReportVo v : rows) {
            sb.append(cell(v.getId())).append(',')
                .append(cell(v.getTenantId())).append(',')
                .append(cell(v.getTableCounts())).append(',')
                .append(cell(v.getFileCount())).append(',')
                .append(cell(v.getAutomationTransferredCount())).append(',')
                .append(cell(v.getAutomationCancelledCount())).append(',')
                .append(cell(v.getRetentionDeadline())).append(',')
                .append(cell(v.getOperatorName())).append(',')
                .append(cell(v.getCreateTime() == null ? null : fmt.format(v.getCreateTime())))
                .append((char) 10);
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** end=true 返回开区间上界（仅日期=次日零点；带时分秒=加 1 秒），与 mapper 的 create_time < end 配套。 */
    static Date parseTime(String raw, boolean end) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        try {
            if (s.endsWith("Z")) {
                Instant inst = Instant.parse(s);
                if (end) {
                    inst = inst.plusSeconds(1);
                }
                return Date.from(inst);
            }
            if (s.indexOf('T') > 0) {
                LocalDateTime t = LocalDateTime.parse(s);
                if (end) {
                    t = t.plusSeconds(1);
                }
                return Date.from(t.atZone(ZONE).toInstant());
            }
            if (s.length() == 10) {
                LocalDate d = LocalDate.parse(s, DATE_FMT);
                LocalDateTime t = end ? d.plusDays(1).atStartOfDay() : d.atStartOfDay();
                return Date.from(t.atZone(ZONE).toInstant());
            }
            LocalDateTime t = LocalDateTime.parse(s.length() > 19 ? s.substring(0, 19) : s, TIME_FMT);
            if (end) {
                t = t.plusSeconds(1);
            }
            return Date.from(t.atZone(ZONE).toInstant());
        } catch (Exception e) {
            throw new ServiceException("时间格式应为 yyyy-MM-dd 或 yyyy-MM-dd HH:mm:ss", 400);
        }
    }

    private static CleanupReportVo toVo(CleanupReport r) {
        CleanupReportVo vo = new CleanupReportVo();
        vo.setId(r.getId());
        vo.setTenantId(r.getTenantId());
        vo.setUserId(r.getUserId());
        vo.setRequestedBy(r.getRequestedBy());
        vo.setOperatorName(ok(r.getOperatorName()));
        vo.setMode(r.getMode());
        vo.setTableCounts(r.getTableCounts());
        vo.setFileCount(r.getFileCount());
        vo.setTransferredAutomations(r.getTransferredAutomations());
        vo.setCancelledAutomations(r.getCancelledAutomations());
        vo.setAutomationTransferredCount(r.getTransferredAutomations());
        vo.setAutomationCancelledCount(r.getCancelledAutomations());
        vo.setRetentionUntil(r.getRetentionUntil());
        vo.setRetentionDeadline(r.getRetentionUntil() == null ? null
            : LocalDateTime.ofInstant(r.getRetentionUntil().toInstant(), ZONE).format(DATE_FMT));
        vo.setCreateTime(r.getCreateTime());
        return vo;
    }

    private static String ok(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String cell(Object v) {
        if (v == null) {
            return "";
        }
        String s = String.valueOf(v);
        // CSV 公式注入防护：以 = + - @ 或制表符/回车开头的单元格加单引号，Excel 不把内容当公式执行
        if (!s.isEmpty()) {
            char first = s.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                s = "'" + s;
            }
        }
        String q = String.valueOf((char) 34);
        if (s.indexOf(44) >= 0 || s.indexOf(34) >= 0 || s.indexOf(10) >= 0 || s.indexOf(13) >= 0) {
            return q + s.replace(q, q + q) + q;
        }
        return s;
    }
}

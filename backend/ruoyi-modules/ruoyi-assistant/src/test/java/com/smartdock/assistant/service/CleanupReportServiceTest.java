package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.CleanupReport;
import com.smartdock.assistant.domain.vo.CleanupReportVo;
import com.smartdock.assistant.mapper.CleanupReportMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q20-1 清理报告：字段落库、分表计数 JSON、审计/本人分页时间窗、CSV 导出与上限。
 */
@Tag("local")
class CleanupReportServiceTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final ObjectMapper JSON = new ObjectMapper();
    private final CleanupReportMapper mapper = mock(CleanupReportMapper.class);
    private final CleanupReportService service = new CleanupReportService(mapper);

    private static Date at(int y, int mo, int d, int h, int mi, int s) {
        return Date.from(LocalDateTime.of(y, mo, d, h, mi, s).atZone(ZONE).toInstant());
    }

    private static CleanupReport row(long id, Long userId, Date createTime, String operator) {
        CleanupReport r = new CleanupReport();
        r.setId(id);
        r.setTenantId("t1");
        r.setUserId(userId);
        r.setRequestedBy(99L);
        r.setMode("PERSONAL+AUDIT_ANON");
        r.setTableCounts("{\"assistant_message\":3}");
        r.setFileCount(2);
        r.setTransferredAutomations(1);
        r.setCancelledAutomations(4);
        r.setRetentionUntil(Date.from(LocalDateTime.of(2029, 12, 31, 0, 0).atZone(ZONE).toInstant()));
        r.setCreateTime(createTime);
        r.setOperatorName(operator);
        return r;
    }

    @Test
    void 记录报告_全部要求字段落库_id与创建时间补齐_VO口径别名齐全() {
        Date until = at(2029, 12, 31, 0, 0, 0);

        CleanupReportVo vo = service.recordReport("t1", 7L, 99L, "PERSONAL+AUDIT_ANON",
            "{\"assistant_message\":3,\"automation\":2}", 5, 2, 4, until);

        ArgumentCaptor<CleanupReport> cap = ArgumentCaptor.forClass(CleanupReport.class);
        verify(mapper).insertOne(cap.capture());
        CleanupReport saved = cap.getValue();
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getTenantId()).isEqualTo("t1");
        assertThat(saved.getUserId()).isEqualTo(7L);
        assertThat(saved.getRequestedBy()).isEqualTo(99L);
        assertThat(saved.getMode()).isEqualTo("PERSONAL+AUDIT_ANON");
        assertThat(saved.getTableCounts()).isEqualTo("{\"assistant_message\":3,\"automation\":2}");
        assertThat(saved.getFileCount()).isEqualTo(5);
        assertThat(saved.getTransferredAutomations()).isEqualTo(2);
        assertThat(saved.getCancelledAutomations()).isEqualTo(4);
        assertThat(saved.getRetentionUntil()).isEqualTo(until);
        assertThat(saved.getCreateTime()).isNotNull();

        assertThat(vo.getId()).isEqualTo(saved.getId());
        assertThat(vo.getTableCounts()).contains("assistant_message");
        assertThat(vo.getFileCount()).isEqualTo(5);
        assertThat(vo.getAutomationTransferredCount()).isEqualTo(2);
        assertThat(vo.getTransferredAutomations()).isEqualTo(2);
        assertThat(vo.getAutomationCancelledCount()).isEqualTo(4);
        assertThat(vo.getCancelledAutomations()).isEqualTo(4);
        assertThat(vo.getRetentionDeadline()).isEqualTo("2029-12-31");
        assertThat(vo.getCreateTime()).isNotNull();
    }

    @Test
    void 分表计数JSON_十八个键齐全() throws Exception {
        PurgeService.CleanupCounts counts = new PurgeService.CleanupCounts(
            "PERSONAL+AUDIT_ANON", 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18);

        JsonNode node = JSON.readTree(service.countsJson(counts));

        assertThat(node.size()).isEqualTo(18);
        assertThat(node.get("assistant_message").asInt()).isEqualTo(1);
        assertThat(node.get("assistant_conversation").asInt()).isEqualTo(2);
        assertThat(node.get("assistant_run_anonymized").asInt()).isEqualTo(3);
        assertThat(node.get("assistant_action_anonymized").asInt()).isEqualTo(4);
        assertThat(node.get("assistant_attachment").asInt()).isEqualTo(5);
        assertThat(node.get("assistant_compaction").asInt()).isEqualTo(6);
        assertThat(node.get("assistant_run_issue").asInt()).isEqualTo(7);
        assertThat(node.get("assistant_memory").asInt()).isEqualTo(8);
        assertThat(node.get("assistant_memory_pref").asInt()).isEqualTo(9);
        assertThat(node.get("assistant_user_pref").asInt()).isEqualTo(10);
        assertThat(node.get("notice").asInt()).isEqualTo(11);
        assertThat(node.get("automation").asInt()).isEqualTo(12);
        assertThat(node.get("automation_run").asInt()).isEqualTo(13);
        assertThat(node.get("assistant_memory_auto_task").asInt()).isEqualTo(14);
        assertThat(node.get("assistant_memory_consolidation_batch").asInt()).isEqualTo(15);
        assertThat(node.get("assistant_subagent_run").asInt()).isEqualTo(16);
        assertThat(node.get("assistant_subagent_event").asInt()).isEqualTo(17);
        assertThat(node.get("assistant_web_search_log").asInt()).isEqualTo(18);
    }

    @Test
    void 本人报告查询_异主或无行一律404_本人返回VO() {
        CleanupReport r = row(1L, 7L, at(2026, 12, 17, 10, 0, 0), "操作员甲");
        when(mapper.selectOne("t1", 1L)).thenReturn(r);

        assertThatThrownBy(() -> service.getOwned("t1", 8L, 1L))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
        CleanupReportVo vo = service.getOwned("t1", 7L, 1L);
        assertThat(vo.getUserId()).isEqualTo(7L);
        assertThat(vo.getOperatorName()).isEqualTo("操作员甲");

        when(mapper.selectOne("t1", 2L)).thenReturn(null);
        assertThatThrownBy(() -> service.getOwned("t1", 7L, 2L))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
    }

    @Test
    void 本人列表_条数夹在1到100_空操作人归一为空() {
        when(mapper.listOwned("t1", 7L, 100)).thenReturn(List.of(row(1L, 7L, null, "  ")));
        when(mapper.listOwned("t1", 7L, 1)).thenReturn(List.of());

        List<CleanupReportVo> limited = service.listOwned("t1", 7L, 500);
        assertThat(limited).hasSize(1);
        assertThat(limited.get(0).getOperatorName()).isNull();
        assertThat(service.listOwned("t1", 7L, 0)).isEmpty();
        verify(mapper).listOwned("t1", 7L, 100);
        verify(mapper).listOwned("t1", 7L, 1);
    }

    @Test
    void 审计分页_租户范围时间窗按东八区_分页参数夹紧() {
        when(mapper.selectPage(eq("t1"), any(), any(), eq(25), eq(50)))
            .thenReturn(List.of(row(1L, 7L, at(2026, 12, 10, 10, 0, 0), "操作员甲")));
        when(mapper.countPage(eq("t1"), any(), any())).thenReturn(60L);

        CleanupReportService.ReportPage page = service.pageReports("t1", 3, 25,
            "2026-12-01", "2026-12-17");

        assertThat(page.total()).isEqualTo(60);
        assertThat(page.rows()).hasSize(1);
        ArgumentCaptor<Date> begin = ArgumentCaptor.forClass(Date.class);
        ArgumentCaptor<Date> end = ArgumentCaptor.forClass(Date.class);
        verify(mapper).selectPage(eq("t1"), begin.capture(), end.capture(), eq(25), eq(50));
        verify(mapper).countPage("t1", begin.getValue(), end.getValue());
        assertThat(begin.getValue()).isEqualTo(at(2026, 12, 1, 0, 0, 0));
        assertThat(end.getValue()).isEqualTo(at(2026, 12, 18, 0, 0, 0));
    }

    @Test
    void 审计分页_越界分页参数夹紧_坏时间400不查库() {
        when(mapper.selectPage(eq("t1"), isNull(), isNull(), eq(100), eq(0)))
            .thenReturn(List.of());
        when(mapper.countPage("t1", null, null)).thenReturn(0L);

        service.pageReports("t1", 0, 999, null, null);

        verify(mapper).selectPage("t1", null, null, 100, 0);
        assertThatThrownBy(() -> service.pageReports("t1", 1, 20, "2026/12/01", null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    @Test
    void 本人报告分页_只查本人在租户内且时间窗过滤与翻页正确() {
        List<CleanupReport> rows = List.of(
            row(1L, 7L, at(2026, 12, 10, 10, 0, 0), "a"),
            row(2L, 7L, at(2026, 12, 12, 10, 0, 0), "b"),
            row(3L, 7L, at(2026, 12, 15, 10, 0, 0), "c"));
        when(mapper.listAllOwned("t1", 7L)).thenReturn(rows);

        CleanupReportService.ReportPage page1 = service.pageOwnedReports("t1", 7L, 1, 1,
            "2026-12-11", "2026-12-14");

        assertThat(page1.total()).isEqualTo(1);
        assertThat(page1.rows()).hasSize(1);
        assertThat(page1.rows().get(0).getId()).isEqualTo(2L);
        assertThat(service.pageOwnedReports("t1", 7L, 2, 1, "2026-12-11", "2026-12-14").rows()).isEmpty();
        verify(mapper, org.mockito.Mockito.times(2)).listAllOwned("t1", 7L);
        verify(mapper, never()).selectPage(any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    void 审计导出CSV_带BOM和表头_含操作人与保留截止日_行超5000拒绝() {
        when(mapper.selectForExport(eq("t1"), isNull(), isNull(), eq(5001)))
            .thenReturn(List.of(row(1L, 7L, at(2026, 12, 17, 10, 0, 0), "操作员甲")));

        byte[] csv = service.exportReportsCsv("t1", null, null);
        String text = new String(csv, StandardCharsets.UTF_8);
        assertThat(csv[0] & 0xFF).isEqualTo(0xEF);
        assertThat(csv[1] & 0xFF).isEqualTo(0xBB);
        assertThat(csv[2] & 0xFF).isEqualTo(0xBF);
        assertThat(text).contains("id,tenantId,tableCounts,fileCount,automationTransferredCount,"
            + "automationCancelledCount,retentionDeadline,operatorName,createTime");
        assertThat(text).contains("2029-12-31").contains("操作员甲").contains("2026-12-17 10:00:00");

        List<CleanupReport> many = new ArrayList<>(Collections.nCopies(5001,
            row(1L, 7L, at(2026, 12, 17, 10, 0, 0), "a")));
        when(mapper.selectForExport(eq("t1"), any(), any(), eq(5001))).thenReturn(many);
        assertThatThrownBy(() -> service.exportReportsCsv("t1", "2026-12-01", null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    @Test
    void CSV导出_公式触发前缀加单引号_防Excel注入() {
        when(mapper.selectForExport(eq("t1"), isNull(), isNull(), eq(5001))).thenReturn(List.of(
            row(1L, 7L, at(2026, 12, 17, 10, 0, 0), "=1+1"),
            row(2L, 7L, at(2026, 12, 17, 10, 0, 0), "+cmd"),
            row(3L, 7L, at(2026, 12, 17, 10, 0, 0), "-2"),
            row(4L, 7L, at(2026, 12, 17, 10, 0, 0), "@SUM(A1)")));
        String text = new String(service.exportReportsCsv("t1", null, null), StandardCharsets.UTF_8);
        assertThat(text).contains("'=1+1").contains("'+cmd").contains("'-2").contains("'@SUM(A1)");
        assertThat(text).doesNotContain(",=1+1").doesNotContain(",+cmd").doesNotContain(",@SUM(A1)");
    }

    @Test
    void 本人导出CSV_时间窗过滤后输出且不含异主数据() {
        when(mapper.listAllOwned("t1", 7L)).thenReturn(List.of(
            row(1L, 7L, at(2026, 12, 10, 10, 0, 0), "a"),
            row(2L, 7L, at(2026, 12, 12, 10, 0, 0), "b")));

        byte[] csv = service.exportOwnedReportsCsv("t1", 7L, "2026-12-11", "2026-12-13");
        String text = new String(csv, StandardCharsets.UTF_8);
        assertThat(text).contains("id,tenantId,tableCounts").doesNotContain("\n1,").contains("\n2,");
        verify(mapper).listAllOwned("t1", 7L);
    }

    @Test
    void 时间解析_支持日期时间格式_非法报400() {
        assertThat(CleanupReportService.parseTime("2026-12-17", false)).isEqualTo(at(2026, 12, 17, 0, 0, 0));
        assertThat(CleanupReportService.parseTime("2026-12-17", true)).isEqualTo(at(2026, 12, 18, 0, 0, 0));
        assertThat(CleanupReportService.parseTime("2026-12-17 10:20:30", false))
            .isEqualTo(at(2026, 12, 17, 10, 20, 30));
        assertThat(CleanupReportService.parseTime("2026-12-17 23:59:59", true))
            .isEqualTo(at(2026, 12, 18, 0, 0, 0));
        assertThat(CleanupReportService.parseTime("2026-12-17T10:20:30", false))
            .isEqualTo(at(2026, 12, 17, 10, 20, 30));
        assertThat(CleanupReportService.parseTime("2026-12-17T02:20:30Z", false))
            .isEqualTo(at(2026, 12, 17, 10, 20, 30));
        assertThat(CleanupReportService.parseTime(" ", false)).isNull();
        assertThatThrownBy(() -> CleanupReportService.parseTime("bad", false))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    @Test
    void 结束日期开区间_当天最后一毫秒被包含_次日零点及跨天不串_所有SQL均为严格小于() throws Exception {
        // 三个 mapper 方法的时间窗操作符必须都是 <（上界=次日零点），不能是 <=
        for (String method : List.of("selectPage", "countPage", "selectForExport")) {
            java.lang.reflect.Method m = switch (method) {
                case "selectPage" -> CleanupReportMapper.class.getMethod(method, String.class, Date.class,
                    Date.class, int.class, int.class);
                case "countPage" -> CleanupReportMapper.class.getMethod(method, String.class, Date.class, Date.class);
                default -> CleanupReportMapper.class.getMethod(method, String.class, Date.class, Date.class, int.class);
            };
            String sql = m.getAnnotation(org.apache.ibatis.annotations.Select.class).value()[0];
            assertThat(sql).as(method).contains("create_time &lt; #{end}")
                .doesNotContain("create_time &lt;= #{end}");
        }

        Date lastMsOfDay = new Date(at(2026, 12, 17, 23, 59, 59).getTime() + 999);
        Date nextMidnight = at(2026, 12, 18, 0, 0, 0);
        Date prevLastMs = new Date(at(2026, 12, 16, 23, 59, 59).getTime() + 999);
        when(mapper.listAllOwned("t1", 7L)).thenReturn(List.of(
            row(1L, 7L, prevLastMs, "prev"),
            row(2L, 7L, lastMsOfDay, "last-ms"),
            row(3L, 7L, nextMidnight, "next-day")));

        CleanupReportService.ReportPage page = service.pageOwnedReports("t1", 7L, 1, 20,
            "2026-12-17", "2026-12-17");
        assertThat(page.rows()).extracting(CleanupReportVo::getId).containsExactly(2L);
        // 作者导出同口径
        String csv = new String(service.exportOwnedReportsCsv("t1", 7L, "2026-12-17", "2026-12-17"),
            StandardCharsets.UTF_8);
        assertThat(csv).contains("\n2,").doesNotContain("\n1,").doesNotContain("\n3,");

        // 审计分页/导出把次日零点开区间上界传给 mapper
        when(mapper.selectPage(eq("t1"), any(), any(), eq(20), eq(0))).thenReturn(List.of());
        when(mapper.countPage(eq("t1"), any(), any())).thenReturn(0L);
        when(mapper.selectForExport(eq("t1"), any(), any(), eq(5001))).thenReturn(List.of());
        service.pageReports("t1", 1, 20, "2026-12-17", "2026-12-17");
        service.exportReportsCsv("t1", "2026-12-17", "2026-12-17");
        ArgumentCaptor<Date> beginCap = ArgumentCaptor.forClass(Date.class);
        ArgumentCaptor<Date> endCap = ArgumentCaptor.forClass(Date.class);
        verify(mapper).selectPage(eq("t1"), beginCap.capture(), endCap.capture(), eq(20), eq(0));
        assertThat(beginCap.getValue()).isEqualTo(at(2026, 12, 17, 0, 0, 0));
        assertThat(endCap.getValue()).isEqualTo(nextMidnight);
        verify(mapper).countPage("t1", beginCap.getValue(), endCap.getValue());
        ArgumentCaptor<Date> exportBegin = ArgumentCaptor.forClass(Date.class);
        ArgumentCaptor<Date> exportEnd = ArgumentCaptor.forClass(Date.class);
        verify(mapper).selectForExport(eq("t1"), exportBegin.capture(), exportEnd.capture(), eq(5001));
        assertThat(exportBegin.getValue()).isEqualTo(at(2026, 12, 17, 0, 0, 0));
        assertThat(exportEnd.getValue()).isEqualTo(nextMidnight);
    }

    @Test
    void 日期格式化_跨UTC日界线按东八区取日期() {
        CleanupReport r = row(1L, 7L, null, null);
        r.setRetentionUntil(Date.from(LocalDate.of(2029, 1, 1).atStartOfDay(ZONE).toInstant()));
        when(mapper.selectOne("t1", 1L)).thenReturn(r);
        assertThat(service.getOwned("t1", 7L, 1L).getRetentionDeadline()).isEqualTo("2029-01-01");
    }
}

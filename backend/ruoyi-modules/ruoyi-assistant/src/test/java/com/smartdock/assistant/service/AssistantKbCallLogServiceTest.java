package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.KbCallLogQueryBo;
import com.smartdock.assistant.domain.model.KbCallLog;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.KbCallLogPageVo;
import com.smartdock.assistant.domain.vo.KbCallLogSummaryVo;
import com.smartdock.assistant.domain.vo.KbCallLogVo;
import com.smartdock.assistant.mapper.KbCallLogMapper;
import com.smartdock.assistant.mapper.KbCallLogMapper.SummaryRow;
import com.smartdock.assistant.mapper.KbConnectionMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 知识库检索日志查询服务单测：分页默认值与封顶、筛选条件透传、status/时间格式校验 400、
 * 租户只取参数、最近 30 天引用命中率口径、空库不除零、验收结果 classpath 读取与连接名补全。
 */
@Tag("local")
class AssistantKbCallLogServiceTest {

    private static final String TENANT = "t1";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 28, 10, 0);

    private KbCallLogMapper callLogMapper;
    private KbConnectionMapper connectionMapper;
    private AssistantKbCallLogService service;

    @BeforeEach
    void setUp() {
        callLogMapper = mock(KbCallLogMapper.class);
        connectionMapper = mock(KbConnectionMapper.class);
        service = new AssistantKbCallLogService(callLogMapper, connectionMapper);
        when(callLogMapper.countByQuery(any(), any(), any(), any(), any(), any())).thenReturn(0L);
        when(callLogMapper.selectPage(any(), any(), any(), any(), any(), any(), anyLong(), anyInt()))
            .thenReturn(List.of());
        when(callLogMapper.selectSummary(any(), any())).thenReturn(summaryRow(0L, 0L));
        when(connectionMapper.selectByTenant(any())).thenReturn(List.of());
    }

    private static SummaryRow summaryRow(Long totalCalls, Long citationHitCount) {
        SummaryRow row = new SummaryRow();
        row.setTotalCalls(totalCalls);
        row.setCitationHitCount(citationHitCount);
        return row;
    }

    private static KbCallLogQueryBo bo(Integer pageNum, Integer pageSize, String status, Long connectionId,
                                       String keyword, String from, String to) {
        return new KbCallLogQueryBo(pageNum, pageSize, status, connectionId, keyword, from, to);
    }

    private static KbCallLog row(Long id, Long connectionId, String queryText) {
        KbCallLog log = new KbCallLog();
        log.setId(id);
        log.setTenantId(TENANT);
        log.setConnectionId(connectionId);
        log.setExpertId(9L);
        log.setUserId(7L);
        log.setQueryHash("hash-" + id);
        log.setQueryText(queryText);
        log.setHitCount(2);
        log.setDurationMs(35);
        log.setStatus("OK");
        log.setErrorType(null);
        log.setCreateTime(LocalDateTime.of(2026, 12, 28, 9, 30));
        return log;
    }

    @Test
    void defaultsAndClampPageNumPageSize() {
        service.page(TENANT, bo(null, null, null, null, null, null, null), NOW);
        verify(callLogMapper).selectPage(eq(TENANT), isNull(), isNull(), isNull(), isNull(), isNull(),
            eq(0L), eq(20));
        verify(callLogMapper).countByQuery(eq(TENANT), isNull(), isNull(), isNull(), isNull(), isNull());

        service.page(TENANT, bo(0, 500, null, null, null, null, null), NOW);
        verify(callLogMapper).selectPage(eq(TENANT), isNull(), isNull(), isNull(), isNull(), isNull(),
            eq(0L), eq(100));

        service.page(TENANT, bo(-3, 0, null, null, null, null, null), NOW);
        verify(callLogMapper, times(2)).selectPage(eq(TENANT), isNull(), isNull(),
            isNull(), isNull(), isNull(), eq(0L), eq(20));

        service.page(TENANT, bo(3, 50, null, null, null, null, null), NOW);
        verify(callLogMapper).selectPage(eq(TENANT), isNull(), isNull(), isNull(), isNull(), isNull(),
            eq(100L), eq(50));
    }

    @Test
    void nullQueryBoFallsBackToDefaults() {
        KbCallLogPageVo page = service.page(TENANT, null, NOW);

        assertThat(page.pageNum()).isEqualTo(1);
        assertThat(page.pageSize()).isEqualTo(20);
        assertThat(page.retentionDays()).isEqualTo(90);
        verify(callLogMapper).selectPage(eq(TENANT), isNull(), isNull(), isNull(), isNull(), isNull(),
            eq(0L), eq(20));
    }

    @Test
    void filtersNormalizedAndPassedToMapper() {
        service.page(TENANT, bo(2, 10, " ok ", 100L, "  年假  ", "2026-12-01", "2026-12-02T10:30:00"), NOW);

        verify(callLogMapper).countByQuery(eq(TENANT), eq("OK"), eq(100L), eq("年假"),
            eq(LocalDateTime.of(2026, 12, 1, 0, 0)), eq(LocalDateTime.of(2026, 12, 2, 10, 30)));
        verify(callLogMapper).selectPage(eq(TENANT), eq("OK"), eq(100L), eq("年假"),
            eq(LocalDateTime.of(2026, 12, 1, 0, 0)), eq(LocalDateTime.of(2026, 12, 2, 10, 30)),
            eq(10L), eq(10));
    }

    @Test
    void dateOnlyToCoversWholeDayAndBlankFiltersAreNull() {
        service.page(TENANT, bo(1, 20, "   ", null, "   ", "2026-12-01", "2026-12-02"), NOW);

        verify(callLogMapper).countByQuery(eq(TENANT), isNull(), isNull(), isNull(),
            eq(LocalDateTime.of(2026, 12, 1, 0, 0)),
            eq(LocalDateTime.of(2026, 12, 2, 23, 59, 59, 999_999_999)));
    }

    @Test
    void invalidStatusRejectedWith400() {
        assertThatThrownBy(() -> service.page(TENANT, bo(1, 20, "FAILED", null, null, null, null), NOW))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verifyNoInteractions(callLogMapper);
    }

    @Test
    void invalidFromOrToRejectedWith400() {
        assertThatThrownBy(() -> service.page(TENANT, bo(1, 20, null, null, null, "2026/12/01", null), NOW))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> service.page(TENANT, bo(1, 20, null, null, null, null, "not-a-date"), NOW))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verifyNoInteractions(callLogMapper);
    }

    @Test
    void allStatusesAcceptedAndNormalized() {
        for (String status : new String[] {"OK", "EMPTY", "DEGRADED", "BLOCKED", "ERROR"}) {
            service.page(TENANT, bo(1, 20, status.toLowerCase(), null, null, null, null), NOW);
            verify(callLogMapper).countByQuery(eq(TENANT), eq(status), isNull(), isNull(), isNull(), isNull());
        }
    }

    @Test
    void tenantIdComesOnlyFromArgument() {
        when(callLogMapper.countByQuery(eq("t-other"), any(), any(), any(), any(), any())).thenReturn(1L);
        when(callLogMapper.selectPage(eq("t-other"), any(), any(), any(), any(), any(), anyLong(), anyInt()))
            .thenReturn(List.of(row(1L, 100L, "年假")));
        when(callLogMapper.selectSummary(eq("t-other"), any())).thenReturn(summaryRow(1L, 1L));

        KbCallLogPageVo page = service.page("t-other", bo(1, 20, null, null, null, null, null), NOW);

        assertThat(page.total()).isEqualTo(1);
        verify(callLogMapper).countByQuery(eq("t-other"), any(), any(), any(), any(), any());
        verify(callLogMapper).selectPage(eq("t-other"), any(), any(), any(), any(), any(), anyLong(), anyInt());
        verify(callLogMapper).selectSummary(eq("t-other"), any());
        verify(connectionMapper).selectByTenant("t-other");
    }

    @Test
    void marksAllVoFieldsAndSkipsUserId() {
        when(callLogMapper.countByQuery(eq(TENANT), any(), any(), any(), any(), any())).thenReturn(1L);
        KbCallLog entity = row(11L, 100L, "年假有几天");
        entity.setErrorType("TIMEOUT");
        entity.setStatus("DEGRADED");
        entity.setTriggerType("SYSTEM");
        when(callLogMapper.selectPage(eq(TENANT), any(), any(), any(), any(), any(), anyLong(), anyInt()))
            .thenReturn(List.of(entity));

        KbCallLogPageVo page = service.page(TENANT, bo(1, 20, null, null, null, null, null), NOW);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).hasSize(1);
        KbCallLogVo vo = page.items().get(0);
        assertThat(vo.id()).isEqualTo(11L);
        assertThat(vo.connectionId()).isEqualTo(100L);
        assertThat(vo.expertId()).isEqualTo(9L);
        assertThat(vo.queryText()).isEqualTo("年假有几天");
        assertThat(vo.queryHash()).isEqualTo("hash-11");
        assertThat(vo.hitCount()).isEqualTo(2);
        assertThat(vo.durationMs()).isEqualTo(35);
        assertThat(vo.status()).isEqualTo("DEGRADED");
        assertThat(vo.errorType()).isEqualTo("TIMEOUT");
        assertThat(vo.createTime()).isEqualTo(LocalDateTime.of(2026, 12, 28, 9, 30));
        assertThat(vo.triggerType()).isEqualTo("SYSTEM");
    }

    @Test
    void oldRowsWithoutTriggerTypeKeepNull() {
        when(callLogMapper.countByQuery(eq(TENANT), any(), any(), any(), any(), any())).thenReturn(1L);
        when(callLogMapper.selectPage(eq(TENANT), any(), any(), any(), any(), any(), anyLong(), anyInt()))
            .thenReturn(List.of(row(12L, 100L, "旧数据")));

        KbCallLogPageVo page = service.page(TENANT, bo(1, 20, null, null, null, null, null), NOW);

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).triggerType()).isNull();
    }

    @Test
    void citationHitRateUsesThirtyDaySummaryWithOneDecimal() {
        when(callLogMapper.selectSummary(eq(TENANT), any())).thenReturn(summaryRow(200L, 189L));

        KbCallLogSummaryVo summary = service.summary(TENANT, NOW);

        assertThat(summary.totalCalls()).isEqualTo(200L);
        assertThat(summary.citationHitCount()).isEqualTo(189L);
        assertThat(summary.citationHitRate()).isEqualTo(94.5);
        verify(callLogMapper).selectSummary(TENANT, NOW.minusDays(30));
    }

    @Test
    void citationHitRateRoundsToOneDecimalAndNeverDividesByZero() {
        assertThat(AssistantKbCallLogService.citationHitRate(0L, 0L)).isZero();
        assertThat(AssistantKbCallLogService.citationHitRate(1L, 3L)).isEqualTo(33.3);
        assertThat(AssistantKbCallLogService.citationHitRate(2L, 3L)).isEqualTo(66.7);
        assertThat(AssistantKbCallLogService.citationHitRate(200L, 200L)).isEqualTo(100.0);
        // 命中数不会超过总数（防御脏数据）
        assertThat(AssistantKbCallLogService.citationHitRate(5L, 4L)).isEqualTo(100.0);
    }

    @Test
    void emptyLibraryReturnsZeroRateWithoutDivideByZero() {
        KbCallLogPageVo page = service.page(TENANT, bo(1, 20, null, null, null, null, null), NOW);

        assertThat(page.total()).isZero();
        assertThat(page.items()).isEmpty();
        assertThat(page.summary().totalCalls()).isZero();
        assertThat(page.summary().citationHitCount()).isZero();
        assertThat(page.summary().citationHitRate()).isZero();
        assertThat(page.summary().acceptanceTotal()).isEqualTo(10);
    }

    @Test
    void summaryIgnoresListFiltersAndReadsAcceptanceFromClasspath() {
        when(callLogMapper.selectSummary(eq(TENANT), any())).thenReturn(summaryRow(10L, 9L));

        KbCallLogPageVo page = service.page(TENANT,
            bo(1, 20, "ERROR", 100L, "年假", "2026-12-01", "2026-12-02"), NOW);

        verify(callLogMapper).selectSummary(TENANT, NOW.minusDays(30));
        KbCallLogSummaryVo summary = page.summary();
        assertThat(summary.totalCalls()).isEqualTo(10L);
        assertThat(summary.citationHitCount()).isEqualTo(9L);
        assertThat(summary.citationHitRate()).isEqualTo(90.0);
        assertThat(summary.acceptancePassed()).isEqualTo(10);
        assertThat(summary.acceptanceTotal()).isEqualTo(10);
        assertThat(summary.acceptanceCheckedAt()).isEqualTo("2026-12-28");
        assertThat(summary.acceptanceMethod())
            .contains("本地模拟连接自动验收").contains("待部署环境复测")
            .doesNotContain("真机通过");
    }

    @Test
    void connectionNameResolvedWithinTenantAndNullWhenMissing() {
        when(callLogMapper.countByQuery(eq(TENANT), any(), any(), any(), any(), any())).thenReturn(2L);
        when(callLogMapper.selectPage(eq(TENANT), any(), any(), any(), any(), any(), anyLong(), anyInt()))
            .thenReturn(List.of(row(1L, 100L, "问题一"), row(2L, 200L, "问题二")));
        KbConnection conn = new KbConnection();
        conn.setId(100L);
        conn.setTenantId(TENANT);
        conn.setDisplayName("制度知识库");
        when(connectionMapper.selectByTenant(TENANT)).thenReturn(List.of(conn));

        KbCallLogPageVo page = service.page(TENANT, bo(1, 20, null, null, null, null, null), NOW);

        assertThat(page.items().get(0).connectionName()).isEqualTo("制度知识库");
        assertThat(page.items().get(1).connectionName()).isNull();
        verify(connectionMapper).selectByTenant(TENANT);
    }

    @Test
    void connectionNameFailureDegradesToNullWithoutBreakingPage() {
        when(callLogMapper.countByQuery(eq(TENANT), any(), any(), any(), any(), any())).thenReturn(1L);
        when(callLogMapper.selectPage(eq(TENANT), any(), any(), any(), any(), any(), anyLong(), anyInt()))
            .thenReturn(List.of(row(1L, 100L, "问题一")));
        when(connectionMapper.selectByTenant(TENANT)).thenThrow(new IllegalStateException("db down"));

        KbCallLogPageVo page = service.page(TENANT, bo(1, 20, null, null, null, null, null), NOW);

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).connectionName()).isNull();
        assertThat(page.items().get(0).queryText()).isEqualTo("问题一");
    }

    @Test
    void keywordTooLongRejectedWith400() {
        assertThatThrownBy(() -> service.page(TENANT,
            bo(1, 20, null, null, "字".repeat(201), null, null), NOW))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verifyNoInteractions(callLogMapper);
        service.page(TENANT, bo(1, 20, null, null, "字".repeat(200), null, null), NOW);
    }

    @Test
    void pageNumTooLargeRejectedWith400() {
        assertThatThrownBy(() -> service.page(TENANT,
            bo(10001, 20, null, null, null, null, null), NOW))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verifyNoInteractions(callLogMapper);
    }
}

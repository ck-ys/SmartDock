package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import com.smartdock.assistant.domain.bo.RetentionCleanupBo;
import com.smartdock.assistant.domain.vo.CleanupReportVo;
import com.smartdock.assistant.domain.vo.RetentionPolicyVo;
import com.smartdock.assistant.service.CleanupReportService;
import com.smartdock.assistant.service.PersonalDataCleanupService;
import com.smartdock.assistant.service.PersonalDataExportService;
import com.smartdock.assistant.service.RetentionPolicyService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import com.smartdock.shared.tenant.support.TenantContext;
import jakarta.servlet.http.HttpServletResponse;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q20-1 数据保留与清理页面端点：本人/审计范围、审计日志注解、成员离场导出与权限。
 */
@Tag("local")
class AssistantRetentionControllerTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private final RetentionPolicyService policyService = mock(RetentionPolicyService.class);
    private final PersonalDataCleanupService cleanupService = mock(PersonalDataCleanupService.class);
    private final CleanupReportService reportService = mock(CleanupReportService.class);
    private final PersonalDataExportService exportService = mock(PersonalDataExportService.class);
    private final ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
    private final TenantContext tenantContext = mock(TenantContext.class);
    private final AssistantRetentionController controller = new AssistantRetentionController(
        policyService, cleanupService, reportService, exportService, scopeResolver, tenantContext);

    private void memberScope() {
        when(scopeResolver.resolve()).thenReturn(
            new ActiveScopeResolver.Context(ActiveScopeResolver.Scope.TENANT, TENANT, USER, false, false));
    }

    private static CleanupReportVo report(long id) {
        CleanupReportVo v = new CleanupReportVo();
        v.setId(id);
        v.setUserId(USER);
        v.setTenantId(TENANT);
        v.setOperatorName("操作员甲");
        return v;
    }

    @Test
    void 保留口径端点_返回固定口径VO() {
        RetentionPolicyVo vo = new RetentionPolicyVo();
        vo.setMessageRetentionDays(90);
        when(policyService.currentPolicy()).thenReturn(vo);

        R<RetentionPolicyVo> r = controller.policy();

        assertThat(r.getCode()).isEqualTo(200);
        assertThat(r.getData().getMessageRetentionDays()).isEqualTo(90);
        verify(policyService).currentPolicy();
    }

    @Test
    void 报告分页_普通成员只能查本人报告_不带租户全量查询() {
        memberScope();
        when(tenantContext.isPlatformAdmin(USER)).thenReturn(false);
        when(tenantContext.hasMenuPermission(USER, "smartdock:assistant:audit:query")).thenReturn(false);
        when(reportService.pageOwnedReports(TENANT, USER, 2, 50, "2026-12-01", "2026-12-17"))
            .thenReturn(new CleanupReportService.ReportPage(List.of(report(1L)), 3));

        TableDataInfo<CleanupReportVo> page = controller.reports(2, 50, "2026-12-01", "2026-12-17");

        assertThat(page.getTotal()).isEqualTo(3);
        assertThat(page.getRows()).hasSize(1);
        verify(reportService).pageOwnedReports(TENANT, USER, 2, 50, "2026-12-01", "2026-12-17");
        verify(reportService, never()).pageReports(org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void 报告分页_持审计权限或平台管理员查租户范围() {
        memberScope();
        when(tenantContext.isPlatformAdmin(USER)).thenReturn(false);
        when(tenantContext.hasMenuPermission(USER, "smartdock:assistant:audit:query")).thenReturn(true);
        when(reportService.pageReports(TENANT, 1, 20, null, null))
            .thenReturn(new CleanupReportService.ReportPage(List.of(report(2L)), 8));

        TableDataInfo<CleanupReportVo> auditPage = controller.reports(1, 20, null, null);
        assertThat(auditPage.getTotal()).isEqualTo(8);
        verify(reportService).pageReports(TENANT, 1, 20, null, null);

        when(tenantContext.isPlatformAdmin(USER)).thenReturn(true);
        when(reportService.pageReports(TENANT, 1, 20, null, null))
            .thenReturn(new CleanupReportService.ReportPage(List.of(), 0));
        controller.reports(1, 20, null, null);
        verify(reportService, org.mockito.Mockito.times(2)).pageReports(TENANT, 1, 20, null, null);
    }

    @Test
    void 报告导出_普通成员导出本人范围_审计身份导出全租户范围() throws Exception {
        memberScope();
        when(tenantContext.isPlatformAdmin(USER)).thenReturn(false);
        when(tenantContext.hasMenuPermission(USER, "smartdock:assistant:audit:query")).thenReturn(false);
        byte[] ownedCsv = "id\n1\n".getBytes(StandardCharsets.UTF_8);
        when(reportService.exportOwnedReportsCsv(TENANT, USER, "2026-12-01", "2026-12-17"))
            .thenReturn(ownedCsv);
        MockHttpServletResponse resp = new MockHttpServletResponse();

        controller.exportReports("2026-12-01", "2026-12-17", resp);

        assertThat(resp.getContentAsByteArray()).isEqualTo(ownedCsv);
        assertThat(resp.getContentType()).startsWith("text/csv");
        assertThat(resp.getHeader("Content-Disposition")).contains("assistant-cleanup-reports.csv");
        verify(reportService).exportOwnedReportsCsv(TENANT, USER, "2026-12-01", "2026-12-17");
        verify(reportService, never()).exportReportsCsv(org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());

        when(tenantContext.isPlatformAdmin(USER)).thenReturn(true);
        byte[] allCsv = "id\n2\n".getBytes(StandardCharsets.UTF_8);
        when(reportService.exportReportsCsv(TENANT, null, null)).thenReturn(allCsv);
        MockHttpServletResponse adminResp = new MockHttpServletResponse();
        controller.exportReports(null, null, adminResp);
        assertThat(adminResp.getContentAsByteArray()).isEqualTo(allCsv);
        verify(reportService).exportReportsCsv(TENANT, null, null);
    }

    @Test
    void 本人导出_始终使用当前登录人_响应JSON附件() throws Exception {
        memberScope();
        byte[] json = "{\"userId\":7}".getBytes(StandardCharsets.UTF_8);
        when(exportService.exportMyData(TENANT, USER)).thenReturn(json);
        MockHttpServletResponse resp = new MockHttpServletResponse();

        controller.exportMyData(resp);

        assertThat(resp.getContentAsByteArray()).isEqualTo(json);
        assertThat(resp.getContentType()).isEqualTo("application/json;charset=UTF-8");
        assertThat(resp.getHeader("Content-Disposition")).contains("my-assistant-data.json");
        verify(exportService).exportMyData(TENANT, USER);
    }

    @Test
    void 本人清除_传递可选类别并把当前登录人固定为清理对象() {
        memberScope();
        RetentionCleanupBo bo = new RetentionCleanupBo();
        bo.setCategories(List.of("memory", "notices"));
        CleanupReportVo expected = report(5L);
        when(cleanupService.cleanup(TENANT, USER, bo)).thenReturn(expected);

        R<CleanupReportVo> r = controller.deleteMyData(bo);

        assertThat(r.getData()).isSameAs(expected);
        verify(cleanupService).cleanup(TENANT, USER, bo);

        controller.deleteMyData(null);
        verify(cleanupService).cleanup(TENANT, USER, null);
    }

    @Test
    void 成员离场导出_按租户内目标成员导出摘要_文件名带目标ID() throws Exception {
        memberScope();
        when(tenantContext.isPlatformAdmin(USER)).thenReturn(true);
        byte[] json = "{\"containsPrivateContent\":false}".getBytes(StandardCharsets.UTF_8);
        when(exportService.exportMemberSummary(TENANT, 88L)).thenReturn(json);
        MockHttpServletResponse resp = new MockHttpServletResponse();

        controller.exportMember(88L, true, resp);

        assertThat(resp.getContentAsByteArray()).isEqualTo(json);
        assertThat(resp.getContentType()).isEqualTo("application/json;charset=UTF-8");
        assertThat(resp.getHeader("Content-Disposition")).contains("member-88-assistant-data.json");
        verify(exportService).exportMemberSummary(TENANT, 88L);
    }

    @Test
    void 成员离场导出_非owner或平台管理员403_未二次确认400() throws Exception {
        memberScope();
        when(tenantContext.isPlatformAdmin(USER)).thenReturn(false);
        assertThat(catchThrowable(() -> controller.exportMember(88L, true, new MockHttpServletResponse())))
            .isInstanceOf(org.dromara.common.core.exception.ServiceException.class)
            .hasMessageContaining("仅 owner 或平台管理员");
        verify(exportService, never()).exportMemberSummary(org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyLong());

        when(tenantContext.isPlatformAdmin(USER)).thenReturn(true);
        assertThat(catchThrowable(() -> controller.exportMember(88L, false, new MockHttpServletResponse())))
            .isInstanceOf(org.dromara.common.core.exception.ServiceException.class)
            .hasMessageContaining("confirm=true");
        verify(exportService, never()).exportMemberSummary(org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void 端点契约_路径权限OR模式与审计日志注解齐全() throws Exception {
        RequestMapping rm = AssistantRetentionController.class.getAnnotation(RequestMapping.class);
        assertThat(rm.value()).containsExactly("/assistant/retention");

        Method policy = AssistantRetentionController.class.getMethod("policy");
        assertThat(policy.getAnnotation(GetMapping.class).value()).containsExactly("/policy");
        assertPermission(policy, SaMode.AND, "smartdock:assistant:use");

        Method reports = AssistantRetentionController.class.getMethod("reports",
            int.class, int.class, String.class, String.class);
        assertThat(reports.getAnnotation(GetMapping.class).value()).containsExactly("/reports");
        assertPermission(reports, SaMode.OR, "smartdock:assistant:use", "smartdock:assistant:audit:query");

        Method exportReports = AssistantRetentionController.class.getMethod("exportReports",
            String.class, String.class, HttpServletResponse.class);
        assertThat(exportReports.getAnnotation(PostMapping.class).value()).containsExactly("/reports/export");
        assertPermission(exportReports, SaMode.OR, "smartdock:assistant:use",
            "smartdock:assistant:audit:query");
        assertLog(exportReports, "AI助手-清理报告导出", BusinessType.EXPORT);

        Method exportMyData = AssistantRetentionController.class.getMethod("exportMyData",
            HttpServletResponse.class);
        assertThat(exportMyData.getAnnotation(PostMapping.class).value()).containsExactly("/my-data/export");
        assertPermission(exportMyData, SaMode.AND, "smartdock:assistant:use");
        assertLog(exportMyData, "AI助手-本人数据导出", BusinessType.EXPORT);

        Method deleteMyData = AssistantRetentionController.class.getMethod("deleteMyData",
            RetentionCleanupBo.class);
        assertThat(deleteMyData.getAnnotation(PostMapping.class).value()).containsExactly("/my-data/delete");
        assertPermission(deleteMyData, SaMode.AND, "smartdock:assistant:use");
        assertLog(deleteMyData, "AI助手-本人数据清除", BusinessType.DELETE);
        RequestBody rb = deleteMyData.getParameters()[0].getAnnotation(RequestBody.class);
        assertThat(rb).isNotNull();
        assertThat(rb.required()).isFalse();

        Method exportMember = AssistantRetentionController.class.getMethod("exportMember",
            Long.class, boolean.class, HttpServletResponse.class);
        assertThat(exportMember.getAnnotation(PostMapping.class).value()).containsExactly("/member/export");
        assertPermission(exportMember, SaMode.AND, "smartdock:assistant:session:manage");
        assertLog(exportMember, "AI助手-成员离场数据导出", BusinessType.EXPORT);
    }

    private static void assertPermission(Method m, SaMode mode, String... values) {
        SaCheckPermission p = m.getAnnotation(SaCheckPermission.class);
        assertThat(p).as(m.getName()).isNotNull();
        assertThat(p.value()).containsExactly(values);
        assertThat(p.mode()).isEqualTo(mode);
    }

    private static void assertLog(Method m, String title, BusinessType type) {
        Log log = m.getAnnotation(Log.class);
        assertThat(log).as(m.getName()).isNotNull();
        assertThat(log.title()).isEqualTo(title);
        assertThat(log.businessType()).isEqualTo(type);
    }
}

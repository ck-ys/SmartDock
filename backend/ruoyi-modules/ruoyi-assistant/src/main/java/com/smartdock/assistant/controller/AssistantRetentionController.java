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
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * 数据保留与个人清除页面接口（Q20-1）：保留口径、本人数据导出/清除、
 * 清理报告审计分页/导出、管理员成员离场导出。所有端点只操作本人或经权限门卫。
 */
@Tag(name = "AI助手-数据保留与清理", description = "保留口径、个人数据导出清除、清理报告审计")
@RestController
@RequestMapping("/assistant/retention")
@RequiredArgsConstructor
public class AssistantRetentionController extends BaseController {

    private final RetentionPolicyService policyService;
    private final PersonalDataCleanupService cleanupService;
    private final CleanupReportService reportService;
    private final PersonalDataExportService exportService;
    private final ActiveScopeResolver scopeResolver;
    private final TenantContext tenantContext;

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/policy")
    public R<RetentionPolicyVo> policy() {
        return R.ok(policyService.currentPolicy());
    }

    @SaCheckPermission(value = {"smartdock:assistant:use", "smartdock:assistant:audit:query"}, mode = SaMode.OR)
    @GetMapping("/reports")
    public TableDataInfo<CleanupReportVo> reports(
        @RequestParam(defaultValue = "1") int pageNum,
        @RequestParam(defaultValue = "20") int pageSize,
        @RequestParam(required = false) String beginTime,
        @RequestParam(required = false) String endTime) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        CleanupReportService.ReportPage page = canAudit(ctx.userId())
            ? reportService.pageReports(ctx.tenantId(), pageNum, pageSize, beginTime, endTime)
            : reportService.pageOwnedReports(ctx.tenantId(), ctx.userId(), pageNum, pageSize, beginTime, endTime);
        TableDataInfo<CleanupReportVo> data = TableDataInfo.build(page.rows());
        data.setTotal(page.total());
        return data;
    }
    private boolean canAudit(Long userId) {
        return tenantContext.isPlatformAdmin(userId)
            || tenantContext.hasMenuPermission(userId, "smartdock:assistant:audit:query");
    }

    @SaCheckPermission(value = {"smartdock:assistant:use", "smartdock:assistant:audit:query"}, mode = SaMode.OR)
    @Log(title = "AI助手-清理报告导出", businessType = BusinessType.EXPORT)
    @PostMapping("/reports/export")
    public void exportReports(@RequestParam(required = false) String beginTime,
                              @RequestParam(required = false) String endTime,
                              HttpServletResponse response) throws IOException {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        byte[] csv = canAudit(ctx.userId())
            ? reportService.exportReportsCsv(ctx.tenantId(), beginTime, endTime)
            : reportService.exportOwnedReportsCsv(ctx.tenantId(), ctx.userId(), beginTime, endTime);
        write(response, csv, "text/csv;charset=UTF-8", "assistant-cleanup-reports.csv");
    }

    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-本人数据导出", businessType = BusinessType.EXPORT)
    @PostMapping("/my-data/export")
    public void exportMyData(HttpServletResponse response) throws IOException {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        byte[] json = exportService.exportMyData(ctx.tenantId(), ctx.userId());
        write(response, json, "application/json;charset=UTF-8", "my-assistant-data.json");
    }

    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-本人数据清除", businessType = BusinessType.DELETE)
    @PostMapping("/my-data/delete")
    public R<CleanupReportVo> deleteMyData(@RequestBody(required = false) RetentionCleanupBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(cleanupService.cleanup(ctx.tenantId(), ctx.userId(), bo));
    }

    @SaCheckPermission("smartdock:assistant:session:manage")
    @Log(title = "AI助手-成员离场数据导出", businessType = BusinessType.EXPORT)
    @PostMapping("/member/export")
    public void exportMember(@RequestParam Long userId,
                             @RequestParam(defaultValue = "false") boolean confirm,
                             HttpServletResponse response) throws IOException {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        if (!tenantContext.isPlatformAdmin(ctx.userId())) {
            throw new ServiceException("成员离场导出仅 owner 或平台管理员可执行", 403);
        }
        if (!confirm) {
            throw new ServiceException("管理员代导出需 owner 二次确认（confirm=true）", 400);
        }
        byte[] json = exportService.exportMemberSummary(ctx.tenantId(), userId);
        write(response, json, "application/json;charset=UTF-8", "member-" + userId + "-assistant-data.json");
    }

    private static void write(HttpServletResponse response, byte[] body, String contentType, String filename)
        throws IOException {
        response.setContentType(contentType);
        response.setHeader("Content-Disposition", "attachment; filename=" + filename);
        response.getOutputStream().write(body);
        response.getOutputStream().flush();
    }
}

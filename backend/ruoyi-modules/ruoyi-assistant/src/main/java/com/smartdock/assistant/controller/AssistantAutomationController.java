package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import com.smartdock.assistant.domain.bo.AutomationBo;
import com.smartdock.assistant.domain.vo.AutomationApproverVo;
import com.smartdock.assistant.domain.vo.AutomationBudgetPreviewVo;
import com.smartdock.assistant.domain.vo.AutomationRunVo;
import com.smartdock.assistant.domain.vo.AutomationTemplateVo;
import com.smartdock.assistant.domain.vo.AutomationVo;
import com.smartdock.assistant.service.AssistantAutomationService;
import com.smartdock.shared.tenant.support.TenantContext;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * AI 助手自动化端点（2026-11-05 拍板 题7 乙）。
 *
 * <p>可见性：只看自己的自建项 + 本租户内置项；内置项开关走管理权限
 * {@code smartdock:assistant:config}（成员看到卡片但开关不可点）。</p>
 */
@Tag(name = "助手自动化", description = "到点跑一轮只读 AI 任务：列表/新建/编辑/开关/立即运行/运行历史")
@RestController
@RequestMapping("/assistant/automations")
@RequiredArgsConstructor
public class AssistantAutomationController extends BaseController {

    private final AssistantAutomationService automationService;
    private final TenantContext tenantContext;

    @SaCheckPermission("smartdock:assistant:automation")
    @GetMapping
    public R<List<AutomationVo>> list(@RequestParam(required = false) String filter) {
        return R.ok(automationService.list(tenantContext.resolveTenantId(), LoginHelper.getUserId(),
            filter, canManageBuiltin()));
    }

    /**
     * 定时任务模板列表（Q5 2026-12-27 对齐 ZCode）：平台通用四项（写周报 / 每日工作摘要 / 文档同步 / 每周回顾），
     * 不依赖任何业务模块，全部可用；保留 available / disabledReason 字段兼容旧前端。
     */
    @SaCheckPermission("smartdock:assistant:automation")
    @GetMapping("/templates")
    public R<List<AutomationTemplateVo>> templates() {
        return R.ok(automationService.listTemplates());
    }

    /**
     * 未来 5 次预览（新建/编辑页日程卡；不落库）。Q5：间隔类型带 scheduleInterval（1–200）；
     * 编辑页带 id —— 调度没改时沿用它原来的节奏锚点日，预览与保存后一致。
     */
    @SaCheckPermission("smartdock:assistant:automation")
    @GetMapping("/preview")
    public R<List<String>> preview(@RequestParam String scheduleType,
                                   @RequestParam(required = false) Integer scheduleInterval,
                                   @RequestParam String scheduleTime,
                                   @RequestParam(required = false) String weekdays,
                                   @RequestParam(required = false) Long id) {
        return R.ok(automationService.preview(tenantContext.resolveTenantId(), LoginHelper.getUserId(), id,
            scheduleType, scheduleInterval, scheduleTime, weekdays));
    }

    /** 最近运行（跨本人自建项 + 内置摘要） */
    @SaCheckPermission("smartdock:assistant:automation")
    @GetMapping("/runs/recent")
    public R<List<AutomationRunVo>> recentRuns(@RequestParam(defaultValue = "5") int limit) {
        return R.ok(automationService.recentRuns(tenantContext.resolveTenantId(), LoginHelper.getUserId(), limit));
    }

    @SaCheckPermission("smartdock:assistant:automation")
    @GetMapping("/{id}")
    public R<AutomationVo> detail(@PathVariable Long id) {
        return R.ok(automationService.detail(tenantContext.resolveTenantId(), LoginHelper.getUserId(),
            id, canManageBuiltin()));
    }

    /** 试运行只读预估（计费运营闭环 Q1）：不调用模型、不扣费、不写运行记录 */
    @SaCheckPermission("smartdock:assistant:automation")
    @GetMapping("/{id}/budget-preview")
    public R<AutomationBudgetPreviewVo> budgetPreview(@PathVariable Long id) {
        return R.ok(automationService.previewBudget(tenantContext.resolveTenantId(), LoginHelper.getUserId(), id));
    }

    @SaCheckPermission("smartdock:assistant:automation")
    @GetMapping("/{id}/runs")
    public R<List<AutomationRunVo>> runs(@PathVariable Long id,
                                         @RequestParam(defaultValue = "10") int limit) {
        return R.ok(automationService.runs(tenantContext.resolveTenantId(), LoginHelper.getUserId(), id, limit));
    }

    @SaCheckPermission("smartdock:assistant:automation")
    @Log(title = "AI助手-自动化", businessType = BusinessType.INSERT)
    @PostMapping
    public R<AutomationVo> create(@RequestBody AutomationBo bo) {
        return R.ok(automationService.create(tenantContext.resolveTenantId(), LoginHelper.getUserId(), bo));
    }

    @SaCheckPermission("smartdock:assistant:automation")
    @Log(title = "AI助手-自动化", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}")
    public R<AutomationVo> update(@PathVariable Long id, @RequestBody AutomationBo bo) {
        return R.ok(automationService.update(tenantContext.resolveTenantId(), LoginHelper.getUserId(), id, bo));
    }

    @SaCheckPermission("smartdock:assistant:automation")
    @Log(title = "AI助手-自动化", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/toggle")
    public R<AutomationVo> toggle(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        boolean enabled = Boolean.parseBoolean(String.valueOf(body.get("enabled")));
        return R.ok(automationService.toggle(tenantContext.resolveTenantId(), LoginHelper.getUserId(), id, enabled));
    }

    @SaCheckPermission("smartdock:assistant:automation")
    @Log(title = "AI助手-自动化", businessType = BusinessType.DELETE)
    @PostMapping("/{id}/delete")
    public R<Void> delete(@PathVariable Long id) {
        automationService.delete(tenantContext.resolveTenantId(), LoginHelper.getUserId(), id);
        return R.ok();
    }

    /** 立即运行一次（题6 甲：失败不自动重试，手动重跑走这里） */
    @SaCheckPermission("smartdock:assistant:automation")
    @Log(title = "AI助手-自动化", businessType = BusinessType.OTHER)
    @PostMapping("/{id}/run")
    public R<Map<String, Object>> run(@PathVariable Long id) {
        Long runId = automationService.runNow(tenantContext.resolveTenantId(), LoginHelper.getUserId(), id);
        return R.ok(Map.of("runId", runId));
    }

    /** 计费批 Q8：审批人候选（本租户同事，最多 20 个；关键字可为空） */
    @SaCheckPermission("smartdock:assistant:automation")
    @GetMapping("/approvers")
    public R<List<AutomationApproverVo>> approvers(@RequestParam(required = false) String keyword) {
        return R.ok(automationService.approvers(keyword));
    }

    /** 计费批 Q8：待我审批（指定审批人；管理员看全部） */
    @SaCheckPermission("smartdock:assistant:automation")
    @GetMapping("/runs/approvals")
    public R<List<AutomationRunVo>> pendingApprovals() {
        return R.ok(automationService.pendingApprovals(tenantContext.resolveTenantId(), LoginHelper.getUserId(),
            canManageBuiltin()));
    }

    /** 计费批 Q8：审批通过 → 重新提交执行（这一次跳过预算闸） */
    @SaCheckPermission("smartdock:assistant:automation")
    @Log(title = "AI助手-自动化审批", businessType = BusinessType.UPDATE)
    @PostMapping("/runs/{runId}/approve")
    public R<AutomationRunVo> approve(@PathVariable Long runId,
                                      @RequestBody(required = false) Map<String, Object> body) {
        String note = noteOf(body);
        return R.ok(automationService.approve(tenantContext.resolveTenantId(), LoginHelper.getUserId(),
            runId, note, canManageBuiltin()));
    }

    /** 计费批 Q8：审批驳回 → 这次不执行 */
    @SaCheckPermission("smartdock:assistant:automation")
    @Log(title = "AI助手-自动化审批", businessType = BusinessType.UPDATE)
    @PostMapping("/runs/{runId}/reject")
    public R<AutomationRunVo> reject(@PathVariable Long runId,
                                     @RequestBody(required = false) Map<String, Object> body) {
        String note = noteOf(body);
        return R.ok(automationService.reject(tenantContext.resolveTenantId(), LoginHelper.getUserId(),
            runId, note, canManageBuiltin()));
    }

    /** 审批意见取值：字段缺失或 JSON null 都按「没填」处理（String.valueOf(null) 会变成字面 "null"） */
    private static String noteOf(Map<String, Object> body) {
        Object v = body == null ? null : body.get("note");
        return v == null ? null : String.valueOf(v);
    }

    /**
     * 计费批 Q9：运行记录导出 CSV（最多 5,000 行，超出报错引导缩小筛选）。
     * 审计：{@code @Log(businessType=EXPORT)} 记谁在什么时候导了哪条自动化。
     */
    @SaCheckPermission("smartdock:assistant:automation")
    @Log(title = "AI助手-自动化运行导出", businessType = BusinessType.EXPORT)
    @RepeatSubmit
    @PostMapping("/{id}/runs/export")
    public void exportRuns(@PathVariable Long id,
                           @RequestParam(required = false) String status,
                           HttpServletResponse response) throws IOException {
        byte[] csv = automationService.exportRunsCsv(tenantContext.resolveTenantId(), LoginHelper.getUserId(),
            id, status);
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition",
            "attachment; filename=automation-runs-" + id + "-" + System.currentTimeMillis() + ".csv");
        response.getOutputStream().write(csv);
        response.getOutputStream().flush();
    }

    /** 内置每日摘要开关（写租户 digest_enabled） */
    @SaCheckPermission("smartdock:assistant:config")
    @Log(title = "AI助手-自动化", businessType = BusinessType.UPDATE)
    @PostMapping("/builtin/toggle")
    public R<AutomationVo> toggleBuiltin(@RequestBody Map<String, Object> body) {
        boolean enabled = Boolean.parseBoolean(String.valueOf(body.get("enabled")));
        return R.ok(automationService.toggleBuiltin(tenantContext.resolveTenantId(), LoginHelper.getUserId(),
            enabled, true));
    }

    private boolean canManageBuiltin() {
        LoginUser user = LoginHelper.getLoginUser();
        if (user == null || user.getMenuPermission() == null) {
            return false;
        }
        return user.getMenuPermission().contains("*:*:*")
            || user.getMenuPermission().contains("smartdock:assistant:config");
    }
}

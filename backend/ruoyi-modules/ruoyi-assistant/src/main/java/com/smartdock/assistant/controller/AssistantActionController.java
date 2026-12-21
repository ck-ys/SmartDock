package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import com.smartdock.assistant.domain.model.AssistantActionLogVo;
import com.smartdock.assistant.support.ActiveScopeResolver;
import org.dromara.common.core.domain.R;
import com.smartdock.assistant.service.AssistantActionService;
import com.smartdock.assistant.service.SubagentReadOnlyGuard;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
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
import java.util.List;

/**
 * 助手运行记录/写操作审计端点（二站① AU-52 + 三批③ 2026-11-01）。
 * 运行记录（/action/log）：动作账本按租户倒序分页；写操作审计（/action/audit/*）：
 * 四维筛选（成员昵称/工具/放行方式/时间闭区间）+ CSV 导出，args_json 不出网。
 *
 * <p><b>租户口径（Q22-1 统一）</b>：本类所有端点统一经 {@link ActiveScopeResolver} 解析生效租户
 * （它委托 {@code TenantContext}：平台管理员动态选中租户优先、登录租户回退、校验租户启用；
 * 非平台管理员强制登录租户），并校验 {@code X-Active-Tenant} 与生效租户一致。
 * 动作账本执行行（Q22-1⑤）的 {@code tenant_id} 落目标租户（动态租户优先），因此审计/导出/
 * 运行记录与撤回都按同一生效租户取数；传给服务的 userId 也取解析后的上下文用户。</p>
 *
 * <p>只读端点无 @Log（查询不留操作日志，与 feedback/list 同口径；动作本身在账本表里
 * 就是留痕主体）；导出是敏感动作，@Log(EXPORT)+@RepeatSubmit 留痕防重。</p>
 */
@Tag(name = "助手运行记录与写操作审计", description = "动作账本分页（运行记录页签）+ 写操作审计四维查询/CSV 导出")
@RestController
@RequestMapping("/assistant")
@RequiredArgsConstructor
public class AssistantActionController extends BaseController {

    private final AssistantActionService actionService;
    private final ActiveScopeResolver scopeResolver;

    /** 管理端运行记录分页（时间/动作/状态/结果/操作人）
     * 2026-10-11 日常查询：keyword 模糊命中 动作/结果摘要/操作人，status 精确，beginTime/endTime 闭区间（yyyy-MM-dd HH:mm:ss） */
    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/action/log")
    public TableDataInfo<AssistantActionLogVo> list(
        @RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "20") int pageSize,
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) String status,
        @RequestParam(required = false) String beginTime,
        @RequestParam(required = false) String endTime) {
        int safePage = Math.max(1, pageNum);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String tenantId = ctx.tenantId();
        List<AssistantActionLogVo> rows = actionService.listLogForTenant(
            tenantId, safeSize, (safePage - 1) * safeSize, keyword, status, beginTime, endTime);
        TableDataInfo<AssistantActionLogVo> data = TableDataInfo.build(rows);
        data.setTotal(actionService.countLogForTenant(tenantId, keyword, status, beginTime, endTime));
        return data;
    }

    /**
     * 三批③：写操作审计分页（独立菜单 11936）——四维筛选：keyword=成员昵称模糊、
     * toolName/releaseMode 精确、beginTime/endTime 闭区间（yyyy-MM-dd HH:mm:ss）。
     * 租户=ActiveScopeResolver 解析的生效租户（动态选中优先/登录回退，校验启用）；
     * args_json 不出网。
     */
    @SaCheckPermission("smartdock:assistant:audit:query")
    @GetMapping("/action/audit/page")
    public TableDataInfo<AssistantActionLogVo> auditPage(
        @RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "20") int pageSize,
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) String toolName,
        @RequestParam(required = false) String releaseMode,
        @RequestParam(required = false) String beginTime,
        @RequestParam(required = false) String endTime) {
        int safePage = Math.max(1, pageNum);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String tenantId = ctx.tenantId();
        List<AssistantActionLogVo> rows = actionService.listAuditForTenant(tenantId, safeSize,
            (safePage - 1) * safeSize, keyword, toolName, releaseMode, beginTime, endTime);
        TableDataInfo<AssistantActionLogVo> data = TableDataInfo.build(rows);
        data.setTotal(actionService.countAuditForTenant(tenantId, keyword, toolName, releaseMode, beginTime, endTime));
        return data;
    }

    /**
     * 三批③：审计 CSV 导出——与分页同筛选口径；列=时间/成员/工具/放行方式/状态/结果摘要
     * （无 args_json）；BOM+转义+5 万行上限超限报错引导缩窗（照 AnalyticsController.exportSessions
     * 口径）。POST+表单与前端 download() 管道对齐。
     */
    @SaCheckPermission("smartdock:assistant:audit:query")
    @Log(title = "助手写操作审计导出", businessType = BusinessType.EXPORT)
    @RepeatSubmit
    @PostMapping("/action/audit/export")
    public void exportAudit(
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) String toolName,
        @RequestParam(required = false) String releaseMode,
        @RequestParam(required = false) String beginTime,
        @RequestParam(required = false) String endTime,
        HttpServletResponse response) throws IOException {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        byte[] csv = actionService.exportAuditCsv(ctx.tenantId(),
            keyword, toolName, releaseMode, beginTime, endTime);
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition",
            "attachment; filename=assistant-action-audit-" + System.currentTimeMillis() + ".csv");
        response.getOutputStream().write(csv);
        response.getOutputStream().flush();
    }

    /**
     * 三批④（2026-11-01）：撤回自己会话里 AI 自动执行的操作（完成卡撤回按钮）。
     *
     * <p><b>租户源=当前生效租户</b>：经 {@code ActiveScopeResolver→TenantContext} 解析
     * （平台管理员动态选中租户优先、登录租户回退；非平台强制登录租户），与 Q22-1⑤ 账本
     * 执行行 {@code tenant_id}（目标租户，AgentFactory 建行时动态租户优先）同源；
     * 行归属不符 fail-closed 403（不误删）。</p>
     */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-撤回操作", businessType = BusinessType.DELETE)
    @RepeatSubmit(interval = 1000)
    @PostMapping("/action/revoke")
    public R<String> revoke(@RequestBody RevokeBody body) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        if (body == null || body.getId() == null || body.getId().isBlank()) {
            return R.fail("参数不完整（id 必填）");
        }
        Long id;
        try {
            id = Long.parseLong(body.getId().trim());
        } catch (NumberFormatException e) {
            return R.fail("id 不是合法的操作编号");
        }
        // 子会话只读：子会话动作不可撤回（按 id+租户+用户精确查行，不能用带 LIMIT 的列表做安全判定）
        var owned = actionService.findOwnedAction(ctx.tenantId(), ctx.userId(), id);
        if (owned != null) {
            SubagentReadOnlyGuard.assertNotSubagentThread(ctx.tenantId(), owned.getThreadId());
        }
        return R.ok(actionService.revoke(ctx.tenantId(), ctx.userId(), id));
    }

    /** 撤回请求体：id=动作账本行雪花 id（19 位超 JS 安全整数，字符串承载） */
    @lombok.Data
    public static class RevokeBody {
        private String id;
    }
}

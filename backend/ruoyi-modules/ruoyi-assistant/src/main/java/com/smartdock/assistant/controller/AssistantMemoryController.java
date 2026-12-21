package com.smartdock.assistant.controller;

import io.swagger.v3.oas.annotations.tags.Tag;
import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import com.smartdock.assistant.domain.bo.AssistantMemoryEditBo;
import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.domain.vo.AssistantMemoryConsolidationVo;
import com.smartdock.assistant.domain.vo.AssistantMemoryOverviewVo;
import com.smartdock.assistant.service.AssistantMemoryConsolidationService;
import com.smartdock.assistant.service.AssistantMemoryService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import com.smartdock.assistant.support.AssistantMemoryFacts;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.web.core.BaseController;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 记忆页接口（二站④ AU-53，2026-10-08；ckys3 解锁板题7~题10 扩，2026-11-12）：
 * 本人长期记忆可查、可改、可删、可导出、可清空，并可单独开关。
 * 权限=smartdock:assistant:memory:manage（菜单 11922，全员分配——端点内只操作本人数据）。
 */
@Tag(name = "助手长期记忆", description = "本人长期记忆可查可改可删可导出")
@RestController
@RequestMapping("/assistant/memory")
@RequiredArgsConstructor
public class AssistantMemoryController extends BaseController {

    private final AssistantMemoryService memoryService;
    private final AssistantMemoryConsolidationService consolidationService;
    private final ActiveScopeResolver scopeResolver;

    /** 我的记忆清单（生效中，新→旧） */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @GetMapping("/list")
    public R<List<AssistantMemory>> list() {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(memoryService.listForUser(ctx.tenantId(), ctx.userId()));
    }

    /** 历史清单（题7/题8/题10：被同主题替代 + 90 天归档；新→旧） */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @GetMapping("/history")
    public R<List<AssistantMemory>> history() {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(memoryService.listHistory(ctx.tenantId(), ctx.userId()));
    }

    /** 条数用量（题7「3 / 50 条」） */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @GetMapping("/usage")
    public R<Map<String, Integer>> usage() {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String tenantId = ctx.tenantId();
        Long userId = ctx.userId();
        return R.ok(Map.of(
            "count", memoryService.countActive(tenantId, userId),
            "max", AssistantMemoryFacts.MAX_PER_USER));
    }

    /** 行内编辑（题7）：与保存口同闸（长度+脱敏+去重+属主谓词）。
     *  isSaveRequestData=false：body 是用户原文（可能含 PII），审计日志只记操作不记正文。 */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @Log(title = "AI助手-编辑记忆", businessType = BusinessType.UPDATE, isSaveRequestData = false)
    @PostMapping("/{id}/edit")
    public R<Void> edit(@PathVariable Long id, @Validated @RequestBody AssistantMemoryEditBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        boolean ok = memoryService.edit(ctx.tenantId(), ctx.userId(), id, bo);
        return ok ? R.ok() : R.fail("没有更新（内容为空/重复/不属于你）");
    }

    /** 记忆页概览（P0-2）：租户/个人开关 + 条数 + 清单规模；P1/P3 字段先留空，只出本人数据 */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @GetMapping("/overview")
    public R<AssistantMemoryOverviewVo> overview() {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(memoryService.overview(ctx.tenantId(), ctx.userId()));
    }

    /** 个人开关读取（题10） */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @GetMapping("/pref")
    public R<Map<String, Boolean>> pref() {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        boolean enabled = memoryService.isUserEnabled(ctx.tenantId(), ctx.userId());
        return R.ok(Map.of("enabled", enabled));
    }

    /** 个人开关（题10）：与租户总闸与运算，租户关=全关 */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @Log(title = "AI助手-记忆开关", businessType = BusinessType.UPDATE)
    @PostMapping("/pref")
    public R<Map<String, Boolean>> setPref(@RequestBody Map<String, Boolean> body) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        boolean enabled = body != null && Boolean.TRUE.equals(body.get("enabled"));
        memoryService.setUserEnabled(ctx.tenantId(), ctx.userId(), enabled);
        return R.ok(Map.of("enabled", enabled));
    }

    /** 导出本人全部记忆（题10：含历史/归档；前端存 JSON 文件） */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @GetMapping("/export")
    public R<List<AssistantMemory>> export() {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(memoryService.exportRows(ctx.tenantId(), ctx.userId()));
    }

    /** 清空本人全部记忆（题10：含历史；二次确认在前端） */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @Log(title = "AI助手-清空记忆", businessType = BusinessType.DELETE)
    @PostMapping("/clear")
    public R<Map<String, Integer>> clear() {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        int n = memoryService.clearAll(ctx.tenantId(), ctx.userId());
        return R.ok(Map.of("deleted", n));
    }

    /** 删除一条我的记忆（属主谓词在 SQL，删他人=0 行）；铁律#21：DELETE→POST 保持路径（2026-10-16 批17 Q4，前端已同步） */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @Log(title = "AI助手-删除记忆", businessType = BusinessType.DELETE)
    @PostMapping("/{id}")
    public R<Void> remove(@PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        boolean ok = memoryService.remove(ctx.tenantId(), ctx.userId(), id);
        return ok ? R.ok() : R.fail("该记忆不存在或已删除");
    }

    /** 自动整理记录（P3-2）：本人最近 20 批（新→旧），形状照计划 §8.5 冻结契约 */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @GetMapping("/consolidation/list")
    public R<List<AssistantMemoryConsolidationVo>> consolidationList() {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(consolidationService.list(ctx.tenantId(), ctx.userId()));
    }

    /** 应用一条待确认的整理（P3-2）：只许本人的 PREVIEW 批次；结果人话返回 */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @Log(title = "AI助手-应用整理", businessType = BusinessType.UPDATE)
    @PostMapping("/consolidation/{id}/apply")
    public R<String> consolidationApply(@PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        AssistantMemoryConsolidationService.ActionResult r =
            consolidationService.apply(ctx.tenantId(), ctx.userId(), id);
        // P3 回修：R.ok(String) 重载会把话落到 msg、data 为 null；契约是 R<String> 人话结果在 data（前端 unwrap 只认 data）
        return r.ok() ? R.ok("操作成功", r.message()) : R.fail(r.message());
    }

    /** 丢弃一条待确认的整理（P3-2）：只许本人的 PREVIEW 批次；不改任何记忆 */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @Log(title = "AI助手-丢弃整理", businessType = BusinessType.UPDATE)
    @PostMapping("/consolidation/{id}/discard")
    public R<String> consolidationDiscard(@PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        AssistantMemoryConsolidationService.ActionResult r =
            consolidationService.discard(ctx.tenantId(), ctx.userId(), id);
        // P3 回修：R.ok(String) 重载会把话落到 msg、data 为 null；契约是 R<String> 人话结果在 data（前端 unwrap 只认 data）
        return r.ok() ? R.ok("操作成功", r.message()) : R.fail(r.message());
    }

    /** 还原本人已应用的整理（P3-2）：只许本人的 APPLIED / PARTIAL 批次；撞同主题的留归档并标部分还原 */
    @SaCheckPermission("smartdock:assistant:memory:manage")
    @Log(title = "AI助手-还原整理", businessType = BusinessType.UPDATE)
    @PostMapping("/consolidation/{id}/restore")
    public R<String> consolidationRestore(@PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        AssistantMemoryConsolidationService.ActionResult r =
            consolidationService.restore(ctx.tenantId(), ctx.userId(), id);
        // P3 回修：R.ok(String) 重载会把话落到 msg、data 为 null；契约是 R<String> 人话结果在 data（前端 unwrap 只认 data）
        return r.ok() ? R.ok("操作成功", r.message()) : R.fail(r.message());
    }
}

package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.bo.FolderArchiveBo;
import com.smartdock.assistant.domain.bo.FolderIconBo;
import com.smartdock.assistant.domain.bo.FolderPinBo;
import com.smartdock.assistant.domain.bo.FolderRenameBo;
import com.smartdock.assistant.domain.vo.AssistantFolderInfoVo;
import com.smartdock.assistant.domain.vo.AssistantFolderTaskVo;
import com.smartdock.assistant.domain.vo.AssistantFolderVo;
import com.smartdock.assistant.service.AssistantFolderService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 项目（文件工作区）端点（契约 §3.1–§3.6，2026-12-20）：{@code /assistant/folder/*}。
 *
 * <p>权限沿用 {@code smartdock:assistant:use}（不新增权限串 / 菜单）；数据范围一律取
 * {@link ActiveScopeResolver} 解析出的当前租户 + 当前用户，归属校验在 Service 层完成。
 * 写端点加 {@code @Log(UPDATE)}；返回统一 {@code R<T>}，业务失败由 ServiceException 翻成 body.code。</p>
 */
@Tag(name = "AI助手-项目", description = "项目（文件工作区）列表、信息卡、任务、改名、置顶、归档、图标")
@RestController
@RequestMapping("/assistant/folder")
@RequiredArgsConstructor
public class AssistantFolderController extends BaseController {

    private final AssistantFolderService folderService;
    private final ActiveScopeResolver scopeResolver;

    /** 项目列表（置顶优先 → 更新时间倒序）；includeArchived 缺省 false 只列未归档。 */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/list")
    public R<List<AssistantFolderVo>> list(
        @RequestParam(value = "includeArchived", required = false, defaultValue = "false") boolean includeArchived) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(folderService.listFolders(ctx.tenantId(), ctx.userId(), includeArchived));
    }

    /** 项目信息卡（文件数 / 总字节来自真实工作区扫描）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/info")
    public R<AssistantFolderInfoVo> info(@RequestParam(value = "folderId", required = false) Long folderId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(folderService.folderInfo(ctx.tenantId(), ctx.userId(), folderId));
    }

    /** 项目任务列表（含归档任务；limit 默认 5、封顶 100；offset 默认 0）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/tasks")
    public R<List<AssistantFolderTaskVo>> tasks(
        @RequestParam(value = "folderId", required = false) Long folderId,
        @RequestParam(value = "limit", required = false, defaultValue = "5") int limit,
        @RequestParam(value = "offset", required = false, defaultValue = "0") int offset) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(folderService.listTasks(ctx.tenantId(), ctx.userId(), folderId, limit, offset));
    }

    /** 重命名项目（允许重名；trim 后 1-60 字）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-重命名项目", businessType = BusinessType.UPDATE)
    @PostMapping("/rename")
    public R<AssistantFolderVo> rename(@RequestBody(required = false) FolderRenameBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(folderService.rename(ctx.tenantId(), ctx.userId(),
            bo == null ? null : bo.getFolderId(), bo == null ? null : bo.getName()));
    }

    /** 置顶 / 取消置顶。 */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-置顶项目", businessType = BusinessType.UPDATE)
    @PostMapping("/pin")
    public R<Void> pin(@RequestBody(required = false) FolderPinBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        folderService.setPinned(ctx.tenantId(), ctx.userId(),
            bo == null ? null : bo.getFolderId(), bo == null ? null : bo.getPinned());
        return R.ok();
    }

    /** 软归档 / 恢复项目（不物理删、不删共享文件）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-归档项目", businessType = BusinessType.UPDATE)
    @PostMapping("/archive")
    public R<Void> archive(@RequestBody(required = false) FolderArchiveBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        folderService.setArchived(ctx.tenantId(), ctx.userId(),
            bo == null ? null : bo.getFolderId(), bo == null ? null : bo.getArchived());
        return R.ok();
    }

    /** 更改项目图标（null / "" 恢复默认；非法值 400）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-更改项目图标", businessType = BusinessType.UPDATE)
    @PostMapping("/icon")
    public R<AssistantFolderVo> icon(@RequestBody(required = false) FolderIconBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(folderService.updateIcon(ctx.tenantId(), ctx.userId(),
            bo == null ? null : bo.getFolderId(), bo == null ? null : bo.getIcon()));
    }
}

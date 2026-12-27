package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.bo.ConversationBatchIdsBo;
import com.smartdock.assistant.domain.bo.ConversationPinBo;
import com.smartdock.assistant.service.ConversationMetaService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 会话管理端点（Q6 + Q10，2026-12-27 契约 §5）：软删、批量恢复/删除、删除全部已归档、置顶、标记已读。
 * 权限沿用 {@code smartdock:assistant:use}；租户与归属由 {@link ActiveScopeResolver} + Service 双重约束。
 */
@Tag(name = "AI助手-会话管理", description = "会话软删 / 批量恢复删除 / 删除全部已归档 / 置顶 / 已读")
@RestController
@RequestMapping("/assistant")
@RequiredArgsConstructor
public class AssistantConversationManageController extends BaseController {

    private final ActiveScopeResolver scopeResolver;
    private final ConversationMetaService conversationMetaService;

    /** 软删本人会话（del_flag=2，不可恢复；恢复接口只恢复已归档 status/archived_at）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-删除会话", businessType = BusinessType.DELETE)
    @PostMapping("/conversation/{id}/delete")
    public R<Void> delete(@PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        conversationMetaService.deleteConversation(ctx.tenantId(), ctx.userId(), id);
        return R.ok();
    }

    /** 批量恢复本人已归档会话。 */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-批量恢复会话", businessType = BusinessType.UPDATE)
    @PostMapping("/conversation/batch-restore")
    public R<Integer> batchRestore(@RequestBody(required = false) ConversationBatchIdsBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        int restored = conversationMetaService.batchRestoreConversations(ctx.tenantId(), ctx.userId(),
            bo == null ? null : bo.getIds());
        return R.ok(restored);
    }

    /** 批量软删本人会话。 */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-批量删除会话", businessType = BusinessType.DELETE)
    @PostMapping("/conversation/batch-delete")
    public R<Integer> batchDelete(@RequestBody(required = false) ConversationBatchIdsBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        int deleted = conversationMetaService.batchDeleteConversations(ctx.tenantId(), ctx.userId(),
            bo == null ? null : bo.getIds());
        return R.ok(deleted);
    }

    /** 删除本人全部已归档会话。 */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-删除全部已归档会话", businessType = BusinessType.DELETE)
    @PostMapping("/conversation/delete-all-archived")
    public R<Integer> deleteAllArchived() {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(conversationMetaService.deleteAllArchivedConversations(ctx.tenantId(), ctx.userId()));
    }

    /** 置顶 / 取消置顶本人会话（pinned 必填）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-置顶会话", businessType = BusinessType.UPDATE)
    @PostMapping("/conversation/{id}/pin")
    public R<Void> pin(@PathVariable Long id,
                       @RequestBody(required = false) ConversationPinBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        if (bo == null || bo.getPinned() == null) {
            throw new ServiceException("缺少置顶状态", 400);
        }
        conversationMetaService.pinConversation(ctx.tenantId(), ctx.userId(), id, bo.getPinned());
        return R.ok();
    }

    /** 标记本人会话已读（更新 last_read_at）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/conversation/{id}/read")
    public R<Void> read(@PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        conversationMetaService.markConversationRead(ctx.tenantId(), ctx.userId(), id);
        return R.ok();
    }
}

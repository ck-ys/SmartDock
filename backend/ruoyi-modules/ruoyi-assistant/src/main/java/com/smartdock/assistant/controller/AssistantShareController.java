package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.bo.ShareCreateBo;
import com.smartdock.assistant.domain.vo.AssistantConversationShareVo;
import com.smartdock.assistant.domain.vo.ShareCreateVo;
import com.smartdock.assistant.domain.vo.ShareTurnOptionVo;
import com.smartdock.assistant.service.ConversationShareService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import com.smartdock.assistant.support.ShareUrlBuilder;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 会话分享管理端点（Q8-S，2026-12-27 契约 §5）：创建、我的分享、撤销、恢复、删除。
 * 归属范围一律取当前作用域解析出的租户 + 用户；异主返回 404。
 */
@Tag(name = "AI助手-会话分享管理", description = "创建/列出/撤销/恢复/删除会话分享")
@RestController
@RequestMapping("/assistant/share")
@RequiredArgsConstructor
public class AssistantShareController extends BaseController {

    private final ActiveScopeResolver scopeResolver;
    private final ConversationShareService conversationShareService;

    /** 创建分享链接。 */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping
    public R<ShareCreateVo> create(@RequestBody(required = false) ShareCreateBo bo,
                                   HttpServletRequest request) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(conversationShareService.createShare(ctx.tenantId(), ctx.userId(), bo,
            ShareUrlBuilder.frontendBase(request)));
    }

    /** 分享可选回合（服务端权威回合序号：与公开页/分享过滤同一口径）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/turns")
    public R<List<ShareTurnOptionVo>> turns(@RequestParam(required = false) Long conversationId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(conversationShareService.listShareTurns(ctx.tenantId(), ctx.userId(), conversationId));
    }

    /** 我的分享列表（分页夹紧：pageSize 上限 100）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/mine")
    public TableDataInfo<AssistantConversationShareVo> mine(
        @RequestParam(required = false) String keyword,
        @RequestParam(defaultValue = "1") int pageNum,
        @RequestParam(defaultValue = "20") int pageSize) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        // D-04：pageNum 设上界，防 (safePage-1)*safeSize int 溢出成负 OFFSET（PG 语法错 500）
        int safePage = Math.min(Math.max(1, pageNum), 100_000);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        List<AssistantConversationShareVo> rows = conversationShareService.listMine(
            ctx.tenantId(), ctx.userId(), keyword, safeSize, (safePage - 1) * safeSize);
        TableDataInfo<AssistantConversationShareVo> data = TableDataInfo.build(rows);
        data.setTotal(conversationShareService.countMine(ctx.tenantId(), ctx.userId(), keyword));
        return data;
    }

    /** 撤销分享。 */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/{id}/revoke")
    public R<Void> revoke(@PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        conversationShareService.revoke(ctx.tenantId(), ctx.userId(), id);
        return R.ok();
    }

    /** 恢复已撤销且未过期的分享。 */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/{id}/restore")
    public R<Void> restore(@PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        conversationShareService.restore(ctx.tenantId(), ctx.userId(), id);
        return R.ok();
    }

    /** 物理删除分享记录。 */
    @SaCheckPermission("smartdock:assistant:use")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        conversationShareService.delete(ctx.tenantId(), ctx.userId(), id);
        return R.ok();
    }
}

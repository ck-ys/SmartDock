package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.bo.ConversationRewindBo;
import com.smartdock.assistant.domain.vo.RewindPreflightVo;
import com.smartdock.assistant.domain.vo.RewindResultVo;
import com.smartdock.assistant.service.ConversationRewindService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 消息回退端点（Q8-E，2026-12-27 契约 §5）：预检与执行分离。
 * 预检返回平台不支持文件回退的阻断信息；执行采用 append-only superseded 标记。
 */
@Tag(name = "AI助手-消息回退", description = "回退预检与执行（编辑最后一条用户消息并重跑）")
@RestController
@RequestMapping("/assistant")
@RequiredArgsConstructor
public class AssistantConversationRewindController extends BaseController {

    private final ActiveScopeResolver scopeResolver;
    private final ConversationRewindService conversationRewindService;

    /** 回退预检（不改变任何状态）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/conversation/{id}/rewind/preflight")
    public R<RewindPreflightVo> preflight(@PathVariable Long id,
                                          @RequestBody(required = false) ConversationRewindBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(conversationRewindService.preflight(ctx.tenantId(), ctx.userId(), id,
            bo == null ? null : bo.getMessageId()));
    }

    /** 执行回退（workspaceMode=rewind 当前被拒绝，文件与对话均不变）。 */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/conversation/{id}/rewind")
    public R<RewindResultVo> rewind(@PathVariable Long id,
                                    @RequestBody(required = false) ConversationRewindBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(conversationRewindService.rewind(ctx.tenantId(), ctx.userId(), id,
            bo == null ? null : bo.getMessageId(), bo == null ? null : bo.getWorkspaceMode()));
    }
}

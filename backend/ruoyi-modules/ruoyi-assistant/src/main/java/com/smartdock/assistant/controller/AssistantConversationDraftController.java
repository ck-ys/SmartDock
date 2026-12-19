package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.service.ConversationDraftService;
import com.smartdock.assistant.service.SubagentReadOnlyGuard;
import com.smartdock.assistant.support.ActiveScopeResolver;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 草稿会话端点（Q13）：POST /assistant/conversation/draft body={threadId}，
 * 幂等返回本人会话行（含 id/threadId/status）；首条消息发送事务转正。
 */
@Tag(name = "AI助手-草稿会话", description = "新会话首次上传前创建草稿会话")
@RestController
@RequestMapping("/assistant/conversation")
@RequiredArgsConstructor
public class AssistantConversationDraftController extends BaseController {

    private final ConversationDraftService draftService;
    private final ActiveScopeResolver scopeResolver;

    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/draft")
    public R<AssistantConversation> draft(
        @RequestBody(required = false) Map<String, String> body,
        @RequestHeader(value = "X-Thread-Id", required = false) String headerThreadId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String threadId = body == null ? null : body.get("threadId");
        if (threadId == null || threadId.isBlank()) {
            threadId = headerThreadId;
        }
        // 子会话只读：子 thread 不落 assistant_conversation，不能建草稿行
        SubagentReadOnlyGuard.assertWritable(ctx.tenantId(), threadId);
        return R.ok(draftService.ensureDraft(ctx.tenantId(), ctx.userId(), threadId));
    }
}

package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.bo.FolderCreateBo;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.service.ConversationFolderTaskService;
import com.smartdock.assistant.service.SubagentReadOnlyGuard;
import com.smartdock.assistant.support.ActiveScopeResolver;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 项目任务端点（历史叫「文件夹任务」，图标接线板 Q1补-1，2026-12-18；项目工作区契约 §3.7 改收 FolderCreateBo）：
 * POST /assistant/conversation/folder-task body={threadId, name}（threadId 可回退 X-Thread-Id 头）；
 * 返回本人新建的项目任务行（folderTask='1'、folderId=所属项目 id），文件由前端随后传到该 threadId。
 */
@Tag(name = "AI助手-文件夹任务", description = "左侧文件夹区上传文件夹时创建文件夹任务")
@RestController
@RequestMapping("/assistant/conversation")
@RequiredArgsConstructor
public class AssistantConversationFolderTaskController extends BaseController {

    private final ConversationFolderTaskService folderTaskService;
    private final ActiveScopeResolver scopeResolver;

    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-新建文件夹任务", businessType = BusinessType.INSERT)
    @PostMapping("/folder-task")
    public R<AssistantConversation> create(
        @RequestBody(required = false) FolderCreateBo body,
        @RequestHeader(value = "X-Thread-Id", required = false) String headerThreadId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String threadId = body == null ? null : body.getThreadId();
        if (threadId == null || threadId.isBlank()) {
            threadId = headerThreadId;
        }
        String name = body == null ? null : body.getName();
        // 子会话只读：子 thread 不落 assistant_conversation，不能建文件夹任务行
        SubagentReadOnlyGuard.assertWritable(ctx.tenantId(), threadId);
        return R.ok(folderTaskService.create(ctx.tenantId(), ctx.userId(), threadId, name));
    }
}

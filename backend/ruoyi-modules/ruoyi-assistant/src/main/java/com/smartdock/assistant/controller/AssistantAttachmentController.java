package com.smartdock.assistant.controller;

import io.swagger.v3.oas.annotations.tags.Tag;
import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import com.smartdock.assistant.domain.model.AssistantAttachment;
import com.smartdock.assistant.service.AssistantAttachmentService;
import com.smartdock.assistant.service.SubagentReadOnlyGuard;
import com.smartdock.assistant.support.ActiveScopeResolver;
import org.dromara.common.core.domain.R;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/**
 * 助手会话附件端点（附件分析批 ATTACH-1，2026-10-07）。
 * 前端上传两步：①通用 OSS 接口（bizSource=ASSISTANT 免审）拿 ossId
 * ②本端点登记+解析。清单接口供文件卡回放渲染。
 */
@Tag(name = "助手会话附件", description = "OSS 上传两步法第二步：登记+解析+清单回放")
@RestController
@RequestMapping("/assistant/attachment")
@RequiredArgsConstructor
public class AssistantAttachmentController extends BaseController {

    private final AssistantAttachmentService attachmentService;
    private final ActiveScopeResolver scopeResolver;

    /** 登记请求体（ossId=通用上传返回；threadId=AGUI 会话标识） */
    @Data
    public static class RegisterBo {
        @NotNull(message = "缺少文件标识")
        private Long ossId;
        @NotBlank(message = "缺少会话标识")
        private String threadId;
    }

    /** 登记并同步解析（幂等；返回含 parseStatus/parseError/lineCount 供前端即时提示） */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/register")
    public R<AssistantAttachment> register(@RequestBody RegisterBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        // 子会话只读：子 thread 不挂会话附件（子体只读父附件，不写登记）
        SubagentReadOnlyGuard.assertWritable(ctx.tenantId(), bo.getThreadId());
        AssistantAttachment row = attachmentService.register(
            ctx.tenantId(), ctx.userId(), bo.getThreadId(), bo.getOssId());
        // parsed_text 大字段不回传前端（只回状态；正文由工具通道按需取）
        row.setParsedText(null);
        return R.ok(row);
    }

    /** 会话附件清单（旧→新；文件卡回放渲染，不含正文） */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/list")
    public R<List<AssistantAttachment>> list(@RequestParam String threadId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        List<AssistantAttachment> rows = attachmentService.listOwned(
            ctx.tenantId(), ctx.userId(), threadId);
        rows.forEach(r -> r.setParsedText(null));
        return R.ok(rows);
    }

    /** 移除会话附件（AU-05A：腾挂载位；属主软删，超限提示「先移除旧文件」的兑现通道）；铁律#21：DELETE→POST 保持路径（2026-10-16 批17 Q4，前端已同步） */
    @SaCheckPermission("smartdock:assistant:use")
    @org.springframework.web.bind.annotation.PostMapping("/{id}")
    public R<Void> remove(@org.springframework.web.bind.annotation.PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        attachmentService.remove(ctx.tenantId(), ctx.userId(), id);
        return R.ok();
    }
}

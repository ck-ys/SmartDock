package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.service.ConversationDraftService;
import com.smartdock.assistant.service.SubagentReadOnlyGuard;
import com.smartdock.assistant.support.ActiveScopeResolver;
import com.smartdock.assistant.support.ExpertIdParser;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 草稿会话端点（Q13；项目工作区契约 §3.7.1 增可选 folderId）：
 * POST /assistant/conversation/draft body={threadId, folderId?}，
 * threadId 可回退 X-Thread-Id 头；folderId 可选（JSON 字符串或数字，不传/空串=普通草稿）；
 * 幂等返回本人会话行（含 id/threadId/status/folderId）；首条消息发送事务转正。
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
        @RequestBody(required = false) Map<String, Object> body,
        @RequestHeader(value = "X-Thread-Id", required = false) String headerThreadId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String threadId = threadIdOf(body);
        if (threadId == null || threadId.isBlank()) {
            threadId = headerThreadId;
        }
        // 子会话只读：子 thread 不落 assistant_conversation，不能建草稿行
        SubagentReadOnlyGuard.assertWritable(ctx.tenantId(), threadId);
        Long folderId = parseFolderId(body == null ? null : body.get("folderId"));
        // 与首条消息同一口径：空白 = 未携带；带了却解析不出明确 400，不静默建成普通会话
        Object rawExpertId = body == null ? null : body.get("expertId");
        if (ExpertIdParser.isInvalid(rawExpertId)) {
            throw new ServiceException("专家参数不合法，请重新选择专家", 400);
        }
        Long expertId = ExpertIdParser.parse(rawExpertId);
        return R.ok(expertId == null
            ? draftService.ensureDraft(ctx.tenantId(), ctx.userId(), threadId, folderId)
            : draftService.ensureDraft(ctx.tenantId(), ctx.userId(), threadId, folderId, expertId));
    }

    /** body.threadId 取字符串形式（旧契约是纯字符串 body）；缺失或空白由调用方回退 X-Thread-Id 头 */
    private static String threadIdOf(Map<String, Object> body) {
        if (body == null) {
            return null;
        }
        Object raw = body.get("threadId");
        return raw == null ? null : raw.toString();
    }

    /**
     * folderId 入参归一（契约 §3.7.1 / §3.8 校验约定）：null / 空白串 → null（普通草稿）；
     * 非空字符串按 Long 解析（≤0 / 非法在服务层 resolver 报 400「项目编号不正确」）；
     * 数字必须恰好是整数（12.0 就是 12；1.5 这类小数不静默截断，直接 400）；其它类型直接 400。
     * 字符串仍不引入 parseFolderId 的严格格式规则（这里是 REST body，不是 forwardProps 强类型入口）。
     */
    static Long parseFolderId(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String s) {
            String trimmed = s.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            try {
                return Long.parseLong(trimmed);
            } catch (NumberFormatException e) {
                throw new ServiceException("项目编号不正确", 400);
            }
        }
        if (raw instanceof Number n) {
            try {
                return new BigDecimal(n.toString()).longValueExact();
            } catch (ArithmeticException | NumberFormatException e) {
                throw new ServiceException("项目编号不正确", 400);
            }
        }
        throw new ServiceException("项目编号不正确", 400);
    }
}

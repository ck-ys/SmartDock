package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.vo.AssistantFullAccessTicketVo;
import com.smartdock.assistant.service.AssistantFullAccessTicketService;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 助手自主权风险确认接口（业务走向板 Q7 D3，2026-12-16）。
 *
 * <p>普通登录用户确认「完全访问」风险后调用：只按当前登录用户与当前生效租户签发
 * 服务端回执（不接受客户端指定 userId / tenantId，天然防跨用户/跨租户）。权限复用
 * {@code smartdock:assistant:use}，不加 @OwnerOnly——这是每个助手使用者本人确认自己
 * 风险的接口。审计日志不保存请求/响应体，避免回执明文落库。</p>
 */
@Tag(name = "助手自主权", description = "完全访问风险确认回执（服务端签发，绑定当前用户与租户）")
@RestController
@RequestMapping("/assistant/autonomy")
@RequiredArgsConstructor
public class AssistantAutonomyController {

    private final AssistantFullAccessTicketService ticketService;

    /**
     * 确认完全访问风险并领取回执：POST /assistant/autonomy/full-confirm。
     *
     * <p>返回的 {@code ticket} 由前端随 AGUI {@code forwardedProps.fullAccessTicket} 上行，
     * 默认 30 分钟有效。租户取动态切换优先（与 AGUI resolver 的生效租户同源），
     * 否则回退登录快照租户。</p>
     */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-完全访问风险确认", businessType = BusinessType.OTHER,
        isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/full-confirm")
    public R<AssistantFullAccessTicketVo> fullConfirm() {
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("未登录，无法确认完全访问风险", 401);
        }
        String tenantId = TenantHelper.getTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            tenantId = LoginHelper.getTenantId();
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效，无法确认完全访问风险", 403);
        }
        return R.ok(ticketService.issue(tenantId, userId));
    }
}

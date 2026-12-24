package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamRunListVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamRunVo;
import com.smartdock.assistant.service.AssistantExpertTeamRunService;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 专家团开团接口（专家团第三期，前缀 {@code /assistant/expert-team-run}）。
 *
 * <p>全部走 {@code smartdock:assistant:use}，仅发起人本人可读写本人开团记录（归属判定在服务层，
 * 不存在与异主同口径）。确认 / 取消 / 停止均由服务层做幂等与状态机；控制器只做参数与权限门卫。</p>
 */
@Tag(name = "助手专家团开团", description = "专家团第三期：按会话查开团记录、详情、确认、取消、停止")
@RestController
@RequestMapping("/assistant/expert-team-run")
@RequiredArgsConstructor
public class AssistantExpertTeamRunController extends BaseController {

    private final AssistantExpertTeamRunService runService;

    /** 租户：动态优先，兜底登录租户（protected 供单测覆写） */
    protected String currentTenantId() {
        String tenantId = null;
        try {
            tenantId = TenantHelper.getTenantId();
        } catch (Exception ignored) {
            tenantId = null;
        }
        if (tenantId == null || tenantId.isBlank()) {
            tenantId = LoginHelper.getTenantId();
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效", 403);
        }
        return tenantId;
    }

    /** 当前登录用户（protected 供单测覆写） */
    protected Long currentUserId() {
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("未登录", 401);
        }
        return userId;
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/by-thread/{threadId}")
    public R<AssistantExpertTeamRunListVo> byThread(@PathVariable String threadId) {
        Long userId = currentUserId();
        return R.ok(runService.byThread(currentTenantId(), userId, threadId));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/{id}")
    public R<AssistantExpertTeamRunVo> detail(@PathVariable Long id) {
        Long userId = currentUserId();
        return R.ok(runService.detail(currentTenantId(), userId, id));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/{id}/confirm")
    public R<AssistantExpertTeamRunVo> confirm(@PathVariable Long id) {
        Long userId = currentUserId();
        return R.ok(runService.confirm(currentTenantId(), userId, id));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/{id}/cancel")
    public R<AssistantExpertTeamRunVo> cancel(@PathVariable Long id) {
        Long userId = currentUserId();
        return R.ok(runService.cancel(currentTenantId(), userId, id));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/{id}/stop")
    public R<AssistantExpertTeamRunVo> stop(@PathVariable Long id) {
        Long userId = currentUserId();
        return R.ok(runService.stop(currentTenantId(), userId, id));
    }
}

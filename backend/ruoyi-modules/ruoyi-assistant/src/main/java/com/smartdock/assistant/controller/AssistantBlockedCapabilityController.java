package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.bo.BlockedCapabilityNeedBo;
import com.smartdock.assistant.domain.vo.BlockedCapabilityNeedVo;
import com.smartdock.assistant.domain.vo.BlockedCapabilityStatsVo;
import com.smartdock.assistant.service.AssistantBlockedCapabilityService;
import com.smartdock.assistant.support.PlatformAdminResolver;
import com.smartdock.assistant.support.SandboxAccessResolver;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 被挡能力登记与管理台统计（三张板并行 Q2，2026-12-17）。
 *
 * <ul>
 *   <li>{@code POST /assistant/blocked-capability/need}：用户点「我需要这个能力」，权限
 *       {@code smartdock:assistant:use}；threadId 归属校验在服务层（不属于本人 → 404「会话不存在或无权访问」）。</li>
 *   <li>{@code GET /assistant/admin/blocked-capability/stats?days=7}：管理台计数，权限
 *       {@code smartdock:assistant:runtime} ＋ {@link SandboxAccessResolver} 读校验（与沙箱管理接口同口径）；
 *       只有平台超管跨租户统计，租户管理员只统计本租户。</li>
 * </ul>
 *
 * <p>控制器只做参数 / 权限门卫；租户取「动态优先」（{@link TenantHelper#getTenantId()}），
 * 与沙箱管理页、会话文件接口同一口径。</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/assistant")
public class AssistantBlockedCapabilityController extends BaseController {

    private final AssistantBlockedCapabilityService service;
    private final SandboxAccessResolver accessResolver;
    private final PlatformAdminResolver platformAdminResolver;

    /** 租户：动态优先（测试可覆写） */
    protected String tenantId() {
        return TenantHelper.getTenantId();
    }

    /** 登录用户（测试可覆写） */
    protected Long userId() {
        return LoginHelper.getUserId();
    }

    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/blocked-capability/need")
    public R<BlockedCapabilityNeedVo> need(@RequestBody BlockedCapabilityNeedBo bo) {
        if (bo == null) {
            throw new ServiceException("请求体不能为空", 400);
        }
        return R.ok(service.recordFromButton(tenantId(), userId(), bo.getThreadId(), bo.getNeed()));
    }

    @SaCheckPermission("smartdock:assistant:runtime")
    @GetMapping("/admin/blocked-capability/stats")
    public R<BlockedCapabilityStatsVo> stats(@RequestParam(value = "days", required = false) Integer days) {
        Long uid = userId();
        SandboxAccessResolver.Access access = accessResolver.resolve(uid);
        if (!access.canRead()) {
            throw new ServiceException(access.reason() == null ? "无权查看被挡能力统计" : access.reason(), 403);
        }
        // 只有平台超管（账号 1 / 部署 owner，与 Q17 角色矩阵同源）跨租户统计；租户管理员只统计本租户
        boolean crossTenant = platformAdminResolver.isPlatformAdmin(uid);
        return R.ok(service.stats(tenantId(), days, crossTenant));
    }
}

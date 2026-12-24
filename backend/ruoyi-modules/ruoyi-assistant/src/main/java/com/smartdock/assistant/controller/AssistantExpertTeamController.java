package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import com.smartdock.assistant.domain.bo.AssistantExpertTeamBo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamExpertOptionsVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamListVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamVo;
import com.smartdock.assistant.service.AssistantExpertTeamService;
import com.smartdock.assistant.support.PlatformAdminResolver;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 专家团管理端接口（专家团第三期，前缀 {@code /assistant/expert-team}）。
 *
 * <p>读取走 {@code smartdock:assistant:use}；新建 / 编辑 / 删除走
 * {@code smartdock:assistant:subagent:edit}。控制器只做参数与权限门卫，校验、重名、
 * 成员可用性与警告全部在服务层。</p>
 */
@Tag(name = "助手专家团", description = "专家团第三期：列表、可选专家、新建/编辑/删除")
@RestController
@RequestMapping("/assistant/expert-team")
@RequiredArgsConstructor
public class AssistantExpertTeamController extends BaseController {

    private final AssistantExpertTeamService teamService;
    private final PlatformAdminResolver platformAdminResolver;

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

    /** 管理权 = 平台管理员 || smartdock:assistant:subagent:edit（与专家管理同口径） */
    protected boolean canEdit(Long userId) {
        if (userId == null) {
            return false;
        }
        try {
            if (platformAdminResolver.isPlatformAdmin(userId)) {
                return true;
            }
        } catch (Exception ignored) {
            // 判定失败按「无平台超管」继续看权限串
        }
        try {
            return StpUtil.hasPermission("smartdock:assistant:subagent:edit");
        } catch (Throwable t) {
            return false;
        }
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/list")
    public R<AssistantExpertTeamListVo> list(@RequestParam(required = false) String q) {
        Long userId = currentUserId();
        return R.ok(teamService.list(currentTenantId(), canEdit(userId), q));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/available-experts")
    public R<AssistantExpertTeamExpertOptionsVo> availableExperts() {
        Long userId = currentUserId();
        return R.ok(teamService.availableExperts(currentTenantId(), canEdit(userId)));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "专家团-新建", businessType = BusinessType.INSERT)
    @PostMapping
    public R<AssistantExpertTeamVo> create(@RequestBody AssistantExpertTeamBo bo) {
        Long userId = currentUserId();
        return R.ok(teamService.create(currentTenantId(), userId, canEdit(userId), bo));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "专家团-修改", businessType = BusinessType.UPDATE)
    @PutMapping("/{id}")
    public R<AssistantExpertTeamVo> update(@PathVariable Long id, @RequestBody AssistantExpertTeamBo bo) {
        Long userId = currentUserId();
        return R.ok(teamService.update(currentTenantId(), userId, canEdit(userId), id, bo));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "专家团-删除", businessType = BusinessType.DELETE)
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        Long userId = currentUserId();
        teamService.delete(currentTenantId(), userId, canEdit(userId), id);
        return R.ok();
    }
}

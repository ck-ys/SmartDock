package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.smartdock.assistant.domain.bo.AssistantExpertBatchToggleBo;
import com.smartdock.assistant.domain.bo.AssistantExpertBo;
import com.smartdock.assistant.domain.bo.AssistantExpertReviewBo;
import com.smartdock.assistant.domain.bo.AssistantExpertToggleBo;
import com.smartdock.assistant.domain.vo.AssistantExpertBatchToggleVo;
import com.smartdock.assistant.domain.vo.AssistantExpertDetailVo;
import com.smartdock.assistant.domain.vo.AssistantExpertReviewVo;
import com.smartdock.assistant.service.AssistantExpertBatchService;
import com.smartdock.assistant.service.AssistantExpertService;
import com.smartdock.assistant.service.AssistantExpertWriteService;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 专家模式一期独立接口（前缀 {@code /assistant/subagent/experts}）。
 *
 * <p>路径与权限：详情 / 审核记录读走 {@code smartdock:assistant:use}（列表 {@code GET /assistant/subagent/experts} 在
 * {@link AssistantSubagentController}，不在本控制器）；新建 / 编辑 / 提交 /
 * 撤回 / 启停 / 批量启停 / 删除走 {@code smartdock:assistant:subagent:edit}；审核走
 * {@code smartdock:assistant:expert:review}。控制器只做参数与权限门卫，归属 / 状态机 / 乐观锁 /
 * 快照冻结全部在服务层。</p>
 */
@Tag(name = "助手专家", description = "专家模式一期：详情、新建/编辑/提交/撤回/审核/启停/批量/删除/审核记录")
@RestController
@RequestMapping("/assistant/subagent/experts")
@RequiredArgsConstructor
public class AssistantExpertController extends BaseController {

    private final AssistantExpertService expertService;
    private final AssistantExpertWriteService writeService;
    private final AssistantExpertBatchService batchService;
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

    /** 管理员（编辑权）= 平台管理员 || smartdock:assistant:subagent:edit（与列表 canEdit 同口径） */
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

    /** 审核权 = 平台管理员 || smartdock:assistant:expert:review */
    protected boolean canReview(Long userId) {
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
            return StpUtil.hasPermission("smartdock:assistant:expert:review");
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 可见全部专家 = 编辑权 || 审核权 || assistant:config（只读管理员可看本租户全部专家详情，
     * 但 VO.canEdit 仍按真实编辑权为 false）。判定异常按无权处理。
     */
    protected boolean canViewAll(Long userId) {
        if (userId == null) {
            return false;
        }
        if (canEdit(userId) || canReview(userId)) {
            return true;
        }
        try {
            return StpUtil.hasPermission("smartdock:assistant:config");
        } catch (Throwable t) {
            return false;
        }
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/{id}")
    public R<AssistantExpertDetailVo> detail(@PathVariable Long id) {
        Long userId = currentUserId();
        return R.ok(expertService.detail(currentTenantId(), userId, canEdit(userId), canViewAll(userId), id));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "专家-新建", businessType = BusinessType.INSERT)
    @PostMapping
    public R<AssistantExpertDetailVo> create(@RequestBody AssistantExpertBo bo) {
        Long userId = currentUserId();
        return R.ok(writeService.create(currentTenantId(), userId, canEdit(userId), bo));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "专家-编辑", businessType = BusinessType.UPDATE)
    @PutMapping("/{id}")
    public R<AssistantExpertDetailVo> update(@PathVariable Long id, @RequestBody JsonNode raw) {
        if (raw == null || raw.isNull() || !raw.isObject()) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        Long userId = currentUserId();
        return R.ok(writeService.updateFromJson(currentTenantId(), userId, canEdit(userId), id, raw));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "专家-提交审核", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/submit")
    public R<AssistantExpertDetailVo> submit(@PathVariable Long id) {
        Long userId = currentUserId();
        return R.ok(writeService.submit(currentTenantId(), userId, canEdit(userId), id));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "专家-撤回审核", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/withdraw")
    public R<AssistantExpertDetailVo> withdraw(@PathVariable Long id) {
        Long userId = currentUserId();
        return R.ok(writeService.withdraw(currentTenantId(), userId, canEdit(userId), id));
    }

    @SaCheckPermission("smartdock:assistant:expert:review")
    @Log(title = "专家-审核", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/review")
    public R<AssistantExpertDetailVo> review(@PathVariable Long id, @RequestBody AssistantExpertReviewBo bo) {
        Long userId = currentUserId();
        return R.ok(writeService.review(currentTenantId(), userId, canEdit(userId), id, bo));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "专家-启停", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/toggle")
    public R<AssistantExpertDetailVo> toggle(@PathVariable Long id,
                                             @RequestBody AssistantExpertToggleBo bo) {
        Long userId = currentUserId();
        return R.ok(writeService.toggle(currentTenantId(), userId, canEdit(userId), id,
            bo == null ? null : bo.enabled()));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "专家-批量启停", businessType = BusinessType.UPDATE)
    @PostMapping("/batch-toggle")
    public R<AssistantExpertBatchToggleVo> batchToggle(@RequestBody AssistantExpertBatchToggleBo bo) {
        Long userId = currentUserId();
        return R.ok(batchService.batchToggle(currentTenantId(), userId, canEdit(userId), bo));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "专家-删除", businessType = BusinessType.DELETE)
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        Long userId = currentUserId();
        writeService.delete(currentTenantId(), userId, canEdit(userId), id);
        return R.ok();
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/{id}/reviews")
    public R<List<AssistantExpertReviewVo>> reviews(@PathVariable Long id) {
        Long userId = currentUserId();
        return R.ok(expertService.listReviews(currentTenantId(), userId, canReview(userId), id));
    }
}

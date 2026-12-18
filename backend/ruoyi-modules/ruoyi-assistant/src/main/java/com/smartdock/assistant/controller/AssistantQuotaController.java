package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import com.smartdock.assistant.service.AssistantBillingDisableGuard;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.support.AssistantTenantMemberGuard;
import com.smartdock.assistant.support.PlatformAdminResolver;
import com.smartdock.shared.tenant.support.TenantContext;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 用户额度管理端点（业务批3-③ #16，2026-10-12）。
 *
 * <p>页面读走 perm=smartdock:assistant:config（管理页同源），四个操作端点走
 * perm=smartdock:assistant:quota:edit（菜单 F 按钮 11935 独立授权——可只发查询权不发操作权）。
 * 操作审计走 @Log（sys_oper_log 标准通道）。</p>
 */
@Tag(name = "AI助手-用户额度", description = "单人上限覆盖/重置/禁用/启用")
@RestController
@RequestMapping("/assistant/quota")
@RequiredArgsConstructor
public class AssistantQuotaController extends BaseController {

    private final AssistantUserQuotaService quotaService;
    /** Q21：无限额度仅 owner / 平台管理员可设（后端校权，前端隐藏按钮不算权限） */
    private final PlatformAdminResolver platformAdminResolver;
    /** Q21：关闭计费前校验本单位已有可用模型钥匙 */
    private final AssistantBillingDisableGuard billingDisableGuard;
    /** Q22-1：统一租户上下文（平台管理员动态租户优先、校验租户启用） */
    private final TenantContext tenantContext;
    /** 目标成员归属校验：跨租户 userId 不能改别家额度 */
    private final AssistantTenantMemberGuard targetMemberGuard;

    /** 用户额度页数据（分页行：用户/部门/覆盖值/今日回合/本月费用/状态）；pageSize 收口 ≤100 防逐行 Redis 放大 */
    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/page")
    public R<Map<String, Object>> page(@RequestParam(required = false) String keyword,
                                       @RequestParam(required = false) String disabledOnly,
                                       @RequestParam(defaultValue = "1") int pageNum,
                                       @RequestParam(defaultValue = "10") int pageSize) {
        return R.ok(quotaService.pageList(tenantId(), keyword, disabledOnly,
            Math.max(1, pageNum), Math.min(Math.max(1, pageSize), 100)));
    }

    /** 重置某用户今日额度（DEL 当日回合计数键，立即恢复可用） */
    @SaCheckPermission("smartdock:assistant:quota:edit")
    @Log(title = "AI助手-额度重置", businessType = BusinessType.UPDATE)
    @PostMapping("/reset")
    public R<Void> reset(@RequestBody Map<String, Object> body) {
        String tenant = tenantId();
        Long userId = asLong(body == null ? null : body.get("userId"));
        targetMemberGuard.requireTenantMember(tenant, userId);
        quotaService.resetToday(tenant, userId);
        return R.ok();
    }

    /** 单人限额覆盖（roundLimit/websearchLimit，null=清空跟随租户默认；creditLimit 2026-11-26 起：
     *  null=不动、-1=不限、-2=清回跟随企业默认、正数=上限）；铁律#21：PUT→POST（2026-10-16 批17 Q4） */
    @SaCheckPermission("smartdock:assistant:quota:edit")
    @Log(title = "AI助手-额度限额", businessType = BusinessType.UPDATE)
    @PostMapping("/limits")
    public R<Void> limits(@RequestBody Map<String, Object> body) {
        String tenant = tenantId();
        Long userId = asLong(body == null ? null : body.get("userId"));
        targetMemberGuard.requireTenantMember(tenant, userId);
        quotaService.updateLimits(tenant, userId,
            asInteger(body == null ? null : body.get("roundLimit")),
            asInteger(body == null ? null : body.get("websearchLimit")),
            asInteger(body == null ? null : body.get("creditLimit")));
        return R.ok();
    }

    /** 禁用（该用户全部助手请求被拒，人话 429） */
    @SaCheckPermission("smartdock:assistant:quota:edit")
    @Log(title = "AI助手-额度禁用", businessType = BusinessType.UPDATE)
    @PostMapping("/disable")
    public R<Void> disable(@RequestBody Map<String, Object> body) {
        String tenant = tenantId();
        Long userId = asLong(body == null ? null : body.get("userId"));
        targetMemberGuard.requireTenantMember(tenant, userId);
        quotaService.setDisabled(tenant, userId, true);
        return R.ok();
    }

    /** 启用（恢复） */
    @SaCheckPermission("smartdock:assistant:quota:edit")
    @Log(title = "AI助手-额度启用", businessType = BusinessType.UPDATE)
    @PostMapping("/enable")
    public R<Void> enable(@RequestBody Map<String, Object> body) {
        String tenant = tenantId();
        Long userId = asLong(body == null ? null : body.get("userId"));
        targetMemberGuard.requireTenantMember(tenant, userId);
        quotaService.setDisabled(tenant, userId, false);
        return R.ok();
    }

    /**
     * Q21（2026-12-16）：显式「无限」档开关（开启=仅 owner/平台管理员 + 二次确认 + 留痕；撤销同口）。
     * 只免按人每日回合/积分上限，照常记账扣费、照常受租户钱闸/钱包冻结/安全底线约束。
     */
    @SaCheckPermission("smartdock:assistant:quota:edit")
    @Log(title = "AI助手-额度不限", businessType = BusinessType.UPDATE)
    @PostMapping("/unlimited")
    public R<Void> unlimited(@RequestBody Map<String, Object> body) {
        Long operator = LoginHelper.getUserId();
        if (platformAdminResolver == null || !platformAdminResolver.isPlatformAdmin(operator)) {
            throw new ServiceException("仅 owner 或平台管理员可设置无限额度", 403);
        }
        Long userId = asLong(body == null ? null : body.get("userId"));
        Boolean unlimited = asBoolean(body == null ? null : body.get("unlimited"));
        if (userId == null || unlimited == null) {
            throw new ServiceException("请指定成员并明确开启或撤销无限额度", 400);
        }
        if (unlimited && !Boolean.TRUE.equals(asBoolean(body.get("confirm")))) {
            throw new ServiceException("开启无限额度需要二次确认（confirm=true）", 400);
        }
        String tenant = tenantId();
        targetMemberGuard.requireTenantMember(tenant, userId);
        quotaService.setUnlimited(tenant, userId, unlimited, operator);
        return R.ok();
    }

    /** 关闭计费前的只读校验：本单位没有可用模型钥匙时返回 canDisable=false 与人话原因 */
    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/billing-disable-check")
    public R<AssistantBillingDisableGuard.CheckResult> billingDisableCheck() {
        return R.ok(billingDisableGuard.check(tenantId()));
    }

    private String tenantId() {
        return tenantContext.resolveTenantId();
    }

    private Boolean asBoolean(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        String s = v.toString().trim();
        if ("true".equalsIgnoreCase(s) || "1".equals(s)) {
            return true;
        }
        if ("false".equalsIgnoreCase(s) || "0".equals(s)) {
            return false;
        }
        throw new ServiceException("布尔参数格式不正确", 400);
    }

    /**
     * 前端 JSON 数值可能带小数位（BigNumber 序列化），统一 toLong。
     * 三席回修（m3 P1-4）：非法数字串转 ServiceException 400 人话，而非 NumberFormatException 500。
     */
    private Long asLong(Object v) {
        if (v == null) {
            return null;
        }
        try {
            return Long.parseLong(v.toString());
        } catch (NumberFormatException e) {
            throw new ServiceException("用户标识格式不正确，请刷新页面后重试", 400);
        }
    }

    private Integer asInteger(Object v) {
        if (v == null) {
            return null;
        }
        try {
            return Integer.parseInt(v.toString());
        } catch (NumberFormatException e) {
            throw new ServiceException("上限值须为整数", 400);
        }
    }
}

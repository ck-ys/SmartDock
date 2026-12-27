package com.smartdock.shared.demo.service;

import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.constant.TenantConstants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.system.service.ISysRoleService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 演示账号「改登录方式」统一拦截（简化板 v2.0 Q6-1，2026-12-25 回执）：
 * 改密码、改手机号、绑邮箱、绑第三方登录、找回密码这 5 个路口对演示账号一律拒绝，
 * 提示统一一句话。管理员后台 {@code SysUserController.resetPwd} 不调本 Guard，保留救回密码的通道。
 *
 * @author smartdock
 */
@Component
public class DemoLoginGuard {

    /** 对外统一拒绝文案 */
    public static final String REFUSAL_MESSAGE = "演示账号不能修改登录方式";

    private final DemoAccountService demoAccountService;
    private final ISysRoleService roleService;

    public DemoLoginGuard(DemoAccountService demoAccountService) {
        this(demoAccountService, null);
    }

    @Autowired
    public DemoLoginGuard(DemoAccountService demoAccountService, ISysRoleService roleService) {
        this.demoAccountService = demoAccountService;
        this.roleService = roleService;
    }

    /** 当前登录人是演示账号则抛异常 */
    public void requireNotCurrentDemo() {
        if (demoAccountService.isCurrentLoginDemo()) {
            throw new ServiceException(REFUSAL_MESSAGE);
        }
    }

    /**
     * 目标账号是演示账号则抛异常（只按真实角色集合判定：默认租户 + 用户名 = 配置名 + 带 demo_member 角色 + 非超管）。
     * 角色查询异常时不放行也不裸 500，按中性拒绝口径处理（避免数据库抖动绕过演示账号防盗锁）。
     */
    public void requireNotDemoUser(String tenantId, String userName, Long userId) {
        // 快速排除非候选目标（非默认租户/非配置登录名/超管/空 id 直接放行，不查角色库）
        String configured = demoAccountService.username();
        boolean candidate = TenantConstants.DEFAULT_TENANT_ID.equals(tenantId)
            && StringUtils.isNotBlank(configured) && configured.equals(userName)
            && userId != null && !SystemConstants.SUPER_ADMIN_ID.equals(userId);
        if (!candidate) {
            return;
        }
        Set<String> roleKeys;
        try {
            roleKeys = roleService != null && userId != null
                ? roleService.selectRolePermissionByUserId(userId) : null;
        } catch (Exception e) {
            throw new ServiceException(REFUSAL_MESSAGE);
        }
        if (demoAccountService.isDemoAccount(tenantId, userName, userId, roleKeys)) {
            throw new ServiceException(REFUSAL_MESSAGE);
        }
    }

    /**
     * 指定租户 ID 参数下目标账号是否演示账号（供匿名找回密码传了别的 tenantId 时用）：
     * 演示账号只存在于默认租户 {@value TenantConstants#DEFAULT_TENANT_ID}，其他租户直接放行。
     */
    public void requireNotDemoUserInTargetTenant(String requestedTenantId, String userName, Long userId) {
        if (StringUtils.isNotBlank(requestedTenantId) && !TenantConstants.DEFAULT_TENANT_ID.equals(requestedTenantId)) {
            return;
        }
        requireNotDemoUser(TenantConstants.DEFAULT_TENANT_ID, userName, userId);
    }
}

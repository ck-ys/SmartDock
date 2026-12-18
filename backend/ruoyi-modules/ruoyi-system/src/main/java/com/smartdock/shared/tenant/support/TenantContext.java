package com.smartdock.shared.tenant.support;

import org.dromara.common.core.constant.TenantConstants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.vo.SysTenantVo;
import org.dromara.system.service.ISysTenantService;
import org.dromara.system.service.SysTenantLoginChecker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.Set;

/**
 * Q22-1 统一租户上下文（平台管理员动态租户优先、登录租户回退、校验租户启用）。
 *
 * <p>所有业务接口只从这里取租户，禁止 Controller 直接混用
 * {@link LoginHelper#getTenantId()} / {@link TenantHelper#getTenantId()}。</p>
 *
 * <ul>
 *   <li>平台管理员（{@link PermissionService#isPlatformAdmin(Long)}）：显式选中租户 &gt;
 *       动态租户（{@link TenantHelper#getTenantId()}）&gt; 登录租户；</li>
 *   <li>非平台管理员：强制登录租户，显式传其它租户 403；</li>
 *   <li>目标租户必须存在且未停用/未过期（{@code 000000} 按既有口径豁免）。</li>
 * </ul>
 */
@Component
public class TenantContext {

    private final ISysTenantService tenantService;
    private final PermissionService permissionService;

    @Autowired
    public TenantContext(ISysTenantService tenantService, PermissionService permissionService) {
        this.tenantService = tenantService;
        this.permissionService = permissionService;
    }

    /** 纯单测/无租户服务场景：保留统一租户解析，但不查 sys_tenant 启用状态 */
    public TenantContext(PermissionService permissionService) {
        this(null, permissionService);
    }

    /** 平台管理员判据统一入口（与菜单/角色下发同一判据） */
    public boolean isPlatformAdmin(Long userId) {
        return userId != null && permissionService != null
            && Boolean.TRUE.equals(permissionService.isPlatformAdmin(userId));
    }

    /** 当前用户是否持有菜单权限串（平台管理员视作持有 *:*:*） */
    public boolean hasMenuPermission(Long userId, String permission) {
        if (userId == null || StringUtils.isBlank(permission) || permissionService == null) {
            return false;
        }
        Set<String> perms;
        try {
            perms = permissionService.getMenuPermission(userId);
        } catch (Exception e) {
            return false;
        }
        if (perms == null) {
            return false;
        }
        return perms.contains("*:*:*") || perms.contains(permission);
    }

    /** 当前请求的生效租户（动态优先、登录回退、校验启用） */
    public String resolveTenantId() {
        return resolveTenantId(null);
    }

    /**
     * 解析目标租户：显式选中租户仅对具备跨租户能力的调用方生效；
     * 其余角色传其它租户一律 403。
     */
    public String resolveTenantId(String requestedTenantId) {
        Long userId = requireLoginUserId();
        return resolve(userId, requestedTenantId, isPlatformAdmin(userId));
    }

    /**
     * 成本看板等按权限串区分跨租户能力的场景：{@code allowSelectedTenant} 由调用方按
     * isPlatformAdmin / 跨租户权限串计算，租户启用校验与越权拦截仍在本类统一完成。
     */
    public String resolveTenantId(String requestedTenantId, boolean allowSelectedTenant) {
        Long userId = requireLoginUserId();
        return resolve(userId, requestedTenantId, allowSelectedTenant);
    }

    private Long requireLoginUserId() {
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("未登录", 401);
        }
        return userId;
    }

    private String resolve(Long userId, String requestedTenantId, boolean allowSelectedTenant) {
        String loginTenant = trimToNull(LoginHelper.getTenantId());
        String requested = trimToNull(requestedTenantId);
        String target;
        if (allowSelectedTenant) {
            if (requested != null) {
                target = requested;
            } else {
                String dynamicOrLogin = safeCurrentTenant();
                target = dynamicOrLogin != null ? dynamicOrLogin : loginTenant;
            }
        } else {
            if (requested != null && !requested.equals(loginTenant)) {
                throw new ServiceException("无权访问其它租户", 403);
            }
            target = loginTenant;
        }
        if (target == null) {
            throw new ServiceException("租户上下文缺失，无法继续", 403);
        }
        validateTenantEnabled(target);
        return target;
    }

    /** 动态租户优先、登录租户回退；无 Spring/无租户插件上下文时静默回退 */
    private static String safeCurrentTenant() {
        try {
            return trimToNull(TenantHelper.getTenantId());
        } catch (Exception e) {
            return null;
        }
    }

    private void validateTenantEnabled(String tenantId) {
        if (TenantConstants.DEFAULT_TENANT_ID.equals(tenantId)) {
            return;
        }
        if (tenantService == null) {
            return;
        }
        SysTenantVo tenant = tenantService.queryByTenantId(tenantId);
        if (!SysTenantLoginChecker.isLoginable(tenant, new Date())) {
            throw new ServiceException("租户已停用或已到期，无法访问", 403);
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}

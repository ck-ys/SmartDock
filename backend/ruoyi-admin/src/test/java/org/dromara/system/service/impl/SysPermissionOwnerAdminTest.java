package org.dromara.system.service.impl;

import com.smartdock.shared.deployment.service.DeploymentService;
import org.dromara.common.core.constant.TenantConstants;
import org.dromara.system.service.ISysMenuService;
import org.dromara.system.service.ISysRoleService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 部署 owner 的权限下发（平台转向 B5，2026-12-14）：Solo / Shared 的 owner 自动按平台管理员处理，
 * 不需要手工补角色或绑菜单——否则首装建出来的 owner 改不了模型 / 助手配置 / 成员。
 *
 * <p>发现过程（活体）：空库首启建出的 owner 拿到的是 `superadmin` 角色行，但老超管判据只认账号 1，
 * 角色行的菜单授权又不含系统管理与助手配置 → owner 调 `POST /assistant/model-setting/edit` 被
 * Sa-Token 回 403「没有访问权限」。修法是把「账号 1 或部署 owner」统一成平台管理员判据。</p>
 *
 * <p>变异验证（2026-12-14）：把 {@code platformAdmin} 里的 owner 分支去掉 →
 * 「部署owner_按管理员下发」变红（退回角色菜单集合）。</p>
 *
 * @author smartdock
 */
@Tag("local")
class SysPermissionOwnerAdminTest {

    private static final long OWNER = 7L;
    private static final long MEMBER = 9L;

    private final ISysRoleService roleService = mock(ISysRoleService.class);
    private final ISysMenuService menuService = mock(ISysMenuService.class);
    private final DeploymentService deploymentService = mock(DeploymentService.class);
    private final SysPermissionServiceImpl service =
        new SysPermissionServiceImpl(roleService, menuService, deploymentService);

    @Test
    void 部署owner_按管理员下发全部权限与超管角色() {
        when(deploymentService.isDeploymentOwner(OWNER)).thenReturn(true);

        assertEquals(Set.of("*:*:*"), service.getMenuPermission(OWNER),
            "部署 owner 应拿到全部权限串（前端 v-hasPermi 与后端 @SaCheckPermission 都认它）");
        assertTrue(service.getRolePermission(OWNER).contains(TenantConstants.SUPER_ADMIN_ROLE_KEY),
            "部署 owner 的角色集合应含超管角色键");

        // 管理员判据命中时不该再去查角色 / 菜单表
        verifyNoInteractions(roleService, menuService);
    }

    @Test
    void Org平台管理员角色_与owner同判据下发全部权限与超管角色() {
        long platformAdmin = 11L;
        when(deploymentService.isDeploymentOwner(platformAdmin)).thenReturn(false);
        when(deploymentService.hasPlatformAdminRole(platformAdmin)).thenReturn(true);

        assertEquals(Set.of("*:*:*"), service.getMenuPermission(platformAdmin),
            "Org 带 platform_admin 角色应拿到全部权限串（否则能改模块开关却切不了租户）");
        assertTrue(service.getRolePermission(platformAdmin).contains(TenantConstants.SUPER_ADMIN_ROLE_KEY));
        verifyNoInteractions(roleService, menuService);
    }

    @Test
    void 非owner_照旧走角色与菜单授权() {
        when(deploymentService.isDeploymentOwner(MEMBER)).thenReturn(false);
        when(roleService.selectRolePermissionByUserId(MEMBER)).thenReturn(Set.of("member"));
        when(menuService.selectMenuPermsByUserId(MEMBER)).thenReturn(Set.of("smartdock:assistant:runtime"));

        assertEquals(Set.of("smartdock:assistant:runtime"), service.getMenuPermission(MEMBER));
        assertEquals(Set.of("member"), service.getRolePermission(MEMBER));
        verify(roleService).selectRolePermissionByUserId(MEMBER);
        verify(menuService).selectMenuPermsByUserId(MEMBER);
        verify(roleService, never()).selectRolePermissionByUserId(OWNER);
    }
}

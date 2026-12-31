package org.dromara.system.service.impl;

import cn.dev33.satoken.stp.StpUtil;
import com.smartdock.shared.deployment.domain.DeploymentModes;
import com.smartdock.shared.deployment.service.DeploymentService;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.system.domain.SysRole;
import org.dromara.system.domain.bo.SysRoleBo;
import org.dromara.system.mapper.SysRoleDeptMapper;
import org.dromara.system.mapper.SysRoleMapper;
import org.dromara.system.mapper.SysRoleMenuMapper;
import org.dromara.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * D17（2026-12-31 定价优化）：Org 形态下 tenant_admin 不能自建 / 分配 {@code platform_admin}。
 *
 * <p>提权链：租户管理员在自己租户内新建一个 role_key=platform_admin 的角色 → 绑给自己 →
 * {@code DeploymentService.hasPlatformAdminRole} 只按 role_key 判断，立刻拿到全部平台权限。
 * 旧实现只把 superadmin / admin 当保留键，platform_admin 可直接建；本测试在旧实现上稳定变红。</p>
 *
 * <p>同时守住「角色 → 用户」批量授权入口：{@code insertAuthUsers} 不经过 {@code checkRoleAllowed}，
 * 租户管理员可拿全局 platform_admin 角色 id 直接授人，必须单独一道闸。</p>
 *
 * @author smartdock
 */
@Tag("local")
class SysRolePlatformAdminGuardTest {

    private static final long TENANT_ADMIN_USER_ID = 6301L;
    private static final long PLATFORM_ADMIN_USER_ID = 6302L;
    private static final long PLATFORM_ROLE_ID = 8L;

    private final SysRoleMapper baseMapper = mock(SysRoleMapper.class);
    private final SysRoleMenuMapper roleMenuMapper = mock(SysRoleMenuMapper.class);
    private final SysUserRoleMapper userRoleMapper = mock(SysUserRoleMapper.class);
    private final SysRoleDeptMapper roleDeptMapper = mock(SysRoleDeptMapper.class);
    private final DeploymentService deploymentService = mock(DeploymentService.class);
    private final SysRoleServiceImpl service = new SysRoleServiceImpl(
        baseMapper, roleMenuMapper, userRoleMapper, roleDeptMapper, deploymentService);

    private static SysRoleBo newRole(String roleKey) {
        SysRoleBo bo = new SysRoleBo();
        bo.setRoleKey(roleKey);
        bo.setRoleName(roleKey + "-name");
        bo.setRoleSort(10);
        return bo;
    }

    private static SysRole role(long id, String roleKey) {
        SysRole role = new SysRole();
        role.setRoleId(id);
        role.setRoleKey(roleKey);
        role.setRoleName(roleKey + "-name");
        return role;
    }

    @Test
    void 租户管理员新建platform_admin角色_拒绝() {
        when(deploymentService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);

            assertThatThrownBy(() -> service.checkRoleAllowed(newRole(DeploymentModes.PLATFORM_ADMIN_ROLE)))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(e.getMessage()).contains("平台管理员"));
        }
    }

    @Test
    void 平台管理员新建platform_admin角色_放行() {
        when(deploymentService.isPlatformAdmin(PLATFORM_ADMIN_USER_ID)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_USER_ID);

            assertThatCode(() -> service.checkRoleAllowed(newRole(DeploymentModes.PLATFORM_ADMIN_ROLE)))
                .doesNotThrowAnyException();
        }
    }

    @Test
    void 租户管理员把普通角色改名成platform_admin_拒绝() {
        when(baseMapper.selectById(21L)).thenReturn(role(21L, "member"));
        when(deploymentService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);

            SysRoleBo rename = newRole(DeploymentModes.PLATFORM_ADMIN_ROLE);
            rename.setRoleId(21L);
            assertThatThrownBy(() -> service.checkRoleAllowed(rename))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(e.getMessage()).contains("平台管理员"));
        }
    }

    @Test
    void 租户管理员新建tenant_admin仍然拒绝_原口径不变() {
        when(deploymentService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);

            assertThatThrownBy(() -> service.checkRoleAllowed(newRole("admin")))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(e.getMessage()).contains("系统内置管理员角色标识符"));
        }
    }

    @Test
    void 租户管理员新建普通角色_放行() {
        when(deploymentService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);

            assertThatCode(() -> service.checkRoleAllowed(newRole("analyst")))
                .doesNotThrowAnyException();
        }
    }

    @Test
    void 租户管理员批量把platform_admin授给别人_403且不落绑定() {
        when(deploymentService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        when(baseMapper.selectById(PLATFORM_ROLE_ID))
            .thenReturn(role(PLATFORM_ROLE_ID, DeploymentModes.PLATFORM_ADMIN_ROLE));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);
            // cleanOnlineUser 会查在线 token；纯单测无 Sa-Token 容器，返回空即提前退出
            stp.when(() -> StpUtil.searchTokenValue("", 0, -1, false)).thenReturn(List.of());

            assertThatThrownBy(() -> service.insertAuthUsers(PLATFORM_ROLE_ID, new Long[]{77L}))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(userRoleMapper, never()).insertBatch(anyList());
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    void 平台管理员批量授platform_admin_放行并落绑定() {
        when(deploymentService.isPlatformAdmin(PLATFORM_ADMIN_USER_ID)).thenReturn(true);
        when(userRoleMapper.insertBatch(anyList())).thenReturn(true);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_USER_ID);
            stp.when(() -> StpUtil.searchTokenValue("", 0, -1, false)).thenReturn(List.of());

            assertThatCode(() -> service.insertAuthUsers(PLATFORM_ROLE_ID, new Long[]{77L}))
                .doesNotThrowAnyException();
        }
        verify(userRoleMapper).insertBatch(anyList());
        verify(baseMapper, never()).selectById(PLATFORM_ROLE_ID);
    }
}

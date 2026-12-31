package org.dromara.system.service.impl;

import com.smartdock.shared.deployment.domain.DeploymentModes;
import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.deployment.service.OwnerSessionKicker;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.system.domain.SysRole;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.mapper.SysDeptMapper;
import org.dromara.system.mapper.SysPostMapper;
import org.dromara.system.mapper.SysRoleMapper;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.mapper.SysUserPostMapper;
import org.dromara.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.context.ApplicationEventPublisher;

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
 * D17（2026-12-31 定价优化）：「用户 → 角色」授权入口的 platform_admin 闸。
 *
 * <p>用户管理页的分配角色（{@code PUT /system/user/authRole}）走 {@code insertUserAuth} →
 * {@code insertUserRole}，不经过 {@code SysRoleServiceImpl.checkRoleAllowed}。租户管理员
 * 只用一条授权请求就能把 platform_admin 绑给自己或同伙，旧实现完全放行（本测试稳定变红）。</p>
 *
 * <p>闸门放在三者共用的 {@code insertUserRole}（新增用户 / 编辑用户 / 单独授权都走它），
 * 一处覆盖三条入口；平台管理员本人不受影响，普通角色照常分配。</p>
 *
 * @author smartdock
 */
@Tag("local")
class SysUserPlatformAdminGrantGuardTest {

    private static final long TENANT_ADMIN_USER_ID = 6401L;
    private static final long PLATFORM_ADMIN_USER_ID = 6402L;
    private static final long TARGET_USER_ID = 6501L;
    private static final long PLATFORM_ROLE_ID = 8L;
    private static final long MEMBER_ROLE_ID = 9L;

    private final SysUserMapper baseMapper = mock(SysUserMapper.class);
    private final SysDeptMapper deptMapper = mock(SysDeptMapper.class);
    private final SysRoleMapper roleMapper = mock(SysRoleMapper.class);
    private final SysPostMapper postMapper = mock(SysPostMapper.class);
    private final SysUserRoleMapper userRoleMapper = mock(SysUserRoleMapper.class);
    private final SysUserPostMapper userPostMapper = mock(SysUserPostMapper.class);
    private final DeploymentService deploymentService = mock(DeploymentService.class);
    private final OwnerSessionKicker ownerSessionKicker = mock(OwnerSessionKicker.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
    private final SysUserServiceImpl service = new SysUserServiceImpl(baseMapper, deptMapper, roleMapper,
        postMapper, userRoleMapper, userPostMapper, deploymentService, ownerSessionKicker, eventPublisher);

    private static SysUserVo targetUser() {
        SysUserVo vo = new SysUserVo();
        vo.setUserId(TARGET_USER_ID);
        vo.setTenantId("000000");
        vo.setUserType("sys_user");
        return vo;
    }

    private static SysRole role(long id, String roleKey) {
        SysRole role = new SysRole();
        role.setRoleId(id);
        role.setRoleKey(roleKey);
        role.setRoleName(roleKey + "-name");
        return role;
    }

    @Test
    void 租户管理员给用户分配platform_admin_403且不落绑定() {
        when(deploymentService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        when(baseMapper.selectVoById(TARGET_USER_ID)).thenReturn(targetUser());
        when(roleMapper.selectRolesByUserId(TARGET_USER_ID)).thenReturn(List.of());
        when(roleMapper.selectByIds(anyList()))
            .thenReturn(List.of(role(PLATFORM_ROLE_ID, DeploymentModes.PLATFORM_ADMIN_ROLE)));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);

            assertThatThrownBy(() -> service.insertUserAuth(TARGET_USER_ID, new Long[]{PLATFORM_ROLE_ID}))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verify(userRoleMapper, never()).insertBatch(anyList());
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    void 平台管理员分配platform_admin_放行并落绑定() {
        when(deploymentService.isPlatformAdmin(PLATFORM_ADMIN_USER_ID)).thenReturn(true);
        when(baseMapper.selectVoById(TARGET_USER_ID)).thenReturn(targetUser());
        when(roleMapper.selectRolesByUserId(TARGET_USER_ID)).thenReturn(List.of());
        when(roleMapper.selectRoleCount(anyList())).thenReturn(1L);
        when(userRoleMapper.insertBatch(anyList())).thenReturn(true);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(PLATFORM_ADMIN_USER_ID);

            assertThatCode(() -> service.insertUserAuth(TARGET_USER_ID, new Long[]{PLATFORM_ROLE_ID}))
                .doesNotThrowAnyException();
        }
        verify(userRoleMapper).insertBatch(anyList());
        verify(roleMapper, never()).selectByIds(anyList());
    }

    @Test
    void 租户管理员分配普通角色_放行() {
        when(deploymentService.isPlatformAdmin(TENANT_ADMIN_USER_ID)).thenReturn(false);
        when(baseMapper.selectVoById(TARGET_USER_ID)).thenReturn(targetUser());
        when(roleMapper.selectRolesByUserId(TARGET_USER_ID)).thenReturn(List.of());
        when(roleMapper.selectByIds(anyList())).thenReturn(List.of(role(MEMBER_ROLE_ID, "member")));
        when(roleMapper.selectRoleCount(anyList())).thenReturn(1L);
        when(userRoleMapper.insertBatch(anyList())).thenReturn(true);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(TENANT_ADMIN_USER_ID);

            assertThatCode(() -> service.insertUserAuth(TARGET_USER_ID, new Long[]{MEMBER_ROLE_ID}))
                .doesNotThrowAnyException();
        }
        verify(userRoleMapper).insertBatch(anyList());
    }
}

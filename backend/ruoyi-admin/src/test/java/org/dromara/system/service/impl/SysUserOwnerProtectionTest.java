package org.dromara.system.service.impl;

import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.deployment.service.OwnerSessionKicker;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.context.ApplicationEventPublisher;
import org.dromara.system.mapper.SysDeptMapper;
import org.dromara.system.mapper.SysPostMapper;
import org.dromara.system.mapper.SysRoleMapper;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.mapper.SysUserPostMapper;
import org.dromara.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 部署 owner 与账号 1 一样受保护：不能被停用 / 删除 / 管理员重置密码（2026-12-15 终审 glm54 P1-2）。
 *
 * <p>ModuleSchemaGuard 启动时要求 Solo / Shared 的 owner 必须存在且启用；如果用户管理页把 owner
 * 停用或删了，配置权全部锁死、下一次重启直接起不来。原 checkUserAllowed 只认账号 1。</p>
 *
 * @author smartdock
 */
@Tag("local")
class SysUserOwnerProtectionTest {

    private static final long OWNER = 7L;
    private static final long MEMBER = 9L;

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

    @Test
    void 部署owner_不允许被停用删除或重置() {
        when(deploymentService.isDeploymentOwner(OWNER)).thenReturn(true);

        ServiceException ex = assertThrows(ServiceException.class, () -> service.checkUserAllowed(OWNER));
        assertTrue(ex.getMessage().contains("owner"), ex.getMessage());
    }

    @Test
    void 账号1仍受保护_普通成员可以通过() {
        when(deploymentService.isDeploymentOwner(MEMBER)).thenReturn(false);

        assertThrows(ServiceException.class, () -> service.checkUserAllowed(1L));
        assertDoesNotThrow(() -> service.checkUserAllowed(MEMBER));
    }
}

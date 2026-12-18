package org.dromara.system.service.impl;

import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.deployment.service.OwnerSessionKicker;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.domain.vo.SysRoleVo;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.mapper.SysDeptMapper;
import org.dromara.system.mapper.SysPostMapper;
import org.dromara.system.mapper.SysRoleMapper;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.mapper.SysUserPostMapper;
import org.dromara.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.context.ApplicationEventPublisher;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 最后管理员护栏（Q20-1）批量删除 / 并发删除修复守卫。
 *
 * <p>缺陷：批量删除循环逐个 {@code assertNotLastAdmin}，同租户两个管理员 A/B 彼此算作对方的
 * 「其他管理员」而双双通过，整批删完就没有管理员了；同时删除路径没有拿形态锁，并发删除
 * 同样能绕过。本测试用可回答的 Mapper 替身模拟真实数据面：旧实现（逐个 countActiveAdmins）
 * 会放行并落删除，因而红；修复后整批排除计算剩余管理员（countActiveAdminsInTenant 与批内
 * 管理员目标相减）并先拿形态锁，才拒绝且不执行任何删除。</p>
 *
 * @author smartdock
 */
@Tag("local")
class SysUserLastAdminGuardTest {

    private final Map<Long, SysUserVo> users = new HashMap<>();
    private final Map<String, Set<Long>> tenantActiveAdmins = new HashMap<>();
    private final List<Long> deletedUserIds = new ArrayList<>();

    private final SysUserMapper baseMapper = mock(SysUserMapper.class, this::answerBaseMapper);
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
    void 批量删除同租户两个最后管理员_整批排除后拒绝且不落删除() {
        seedUser(10L, "t1", "0", true);
        seedUser(11L, "t1", "0", true);
        tenantActiveAdmins.put("t1", Set.of(10L, 11L));

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.deleteUserByIds(new Long[]{10L, 11L}));

        assertThat(ex.getMessage()).contains("最后一个管理员");
        assertThat(ex.getCode()).isEqualTo(400);
        assertThat(deletedUserIds).isEmpty();
        verifyNoInteractions(userRoleMapper, userPostMapper);
        verify(deploymentService).lockMode();
        InOrder order = inOrder(deploymentService, baseMapper);
        order.verify(deploymentService).lockMode();
        order.verify(baseMapper).selectVoById(any());
    }

    @Test
    void 批量删除清空某租户管理员_即使其他租户仍有管理员也拒绝() {
        seedUser(10L, "t1", "0", true);
        seedUser(11L, "t1", "0", true);
        seedUser(30L, "t2", "0", true);
        tenantActiveAdmins.put("t1", Set.of(10L, 11L));
        tenantActiveAdmins.put("t2", Set.of(30L, 31L));

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.deleteUserByIds(new Long[]{10L, 11L, 30L}));

        assertThat(ex.getMessage()).contains("最后一个管理员");
        assertThat(deletedUserIds).isEmpty();
        verifyNoInteractions(userRoleMapper, userPostMapper);
    }

    @Test
    void 批量删除含非管理员和其他租户成员_各自租户仍有管理员时不误伤() {
        seedUser(10L, "t1", "0", true);
        seedUser(12L, "t1", "0", false);
        seedUser(30L, "t2", "0", true);
        tenantActiveAdmins.put("t1", Set.of(10L, 20L));
        tenantActiveAdmins.put("t2", Set.of(30L, 31L));

        int deleted = service.deleteUserByIds(new Long[]{10L, 12L, 30L});

        assertThat(deleted).isEqualTo(3);
        assertThat(deletedUserIds).containsExactlyInAnyOrder(10L, 12L, 30L);
        verify(deploymentService).lockMode();
    }

    @Test
    void 单删最后管理员_仍拒绝且先拿形态锁() {
        seedUser(10L, "t1", "0", true);
        tenantActiveAdmins.put("t1", Set.of(10L));

        ServiceException ex = assertThrows(ServiceException.class, () -> service.deleteUserById(10L));

        assertThat(ex.getMessage()).contains("最后一个管理员");
        assertThat(deletedUserIds).isEmpty();
        verifyNoInteractions(userRoleMapper, userPostMapper);
        InOrder order = inOrder(deploymentService, baseMapper);
        order.verify(deploymentService).lockMode();
        order.verify(baseMapper).selectVoById(10L);
    }

    private void seedUser(long userId, String tenantId, String status, boolean admin) {
        SysUserVo vo = new SysUserVo();
        vo.setUserId(userId);
        vo.setTenantId(tenantId);
        vo.setStatus(status);
        vo.setUserType("sys_user");
        users.put(userId, vo);
        when(roleMapper.selectRolesByUserId(userId))
            .thenReturn(admin ? List.of(adminRole()) : List.of());
    }

    private static SysRoleVo adminRole() {
        SysRoleVo role = new SysRoleVo();
        role.setRoleKey("admin");
        return role;
    }

    private Object answerBaseMapper(InvocationOnMock invocation) {
        String name = invocation.getMethod().getName();
        Object[] args = invocation.getArguments();
        switch (name) {
            case "selectVoById":
                return users.get(((Number) args[0]).longValue());
            case "countUserById":
                return 1L;
            case "countActiveAdmins": {
                Long exclude = ((Number) args[1]).longValue();
                return activeAdmins((String) args[0], exclude);
            }
            case "countActiveAdminsInTenant":
                return activeAdmins((String) args[0], null);
            case "deleteById":
                return 1;
            case "deleteByIds": {
                if (args[0] instanceof Collection<?> ids) {
                    ids.stream().map(id -> ((Number) id).longValue()).forEach(deletedUserIds::add);
                    return ids.size();
                }
                return 0;
            }
            default:
                Class<?> type = invocation.getMethod().getReturnType();
                if (type == boolean.class) {
                    return false;
                }
                if (type == int.class) {
                    return 0;
                }
                if (type == long.class) {
                    return 0L;
                }
                return null;
        }
    }

    private long activeAdmins(String tenantId, Long excludeUserId) {
        return tenantActiveAdmins.getOrDefault(tenantId, Set.of()).stream()
            .filter(id -> !id.equals(1L))
            .filter(id -> excludeUserId == null || !id.equals(excludeUserId))
            .count();
    }
}

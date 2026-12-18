package com.smartdock.shared.deployment.service;

import com.smartdock.shared.deployment.domain.DeploymentModes;
import com.smartdock.shared.deployment.domain.SysDeployment;
import com.smartdock.shared.deployment.domain.bo.TransferOwnerBo;
import com.smartdock.shared.deployment.domain.vo.TransferOwnerVo;
import com.smartdock.shared.deployment.mapper.SysDeploymentMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.domain.SysUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 负责人转交（Q5-1）：锁顺序与版本 CAS、拒绝矩阵（含跨租户不泄露存在性）、新旧 owner 角色同步、
 * 账号 1 系统超管边界、旧/新负责人 both 会话踢下线。
 *
 * @author smartdock
 */
@Tag("local")
class OwnerTransferServiceTest {

    private static final long OWNER = 7L;
    private static final long TARGET = 9L;
    private static final long SUPER_ADMIN = 1L;
    private static final String TENANT = "000000";
    private static final long PLATFORM_ADMIN_ROLE_ID = 8L;
    private static final long MEMBER_ROLE_ID = 5L;

    private final SysDeploymentMapper mapper = mock(SysDeploymentMapper.class);
    private final OwnerSessionKicker kicker = mock(OwnerSessionKicker.class);
    private final DeploymentService deploymentService = mock(DeploymentService.class);
    private final OwnerTransferService service = new OwnerTransferService(deploymentService, mapper, kicker);

    private static SysDeployment row(String mode, Long owner, long version) {
        SysDeployment row = new SysDeployment();
        row.setId(1L);
        row.setMode(mode);
        row.setOwnerUserId(owner);
        row.setVersion(version);
        return row;
    }

    private static SysUser user(long id, String tenantId, String userName) {
        SysUser u = new SysUser();
        u.setUserId(id);
        u.setTenantId(tenantId);
        u.setUserName(userName);
        u.setUserType("sys_user");
        u.setStatus("0");
        u.setDelFlag("0");
        return u;
    }

    private static TransferOwnerBo bo(Long targetId, String confirmUserName, Long expectedVersion) {
        TransferOwnerBo bo = new TransferOwnerBo();
        bo.setTargetUserId(targetId);
        bo.setConfirmUserName(confirmUserName);
        bo.setExpectedVersion(expectedVersion);
        return bo;
    }

    private void stubHappyUsers() {
        when(mapper.selectUserForTransfer(TARGET)).thenReturn(user(TARGET, TENANT, "alice"));
        when(mapper.selectUserForTransfer(OWNER)).thenReturn(user(OWNER, TENANT, "boss"));
        when(mapper.selectRoleIdByKeyAndTenant(TENANT, DeploymentModes.PLATFORM_ADMIN_ROLE))
            .thenReturn(PLATFORM_ADMIN_ROLE_ID);
        when(mapper.selectRoleIdByKeyAndTenant(TENANT, DeploymentModes.MEMBER_ROLE))
            .thenReturn(MEMBER_ROLE_ID);
    }

    @Test
    void 单人及小团队形态转交成功_旧owner过不了ownerOnly门_新owner能过_双会话踢下线() {
        for (String mode : List.of(DeploymentModes.SOLO, DeploymentModes.SHARED)) {
            SysDeploymentMapper modeMapper = mock(SysDeploymentMapper.class);
            SysDeployment current = row(mode, OWNER, 3L);
            when(modeMapper.lockMode()).thenReturn(1L);
            when(modeMapper.selectRowForUpdate()).thenAnswer(inv -> current);
            when(modeMapper.selectRow()).thenAnswer(inv -> current);
            when(modeMapper.selectUserForTransfer(TARGET)).thenReturn(user(TARGET, TENANT, "alice"));
            when(modeMapper.selectUserForTransfer(OWNER)).thenReturn(user(OWNER, TENANT, "boss"));
            when(modeMapper.selectRoleIdByKeyAndTenant(TENANT, DeploymentModes.PLATFORM_ADMIN_ROLE))
                .thenReturn(PLATFORM_ADMIN_ROLE_ID);
            when(modeMapper.selectRoleIdByKeyAndTenant(TENANT, DeploymentModes.MEMBER_ROLE))
                .thenReturn(MEMBER_ROLE_ID);
            when(modeMapper.transferOwner(TARGET, 3L, OWNER)).thenAnswer(inv -> {
                current.setOwnerUserId(TARGET);
                current.setVersion(4L);
                return 1;
            });
            DeploymentService realDeploymentService = new DeploymentService(modeMapper);
            OwnerSessionKicker modeKicker = mock(OwnerSessionKicker.class);
            OwnerTransferService modeService = new OwnerTransferService(realDeploymentService, modeMapper, modeKicker);

            TransferOwnerVo vo = modeService.transferOwner(bo(TARGET, "alice", 3L), OWNER, TENANT);

            assertEquals(OWNER, vo.getOldOwnerUserId());
            assertEquals(TARGET, vo.getNewOwnerUserId());
            assertEquals("boss", vo.getOldOwnerUserName());
            assertEquals("alice", vo.getNewOwnerUserName());
            assertEquals(mode, vo.getMode());
            assertEquals(4L, vo.getVersion());

            assertFalse(realDeploymentService.passesOwnerOnlyGate(OWNER), mode + " 下旧 owner 必须过不了 OwnerOnly 门");
            assertTrue(realDeploymentService.passesOwnerOnlyGate(TARGET), mode + " 下新 owner 必须能过 OwnerOnly 门");

            verify(modeMapper).deletePlatformAdminBindings(OWNER);
            verify(modeMapper).grantRoleIfAbsent(OWNER, MEMBER_ROLE_ID);
            verify(modeMapper).grantRoleIfAbsent(TARGET, PLATFORM_ADMIN_ROLE_ID);

            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<String>> kickIds = ArgumentCaptor.forClass(List.class);
            verify(modeKicker).scheduleKickout(kickIds.capture());
            assertEquals(List.of("sys_user:7", "sys_user:9"), kickIds.getValue(),
                mode + " 转交后旧/新负责人会话都要被踢下线");

            InOrder order = inOrder(modeMapper);
            order.verify(modeMapper).lockMode();
            order.verify(modeMapper).selectRowForUpdate();
            order.verify(modeMapper).transferOwner(TARGET, 3L, OWNER);
        }
    }

    @Test
    void 组织形态转交成功_旧owner移除平台管理员角色_新owner获平台管理员角色() {
        SysDeployment current = row(DeploymentModes.ORG, OWNER, 5L);
        when(mapper.selectRowForUpdate()).thenReturn(current);
        stubHappyUsers();
        when(mapper.transferOwner(TARGET, 5L, OWNER)).thenReturn(1);

        Set<Long> platformAdmins = new HashSet<>(Set.of(OWNER));
        Set<Long> members = new HashSet<>();
        when(mapper.deletePlatformAdminBindings(OWNER)).thenAnswer(inv -> platformAdmins.remove(OWNER) ? 1 : 0);
        when(mapper.grantRoleIfAbsent(anyLong(), anyLong())).thenAnswer(inv -> {
            long uid = inv.getArgument(0);
            long roleId = inv.getArgument(1);
            if (roleId == PLATFORM_ADMIN_ROLE_ID) {
                return platformAdmins.add(uid) ? 1 : 0;
            }
            if (roleId == MEMBER_ROLE_ID) {
                return members.add(uid) ? 1 : 0;
            }
            return 0;
        });

        TransferOwnerVo vo = service.transferOwner(bo(TARGET, "alice", 5L), OWNER, TENANT);

        assertEquals(DeploymentModes.ORG, vo.getMode());
        assertEquals(6L, vo.getVersion());
        assertFalse(platformAdmins.contains(OWNER), "旧 owner 不能保留 platform_admin 角色");
        assertTrue(platformAdmins.contains(TARGET), "新 owner 必须挂上 platform_admin 角色");
        assertTrue(members.contains(OWNER), "旧 owner 补 member 防止无角色账号");
        verify(mapper).deletePlatformAdminBindings(OWNER);
        verify(mapper).grantRoleIfAbsent(OWNER, MEMBER_ROLE_ID);
        verify(mapper).grantRoleIfAbsent(TARGET, PLATFORM_ADMIN_ROLE_ID);
        verify(kicker).scheduleKickout(List.of("sys_user:7", "sys_user:9"));
    }

    @Test
    void 角色已有绑定返回0时转交仍成功_幂等() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, OWNER, 5L));
        stubHappyUsers();
        when(mapper.transferOwner(TARGET, 5L, OWNER)).thenReturn(1);
        when(mapper.grantRoleIfAbsent(anyLong(), anyLong())).thenReturn(0);
        TransferOwnerVo vo = service.transferOwner(bo(TARGET, "alice", null), OWNER, TENANT);
        assertEquals(TARGET, vo.getNewOwnerUserId());
        verify(mapper).grantRoleIfAbsent(TARGET, PLATFORM_ADMIN_ROLE_ID);
        verify(kicker).scheduleKickout(List.of("sys_user:7", "sys_user:9"));
    }

    @Test
    void 组织形态_平台管理员角色持有人可以转交() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, OWNER, 5L));
        SysUser newOwner = user(11L, TENANT, "carol");
        when(mapper.selectUserForTransfer(11L)).thenReturn(newOwner);
        when(mapper.selectUserForTransfer(OWNER)).thenReturn(user(OWNER, TENANT, "boss"));
        when(mapper.selectRoleKeys(9L)).thenReturn(List.of(DeploymentModes.PLATFORM_ADMIN_ROLE));
        when(mapper.selectRoleIdByKeyAndTenant(TENANT, DeploymentModes.PLATFORM_ADMIN_ROLE))
            .thenReturn(PLATFORM_ADMIN_ROLE_ID);
        when(mapper.selectRoleIdByKeyAndTenant(TENANT, DeploymentModes.MEMBER_ROLE))
            .thenReturn(MEMBER_ROLE_ID);
        when(mapper.transferOwner(11L, 5L, 9L)).thenReturn(1);

        TransferOwnerVo vo = service.transferOwner(bo(11L, "carol", 5L), 9L, TENANT);

        assertEquals(11L, vo.getNewOwnerUserId());
        verify(kicker).scheduleKickout(List.of("sys_user:7", "sys_user:11"));
    }

    // ---------- 拒绝矩阵 ----------

    @Test
    void 拒绝_停用账号() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, OWNER, 3L));
        when(mapper.selectUserForTransfer(TARGET)).thenReturn(user(TARGET, TENANT, "alice"));
        SysUser disabled = user(TARGET, TENANT, "alice");
        disabled.setStatus("1");
        when(mapper.selectUserForTransfer(TARGET)).thenReturn(disabled);
        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.transferOwner(bo(TARGET, "alice", 3L), OWNER, TENANT));
        assertTrue(ex.getMessage().contains("停用"), ex.getMessage());
        verifyNoWriteOrKick();
    }

    @Test
    void 拒绝_已删除账号与跨租户账号与不存在账号同句_不泄露存在性() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, OWNER, 3L));

        when(mapper.selectUserForTransfer(TARGET)).thenReturn(null);
        String missing = assertThrows(ServiceException.class,
            () -> service.transferOwner(bo(TARGET, "alice", 3L), OWNER, TENANT)).getMessage();

        SysUser deleted = user(TARGET, TENANT, "alice");
        deleted.setDelFlag("2");
        when(mapper.selectUserForTransfer(TARGET)).thenReturn(deleted);
        String deletedMsg = assertThrows(ServiceException.class,
            () -> service.transferOwner(bo(TARGET, "alice", 3L), OWNER, TENANT)).getMessage();

        SysUser otherTenant = user(TARGET, "t-other", "alice");
        when(mapper.selectUserForTransfer(TARGET)).thenReturn(otherTenant);
        String crossMsg = assertThrows(ServiceException.class,
            () -> service.transferOwner(bo(TARGET, "alice", 3L), OWNER, TENANT)).getMessage();

        assertEquals(missing, deletedMsg);
        assertEquals(missing, crossMsg);
        assertTrue(missing.contains("不存在或不属于当前单位"), missing);
        verifyNoWriteOrKick();
    }

    @Test
    void 拒绝_转给自己或当前负责人() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, OWNER, 3L));
        ServiceException self = assertThrows(ServiceException.class,
            () -> service.transferOwner(bo(OWNER, "boss", 3L), OWNER, TENANT));
        assertTrue(self.getMessage().contains("自己"), self.getMessage());

        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, OWNER, 3L));
        ServiceException already = assertThrows(ServiceException.class,
            () -> service.transferOwner(bo(OWNER, "boss", 3L), SUPER_ADMIN, TENANT));
        assertTrue(already.getMessage().contains("已经是当前负责人"), already.getMessage());
        verifyNoWriteOrKick();
    }

    @Test
    void 拒绝_确认账号不匹配() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, OWNER, 3L));
        when(mapper.selectUserForTransfer(TARGET)).thenReturn(user(TARGET, TENANT, "alice"));
        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.transferOwner(bo(TARGET, "wrong", 3L), OWNER, TENANT));
        assertTrue(ex.getMessage().contains("不一致"), ex.getMessage());
        verifyNoWriteOrKick();
    }

    @Test
    void 拒绝_期望版本过期() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, OWNER, 3L));
        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.transferOwner(bo(TARGET, "alice", 2L), OWNER, TENANT));
        assertTrue(ex.getMessage().contains("刷新"), ex.getMessage());
        verify(mapper, never()).selectUserForTransfer(anyLong());
        verifyNoWriteOrKick();
    }

    @Test
    void 拒绝_CAS更新0行_不角色同步不踢会话() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, OWNER, 3L));
        stubHappyUsers();
        when(mapper.transferOwner(TARGET, 3L, OWNER)).thenReturn(0);
        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.transferOwner(bo(TARGET, "alice", 3L), OWNER, TENANT));
        assertTrue(ex.getMessage().contains("刷新"), ex.getMessage());
        verify(mapper, never()).deletePlatformAdminBindings(anyLong());
        verify(mapper, never()).grantRoleIfAbsent(anyLong(), anyLong());
        verify(kicker, never()).scheduleKickout(any());
    }

    @Test
    void 拒绝_无权限操作人() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, OWNER, 3L));
        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.transferOwner(bo(TARGET, "alice", 3L), TARGET, TENANT));
        assertTrue(ex.getMessage().contains("只有当前负责人"), ex.getMessage());
        verify(mapper, never()).transferOwner(anyLong(), anyLong(), anyLong());
        verifyNoWriteOrKick();
    }

    @Test
    void 拒绝_缺少平台管理员角色配置时事务抛异常() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, OWNER, 3L));
        stubHappyUsers();
        when(mapper.selectRoleIdByKeyAndTenant(TENANT, DeploymentModes.PLATFORM_ADMIN_ROLE)).thenReturn(null);
        when(mapper.transferOwner(TARGET, 3L, OWNER)).thenReturn(1);
        assertThrows(ServiceException.class,
            () -> service.transferOwner(bo(TARGET, "alice", 3L), OWNER, TENANT));
    }

    // ---------- 账号 1 边界 ----------

    @Test
    void 账号1作为新owner_跳过角色授予_旧owner照常降权_双端踢下线() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, OWNER, 3L));
        when(mapper.selectUserForTransfer(SUPER_ADMIN)).thenReturn(user(SUPER_ADMIN, TENANT, "root"));
        when(mapper.selectUserForTransfer(OWNER)).thenReturn(user(OWNER, TENANT, "boss"));
        when(mapper.selectRoleIdByKeyAndTenant(TENANT, DeploymentModes.MEMBER_ROLE))
            .thenReturn(MEMBER_ROLE_ID);
        when(mapper.transferOwner(SUPER_ADMIN, 3L, OWNER)).thenReturn(1);

        TransferOwnerVo vo = service.transferOwner(bo(SUPER_ADMIN, "root", 3L), OWNER, TENANT);

        assertEquals(SUPER_ADMIN, vo.getNewOwnerUserId());
        assertEquals("root", vo.getNewOwnerUserName());
        verify(mapper).deletePlatformAdminBindings(OWNER);
        verify(mapper).grantRoleIfAbsent(OWNER, MEMBER_ROLE_ID);
        verify(mapper, never()).grantRoleIfAbsent(SUPER_ADMIN, PLATFORM_ADMIN_ROLE_ID);
        verify(kicker).scheduleKickout(List.of("sys_user:7", "sys_user:1"));
    }

    @Test
    void 账号1作为旧owner_不被降权_不补成员角色_新owner照常获平台角色() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, SUPER_ADMIN, 3L));
        stubHappyUsers();
        when(mapper.selectUserForTransfer(SUPER_ADMIN)).thenReturn(user(SUPER_ADMIN, TENANT, "root"));
        when(mapper.transferOwner(TARGET, 3L, SUPER_ADMIN)).thenReturn(1);

        TransferOwnerVo vo = service.transferOwner(bo(TARGET, "alice", 3L), SUPER_ADMIN, TENANT);

        assertEquals(SUPER_ADMIN, vo.getOldOwnerUserId());
        assertEquals("root", vo.getOldOwnerUserName());
        verify(mapper, never()).deletePlatformAdminBindings(anyLong());
        verify(mapper, never()).grantRoleIfAbsent(SUPER_ADMIN, MEMBER_ROLE_ID);
        verify(mapper).grantRoleIfAbsent(TARGET, PLATFORM_ADMIN_ROLE_ID);
        verify(kicker).scheduleKickout(List.of("sys_user:1", "sys_user:9"));
    }

    @Test
    void 组织形态旧owner无部署owner时_新owner照常获角色并只踢新owner() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, null, 3L));
        when(mapper.selectUserForTransfer(TARGET)).thenReturn(user(TARGET, TENANT, "alice"));
        when(mapper.selectRoleIdByKeyAndTenant(TENANT, DeploymentModes.PLATFORM_ADMIN_ROLE))
            .thenReturn(PLATFORM_ADMIN_ROLE_ID);
        when(mapper.transferOwner(TARGET, 3L, SUPER_ADMIN)).thenReturn(1);

        TransferOwnerVo vo = service.transferOwner(bo(TARGET, "alice", 3L), SUPER_ADMIN, TENANT);

        assertNull(vo.getOldOwnerUserId());
        verify(mapper, never()).deletePlatformAdminBindings(anyLong());
        verify(mapper).grantRoleIfAbsent(TARGET, PLATFORM_ADMIN_ROLE_ID);
        verify(kicker).scheduleKickout(List.of("sys_user:9"));
    }

    @Test
    void 入参防御_空操作人空目标空租户空确认账号直接拒绝() {
        assertThrows(ServiceException.class, () -> service.transferOwner(bo(TARGET, "alice", 3L), null, TENANT));
        assertThrows(ServiceException.class, () -> service.transferOwner(bo(null, "alice", 3L), OWNER, TENANT));
        assertThrows(ServiceException.class, () -> service.transferOwner(bo(TARGET, "alice", 3L), OWNER, " "));
        assertThrows(ServiceException.class, () -> service.transferOwner(bo(TARGET, " ", 3L), OWNER, TENANT));
        assertThrows(ServiceException.class, () -> service.transferOwner(null, OWNER, TENANT));
        verify(deploymentService, never()).lockMode();
    }

    private void verifyNoWriteOrKick() {
        verify(mapper, never()).transferOwner(anyLong(), anyLong(), anyLong());
        verify(mapper, never()).deletePlatformAdminBindings(anyLong());
        verify(mapper, never()).grantRoleIfAbsent(anyLong(), anyLong());
        verify(kicker, never()).scheduleKickout(any());
    }
}

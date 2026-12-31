package com.smartdock.shared.deployment.service;

import com.smartdock.shared.deployment.domain.DeploymentModes;
import com.smartdock.shared.deployment.domain.SysDeployment;
import com.smartdock.shared.deployment.domain.bo.DeploymentModeBo;
import com.smartdock.shared.deployment.domain.vo.DeploymentCheckVo;
import com.smartdock.shared.deployment.domain.vo.DeploymentDowngradeVo;
import com.smartdock.shared.deployment.domain.vo.DeploymentVo;
import com.smartdock.shared.deployment.mapper.SysDeploymentMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 部署形态与「谁能改平台配置」：Solo / Shared 只看 owner；Org 看平台超管（账号 1）或 platform_admin 角色。
 * 租户管理员在哪种形态下都被挡住。
 *
 * <p>升级随时可做；回退只能回上一级，且降级检查全满足。形态没变也能提交，那一下只记「owner 已确认」。</p>
 *
 * <p>超管判定是纯函数（账号 ID = 1），这里不需要替身。</p>
 *
 * <p>变异验证（2026-12-14）：把 canManageModules 里 Org 分支的 isSuperAdmin 去掉 → 「平台超管能改」变红；
 * 把 isOwnerOnly 的判断改成恒 false → 「单人形态下只有 owner」变红。</p>
 *
 * @author smartdock
 */
@Tag("local")
class DeploymentServiceTest {

    private static final long SUPER_ADMIN = 1L;

    private final SysDeploymentMapper mapper = mock(SysDeploymentMapper.class);
    private final DeploymentService service = new DeploymentService(mapper);

    @BeforeEach
    void stubActiveOwner() {
        when(mapper.countActiveUser(anyLong())).thenReturn(1L);
    }

    private static SysDeployment row(String mode, Long owner, long version) {
        return row(mode, owner, version, new Date());
    }

    private static SysDeployment row(String mode, Long owner, long version, Date confirmedAt) {
        SysDeployment row = new SysDeployment();
        row.setId(1L);
        row.setMode(mode);
        row.setOwnerUserId(owner);
        row.setVersion(version);
        row.setConfirmedAt(confirmedAt);
        return row;
    }

    private static DeploymentModeBo modeBo(String mode, Long expectedVersion) {
        DeploymentModeBo bo = new DeploymentModeBo();
        bo.setMode(mode);
        bo.setExpectedVersion(expectedVersion);
        return bo;
    }

    private static List<String> keys(DeploymentDowngradeVo downgrade) {
        return downgrade.getChecks().stream().map(DeploymentCheckVo::getKey).toList();
    }

    /** 改形态的三种写库语句都不许出现 */
    private void verifyNothingWritten() {
        verify(mapper, never()).updateMode(any(), any(), any(), any());
        verify(mapper, never()).switchMode(any(), any(), any(), any());
        verify(mapper, never()).confirmMode(any(), any());
    }

    @Test
    void 单人形态_只有owner能改平台配置() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SOLO, 7L, 0L));

        assertTrue(service.canManageModules(7L));
        assertFalse(service.canManageModules(SUPER_ADMIN), "单人形态下连超管账号都不是 owner 就不能改");
        assertFalse(service.canManageModules(null));
        assertTrue(service.isOwner(7L));
        assertFalse(service.isOwner(SUPER_ADMIN));
        assertTrue(service.isOwnerOnlyMode());
        verify(mapper, never()).selectRoleKeys(any());
    }

    @Test
    void 小团队形态_同样只看owner_带平台管理员角色也不行() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SHARED, 7L, 0L));
        when(mapper.selectRoleKeys(9L)).thenReturn(List.of(DeploymentModes.PLATFORM_ADMIN_ROLE));

        assertTrue(service.canManageModules(7L));
        assertFalse(service.canManageModules(9L));
    }

    @Test
    void 组织形态_平台超管或平台管理员能改_租户管理员不行() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 0L));
        when(mapper.selectRoleKeys(9L)).thenReturn(List.of("tenant_admin", DeploymentModes.PLATFORM_ADMIN_ROLE));
        when(mapper.selectRoleKeys(5L)).thenReturn(List.of("tenant_admin", "member"));

        assertTrue(service.canManageModules(SUPER_ADMIN), "平台超管");
        assertTrue(service.canManageModules(9L), "带 platform_admin 角色");
        assertFalse(service.canManageModules(5L), "租户管理员被挡住");

        ServiceException ex = assertThrows(ServiceException.class, () -> service.assertCanManageModules(5L));
        assertTrue(ex.getMessage().contains("只有平台负责人或平台管理员"), ex.getMessage());
        assertFalse(ex.getMessage().contains("owner"), ex.getMessage());
    }

    @Test
    void 组织形态_部署owner仍按平台管理员放行() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, 7L, 0L));
        when(mapper.selectRoleKeys(7L)).thenReturn(List.of("member"));

        assertTrue(service.canManageModules(7L), "Org 形态下部署 owner 仍是平台管理员，不能因为没挂 platform_admin 角色被挡");
    }

    @Test
    void 组织形态_平台管理员角色与超管同判据_单人形态不认() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 0L));
        when(mapper.selectRoleKeys(9L)).thenReturn(List.of(DeploymentModes.PLATFORM_ADMIN_ROLE));
        assertTrue(service.hasPlatformAdminRole(9L), "Org 带 platform_admin 角色");

        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SHARED, 7L, 0L));
        assertFalse(service.hasPlatformAdminRole(9L), "Solo / Shared 只认 owner，不认 platform_admin 角色");
    }

    @Test
    void 平台管理员统一判据_与权限服务同口径() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, 7L, 0L));
        when(mapper.selectRoleKeys(9L)).thenReturn(List.of(DeploymentModes.PLATFORM_ADMIN_ROLE));
        when(mapper.selectRoleKeys(5L)).thenReturn(List.of("tenant_admin", "member"));

        assertTrue(service.isPlatformAdmin(SUPER_ADMIN), "账号 1");
        assertTrue(service.isPlatformAdmin(7L), "Org 部署 owner");
        assertTrue(service.isPlatformAdmin(9L), "Org platform_admin 角色");
        assertFalse(service.isPlatformAdmin(5L), "租户管理员不是平台管理员");
        assertFalse(service.isPlatformAdmin(null));

        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SHARED, 7L, 0L));
        assertTrue(service.isPlatformAdmin(7L), "Shared 下 owner 仍是平台管理员");
        assertTrue(service.isPlatformAdmin(SUPER_ADMIN), "账号 1 在任何形态都是平台管理员");
        assertFalse(service.isPlatformAdmin(9L), "Shared 不认 platform_admin 角色");
    }

    @Test
    void 当前形态_无权改形态的人不下发全平台计数与降级明细() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, 7L, 3L));
        when(mapper.selectRoleKeys(5L)).thenReturn(List.of("member"));
        when(mapper.countTenants()).thenReturn(2L);
        when(mapper.countActiveUsers()).thenReturn(6L);

        DeploymentVo vo = service.current(5L);
        assertFalse(vo.getCanChange());
        assertEquals(Long.valueOf(0L), vo.getTenantCount());
        assertEquals(Long.valueOf(0L), vo.getUserCount());
        assertNull(vo.getSuggestedMode());
        assertTrue(vo.getDowngrade().getChecks().isEmpty());
        assertFalse(vo.getDowngrade().isAllowed());
    }

    @Test
    void 组织形态_既不是超管也没有平台管理员角色的账号不能改() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 0L));
        when(mapper.selectRoleKeys(5L)).thenReturn(List.of("member"));

        assertFalse(service.canManageModules(5L));
        assertFalse(service.canManageModules(null));
    }

    @Test
    void 表空_按最保守处理_不隐藏管理页也不放开写() {
        when(mapper.selectRow()).thenReturn(null);

        assertEquals(DeploymentModes.ORG, service.row().getMode());
        assertNull(service.row().getOwnerUserId());
        assertFalse(service.isOwnerOnlyMode());
        assertFalse(service.isOwner(SUPER_ADMIN));
        DeploymentVo vo = service.current(5L);
        assertEquals(DeploymentModes.ORG, vo.getMode());
        assertEquals("组织部署", vo.getModeLabel());
        assertEquals(Boolean.FALSE, vo.getOwner());
        assertEquals(Boolean.FALSE, vo.getCanChange());
        assertEquals(Long.valueOf(0L), vo.getVersion());
    }

    @Test
    void 当前形态_带上计数与能不能改() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SHARED, 7L, 3L));
        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.countActiveUsers()).thenReturn(6L);

        DeploymentVo mine = service.current(7L);
        assertEquals("团队部署", mine.getModeLabel());
        assertEquals(Boolean.TRUE, mine.getOwner());
        assertEquals(Boolean.TRUE, mine.getCanChange());
        assertEquals(Long.valueOf(3L), mine.getVersion());
        assertEquals(Long.valueOf(1L), mine.getTenantCount());
        assertEquals(Long.valueOf(6L), mine.getUserCount());

        DeploymentVo admin = service.current(SUPER_ADMIN);
        assertEquals(Boolean.FALSE, admin.getOwner());
        assertEquals(Boolean.TRUE, admin.getCanChange(), "平台超管能改形态");
    }

    @Test
    void 没确认过_标记待确认_建议形态按租户数和人数算() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, 7L, 0L, null));
        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.countActiveUsers()).thenReturn(6L);

        DeploymentVo vo = service.current(7L);
        assertTrue(vo.isSetupPending(), "confirmed_at 为空就要弹一次形态向导");
        assertEquals(DeploymentModes.SHARED, vo.getSuggestedMode(), "一个租户多个人 = 小团队");

        when(mapper.countTenants()).thenReturn(2L);
        assertEquals(DeploymentModes.ORG, service.current(7L).getSuggestedMode(), "多个租户 = 组织");

        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.countActiveUsers()).thenReturn(1L);
        assertEquals(DeploymentModes.SOLO, service.current(7L).getSuggestedMode(), "一个租户一个人 = 单人");
    }

    @Test
    void 确认过_不再提示待确认() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SHARED, 7L, 1L, new Date()));

        assertFalse(service.current(7L).isSetupPending());
    }

    @Test
    void 改形态_不是owner也不是超管_拒绝且不写() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 2L));

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.changeMode(modeBo(DeploymentModes.SHARED, 2L), 5L));

        assertTrue(ex.getMessage().contains("只有平台负责人或平台超管"), ex.getMessage());
        assertFalse(ex.getMessage().contains("owner"), ex.getMessage());
        verifyNothingWritten();
    }

    @Test
    void 改形态_版本对不上_说明被别人改过() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 4L));

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.changeMode(modeBo(DeploymentModes.SHARED, 3L), SUPER_ADMIN));

        assertTrue(ex.getMessage().contains("刚被别人改过"), ex.getMessage());
        verifyNothingWritten();
    }

    @Test
    void 形态没变_但页面读到的是旧版本_同样拒绝() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 4L, null));

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.changeMode(modeBo(DeploymentModes.ORG, 3L), SUPER_ADMIN));

        assertTrue(ex.getMessage().contains("刚被别人改过"), ex.getMessage());
        verifyNothingWritten();
    }

    @Test
    void 改形态_先拿形态锁再锁行_不然数出来的数会被同时加的人穿过() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, 7L, 0L));
        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.countActiveUsers()).thenReturn(1L);
        when(mapper.switchMode(any(), any(), any(), any())).thenReturn(1);

        service.changeMode(modeBo(DeploymentModes.SOLO, 0L), 7L);

        InOrder order = inOrder(mapper);
        order.verify(mapper).lockMode();
        order.verify(mapper).selectRowForUpdate();
        order.verify(mapper).countActiveUsers();
    }

    @Test
    void lockMode方法_原样交给数据层() {
        service.lockMode();

        verify(mapper).lockMode();
    }

    @Test
    void 降级到小团队_还有别的租户就不行() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 0L));
        when(mapper.countTenants()).thenReturn(2L);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.changeMode(modeBo(DeploymentModes.SHARED, 0L), SUPER_ADMIN));

        assertTrue(ex.getMessage().contains("2 个租户"), ex.getMessage());
        verifyNothingWritten();
    }

    @Test
    void 降级到单人_还有别的成员就不行() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, SUPER_ADMIN, 0L));
        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.countActiveUsers()).thenReturn(4L);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.changeMode(modeBo(DeploymentModes.SOLO, 0L), SUPER_ADMIN));

        assertTrue(ex.getMessage().contains("4 个启用账号"), ex.getMessage());
        verifyNothingWritten();
    }

    @Test
    void 降级到小团队_还有账号挂着member之外的角色_不行并且点名角色() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 0L));
        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.countActiveUsers()).thenReturn(5L);
        when(mapper.selectRolesBeyondOwner(SUPER_ADMIN)).thenReturn(List.of("租户管理员", "文件审核员"));

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.changeMode(modeBo(DeploymentModes.SHARED, 0L), SUPER_ADMIN));

        assertTrue(ex.getMessage().contains("租户管理员"), ex.getMessage());
        assertTrue(ex.getMessage().contains("文件审核员"), ex.getMessage());
        assertTrue(ex.getMessage().contains("改回「团队部署」前"), ex.getMessage());
        assertFalse(ex.getMessage().contains("小团队"), ex.getMessage());
        verifyNothingWritten();
    }

    @Test
    void 降级到小团队_普通成员角色不算_放行() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 0L));
        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.countActiveUsers()).thenReturn(5L);
        when(mapper.selectRolesBeyondOwner(SUPER_ADMIN)).thenReturn(List.of());
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SHARED, SUPER_ADMIN, 1L));
        when(mapper.switchMode(any(), any(), any(), any())).thenReturn(1);

        assertDoesNotThrow(() -> service.changeMode(modeBo(DeploymentModes.SHARED, 0L), SUPER_ADMIN));

        verify(mapper).switchMode(eq(DeploymentModes.SHARED), eq(SUPER_ADMIN), eq(0L), eq(SUPER_ADMIN));
    }

    @Test
    void 只能回退一级_组织直接改单人_拒绝() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 0L));

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.changeMode(modeBo(DeploymentModes.SOLO, 0L), SUPER_ADMIN));

        assertTrue(ex.getMessage().contains("一级一级来"), ex.getMessage());
        assertTrue(ex.getMessage().contains("团队部署"), "要说清先降到哪一级：" + ex.getMessage());
        assertFalse(ex.getMessage().contains("小团队"), ex.getMessage());
        verifyNothingWritten();
        verify(mapper, never()).countTenants();
    }

    @Test
    void 降级到单人_只剩一个人_放行() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, 7L, 0L));
        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.countActiveUsers()).thenReturn(1L);
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SOLO, 7L, 1L));
        when(mapper.switchMode(any(), any(), any(), any())).thenReturn(1);

        service.changeMode(modeBo(DeploymentModes.SOLO, 0L), 7L);

        verify(mapper).switchMode(eq(DeploymentModes.SOLO), eq(7L), eq(0L), eq(7L));
    }

    @Test
    void 改形态_带到小团队的owner账号已停用_拒绝且不写() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, 8L, 0L));
        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.selectRolesBeyondOwner(8L)).thenReturn(List.of());
        when(mapper.countActiveUser(8L)).thenReturn(0L);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.changeMode(modeBo(DeploymentModes.SHARED, 0L), SUPER_ADMIN));

        assertTrue(ex.getMessage().contains("负责人账号已停用"), ex.getMessage());
        assertFalse(ex.getMessage().contains("owner"), ex.getMessage());
        verifyNothingWritten();
    }

    @Test
    void 升级_向前不设条件_没有owner时操作人补上() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SHARED, null, 5L));
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 6L));
        when(mapper.switchMode(any(), any(), any(), any())).thenReturn(1);

        service.changeMode(modeBo(DeploymentModes.ORG, null), SUPER_ADMIN);

        verify(mapper).switchMode(eq(DeploymentModes.ORG), eq(SUPER_ADMIN), eq(5L), eq(SUPER_ADMIN));
    }

    @Test
    void 升级_多租户多人也不拦() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SOLO, 7L, 0L));
        when(mapper.countTenants()).thenReturn(5L);
        when(mapper.countActiveUsers()).thenReturn(9L);
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SHARED, 7L, 1L));
        when(mapper.switchMode(any(), any(), any(), any())).thenReturn(1);

        assertDoesNotThrow(() -> service.changeMode(modeBo(DeploymentModes.SHARED, 0L), 7L));

        verify(mapper).switchMode(eq(DeploymentModes.SHARED), eq(7L), eq(0L), eq(7L));
    }

    @Test
    void 并发改_库里那一行被别人先改了_拒绝() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SOLO, SUPER_ADMIN, 0L));
        when(mapper.switchMode(any(), any(), any(), any())).thenReturn(0);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.changeMode(modeBo(DeploymentModes.ORG, 0L), SUPER_ADMIN));

        assertTrue(ex.getMessage().contains("并发修改"), ex.getMessage());
    }

    @Test
    void 形态没变_已经确认过_什么都不写() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 0L, new Date()));
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 0L, new Date()));

        service.changeMode(modeBo(DeploymentModes.ORG, 0L), SUPER_ADMIN);

        verifyNothingWritten();
    }

    @Test
    void 形态没变_没确认过_只记确认不改形态() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 3L, null));
        when(mapper.confirmMode(any(), any())).thenReturn(1);

        service.changeMode(modeBo(DeploymentModes.ORG, 3L), SUPER_ADMIN);

        verify(mapper).confirmMode(eq(3L), eq(SUPER_ADMIN));
        verify(mapper, never()).switchMode(any(), any(), any(), any());
        verify(mapper, never()).updateMode(any(), any(), any(), any());
    }

    @Test
    void 记确认时被别人先改了_拒绝() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, SUPER_ADMIN, 3L, null));
        when(mapper.confirmMode(any(), any())).thenReturn(0);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.changeMode(modeBo(DeploymentModes.ORG, 3L), SUPER_ADMIN));

        assertTrue(ex.getMessage().contains("并发修改"), ex.getMessage());
        verify(mapper, never()).switchMode(any(), any(), any(), any());
    }

    @Test
    void 降级检查_组织回小团队_只有租户数和角色两格_小团队不限人数() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, 7L, 0L));
        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.countActiveUsers()).thenReturn(12L);
        when(mapper.selectRolesBeyondOwner(7L)).thenReturn(List.of());

        DeploymentDowngradeVo downgrade = service.current(7L).getDowngrade();

        assertEquals("shared", downgrade.getTarget());
        assertTrue(downgrade.isAllowed(), "12 个成员不挡组织 → 小团队");
        assertEquals(List.of("tenants", "roles"), keys(downgrade));
        assertEquals(List.of(1L, 0L), downgrade.getChecks().stream().map(DeploymentCheckVo::getValue).toList());

        when(mapper.countTenants()).thenReturn(2L);
        DeploymentDowngradeVo blocked = service.current(7L).getDowngrade();
        assertFalse(blocked.isAllowed());
        assertFalse(blocked.getChecks().get(0).isOk());
        assertTrue(blocked.getChecks().get(0).getHint().contains("2 个租户"));
        assertTrue(blocked.getChecks().get(0).getHint().contains("改回「团队部署」前"));
        assertFalse(blocked.getChecks().get(0).getHint().contains("小团队"));
        assertTrue(blocked.getChecks().get(1).isOk(), "角色那一格照常给出来，不因为前一格不满足就省掉");
        assertEquals("负责人之外的角色 = 0", blocked.getChecks().get(1).getLabel());
        assertFalse(blocked.getChecks().get(1).getLabel().contains("owner"));
        assertEquals("", blocked.getChecks().get(1).getHint(), "满足的格子没有提示语");
    }

    @Test
    void 降级检查_小团队回单人_成员租户角色三格_逐格给当前值() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SHARED, 7L, 0L));
        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.countActiveUsers()).thenReturn(3L);
        when(mapper.selectRolesBeyondOwner(7L)).thenReturn(List.of("租户管理员"));

        DeploymentDowngradeVo downgrade = service.current(7L).getDowngrade();

        assertEquals("solo", downgrade.getTarget());
        assertFalse(downgrade.isAllowed());
        assertEquals(List.of("members", "tenants", "roles"), keys(downgrade));
        assertEquals(List.of(3L, 1L, 1L), downgrade.getChecks().stream().map(DeploymentCheckVo::getValue).toList());
        assertEquals(List.of(false, true, false), downgrade.getChecks().stream().map(DeploymentCheckVo::isOk).toList());
        assertTrue(downgrade.getChecks().get(0).getHint().contains("3 个启用账号"));
        assertTrue(downgrade.getChecks().get(0).getHint().contains("改回「单人部署」前"));
        assertTrue(downgrade.getChecks().get(2).getHint().contains("租户管理员"));
        assertEquals("负责人之外的角色 = 0", downgrade.getChecks().get(2).getLabel());
    }

    @Test
    void 当前已是单人_没有可降级目标_checks为空() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SOLO, 7L, 0L));
        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.countActiveUsers()).thenReturn(1L);

        DeploymentDowngradeVo downgrade = service.current(7L).getDowngrade();

        assertFalse(downgrade.isAllowed());
        assertNull(downgrade.getTarget());
        assertEquals(List.of(), downgrade.getChecks());
        verify(mapper, never()).selectRolesBeyondOwner(anyLong());
    }

    @Test
    void 没有owner时_所有启用账号挂的角色都算() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, null, 0L));
        when(mapper.countTenants()).thenReturn(1L);
        when(mapper.countActiveUsers()).thenReturn(2L);
        when(mapper.selectRolesBeyondOwner(-1L)).thenReturn(List.of("租户管理员"));

        DeploymentDowngradeVo downgrade = service.current(SUPER_ADMIN).getDowngrade();

        assertFalse(downgrade.isAllowed(), "还没有 owner 可排除，有人挂管理角色就不能回退");
        assertEquals(1L, downgrade.getChecks().get(1).getValue());
    }

    @Test
    void 首次启动_补一行单人形态并把这个人设成owner_但不算确认过() {
        when(mapper.selectRowForUpdate()).thenReturn(null);

        service.ensureOwner(7L);

        ArgumentCaptor<SysDeployment> inserted = ArgumentCaptor.forClass(SysDeployment.class);
        verify(mapper).insert(inserted.capture());
        assertEquals(1L, inserted.getValue().getId());
        assertEquals(DeploymentModes.SOLO, inserted.getValue().getMode());
        assertEquals(7L, inserted.getValue().getOwnerUserId());
        assertEquals(7L, inserted.getValue().getUpdatedBy());
        assertEquals(0L, inserted.getValue().getVersion());
        assertNull(inserted.getValue().getConfirmedAt(), "补 owner 不等于 owner 确认过形态，向导照样要弹");
    }

    @Test
    void 已有那一行但没有owner_补上owner_不改形态() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.ORG, null, 2L));
        when(mapper.updateMode(any(), any(), any(), any())).thenReturn(1);

        service.ensureOwner(7L);

        verify(mapper).updateMode(eq(DeploymentModes.ORG), eq(7L), eq(2L), eq(7L));
        verify(mapper, never()).insert(any(SysDeployment.class));
        verify(mapper, never()).switchMode(any(), any(), any(), any());
        verify(mapper, never()).confirmMode(any(), any());
    }

    @Test
    void 已经有owner_什么都不动() {
        when(mapper.selectRowForUpdate()).thenReturn(row(DeploymentModes.SOLO, SUPER_ADMIN, 0L));

        assertDoesNotThrow(() -> service.ensureOwner(7L));

        verifyNothingWritten();
        verify(mapper, never()).insert(any(SysDeployment.class));
    }

    @Test
    void 部署owner判据_与形态无关_只认那一列() {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SHARED, 7L, 0L));
        assertTrue(service.isDeploymentOwner(7L), "owner 本人应为真");
        assertFalse(service.isDeploymentOwner(9L), "非 owner 应为假");
        assertFalse(service.isDeploymentOwner(null), "空用户应为假");

        when(mapper.selectRow()).thenReturn(null);
        assertFalse(service.isDeploymentOwner(7L), "行缺失时不许当成 owner（fail-closed）");

        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, null, 0L));
        assertFalse(service.isDeploymentOwner(7L), "Org 不设 owner 时走角色权限");
    }
}

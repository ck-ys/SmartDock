package com.smartdock.shared.bootstrap.service;

import cn.hutool.crypto.digest.BCrypt;
import com.smartdock.shared.bootstrap.domain.BootstrapTokens;
import com.smartdock.shared.bootstrap.domain.bo.BootstrapBo;
import com.smartdock.shared.bootstrap.domain.vo.BootstrapStatusVo;
import com.smartdock.shared.deployment.domain.SysDeployment;
import com.smartdock.shared.deployment.mapper.SysDeploymentMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.domain.SysUser;
import org.dromara.system.domain.SysUserRole;
import org.dromara.system.mapper.SysTenantMapper;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 首启建 owner（B5 §3）：空库第一个账号走匿名入口 + 环境变量口令，成功后绑超管角色、
 * 打强制改密标记、把 sys_deployment.owner_user_id 指向他。
 *
 * <p>能证明到哪一层：</p>
 * <ul>
 *   <li>真实 Service + 假 Mapper：证明状态判定、三种拒绝码、成功路径写进去的字段、拒绝时不写库；</li>
 *   <li>事务边界：方法上 {@code @Transactional(rollbackFor = Exception.class)}、先锁行再数超管（调用顺序）；</li>
 *   <li><b>不覆盖</b>：真实 PostgreSQL 行锁与两线程并发（本席按工单不连数据库）。并发正确性由
 *       「锁 sys_deployment id=1 那一行 + 锁内重新数超管」的调用顺序保证，真库并发验证留给主审活体。</li>
 * </ul>
 *
 * @author smartdock
 */
@Tag("local")
class BootstrapServiceTest {

    private static final String TENANT = "000000";
    private static final String TOKEN = "0123456789abcdef";

    private final SysDeploymentMapper deploymentMapper = mock(SysDeploymentMapper.class);
    private final SysUserMapper userMapper = mock(SysUserMapper.class);
    private final SysUserRoleMapper userRoleMapper = mock(SysUserRoleMapper.class);
    private final SysTenantMapper tenantMapper = mock(SysTenantMapper.class);

    private BootstrapService service(String token) {
        return new BootstrapService(deploymentMapper, userMapper, userRoleMapper, tenantMapper, token);
    }

    @Test
    void 状态_没有启用超管时needed为true_口令够长时configured为true() {
        when(deploymentMapper.countEnabledSuperAdmins(TENANT)).thenReturn(0L);

        BootstrapStatusVo status = service(TOKEN).status();

        assertTrue(status.needed());
        assertTrue(status.configured());
    }

    @Test
    void 状态_已有启用超管时needed为false_没配口令时configured为false() {
        when(deploymentMapper.countEnabledSuperAdmins(TENANT)).thenReturn(1L);

        BootstrapStatusVo status = service("short-token").status();

        assertFalse(status.needed());
        assertFalse(status.configured());
    }

    @Test
    void 没配口令_无论传什么都是503_且不碰库() {
        BootstrapService service = service("");
        verifyNoInteractions(deploymentMapper, userMapper, userRoleMapper, tenantMapper);

        var result = service.bootstrap(bo("", "owner", "owner-pass-123"));

        assertEquals(503, result.code());
        verifyNoInteractions(deploymentMapper, userMapper, userRoleMapper, tenantMapper);
    }

    @Test
    void 口令太短也算没配_503() {
        var result = service(BootstrapTokens.normalize("123456789012345")).bootstrap(
            bo("123456789012345", "owner", "owner-pass-123"));

        assertEquals(503, result.code());
        verifyNoInteractions(deploymentMapper, userMapper, userRoleMapper, tenantMapper);
    }

    @Test
    void 口令不对_401_且不碰库() {
        var result = service(TOKEN).bootstrap(bo("fedcba9876543210", "owner", "owner-pass-123"));

        assertEquals(401, result.code());
        verifyNoInteractions(deploymentMapper, userMapper, userRoleMapper, tenantMapper);
    }

    @Test
    void 已经有负责人_409_且不写库() {
        when(deploymentMapper.selectRowForUpdate()).thenReturn(deploymentRow());
        when(deploymentMapper.countEnabledSuperAdmins(TENANT)).thenReturn(1L);

        var result = service(TOKEN).bootstrap(bo(TOKEN, "owner", "owner-pass-123"));

        assertEquals(409, result.code());
        verify(userMapper, never()).insert(any(SysUser.class));
        verify(userRoleMapper, never()).insert(any(SysUserRole.class));
        verify(deploymentMapper, never()).updateMode(any(), any(), any(), any());
    }

    @Test
    void 成功_建启用超管_绑定超管角色_写owner_并打强制改密标记() {
        stubSuccessPath();

        var result = service(TOKEN).bootstrap(bo(TOKEN, "owner", "owner-pass-123"));

        assertEquals(200, result.code());

        ArgumentCaptor<SysUser> userCaptor = ArgumentCaptor.forClass(SysUser.class);
        verify(userMapper).insert(userCaptor.capture());
        SysUser created = userCaptor.getValue();
        assertEquals(TENANT, created.getTenantId());
        assertEquals("owner", created.getUserName());
        assertEquals("owner", created.getNickName());
        assertEquals("0", created.getStatus(), "新建账号必须是启用状态");
        assertEquals("0", created.getDelFlag(), "新建账号必须是未删除");
        assertEquals("1", created.getPwdChangeRequired(), "首启 owner 首登必须改密");
        assertEquals("sys_user", created.getUserType());
        assertNotEquals("owner-pass-123", created.getPassword(), "库里只能存哈希");
        assertTrue(BCrypt.checkpw("owner-pass-123", created.getPassword()));
        assertEquals(42L, created.getUserId(), "插入后必须拿到雪花 ID");

        ArgumentCaptor<SysUserRole> roleCaptor = ArgumentCaptor.forClass(SysUserRole.class);
        verify(userRoleMapper).insert(roleCaptor.capture());
        assertEquals(42L, roleCaptor.getValue().getUserId());
        assertEquals(1L, roleCaptor.getValue().getRoleId(), "必须绑默认租户的超管角色");

        verify(deploymentMapper).updateMode("solo", 42L, 0L, 42L);
    }

    @Test
    void 先锁部署行再数超管_事务回滚覆盖所有异常() throws Exception {
        Method method = BootstrapService.class.getMethod("bootstrap", BootstrapBo.class);
        Transactional transactional = method.getAnnotation(Transactional.class);
        assertNotNull(transactional, "首启建号必须是事务");
        assertArrayEquals(new Class[]{Exception.class}, transactional.rollbackFor(),
            "事务注解必须写全 rollbackFor = Exception.class");

        stubSuccessPath();
        service(TOKEN).bootstrap(bo(TOKEN, "owner", "owner-pass-123"));

        InOrder order = inOrder(deploymentMapper);
        order.verify(deploymentMapper).selectRowForUpdate();
        order.verify(deploymentMapper).countEnabledSuperAdmins(TENANT);
    }

    @Test
    void 参数不合法_可读报错且不写库() {
        when(deploymentMapper.selectRowForUpdate()).thenReturn(deploymentRow());
        when(deploymentMapper.countEnabledSuperAdmins(TENANT)).thenReturn(0L);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service(TOKEN).bootstrap(bo(TOKEN, "", "owner-pass-123")));

        assertTrue(ex.getMessage().contains("账号"), "报错要能看懂：账号为空");
        verify(userMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void 默认租户不存在_可读报错不NPE() {
        when(deploymentMapper.selectRowForUpdate()).thenReturn(deploymentRow());
        when(deploymentMapper.countEnabledSuperAdmins(TENANT)).thenReturn(0L);
        when(tenantMapper.selectCount(any())).thenReturn(0L);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service(TOKEN).bootstrap(bo(TOKEN, "owner", "owner-pass-123")));

        assertTrue(ex.getMessage().contains("默认租户"), "报错必须点名默认租户不存在，而不是空指针");
        verify(userMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void 缺超管角色_可读报错不写半条数据() {
        when(deploymentMapper.selectRowForUpdate()).thenReturn(deploymentRow());
        when(deploymentMapper.countEnabledSuperAdmins(TENANT)).thenReturn(0L);
        when(tenantMapper.selectCount(any())).thenReturn(1L);
        when(deploymentMapper.selectSuperAdminRoleId(TENANT)).thenReturn(null);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service(TOKEN).bootstrap(bo(TOKEN, "owner", "owner-pass-123")));

        assertTrue(ex.getMessage().contains("超级管理员角色"), "报错必须说清缺哪个角色");
        verify(userMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void 账号长度边界_2位通过1位拒绝() {
        ServiceException tooShort = assertThrows(ServiceException.class,
            () -> service(TOKEN).bootstrap(bo(TOKEN, "a", "owner-pass-123")));
        assertTrue(tooShort.getMessage().contains("2 到 30"), tooShort.getMessage());

        stubSuccessPath();
        assertEquals(200, service(TOKEN).bootstrap(bo(TOKEN, "ab", "owner-pass-123")).code(),
            "2 位是最短合法账号，必须能建号");
    }

    @Test
    void 账号长度边界_30位通过31位拒绝() {
        ServiceException tooLong = assertThrows(ServiceException.class,
            () -> service(TOKEN).bootstrap(bo(TOKEN, "a".repeat(31), "owner-pass-123")));
        assertTrue(tooLong.getMessage().contains("2 到 30"), tooLong.getMessage());

        stubSuccessPath();
        assertEquals(200, service(TOKEN).bootstrap(bo(TOKEN, "a".repeat(30), "owner-pass-123")).code(),
            "30 位是最长合法账号，必须能建号");
    }

    @Test
    void 口令长度边界_8位通过7位拒绝() {
        ServiceException tooShort = assertThrows(ServiceException.class,
            () -> service(TOKEN).bootstrap(bo(TOKEN, "owner", "1234567")));
        assertTrue(tooShort.getMessage().contains("8 到 30"), tooShort.getMessage());

        stubSuccessPath();
        assertEquals(200, service(TOKEN).bootstrap(bo(TOKEN, "owner", "12345678")).code(),
            "8 位是最短合法口令，必须能建号");
    }

    @Test
    void 口令长度边界_30位通过31位拒绝() {
        ServiceException tooLong = assertThrows(ServiceException.class,
            () -> service(TOKEN).bootstrap(bo(TOKEN, "owner", "p".repeat(31))));
        assertTrue(tooLong.getMessage().contains("8 到 30"), tooLong.getMessage());

        stubSuccessPath();
        assertEquals(200, service(TOKEN).bootstrap(bo(TOKEN, "owner", "p".repeat(30))).code(),
            "30 位是最长合法口令，必须能建号");
    }

    @Test
    void 口令含非法字符_拒绝且不写库() {
        ServiceException ex = assertThrows(ServiceException.class,
            () -> service(TOKEN).bootstrap(bo(TOKEN, "owner", "owner<pass>123")));
        assertTrue(ex.getMessage().contains("非法字符"), ex.getMessage());
        verifyNoInteractions(userMapper);
    }

    @Test
    void 部署行未初始化_可读报错而不是空指针() {
        when(deploymentMapper.selectRowForUpdate()).thenReturn(null);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service(TOKEN).bootstrap(bo(TOKEN, "owner", "owner-pass-123")));

        assertTrue(ex.getMessage().contains("部署形态"), "必须说清部署形态还没初始化：" + ex.getMessage());
        verify(userMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void 建号写库失败_可读报错且不绑角色() {
        stubSuccessPath();
        when(userMapper.insert(any(SysUser.class))).thenReturn(0);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service(TOKEN).bootstrap(bo(TOKEN, "owner", "owner-pass-123")));

        assertTrue(ex.getMessage().contains("创建负责人失败"), ex.getMessage());
        verify(userRoleMapper, never()).insert(any(SysUserRole.class));
    }

    @Test
    void 部署版本被并发修改_可读报错() {
        stubSuccessPath();
        when(deploymentMapper.updateMode("solo", 42L, 0L, 42L)).thenReturn(0);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service(TOKEN).bootstrap(bo(TOKEN, "owner", "owner-pass-123")));

        assertTrue(ex.getMessage().contains("并发修改"), ex.getMessage());
    }

    private void stubSuccessPath() {
        when(deploymentMapper.selectRowForUpdate()).thenReturn(deploymentRow());
        when(deploymentMapper.countEnabledSuperAdmins(TENANT)).thenReturn(0L);
        when(tenantMapper.selectCount(any())).thenReturn(1L);
        when(deploymentMapper.selectSuperAdminRoleId(TENANT)).thenReturn(1L);
        when(userMapper.insert(any(SysUser.class))).thenAnswer(invocation -> {
            SysUser user = invocation.getArgument(0);
            user.setUserId(42L);
            return 1;
        });
        when(userRoleMapper.insert(any(SysUserRole.class))).thenReturn(1);
        when(deploymentMapper.updateMode("solo", 42L, 0L, 42L)).thenReturn(1);
    }

    private static SysDeployment deploymentRow() {
        SysDeployment row = new SysDeployment();
        row.setId(1L);
        row.setMode("solo");
        row.setVersion(0L);
        return row;
    }

    private static BootstrapBo bo(String token, String username, String password) {
        BootstrapBo bo = new BootstrapBo();
        bo.setToken(token);
        bo.setUsername(username);
        bo.setPassword(password);
        return bo;
    }
}

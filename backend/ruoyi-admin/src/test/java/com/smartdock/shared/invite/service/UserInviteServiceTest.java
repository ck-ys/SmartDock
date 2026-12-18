package com.smartdock.shared.invite.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.shared.invite.domain.InviteRegistration;
import com.smartdock.shared.invite.domain.InviteTokens;
import com.smartdock.shared.invite.domain.UserInvite;
import com.smartdock.shared.invite.domain.vo.InviteCreateVo;
import com.smartdock.shared.invite.domain.vo.InviteInfoVo;
import com.smartdock.shared.invite.domain.vo.InviteListItemVo;
import com.smartdock.shared.invite.mapper.SysUserInviteMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.system.domain.SysUser;
import org.dromara.system.domain.SysUserRole;
import org.dromara.system.domain.bo.SysUserBo;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 邀请编排（Q5-1）：创建只返回一次明文、库只落哈希；匿名查看无效统一 valid=false；
 * 列表不泄 token/hash 且分页封顶 100；撤销按租户；邀请注册以邀请租户/角色为准并原子消费（失败回滚）。
 *
 * @author smartdock
 */
@Tag("local")
class UserInviteServiceTest {

    private static final long INVITER = 7L;
    private static final long ROLE_ID = 5L;
    private static final String TENANT = "000000";

    private final SysUserInviteMapper inviteMapper = mock(SysUserInviteMapper.class);
    private final SysUserMapper userMapper = mock(SysUserMapper.class);
    private final SysUserRoleMapper userRoleMapper = mock(SysUserRoleMapper.class);
    private final InviteCreateRateLimiter rateLimiter = mock(InviteCreateRateLimiter.class);
    private final UserInviteService service = new UserInviteService(
        inviteMapper, userMapper, userRoleMapper, rateLimiter);

    @BeforeEach
    void allowRateLimitByDefault() {
        when(rateLimiter.tryAcquire(anyString(), anyLong())).thenReturn(true);
    }

    private static UserInvite activeInvite(Long id, String tenantId, String hash, Long roleId) {
        UserInvite invite = new UserInvite();
        invite.setId(id);
        invite.setTenantId(tenantId);
        invite.setTokenHash(hash);
        invite.setInviterUserId(INVITER);
        invite.setRoleId(roleId);
        invite.setExpireAt(new Date(System.currentTimeMillis() + 60_000));
        return invite;
    }

    private SysUserBo userBo() {
        SysUserBo bo = new SysUserBo();
        bo.setUserName("newbie");
        bo.setPassword("hashed-password");
        bo.setUserType("sys_user");
        bo.setPhonenumber(" 13800001111 ");
        bo.setEmail(" NEWBIE@Example.COM ");
        return bo;
    }

    // ---------- 创建 ----------

    @Test
    void 创建邀请_库只存sha256哈希_响应只出现明文与邀请路径() {
        when(inviteMapper.selectActiveTenantName(TENANT)).thenReturn("示例单位");
        when(inviteMapper.selectRoleIdByKeyAndTenant(TENANT, "member")).thenReturn(ROLE_ID);
        when(inviteMapper.insertInvite(any(UserInvite.class))).thenReturn(1);
        Date expireAt = new Date();
        when(inviteMapper.selectExpireAt(anyLong())).thenReturn(expireAt);

        InviteCreateVo vo = service.createInvite(INVITER, TENANT);

        assertNotNull(vo.getId());
        assertNotNull(vo.getToken());
        assertEquals(expireAt, vo.getExpireAt());
        assertEquals("/register?invite=" + vo.getToken(), vo.getInvitePath());

        ArgumentCaptor<UserInvite> saved = ArgumentCaptor.forClass(UserInvite.class);
        verify(inviteMapper).insertInvite(saved.capture());
        UserInvite entity = saved.getValue();
        assertEquals(TENANT, entity.getTenantId());
        assertEquals(INVITER, entity.getInviterUserId());
        assertEquals(ROLE_ID, entity.getRoleId());
        assertEquals(InviteTokens.hash(vo.getToken()), entity.getTokenHash());
        assertNotEquals(vo.getToken(), entity.getTokenHash(), "库里绝不能存明文令牌");
        assertEquals(64, entity.getTokenHash().length());
        assertNotNull(entity.getId());
        // 插入 SQL 的过期时间由 DB 时钟 +24h 生成，不信任应用侧时间
        verify(inviteMapper).selectExpireAt(entity.getId());
    }

    @Test
    void 创建邀请_超过限流拒绝且不写库() {
        when(rateLimiter.tryAcquire(TENANT, INVITER)).thenReturn(false);
        ServiceException ex = assertThrows(ServiceException.class, () -> service.createInvite(INVITER, TENANT));
        assertTrue(ex.getMessage().contains("频繁"), ex.getMessage());
        verify(inviteMapper, never()).insertInvite(any());
    }

    @Test
    void 创建邀请_租户停用或缺少member角色拒绝() {
        when(inviteMapper.selectActiveTenantName(TENANT)).thenReturn(null);
        assertThrows(ServiceException.class, () -> service.createInvite(INVITER, TENANT));

        when(inviteMapper.selectActiveTenantName(TENANT)).thenReturn("示例单位");
        when(inviteMapper.selectRoleIdByKeyAndTenant(TENANT, "member")).thenReturn(null);
        assertThrows(ServiceException.class, () -> service.createInvite(INVITER, TENANT));
        verify(inviteMapper, never()).insertInvite(any());
    }

    // ---------- 匿名查看 ----------

    @Test
    void 匿名查看_有效邀请返回单位与角色名() {
        String raw = InviteTokens.generate();
        UserInvite invite = activeInvite(10L, TENANT, InviteTokens.hash(raw), ROLE_ID);
        when(inviteMapper.selectValidByHash(InviteTokens.hash(raw))).thenReturn(invite);
        when(inviteMapper.selectActiveTenantName(TENANT)).thenReturn("示例单位");
        when(inviteMapper.selectActiveRoleName(TENANT, ROLE_ID)).thenReturn("普通成员");

        InviteInfoVo vo = service.getInviteInfo("  " + raw + "  ");

        assertTrue(vo.isValid());
        assertEquals("示例单位", vo.getTenantName());
        assertEquals("普通成员", vo.getRoleName());
        assertEquals(invite.getExpireAt(), vo.getExpireAt());
    }

    @Test
    void 匿名查看_空码或无效过期已用已撤销统一validfalse不泄露原因() {
        assertFalse(service.getInviteInfo(null).isValid());
        assertFalse(service.getInviteInfo("  ").isValid());
        when(inviteMapper.selectValidByHash(anyString())).thenReturn(null);
        InviteInfoVo invalid = service.getInviteInfo("not-a-real-token");
        assertFalse(invalid.isValid());
        assertNull(invalid.getTenantName());
        assertNull(invalid.getRoleName());
        assertNull(invalid.getExpireAt());
    }

    @Test
    void 匿名查看_租户或角色停用也按无效处理() {
        String raw = InviteTokens.generate();
        when(inviteMapper.selectValidByHash(InviteTokens.hash(raw)))
            .thenReturn(activeInvite(10L, TENANT, InviteTokens.hash(raw), ROLE_ID));
        when(inviteMapper.selectActiveTenantName(TENANT)).thenReturn(null);
        assertFalse(service.getInviteInfo(raw).isValid());

        when(inviteMapper.selectActiveTenantName(TENANT)).thenReturn("示例单位");
        when(inviteMapper.selectActiveRoleName(TENANT, ROLE_ID)).thenReturn("");
        InviteInfoVo vo = service.getInviteInfo(raw);
        assertFalse(vo.isValid());
        assertNull(vo.getTenantName());
        assertNull(vo.getRoleName());
    }

    // ---------- 列表与撤销 ----------

    @Test
    void 列表_按当前租户分页_pageSize封顶100_响应不含token字段() {
        Page<InviteListItemVo> returned = new Page<>(2, 100);
        returned.setTotal(101);
        returned.setRecords(List.of(new InviteListItemVo()));
        when(inviteMapper.selectInvitePage(any(), eq(TENANT))).thenReturn(returned);

        TableDataInfo<InviteListItemVo> result = service.listInvites(TENANT, new PageQuery(1000, 2));

        assertEquals(101, result.getTotal());
        assertEquals(1, result.getRows().size());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Page<InviteListItemVo>> pageCap = ArgumentCaptor.forClass(Page.class);
        verify(inviteMapper).selectInvitePage(pageCap.capture(), eq(TENANT));
        assertEquals(2L, pageCap.getValue().getCurrent());
        assertEquals(100L, pageCap.getValue().getSize());

        for (Field field : InviteListItemVo.class.getDeclaredFields()) {
            String name = field.getName().toLowerCase();
            assertFalse(name.contains("token") || name.contains("hash"),
                "列表 VO 绝不能带令牌/哈希字段: " + field.getName());
        }
    }

    @Test
    void 列表_默认页码与每页10条() {
        Page<InviteListItemVo> returned = new Page<>(1, 10);
        returned.setRecords(List.of());
        when(inviteMapper.selectInvitePage(any(), eq(TENANT))).thenReturn(returned);
        service.listInvites(TENANT, new PageQuery(null, null));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Page<InviteListItemVo>> pageCap = ArgumentCaptor.forClass(Page.class);
        verify(inviteMapper).selectInvitePage(pageCap.capture(), eq(TENANT));
        assertEquals(1L, pageCap.getValue().getCurrent());
        assertEquals(10L, pageCap.getValue().getSize());
    }

    @Test
    void 撤销邀请_只按当前租户条件更新_跨租户或失效返回0则拒绝() {
        when(inviteMapper.revoke(10L, TENANT, INVITER)).thenReturn(1);
        assertDoesNotThrow(() -> service.revokeInvite(10L, TENANT, INVITER));
        verify(inviteMapper).revoke(10L, TENANT, INVITER);

        when(inviteMapper.revoke(11L, TENANT, INVITER)).thenReturn(0);
        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.revokeInvite(11L, TENANT, INVITER));
        assertTrue(ex.getMessage().contains("不存在"), ex.getMessage());
    }

    @Test
    void 撤销邀请_空id或空租户拒绝() {
        assertThrows(ServiceException.class, () -> service.revokeInvite(null, TENANT, INVITER));
        assertThrows(ServiceException.class, () -> service.revokeInvite(10L, " ", INVITER));
        verify(inviteMapper, never()).revoke(any(), any(), any());
    }

    // ---------- 邀请注册 ----------

    private void stubValidInviteAndUserInsert(String raw, AtomicLong generatedIdSeq) {
        UserInvite invite = activeInvite(10L, "t-other", InviteTokens.hash(raw), ROLE_ID);
        when(inviteMapper.selectValidByHash(InviteTokens.hash(raw))).thenReturn(invite);
        when(inviteMapper.selectActiveTenantName("t-other")).thenReturn("另一个单位");
        when(inviteMapper.selectActiveRoleName("t-other", ROLE_ID)).thenReturn("普通成员");
        when(inviteMapper.existsUserName(eq("t-other"), anyString())).thenReturn(false);
        when(inviteMapper.existsPhone(eq("t-other"), anyString())).thenReturn(false);
        when(inviteMapper.existsEmail(eq("t-other"), anyString())).thenReturn(false);
        when(userMapper.insert(any(SysUser.class))).thenAnswer(inv -> {
            SysUser entity = inv.getArgument(0);
            entity.setUserId(generatedIdSeq.getAndIncrement());
            return 1;
        });
        when(userRoleMapper.insert(any(SysUserRole.class))).thenReturn(1);
    }

    @Test
    void 邀请注册_忽略客户端租户_按邀请租户角色建号并原子消费() {
        String raw = InviteTokens.generate();
        AtomicLong ids = new AtomicLong(100L);
        stubValidInviteAndUserInsert(raw, ids);
        when(inviteMapper.consume(InviteTokens.hash(raw), 100L, 100L)).thenReturn(1);

        InviteRegistration reg = service.registerWithInvite(userBo(), " " + raw + " ");

        assertEquals("t-other", reg.tenantId());
        assertEquals(100L, reg.userId());
        assertEquals(ROLE_ID, reg.roleId());
        assertEquals("newbie", reg.userName());

        ArgumentCaptor<SysUser> userCap = ArgumentCaptor.forClass(SysUser.class);
        verify(userMapper).insert(userCap.capture());
        SysUser user = userCap.getValue();
        assertEquals("t-other", user.getTenantId(), "必须用邀请记录的租户，不信客户端传的 tenantId");
        assertEquals("newbie", user.getUserName());
        assertEquals("newbie", user.getNickName(), "缺省昵称取账号");
        assertEquals("hashed-password", user.getPassword());
        assertEquals("sys_user", user.getUserType());
        assertEquals("13800001111", user.getPhonenumber());
        assertEquals("newbie@example.com", user.getEmail());
        assertEquals("0", user.getStatus());
        assertEquals("0", user.getDelFlag());
        assertEquals(0L, user.getCreateBy());

        ArgumentCaptor<SysUserRole> roleCap = ArgumentCaptor.forClass(SysUserRole.class);
        verify(userRoleMapper).insert(roleCap.capture());
        assertEquals(100L, roleCap.getValue().getUserId());
        assertEquals(ROLE_ID, roleCap.getValue().getRoleId());
        verify(inviteMapper).consume(InviteTokens.hash(raw), 100L, 100L);
    }

    @Test
    void 邀请注册_无效或过期邀请拒绝_不建号() {
        when(inviteMapper.selectValidByHash(anyString())).thenReturn(null);
        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.registerWithInvite(userBo(), "gone"));
        assertEquals("邀请链接无效或已失效", ex.getMessage());
        verify(userMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void 邀请注册_租户或角色停用拒绝_不建号() {
        String raw = InviteTokens.generate();
        when(inviteMapper.selectValidByHash(InviteTokens.hash(raw)))
            .thenReturn(activeInvite(10L, TENANT, InviteTokens.hash(raw), ROLE_ID));
        when(inviteMapper.selectActiveTenantName(TENANT)).thenReturn("示例单位");
        when(inviteMapper.selectActiveRoleName(TENANT, ROLE_ID)).thenReturn(null);
        assertThrows(ServiceException.class, () -> service.registerWithInvite(userBo(), raw));
        verify(userMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void 邀请注册_账号手机邮箱重复分别拒绝_不建号() {
        String raw = InviteTokens.generate();
        AtomicLong ids = new AtomicLong(200L);
        stubValidInviteAndUserInsert(raw, ids);

        when(inviteMapper.existsUserName("t-other", "newbie")).thenReturn(true);
        assertThrows(ServiceException.class, () -> service.registerWithInvite(userBo(), raw));
        when(inviteMapper.existsUserName("t-other", "newbie")).thenReturn(false);

        when(inviteMapper.existsPhone("t-other", "13800001111")).thenReturn(true);
        assertThrows(ServiceException.class, () -> service.registerWithInvite(userBo(), raw));
        when(inviteMapper.existsPhone("t-other", "13800001111")).thenReturn(false);

        when(inviteMapper.existsEmail("t-other", "newbie@example.com")).thenReturn(true);
        assertThrows(ServiceException.class, () -> service.registerWithInvite(userBo(), raw));

        verify(userMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void 顺序二次使用同一邀请_第二次拒绝不再插用户() {
        String raw = InviteTokens.generate();
        AtomicLong ids = new AtomicLong(300L);
        stubValidInviteAndUserInsert(raw, ids);
        when(inviteMapper.consume(InviteTokens.hash(raw), 300L, 300L)).thenReturn(1);

        assertNotNull(service.registerWithInvite(userBo(), raw));

        // 第一次消费后，库里的有效查询不再返回（used_at 非空）
        when(inviteMapper.selectValidByHash(InviteTokens.hash(raw))).thenReturn(null);
        assertThrows(ServiceException.class, () -> service.registerWithInvite(userBo(), raw));
        verify(userMapper, times(1)).insert(any(SysUser.class));
    }

    @Test
    void 并发抢同一邀请_消费更新0行的一方抛异常触发整笔回滚() {
        String raw = InviteTokens.generate();
        AtomicLong ids = new AtomicLong(400L);
        stubValidInviteAndUserInsert(raw, ids);
        AtomicInteger consumeCalls = new AtomicInteger();
        when(inviteMapper.consume(eq(InviteTokens.hash(raw)), anyLong(), anyLong()))
            .thenAnswer(inv -> consumeCalls.incrementAndGet() == 1 ? 1 : 0);

        InviteRegistration first = service.registerWithInvite(userBo(), raw);
        assertEquals(400L, first.userId());

        ServiceException ex = assertThrows(ServiceException.class, () -> service.registerWithInvite(userBo(), raw));
        assertTrue(ex.getMessage().contains("已失效"), ex.getMessage());
        assertEquals(2, consumeCalls.get(), "并发第二个人必须走到原子消费并被拒绝");
    }

    @Test
    void 插用户或绑角色失败时直接抛异常_不消费邀请() {
        String raw = InviteTokens.generate();
        when(inviteMapper.selectValidByHash(InviteTokens.hash(raw)))
            .thenReturn(activeInvite(10L, TENANT, InviteTokens.hash(raw), ROLE_ID));
        when(inviteMapper.selectActiveTenantName(TENANT)).thenReturn("示例单位");
        when(inviteMapper.selectActiveRoleName(TENANT, ROLE_ID)).thenReturn("普通成员");
        when(userMapper.insert(any(SysUser.class))).thenReturn(0);
        assertThrows(ServiceException.class, () -> service.registerWithInvite(userBo(), raw));
        verify(inviteMapper, never()).consume(anyString(), anyLong(), anyLong());

        when(userMapper.insert(any(SysUser.class))).thenAnswer(inv -> {
            SysUser entity = inv.getArgument(0);
            entity.setUserId(500L);
            return 1;
        });
        when(userRoleMapper.insert(any(SysUserRole.class))).thenReturn(0);
        assertThrows(ServiceException.class, () -> service.registerWithInvite(userBo(), raw));
        verify(inviteMapper, never()).consume(anyString(), anyLong(), anyLong());
    }
}

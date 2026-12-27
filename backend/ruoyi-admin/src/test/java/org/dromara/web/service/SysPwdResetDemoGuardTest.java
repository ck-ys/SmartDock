package org.dromara.web.service;

import com.smartdock.shared.demo.service.DemoAccountService;
import com.smartdock.shared.demo.service.DemoLoginGuard;
import org.dromara.common.core.exception.ServiceException;
import cn.hutool.extra.spring.SpringUtil;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.SysTenant;
import org.dromara.system.domain.vo.SysTenantVo;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.mapper.SysTenantMapper;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.service.ISysRoleService;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 多审回修 F4 + F9（2026-12-25）：找回密码防盗锁不误伤同名普通账号、支持手机号输入定位、
 * 预检/角色查询异常不裸 500 也不静默放行，非演示账号在 SMTP 未配置时报原有「邮箱服务未配置」而非演示拒绝。
 */
@Tag("local")
class SysPwdResetDemoGuardTest {

    private static final String REFUSAL = "演示账号不能修改登录方式";

    private SysPwdResetService newService(SysUserMapper userMapper, ISysRoleService roleService) {
        DemoAccountService svc = new DemoAccountService(true, "demo");
        DemoLoginGuard guard = new DemoLoginGuard(svc, roleService);
        SysTenantMapper tenantMapper = mock(SysTenantMapper.class);
        SysTenantVo tenant = new SysTenantVo();
        tenant.setTenantId("000000");
        tenant.setStatus("0");
        when(tenantMapper.selectVoOne(any())).thenReturn(tenant);
        ISysUserService userService = mock(ISysUserService.class);
        return new SysPwdResetService(tenantMapper, userMapper, userService, guard);
    }

    private SysUserVo user(long id, String name, String phone) {
        SysUserVo u = new SysUserVo();
        u.setUserId(id);
        u.setUserName(name);
        u.setPhonenumber(phone);
        u.setTenantId("000000");
        u.setStatus("0");
        return u;
    }

    @Test
    void 用手机号找回且手机号属于演示账号_发码与重置都在SMTP自检前精确拒绝() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        when(userMapper.selectVoList(any())).thenReturn(List.of(user(9100000004L, "demo", "13800000000")));
        ISysRoleService roleService = mock(ISysRoleService.class);
        when(roleService.selectRolePermissionByUserId(9100000004L)).thenReturn(Set.of("demo_member"));

        try (MockedStatic<TenantHelper> th = mockStatic(TenantHelper.class, CALLS_REAL_METHODS);
             MockedStatic<SpringUtil> su = mockStatic(SpringUtil.class)) {
            th.when(TenantHelper::isEnable).thenReturn(true);
            su.when(() -> SpringUtil.getProperty("mail.enabled")).thenReturn("false");

            SysPwdResetService svc = newService(userMapper, roleService);
            ServiceException e1 = assertThrows(ServiceException.class, () -> svc.sendCode("000000", "13800000000"));
            assertEquals(REFUSAL, e1.getMessage());
            ServiceException e2 = assertThrows(ServiceException.class,
                () -> svc.resetPassword("000000", "13800000000", "123456", "NewPass12345"));
            assertEquals(REFUSAL, e2.getMessage());
        }
    }

    @Test
    void 同名普通用户没有demo_member角色_不被误伤_走原有邮箱服务未配置提示() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        when(userMapper.selectVoList(any())).thenReturn(List.of(user(777L, "demo", "13900000000")));
        ISysRoleService roleService = mock(ISysRoleService.class);
        when(roleService.selectRolePermissionByUserId(777L)).thenReturn(Set.of("common"));

        try (MockedStatic<TenantHelper> th = mockStatic(TenantHelper.class, CALLS_REAL_METHODS);
             MockedStatic<SpringUtil> su = mockStatic(SpringUtil.class)) {
            th.when(TenantHelper::isEnable).thenReturn(true);
            su.when(() -> SpringUtil.getProperty("mail.enabled")).thenReturn("false");

            SysPwdResetService svc = newService(userMapper, roleService);
            ServiceException ex = assertThrows(ServiceException.class, () -> svc.sendCode("000000", "demo"));
            assertNotEquals(REFUSAL, ex.getMessage(), "没有演示成员角色的同名普通用户绝不能被演示锁误拦");
            assertEquals("邮箱服务未配置，请联系管理员", ex.getMessage());
            // 非演示候选在 locateUser 前快速排除：角色查询只发生一次（guard 内一次），不为所有普通用户预查两次角色
            verify(roleService, times(1)).selectRolePermissionByUserId(777L);
        }
    }

    @Test
    void 预检查询用户表抛异常时不吞掉放行_也不冒泡RuntimeException() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        when(userMapper.selectVoList(any())).thenThrow(new RuntimeException("db down"));
        ISysRoleService roleService = mock(ISysRoleService.class);

        try (MockedStatic<TenantHelper> th = mockStatic(TenantHelper.class, CALLS_REAL_METHODS);
             MockedStatic<SpringUtil> su = mockStatic(SpringUtil.class)) {
            th.when(TenantHelper::isEnable).thenReturn(true);
            su.when(() -> SpringUtil.getProperty("mail.enabled")).thenReturn("true");

            SysPwdResetService svc = newService(userMapper, roleService);
            ServiceException ex = assertThrows(ServiceException.class, () -> svc.sendCode("000000", "demo"));
            assertNotEquals("db down", ex.getMessage(), "数据库异常不能原样冒泡给匿名调用方");
        }
    }
}

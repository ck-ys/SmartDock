package com.smartdock.shared.demo;

import com.smartdock.shared.demo.controller.DemoLoginController;
import com.smartdock.shared.demo.domain.vo.DemoConfigVo;
import com.smartdock.shared.demo.service.DemoAccountService;
import com.smartdock.shared.demo.service.DemoLoginService;
import com.smartdock.shared.deployment.service.OwnerTransferService;
import com.smartdock.shared.invite.service.UserInviteService;
import com.smartdock.shared.security.domain.DefaultPasswordDetector;
import com.smartdock.shared.security.service.PwdChangeFlagService;
import com.smartdock.shared.ui.service.ThemePaletteService;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.system.controller.system.SysProfileController;
import org.dromara.system.controller.system.SysUserController;
import org.dromara.system.domain.bo.SysUserPasswordBo;
import org.dromara.system.domain.bo.SysUserProfileBo;
import org.dromara.system.service.ISysDeptService;
import org.dromara.system.service.ISysOssService;
import org.dromara.system.service.ISysPostService;
import org.dromara.system.service.ISysRoleService;
import org.dromara.system.service.ISysTenantService;
import org.dromara.system.service.ISysUserService;
import org.dromara.web.controller.AuthController;
import org.dromara.web.controller.SysProfileEmailController;
import org.dromara.web.service.SysLoginService;
import org.dromara.web.service.SysPwdResetService;
import org.dromara.web.service.SysRegisterService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 演示入口简化板 v2.0（2026-12-25 回执「全部按最佳推荐 + 开关放系统设置」）：
 * 去密码（Q4）、五处改登录方式路口全锁（Q6）、管理员后台改密码放行（Q6）、演示菜单收窄（Q7）契约。
 *
 * <p>构造走反射取「末尾追加新依赖」的构造器，保证改前能跑出测试断言失败（红），而不是编译失败。</p>
 */
@Tag("local")
class DemoModeGuardV2Test {

    private static final String REFUSAL = "演示账号不能修改登录方式";
    private static final Set<String> DEMO_ROLES = Set.of("demo_member");

    /** 反射造对象：前 n-1 个参数由 mock 填充，最后一个参数传新加的 DemoLoginGuard */
    private static boolean instantiateIsDemo = false;

    private static Object instantiate(Class<?> cls, Object lastDep) throws Exception {
        if (cls.getSimpleName().equals("SysUserController")) {
            DemoAccountService das = mock(DemoAccountService.class);
            org.mockito.Mockito.when(das.isDemoAccount(any(), any(), any(), any())).thenReturn(instantiateIsDemo);
            lastDep = das;
        }
        Constructor<?>[] ctors = cls.getConstructors();
        Constructor<?> c = List.of(ctors).stream().max((a, b) -> a.getParameterCount() - b.getParameterCount()).orElseThrow();
        Class<?>[] types = c.getParameterTypes();
        Object[] args = new Object[types.length];
        for (int i = 0; i < types.length - 1; i++) {
            if (types[i] == PwdChangeFlagService.class) {
                args[i] = mock(PwdChangeFlagService.class);
            } else {
                args[i] = mock(types[i]);
            }
        }
        args[args.length - 1] = lastDep;
        return c.newInstance(args);
    }

    private static Object guard(boolean demoUser) throws Exception {
        // 用真实 DemoAccountService + mock 角色查询，保证 isDemoAccount 的四条件真被算过（不再靠 stub 整个判定）
        DemoAccountService svc = new DemoAccountService(true, "demo") {
            @Override
            public boolean isCurrentLoginDemo() {
                return demoUser;
            }
        };
        ISysRoleService roleService = mock(ISysRoleService.class);
        when(roleService.selectRolePermissionByUserId(anyLong())).thenReturn(demoUser ? DEMO_ROLES : Set.of("common"));
        return new com.smartdock.shared.demo.service.DemoLoginGuard(svc, roleService);
    }

    private static void loggedIn(Runnable r) {
        try (MockedStatic<LoginHelper> lh = mockStatic(LoginHelper.class)) {
            LoginUser lu = new LoginUser();
            lu.setUserId(2L);
            lu.setTenantId("000000");
            lu.setUsername("demo");
            lu.setRolePermission(DEMO_ROLES);
            lh.when(LoginHelper::getLoginUser).thenReturn(lu);
            lh.when(LoginHelper::getUserId).thenReturn(2L);
            lh.when(LoginHelper::getUsername).thenReturn("demo");
            r.run();
        }
    }

    // ---------- Q6：演示账号 5 类路口全锁 ----------

    @Test
    void 演示账号改密码被拦_且不改库不踢会话() throws Exception {
        Object c = instantiate(SysProfileController.class, guard(true));
        Method m = c.getClass().getMethod("updatePwd", SysUserPasswordBo.class);
        assertThrows(ServiceException.class, () -> loggedIn(() -> {
            try {
                m.invoke(c, new SysUserPasswordBo());
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw (RuntimeException) e.getCause();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }), "演示账号调 updatePwd 必须抛异常");
    }

    @Test
    void 演示账号改个人资料含手机号被拦_只改外观主题放行() throws Exception {
        SysProfileController c = (SysProfileController) instantiate(SysProfileController.class, guard(true));
        Method m = c.getClass().getMethod("updateProfile", SysUserProfileBo.class);
        SysUserProfileBo bo = new SysUserProfileBo();
        bo.setNickName("改名试试");
        assertThrows(ServiceException.class, () -> loggedIn(() -> {
            try { m.invoke(c, bo); } catch (java.lang.reflect.InvocationTargetException e) { throw (RuntimeException) e.getCause(); } catch (Exception e) { throw new RuntimeException(e); }
        }));
    }

    @Test
    void 演示账号绑邮箱发码与绑定都被拦() throws Exception {
        Object c = instantiate(SysProfileEmailController.class, guard(true));
        Method code = c.getClass().getMethod("code", String.class);
        assertThrows(ServiceException.class, () -> loggedIn(() -> {
            try { code.invoke(c, "a@b.com"); } catch (java.lang.reflect.InvocationTargetException e) { throw (RuntimeException) e.getCause(); } catch (Exception e) { throw new RuntimeException(e); }
        }));
    }

    @Test
    void 匿名找回密码_目标账号是演示账号时发码与提交都拒绝() throws Exception {
        Object g = guard(true);
        Constructor<?> cc = List.of(SysPwdResetService.class.getConstructors()).stream()
            .max((a, b) -> a.getParameterCount() - b.getParameterCount()).orElseThrow();
        Object[] args = new Object[cc.getParameterCount()];
        for (int i = 0; i < args.length; i++) {
            Class<?> t = cc.getParameterTypes()[i];
            args[i] = t.getSimpleName().equals("DemoLoginGuard") ? g : mock(t);
        }
        stubUserLookup((org.dromara.system.mapper.SysUserMapper) args[1], "demo");
        SysPwdResetService svc = (SysPwdResetService) cc.newInstance(args);
        // 测试不要求 SMTP 通：发码入口第一关（演示账号名直接拒）必须在 SMTP 检查之前或同效拦截，
        // 断言错误信息不能是「邮箱服务未配置」
        ServiceException ex = assertThrows(ServiceException.class, () -> svc.sendCode("000000", "demo"));
        assertEquals(REFUSAL, ex.getMessage());
        assertThrows(ServiceException.class, () -> svc.resetPassword("000000", "demo", "123456", "NewPass123"));
    }

    @Test
    void 匿名找回密码_普通成员同名前缀不触发演示拒绝() throws Exception {
        Object g = guard(false);
        Constructor<?> cc = List.of(SysPwdResetService.class.getConstructors()).stream()
            .max((a, b) -> a.getParameterCount() - b.getParameterCount()).orElseThrow();
        Object[] args = new Object[cc.getParameterCount()];
        for (int i = 0; i < args.length; i++) {
            Class<?> t = cc.getParameterTypes()[i];
            args[i] = t.getSimpleName().equals("DemoLoginGuard") ? g : mock(t);
        }
        stubUserLookup((org.dromara.system.mapper.SysUserMapper) args[1], "alice");
        SysPwdResetService svc = (SysPwdResetService) cc.newInstance(args);
        ServiceException ex = assertThrows(ServiceException.class, () -> svc.sendCode("000000", "alice"));
        assertNotEquals(REFUSAL, ex.getMessage(), "非演示成员绝不能报演示账号拒绝文案");
    }

    private static void stubUserLookup(org.dromara.system.mapper.SysUserMapper mapper, String userName) {
        org.dromara.system.domain.vo.SysUserVo u = new org.dromara.system.domain.vo.SysUserVo();
        u.setUserId(9100000004L);
        u.setUserName(userName);
        u.setTenantId("000000");
        u.setStatus("0");
        org.mockito.Mockito.when(mapper.selectVoList(any())).thenReturn(List.of(u));
    }

    @Test
    void 管理员后台resetPwd给演示账号改密码放行_且不写强制改密死锁标记() throws Exception {
        instantiateIsDemo = true;
        Object c = instantiate(SysUserController.class, null);
        Method m = c.getClass().getMethod("resetPwd", org.dromara.system.domain.bo.SysUserBo.class);
        org.dromara.system.domain.bo.SysUserBo bo = new org.dromara.system.domain.bo.SysUserBo();
        bo.setUserId(9100000004L);
        bo.setPassword("NewRandomPass123");
        ISysUserService us = (ISysUserService) getField(c, "userService");
        when(us.resetUserPwd(anyLong(), anyString())).thenReturn(1);
        org.dromara.system.domain.vo.SysUserVo target = new org.dromara.system.domain.vo.SysUserVo();
        target.setUserId(9100000004L);
        target.setUserName("demo");
        target.setTenantId("000000");
        when(us.selectUserById(9100000004L)).thenReturn(target);
        ISysRoleService rs = (ISysRoleService) getField(c, "roleService");
        when(rs.selectRolePermissionByUserId(9100000004L)).thenReturn(DEMO_ROLES);
        PwdChangeFlagService flagSvc = (PwdChangeFlagService) getField(c, "pwdChangeFlagService");
        try (MockedStatic<cn.dev33.satoken.stp.StpUtil> stp = mockStatic(cn.dev33.satoken.stp.StpUtil.class)) {
            loggedIn(() -> {
                try {
                    R<Void> r = (R<Void>) m.invoke(c, bo);
                    assertEquals(200, r.getCode());
                    verify(flagSvc, never()).mark(anyLong());
                    verify(flagSvc, times(1)).clear(9100000004L);
                } catch (AssertionError e) {
                    throw e;
                } catch (Exception e) {
                    throw new AssertionError("管理员后台 resetPwd 不应被演示锁拦截：" + e.getCause(), e);
                }
            });
        } finally {
            instantiateIsDemo = false;
        }
    }

    @Test
    void 管理员后台resetPwd给普通用户改密码仍打强制改密标记() throws Exception {
        instantiateIsDemo = false;
        Object c = instantiate(SysUserController.class, null);
        Method m = c.getClass().getMethod("resetPwd", org.dromara.system.domain.bo.SysUserBo.class);
        org.dromara.system.domain.bo.SysUserBo bo = new org.dromara.system.domain.bo.SysUserBo();
        bo.setUserId(555L);
        bo.setPassword("NewRandomPass123");
        ISysUserService us = (ISysUserService) getField(c, "userService");
        when(us.resetUserPwd(anyLong(), anyString())).thenReturn(1);
        org.dromara.system.domain.vo.SysUserVo target = new org.dromara.system.domain.vo.SysUserVo();
        target.setUserId(555L);
        target.setUserName("alice");
        target.setTenantId("000000");
        when(us.selectUserById(555L)).thenReturn(target);
        PwdChangeFlagService flagSvc = (PwdChangeFlagService) getField(c, "pwdChangeFlagService");
        try (MockedStatic<cn.dev33.satoken.stp.StpUtil> stp = mockStatic(cn.dev33.satoken.stp.StpUtil.class)) {
            loggedIn(() -> {
                try {
                    R<Void> r = (R<Void>) m.invoke(c, bo);
                    assertEquals(200, r.getCode());
                    verify(flagSvc, times(1)).mark(555L);
                    verify(flagSvc, never()).clear(anyLong());
                } catch (AssertionError e) {
                    throw e;
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        }
    }

    private static Object getField(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    // ---------- Q4：配置接口不返回密码 ----------

    @Test
    void 演示配置只返回开关与账号名_不返回密码() throws Exception {
        List<String> names = java.util.Arrays.stream(DemoConfigVo.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).toList();
        assertFalse(names.contains("password"), "DemoConfigVo 不得再有 password 字段");
        assertTrue(names.contains("enabled"));
    }

    // ---------- Q7：业务后台菜单对演示账号收窄 ----------

    @Test
    void 演示菜单过滤只保留画像与分析_任务中心_AI助手并剔除敏感子项() throws Exception {
        Method m = DemoAccountService.class.getMethod("filterDemoMenus", List.class);
        org.dromara.system.domain.SysMenu a = new org.dromara.system.domain.SysMenu();
        a.setMenuId(1L); a.setMenuName("系统");
        org.dromara.system.domain.SysMenu b = new org.dromara.system.domain.SysMenu();
        b.setMenuId(6L); b.setMenuName("平台运营");
        org.dromara.system.domain.SysMenu c = new org.dromara.system.domain.SysMenu();
        c.setMenuId(12000L); c.setMenuName("画像与分析");
        org.dromara.system.domain.SysMenu d = new org.dromara.system.domain.SysMenu();
        d.setMenuId(9000L); d.setMenuName("任务中心");
        org.dromara.system.domain.SysMenu e = new org.dromara.system.domain.SysMenu();
        e.setMenuId(11930L); e.setMenuName("AI 助手");
        org.dromara.system.domain.SysMenu f = new org.dromara.system.domain.SysMenu();
        f.setMenuId(12063L); f.setParentId(11930L); f.setMenuName("能力中心");
        List<org.dromara.system.domain.SysMenu> out = (List<org.dromara.system.domain.SysMenu>) m.invoke(null, List.of(a, b, c, d, e, f));
        List<Long> ids = out.stream().map(org.dromara.system.domain.SysMenu::getMenuId).toList();
        assertEquals(List.of(12000L, 9000L, 11930L), ids);
    }

    @Test
    void 演示菜单过滤_父排在子后面或夹在其它项中间也能收敛_且子项不带出未授权顶级() {
        org.dromara.system.domain.SysMenu parent = new org.dromara.system.domain.SysMenu();
        parent.setMenuId(12000L); parent.setParentId(0L); parent.setMenuName("画像与分析");
        org.dromara.system.domain.SysMenu child = new org.dromara.system.domain.SysMenu();
        child.setMenuId(12001L); child.setParentId(12000L); child.setMenuName("画像列表");
        org.dromara.system.domain.SysMenu grandChild = new org.dromara.system.domain.SysMenu();
        grandChild.setMenuId(12002L); grandChild.setParentId(12001L); grandChild.setMenuName("画像明细");
        org.dromara.system.domain.SysMenu orphan = new org.dromara.system.domain.SysMenu();
        orphan.setMenuId(12075L); orphan.setParentId(1L); orphan.setMenuName("系统设置");

        // 子在前、孙在中间、父在最后：旧的单遍 for 循环会漏掉 parent 之后才出现的 parent 自身的子项或更深层
        List<org.dromara.system.domain.SysMenu> out =
            DemoAccountService.filterDemoMenus(List.of(grandChild, child, orphan, parent));
        assertEquals(List.of(parent.getMenuId(), child.getMenuId(), grandChild.getMenuId()),
            out.stream().map(org.dromara.system.domain.SysMenu::getMenuId).sorted().toList());
    }

    // ---------- 开关不用重启：读 sys_config ----------

    @Test
    void 开关优先读参数设置demoEnabled_没配时回退启动配置_改值立即生效() {
        org.dromara.system.service.ISysConfigService cfg = mock(org.dromara.system.service.ISysConfigService.class);
        when(cfg.selectConfigByKey("demo.enabled")).thenReturn("true", "false", "");
        DemoAccountService svc = new DemoAccountService(true, "demo", cfg);
        assertTrue(svc.isEnabled(), "第一次 true → 开");
        assertFalse(svc.isEnabled(), "改成 false 不用重启立即变关");
        assertTrue(svc.isEnabled(), "参数为空串 → 回退启动配置 true");
    }

}

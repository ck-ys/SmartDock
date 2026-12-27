package com.smartdock.shared.demo;

import com.smartdock.shared.demo.service.DemoAccountService;
import com.smartdock.shared.demo.service.DemoLoginGuard;
import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.module.domain.ModuleGate;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.domain.model.SocialLoginBody;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.social.config.properties.SocialLoginConfigProperties;
import org.dromara.common.social.config.properties.SocialProperties;
import org.dromara.system.domain.SysMenu;
import org.dromara.system.mapper.SysMenuMapper;
import org.dromara.system.mapper.SysRoleMapper;
import org.dromara.system.mapper.SysRoleMenuMapper;
import org.dromara.system.mapper.SysTenantPackageMapper;
import org.dromara.system.service.ISysClientService;
import org.dromara.system.service.ISysConfigService;
import org.dromara.system.service.ISysSocialService;
import org.dromara.system.service.ISysTenantService;
import org.dromara.system.service.impl.SysMenuServiceImpl;
import org.dromara.web.controller.AuthController;
import org.dromara.web.service.SysLoginService;
import org.dromara.web.service.SysPwdResetService;
import org.dromara.web.service.SysRegisterService;
import com.smartdock.shared.invite.service.UserInviteService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 演示菜单过滤与第三方登录 guard 的真调用接线测试（多审「假绿灯」专项：
 * 席 3 实测删掉 SysMenuServiceImpl 过滤或 SysProfileEmailController.bind guard 原测试仍绿）。
 */
@Tag("local")
class DemoMenuAndSocialGuardWiringTest {

    private SysMenu menu(long id, long parentId, String name) {
        SysMenu m = new SysMenu();
        m.setMenuId(id);
        m.setParentId(parentId);
        m.setMenuName(name);
        m.setMenuType(parentId == 0L ? "M" : "C");
        m.setStatus("0");
        m.setOrderNum((int) (id % 1000));
        return m;
    }

    private SysMenuServiceImpl newMenuService(SysMenuMapper mapper, ModuleGate gate, DeploymentService deploy,
                                              DemoAccountService demoSvc) {
        return new SysMenuServiceImpl(mapper, mock(SysRoleMapper.class), mock(SysRoleMenuMapper.class),
            mock(SysTenantPackageMapper.class), gate, deploy, demoSvc);
    }

    @Test
    void selectMenuTreeByUserId_演示账号只出三大业务块_普通成员菜单原样保留() {
        SysMenuMapper mapper = mock(SysMenuMapper.class);
        ModuleGate gate = mock(ModuleGate.class);
        DeploymentService deploy = mock(DeploymentService.class);
        when(gate.closedModuleKeys(any())).thenReturn(java.util.Set.of());

        List<SysMenu> raw = List.of(
            menu(1L, 0L, "系统管理"),
            menu(12075L, 1L, "系统设置"),
            menu(12000L, 0L, "画像与分析"),
            menu(11986L, 12000L, "画像总览"),
            menu(9000L, 0L, "任务中心"),
            menu(9005L, 9000L, "我的待办"),
            menu(11930L, 0L, "AI 助手"),
            menu(12063L, 11930L, "能力中心"),
            menu(11920L, 11930L, "模型管理")
        );
        when(mapper.selectList(any())).thenReturn(raw);

        DemoAccountService das = mock(DemoAccountService.class);
        when(das.isCurrentLoginDemo()).thenReturn(true);
        SysMenuServiceImpl svc = newMenuService(mapper, gate, deploy, das);

        List<SysMenu> demoTree = svc.selectMenuTreeByUserId(9100000004L);
        List<Long> topIds = demoTree.stream().map(SysMenu::getMenuId).sorted().toList();
        assertEquals(List.of(9000L, 11930L, 12000L), topIds, "演示账号菜单树只剩三个顶级业务菜单（不含系统管理）");
        List<Long> allDemoIds = new java.util.ArrayList<>();
        demoTree.forEach(m -> collectIds(m, allDemoIds));
        assertFalse(allDemoIds.contains(12063L), "AI 助手下的能力中心必须剔除");
        assertFalse(allDemoIds.contains(12075L), "系统设置绝不进演示账号路由");

        when(das.isCurrentLoginDemo()).thenReturn(false);
        List<SysMenu> normalTree = svc.selectMenuTreeByUserId(555L);
        assertEquals(List.of(1L, 9000L, 11930L, 12000L),
            normalTree.stream().map(SysMenu::getMenuId).sorted().toList(), "普通成员菜单绝不被收窄");
    }

    private void collectIds(SysMenu node, List<Long> acc) {
        acc.add(node.getMenuId());
        if (node.getChildren() != null) {
            for (SysMenu child : node.getChildren()) {
                collectIds(child, acc);
            }
        }
    }

    private AuthController newAuth(SocialProperties sp, ISysSocialService socialSvc, DemoLoginGuard guard) {
        return new AuthController(sp, mock(SysLoginService.class), mock(SysRegisterService.class),
            mock(ISysConfigService.class), mock(ISysTenantService.class), socialSvc, mock(ISysClientService.class),
            mock(SysPwdResetService.class), mock(UserInviteService.class), guard);
    }

    @Test
    void AuthController三处第三方登录路口_演示账号登录态下全部调用guard拦截_未登录走原逻辑() {
        SocialProperties sp = new SocialProperties();
        SocialLoginConfigProperties item = new SocialLoginConfigProperties();
        item.setClientId("cid");
        item.setRedirectUri("https://example.invalid/cb");
        sp.setType(Map.of("gitee", item));
        ISysSocialService socialSvc = mock(ISysSocialService.class);
        when(socialSvc.deleteWithValidById(9L)).thenReturn(true);
        DemoLoginGuard guard = mock(DemoLoginGuard.class);

        AuthController ctrl = newAuth(sp, socialSvc, guard);
        SocialLoginBody body = new SocialLoginBody();
        body.setSource("gitee");

        // 已登录场景：StpUtil.isLogin()=true / checkLogin 通过
        try (MockedStatic<cn.dev33.satoken.stp.StpUtil> stp = mockStatic(cn.dev33.satoken.stp.StpUtil.class)) {
            stp.when(cn.dev33.satoken.stp.StpUtil::isLogin).thenReturn(true);
            stp.when(cn.dev33.satoken.stp.StpUtil::checkLogin).thenAnswer(inv -> null);

            doThrow(new ServiceException("演示账号不能修改登录方式")).when(guard).requireNotCurrentDemo();

            ServiceException e1 = assertThrows(ServiceException.class, () -> ctrl.authBinding("gitee", "000000", "https://example.invalid"));
            assertEquals("演示账号不能修改登录方式", e1.getMessage());
            ServiceException e2 = assertThrows(ServiceException.class, () -> ctrl.socialCallback(body));
            assertEquals("演示账号不能修改登录方式", e2.getMessage());
            ServiceException e3 = assertThrows(ServiceException.class, () -> ctrl.unlockSocial(9L));
            assertEquals("演示账号不能修改登录方式", e3.getMessage());
            verify(guard, times(3)).requireNotCurrentDemo();
            verify(socialSvc, never()).deleteWithValidById(anyLong());

            // 普通用户不被 guard 拒绝时，unlockSocial 能正常走完原逻辑（证明上面拒绝来自 guard 而非接口本身坏）
            doNothing().when(guard).requireNotCurrentDemo();
            R<Void> r = ctrl.unlockSocial(9L);
            assertEquals(200, r.getCode());
            verify(socialSvc, times(1)).deleteWithValidById(9L);
        }
    }

    @Test
    void SysProfileEmail_bind与code两个路口删掉任一guard测试都红() {
        org.dromara.web.service.SysEmailBindService emailSvc = mock(org.dromara.web.service.SysEmailBindService.class);
        DemoLoginGuard g = mock(DemoLoginGuard.class);
        doThrow(new ServiceException("演示账号不能修改登录方式")).when(g).requireNotCurrentDemo();
        org.dromara.web.controller.SysProfileEmailController ctrl =
            new org.dromara.web.controller.SysProfileEmailController(emailSvc, g);

        ServiceException e1 = assertThrows(ServiceException.class, () -> ctrl.code("a@b.com"));
        assertEquals("演示账号不能修改登录方式", e1.getMessage());
        org.dromara.web.controller.SysProfileEmailController.EmailBindBody body =
            new org.dromara.web.controller.SysProfileEmailController.EmailBindBody("a@b.com", "123456");
        ServiceException e2 = assertThrows(ServiceException.class, () -> ctrl.bind(body));
        assertEquals("演示账号不能修改登录方式", e2.getMessage());
        verify(g, times(2)).requireNotCurrentDemo();
        verifyNoInteractions(emailSvc);
    }
}

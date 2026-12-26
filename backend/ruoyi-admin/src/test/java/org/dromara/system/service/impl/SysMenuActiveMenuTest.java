package org.dromara.system.service.impl;

import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.module.domain.ModuleGate;
import org.dromara.common.core.constant.SystemConstants;
import org.dromara.system.domain.SysMenu;
import org.dromara.system.domain.vo.RouterVo;
import org.dromara.system.mapper.SysMenuMapper;
import org.dromara.system.mapper.SysRoleMapper;
import org.dromara.system.mapper.SysRoleMenuMapper;
import org.dromara.system.mapper.SysTenantPackageMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

/**
 * 隐藏页 remark -> activeMenu 提取逻辑纯函数单测（2026-12-26 菜单重排）。
 *
 * <p>覆盖两类约定 remark：以 {@code /} 开头直接取路径、只含 {@code 入口菜单=<id>} 从已查菜单树
 * 推导完整路由；以及缺失入口、成环、入口类型不对、空值等异常输入，必须返回 null 不抛异常。
 * 另用 {@link SysMenuServiceImpl#buildMenus(List)} 验证 MetaVo 确实拿到提取出的 activeMenu。</p>
 */
@Tag("local")
class SysMenuActiveMenuTest {

    private final SysMenuServiceImpl service = new SysMenuServiceImpl(
        mock(SysMenuMapper.class), mock(SysRoleMapper.class), mock(SysRoleMenuMapper.class),
        mock(SysTenantPackageMapper.class), mock(ModuleGate.class), mock(DeploymentService.class));

    @Test
    void remark以斜杠开头_按分隔符截取路径且保留后续说明不影响路径() {
        Map<Long, SysMenu> index = Map.of();

        assertEquals("/system/role",
            SysMenuServiceImpl.extractActiveMenu("/system/role；入口菜单=101（角色管理→分配用户）", index));
        assertEquals("/system/user",
            SysMenuServiceImpl.extractActiveMenu("/system/user; 入口菜单=100（用户管理→分配角色）", index));
        assertEquals("/system/oss",
            SysMenuServiceImpl.extractActiveMenu("/system/oss 入口菜单=118（文件管理→文件配置）", index));
        assertEquals("/system/role",
            SysMenuServiceImpl.extractActiveMenu("/system/role入口菜单=101", index));
        assertEquals("/system/role",
            SysMenuServiceImpl.extractActiveMenu("  /system/role  ", index),
            "前后空白稳健裁剪，仍按首个空白截断路径");
        assertEquals("/custom/path",
            SysMenuServiceImpl.extractActiveMenu("/custom/path", index));
    }

    @Test
    void remark只含入口菜单_从已查菜单树推导完整路由路径() {
        Map<Long, SysMenu> index = menuIndex(
            menu(1, 0, SystemConstants.TYPE_DIR, "system", "系统"),
            menu(9180, 1, SystemConstants.TYPE_DIR, "#", "支持与反馈"),
            menu(9150, 9180, SystemConstants.TYPE_MENU, "announcement", "公告"),
            menu(11930, 0, SystemConstants.TYPE_DIR, "ai", "AI 助手"),
            menu(12063, 11930, SystemConstants.TYPE_MENU, "assistant-caps", "能力中心"),
            menu(11927, 11930, SystemConstants.TYPE_MENU, "assistant-admin", "管理"),
            menu(6, 0, SystemConstants.TYPE_DIR, "tenant", "平台运营"),
            menu(9067, 6, SystemConstants.TYPE_MENU, "account-billing", "账户与账单"),
            menu(9080, 0, SystemConstants.TYPE_DIR, "risk", "风控中心"),
            menu(9081, 9080, SystemConstants.TYPE_MENU, "dashboard", "风控大盘"));

        assertEquals("/system/announcement",
            SysMenuServiceImpl.extractActiveMenu("入口菜单=9150（公告→发布 / 管理；旧地址 /system/notice 保留）", index));
        assertEquals("/ai/assistant-caps",
            SysMenuServiceImpl.extractActiveMenu("助手写操作审计；入口菜单=12063（能力中心→打开完整审计）", index));
        assertEquals("/ai/assistant-admin",
            SysMenuServiceImpl.extractActiveMenu("转换工人 / 队列 / 最近任务；入口菜单=11927（管理→文档转换）", index));
        assertEquals("/tenant/account-billing",
            SysMenuServiceImpl.extractActiveMenu("钱包账变流水审计；入口菜单=9067（账户与账单→钱包流水页签）", index));
        assertEquals("/risk/dashboard",
            SysMenuServiceImpl.extractActiveMenu("L3/L4 可逆安全处置；入口菜单=9081（风控大盘→自动处置）", index));
        assertEquals("/system",
            SysMenuServiceImpl.extractActiveMenu("入口菜单=1（头像菜单→部署形态；原系统设置入口仍保留）", index),
            "入口是顶层目录 M 时，activeMenu 为目录自身路由 /system");
        assertEquals("/ai",
            SysMenuServiceImpl.extractActiveMenu("入口菜单=11930（AI 助手→记忆/能力中心/管理；旧会话地址仍可直达）", index));
    }

    @Test
    void 异常输入_缺失入口或成环或类型不对_一律返回null不抛异常() {
        Map<Long, SysMenu> index = menuIndex(
            menu(10, 20, SystemConstants.TYPE_MENU, "a", "环A"),
            menu(20, 10, SystemConstants.TYPE_DIR, "b", "环B"),
            menu(50, 99, SystemConstants.TYPE_MENU, "orphan", "孤儿"),
            menu(30, 1, SystemConstants.TYPE_LABEL, "", "F按钮"),
            menu(40, 1, "F", "", "权限点"));

        assertNull(SysMenuServiceImpl.extractActiveMenu(null, index));
        assertNull(SysMenuServiceImpl.extractActiveMenu("", index));
        assertNull(SysMenuServiceImpl.extractActiveMenu("   ", index));
        assertNull(SysMenuServiceImpl.extractActiveMenu("用户管理菜单", index), "普通说明文字不再被当成 activeMenu");
        assertNull(SysMenuServiceImpl.extractActiveMenu("入口菜单=abc", index));
        assertNull(SysMenuServiceImpl.extractActiveMenu("入口菜单=999", index), "入口菜单不存在返回 null");
        assertNull(SysMenuServiceImpl.extractActiveMenu("入口菜单=999999999999999999999999", index),
            "超出 long 范围的入口 id 也不能抛异常");
        assertNull(SysMenuServiceImpl.extractActiveMenu("入口菜单=10", index), "父链成环返回 null");
        assertNull(SysMenuServiceImpl.extractActiveMenu("入口菜单=50", index), "父节点缺失返回 null");
        assertNull(SysMenuServiceImpl.extractActiveMenu("入口菜单=30", index), "L 文字分隔不是 M/C");
        assertNull(SysMenuServiceImpl.extractActiveMenu("入口菜单=40", index), "F 权限行不是 M/C");
        assertNull(SysMenuServiceImpl.extractActiveMenu("入口菜单=9150", null), "菜单 Map 为空也不抛异常");
    }

    @Test
    void indexMenus_根列表混入null_不抛异常且其余菜单照常入索引() {
        SysMenu root = menu(10, 0, SystemConstants.TYPE_DIR, "system", "系统");

        Map<Long, SysMenu> index = SysMenuServiceImpl.indexMenus(java.util.Arrays.asList(null, root));

        assertEquals(1, index.size());
        org.junit.jupiter.api.Assertions.assertSame(root, index.get(10L));
    }

    @Test
    void buildMenus_把提取的activeMenu传给MetaVo_普通菜单保持无activeMenu() {
        SysMenu system = menu(1, 0, SystemConstants.TYPE_DIR, "system", "系统");
        SysMenu role = menu(101, 1, SystemConstants.TYPE_MENU, "role", "角色管理");
        role.setRemark("角色管理菜单");
        SysMenu assign = menu(130, 1, SystemConstants.TYPE_MENU, "role-auth/user/:roleId", "分配用户");
        assign.setVisible("1");
        assign.setRemark("/system/role；入口菜单=101（角色管理→分配用户）");
        system.setChildren(new ArrayList<>(List.of(role, assign)));

        SysMenu ai = menu(11930, 0, SystemConstants.TYPE_DIR, "ai", "AI 助手");
        SysMenu caps = menu(12063, 11930, SystemConstants.TYPE_MENU, "assistant-caps", "能力中心");
        caps.setRemark("能力中心");
        SysMenu audit = menu(11936, 11930, SystemConstants.TYPE_MENU, "assistant-audit", "写操作审计");
        audit.setVisible("1");
        audit.setRemark("助手写操作审计；入口菜单=12063（能力中心→打开完整审计）");
        ai.setChildren(new ArrayList<>(List.of(caps, audit)));

        List<RouterVo> routers = service.buildMenus(List.of(system, ai));

        assertEquals("/system/role", findRouter(routers, 130).getMeta().getActiveMenu());
        assertNull(findRouter(routers, 101).getMeta().getActiveMenu(), "普通菜单 remark 不再被当成 activeMenu");
        assertNull(findRouter(routers, 1).getMeta().getActiveMenu());
        assertEquals("/ai/assistant-caps", findRouter(routers, 11936).getMeta().getActiveMenu(),
            "入口菜单=12063 推导出 /ai/assistant-caps 并写入 MetaVo");
        assertNull(findRouter(routers, 12063).getMeta().getActiveMenu());
        assertNull(findRouter(routers, 11930).getMeta().getActiveMenu());
    }

    private static RouterVo findRouter(List<RouterVo> routers, long id) {
        RouterVo found = findRouter(routers, id, Long.toString(id));
        if (found == null) {
            throw new AssertionError("没找到菜单 " + id + " 的路由");
        }
        return found;
    }

    private static RouterVo findRouter(List<RouterVo> routers, long id, String suffix) {
        if (routers == null) {
            return null;
        }
        for (RouterVo router : routers) {
            if (router.getName() != null && router.getName().endsWith(suffix)) {
                return router;
            }
            RouterVo child = findRouter(router.getChildren(), id, suffix);
            if (child != null) {
                return child;
            }
        }
        return null;
    }

    private static SysMenu menu(long id, long parentId, String type, String path, String name) {
        SysMenu menu = new SysMenu();
        menu.setMenuId(id);
        menu.setParentId(parentId);
        menu.setMenuType(type);
        menu.setPath(path);
        menu.setMenuName(name);
        menu.setIcon("#");
        menu.setVisible("0");
        menu.setStatus("0");
        menu.setIsFrame("1");
        menu.setIsCache("0");
        menu.setRemark(name + "菜单");
        return menu;
    }

    private static Map<Long, SysMenu> menuIndex(SysMenu... menus) {
        Map<Long, SysMenu> index = new LinkedHashMap<>();
        for (SysMenu m : menus) {
            index.put(m.getMenuId(), m);
        }
        return index;
    }
}

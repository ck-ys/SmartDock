package com.smartdock.shared.module.support;

import org.dromara.system.domain.SysMenu;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * 菜单按模块过滤：关着的模块的菜单不进路由，变空的目录一并去掉，核心菜单原样保留。
 *
 * <p>流程和 {@code SysMenuServiceImpl.selectMenuTreeByUserId} 里一样：平铺菜单 → 去掉关着的模块 → 按父子关系搭树 → 去掉空目录。</p>
 *
 * <p>变异验证（2026-12-14）：把 dropClosed 的判断取反 → 「只去掉关着的模块」变红；
 * 去掉 dropEmptyDirectories 的递归 → 「核心目录套核心目录、里面只有业务页面」变红。
 * （第一轮变异这条没红：上面几条用例里变空的目录自己就带着被关模块的标签，在 dropClosed 那一步已经没了，
 *   根本没走到「递归清空目录」——只有「目录是核心的、里面装的全是业务页面」才会留下一个空壳。）</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleMenuTreeTest {

    @Test
    void 没有模块关闭_原样返回同一个列表() {
        List<SysMenu> flat = List.of(page(1, 0, "core"), page(100, 1, "profile"));

        assertSame(flat, ModuleMenuTree.dropClosed(flat, Set.of()));
    }

    @Test
    void 只去掉关着的模块_核心与没标的都保留() {
        List<SysMenu> flat = List.of(page(1, 0, "core"), page(100, 1, "profile"), page(101, 1, "profile"),
            page(200, 1, "billing"), page(201, 1, "billing"), page(300, 1, "risk"), page(400, 1, null));

        List<SysMenu> kept = ModuleMenuTree.dropClosed(flat, Set.of("billing"));

        assertEquals(List.of(1L, 100L, 101L, 300L, 400L), ids(kept));
    }

    @Test
    void 变空的目录去掉_还有菜单的目录留着() {
        List<SysMenu> tree = routeTree(List.of(
            dir(9000, "mission", page(9001, 9000, "mission")),
            dir(9080, "risk", page(9101, 9080, "file_security"), page(9081, 9080, "risk"))),
            Set.of("mission", "file_security"));

        assertEquals(List.of(9080L), ids(tree), "任务中心的菜单全被去掉后，空目录也消失");
        assertEquals(List.of(9081L), ids(tree.get(0).getChildren()), "风控目录里还剩风控自己的页面");
    }

    @Test
    void 里层目录空了_外层也跟着消失() {
        List<SysMenu> tree = routeTree(List.of(
            dir(12000, "profile", dir(12010, "profile", page(12011, 12010, "profile"))),
            dir(1, "core", page(100, 1, "core"))),
            Set.of("profile"));

        assertEquals(List.of(1L), ids(tree));
        assertEquals(List.of(100L), ids(tree.get(0).getChildren()));
    }

    @Test
    void 核心目录套核心目录_里面只有一个业务页面_页面去掉后两层目录都要清() {
        // 目录是核心的（关不掉），里面只装了一个画像页面：画像关了以后里层目录变空 → 必须先清里层，
        // 外层才会跟着变空。不递归的话里层空目录会留在树上——侧边栏出现一个点开什么都没有的标题
        List<SysMenu> tree = routeTree(List.of(
            dir(1, "core", dir(12010, "core", page(12011, 12010, "profile")), page(100, 1, "core"))),
            Set.of("profile"));

        assertEquals(List.of(1L), ids(tree), "外层还有自己的页面，留着");
        assertEquals(List.of(100L), ids(tree.get(0).getChildren()), "只剩业务页面的里层目录一并消失");
    }

    @Test
    void 核心目录套核心目录_里面只有业务页面_外层没有别的_两层都不留() {
        List<SysMenu> tree = routeTree(List.of(
            dir(1, "core", dir(12010, "core", page(12011, 12010, "profile")))),
            Set.of("profile"));

        assertEquals(List.of(), ids(tree));
    }

    @Test
    void 外层是核心目录_里面只有业务子目录_只去掉里层() {
        List<SysMenu> tree = routeTree(List.of(
            dir(1, "core", dir(9000, "mission", page(9001, 9000, "mission")), page(100, 1, "core"))),
            Set.of("mission"));

        assertEquals(List.of(1L), ids(tree));
        assertEquals(List.of(100L), ids(tree.get(0).getChildren()), "外层还有自己的页面，留着；里面的任务子目录没了");
    }

    @Test
    void 页面菜单即使没有子节点也不当目录删() {
        List<SysMenu> tree = routeTree(List.of(dir(1, "core", page(100, 1, "core"))), Set.of());

        assertEquals(List.of(1L), ids(tree));
        assertEquals(List.of(100L), ids(tree.get(0).getChildren()));
        assertEquals("C", tree.get(0).getChildren().get(0).getMenuType());
    }

    /** 平铺菜单 → 去掉关着的模块 → 搭成树 → 去掉空目录 */
    private static List<SysMenu> routeTree(List<SysMenu> flat, Set<String> closedKeys) {
        List<SysMenu> all = new ArrayList<>();
        flatten(flat, all);
        List<SysMenu> kept = new ArrayList<>(ModuleMenuTree.dropClosed(all, closedKeys));
        for (SysMenu menu : kept) {
            menu.setChildren(new ArrayList<>());
        }
        List<SysMenu> tree = new ArrayList<>();
        for (SysMenu menu : kept) {
            if (menu.getParentId() == 0L) {
                tree.add(menu);
            } else {
                parent(kept, menu.getParentId()).getChildren().add(menu);
            }
        }
        ModuleMenuTree.dropEmptyDirectories(tree);
        return tree;
    }

    private static void flatten(List<SysMenu> menus, List<SysMenu> out) {
        for (SysMenu menu : menus) {
            out.add(menu);
            if (menu.getChildren() != null) {
                flatten(menu.getChildren(), out);
            }
        }
    }

    private static SysMenu parent(List<SysMenu> menus, long parentId) {
        return menus.stream().filter(m -> m.getMenuId() == parentId).findFirst().orElseThrow();
    }

    private static List<Long> ids(List<SysMenu> menus) {
        return menus.stream().map(SysMenu::getMenuId).toList();
    }

    private static SysMenu dir(long id, String moduleKey, SysMenu... children) {
        SysMenu dir = menu(id, "M", moduleKey);
        for (SysMenu child : children) {
            child.setParentId(id);
            dir.getChildren().add(child);
        }
        return dir;
    }

    private static SysMenu page(long id, long parentId, String moduleKey) {
        SysMenu page = menu(id, "C", moduleKey);
        page.setParentId(parentId);
        return page;
    }

    private static SysMenu menu(long id, String type, String moduleKey) {
        SysMenu menu = new SysMenu();
        menu.setMenuId(id);
        menu.setParentId(0L);
        menu.setMenuType(type);
        menu.setModuleKey(moduleKey);
        menu.setChildren(new ArrayList<>());
        return menu;
    }
}

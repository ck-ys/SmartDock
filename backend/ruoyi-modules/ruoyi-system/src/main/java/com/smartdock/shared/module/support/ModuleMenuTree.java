package com.smartdock.shared.module.support;

import org.dromara.common.core.constant.SystemConstants;
import org.dromara.system.domain.SysMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 菜单按模块过滤：关着的模块，它的菜单不进路由。
 *
 * <p>只用在「给某个用户生成侧边栏路由」这一处。菜单管理页、角色授权树、套餐编辑器看到的仍是全量菜单——
 * 否则模块关着的时候保存一次角色，那些菜单的授权就被删掉了，再打开也回不来。</p>
 *
 * @author smartdock
 */
public final class ModuleMenuTree {

    private ModuleMenuTree() {
    }

    /**
     * 从平铺的菜单列表里去掉关着的模块的菜单。module_key 为空的按 core 处理（迁移前的老库不会走到这里：
     * SchemaGuard 会先拦住）。
     */
    public static List<SysMenu> dropClosed(List<SysMenu> flat, Set<String> closedKeys) {
        if (closedKeys.isEmpty()) {
            return flat;
        }
        List<SysMenu> kept = new ArrayList<>();
        for (SysMenu menu : flat) {
            String key = menu.getModuleKey();
            // module_key 为空按 core 处理。不能用 contains(null) 去问：不可变集合（Set.of）会直接抛空指针
            if (key == null || !closedKeys.contains(key)) {
                kept.add(menu);
            }
        }
        return kept;
    }

    /**
     * 去掉因为上面那一步变空的目录：目录下面一个菜单都不剩时，侧边栏不该留一个点开什么都没有的标题。
     */
    public static void dropEmptyDirectories(List<SysMenu> tree) {
        for (SysMenu menu : tree) {
            List<SysMenu> children = menu.getChildren();
            if (children != null) {
                dropEmptyDirectories(children);
            }
        }
        tree.removeIf(menu -> SystemConstants.TYPE_DIR.equals(menu.getMenuType())
            && (menu.getChildren() == null || menu.getChildren().isEmpty()));
    }
}

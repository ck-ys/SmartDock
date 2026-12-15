package org.dromara.system.service.impl;

import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import com.smartdock.shared.module.support.ModuleMenuTree;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.SysMenu;
import org.dromara.system.mapper.SysMenuMapper;
import org.dromara.system.mapper.SysRoleMapper;
import org.dromara.system.mapper.SysRoleMenuMapper;
import org.dromara.system.mapper.SysTenantPackageMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 「关着的业务模块，菜单不进侧边栏」这一处接线的端到端单测：真实 Service 方法 + 假的菜单表 + 假的模块状态。
 *
 * <p>钉三件事：按模块过滤 + 变空的目录消失；状态读不出来时业务菜单先不露（核心菜单照常）；
 * 全部开着时原样返回。菜单管理 / 角色授权用的全量查询不走这条路（那里需要 Spring 容器做对象转换，这里不测）。</p>
 *
 * <p>变异验证（2026-12-14）：把 {@code selectMenuTreeByUserId} 里的 dropClosed 那行去掉 → 「关着的模块不进侧边栏」变红；
 * 把 dropEmptyDirectories 那行去掉 → 「超管」用例里只剩业务页面的「账户」目录留在树上，变红。
 * （第一轮变异这条没红：原来的菜单表里每个目录都带着自己模块的标签，关模块时目录在 dropClosed 那一步就没了，
 *   根本不会「变空」。所以菜单表里加了两处核心目录：「账户」下面只有一个计费页面、
 *   「系统管理」下面的核心子目录里只有一个画像页面——关掉对应模块后它们才会真的变空。）</p>
 *
 * @author smartdock
 */
@Tag("local")
class SysMenuModuleFilterTest {

    private static final String T = "000000";

    private final SysMenuMapper baseMapper = mock(SysMenuMapper.class);
    private final ModuleGate gate = mock(ModuleGate.class);
    // owner 判据在菜单过滤里只影响「看全部菜单」，本测试的用户不是部署 owner（默认 false）
    private final SysMenuServiceImpl service = new SysMenuServiceImpl(baseMapper, mock(SysRoleMapper.class),
        mock(SysRoleMenuMapper.class), mock(SysTenantPackageMapper.class), gate,
        mock(DeploymentService.class));

    /** 一份缩小的菜单表：系统（核心）、画像与分析目录（画像）、任务中心（任务）、钱包（计费）；
     *  另有两处「核心目录里只装业务页面」：账户 → 钱包页（计费）、系统管理 → 报表子目录 → 报表页（画像） */
    private static List<SysMenu> menus() {
        List<SysMenu> all = new ArrayList<>();
        all.add(menu(1, 0, "M", "core"));
        all.add(menu(100, 1, "C", "core"));
        all.add(menu(11950, 1, "M", "core"));
        all.add(menu(11951, 11950, "C", "profile"));
        all.add(menu(12000, 0, "M", "profile"));
        all.add(menu(11901, 12000, "C", "profile"));
        all.add(menu(9000, 0, "M", "mission"));
        all.add(menu(9001, 9000, "C", "mission"));
        all.add(menu(9067, 0, "M", "billing"));
        all.add(menu(9068, 9067, "C", "billing"));
        all.add(menu(11930, 0, "M", "core"));
        all.add(menu(11931, 11930, "C", "core"));
        all.add(menu(11940, 0, "M", "core"));
        all.add(menu(11941, 11940, "C", "billing"));
        return all;
    }

    private static SysMenu byId(List<SysMenu> menus, long id) {
        return menus.stream().filter(m -> m.getMenuId() == id).findFirst().orElseThrow();
    }

    @Test
    void 超管_关着的模块不进侧边栏_变空的目录消失() {
        when(baseMapper.selectMenuTreeAll()).thenReturn(menus());
        try (MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(T);
            when(gate.closedModuleKeys(T)).thenReturn(Set.of(ModuleKeys.BILLING, ModuleKeys.MISSION));

            List<SysMenu> tree = service.selectMenuTreeByUserId(1L);

            assertEquals(List.of(1L, 12000L, 11930L), ids(tree),
                "系统、画像与分析、AI 助手留着；任务中心和钱包没了；「账户」里唯一的钱包页没了，目录跟着消失");
            assertEquals(List.of(11901L), ids(tree.get(1).getChildren()));
            assertEquals(List.of(11931L), ids(tree.get(2).getChildren()));
            assertEquals(List.of(100L, 11950L), ids(tree.get(0).getChildren()), "系统管理下面：用户管理 + 报表子目录（画像开着）");
            assertEquals(List.of(11951L), ids(byId(tree.get(0).getChildren(), 11950L).getChildren()));
        }
    }

    @Test
    void 普通用户_同样按模块过滤() {
        when(baseMapper.selectList(any())).thenAnswer(inv -> menus());
        when(baseMapper.buildMenuByUserSql(anyLong())).thenReturn("select menu_id from sys_role_menu");
        try (MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(T);
            when(gate.closedModuleKeys(T)).thenReturn(Set.of(ModuleKeys.PROFILE));

            List<SysMenu> tree = service.selectMenuTreeByUserId(5L);

            assertEquals(List.of(1L, 9000L, 9067L, 11930L, 11940L), ids(tree), "画像关着 → 画像与分析目录整个消失");
            assertEquals(List.of(9001L), ids(tree.get(1).getChildren()));
            assertEquals(List.of(11941L), ids(tree.get(4).getChildren()), "计费开着，「账户」目录留着");
            assertEquals(List.of(100L), ids(tree.get(0).getChildren()),
                "系统管理下面的报表子目录里只有画像页面：页面没了 → 子目录变空 → 一并清掉（里层空了才看得出递归）");
        }
    }

    @Test
    void 状态读不出来_业务菜单先不露_核心照常() {
        when(baseMapper.selectMenuTreeAll()).thenReturn(menus());
        try (MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(T);
            when(gate.closedModuleKeys(T)).thenThrow(new ModuleGateException("down", new IllegalStateException("db")));

            List<SysMenu> tree = service.selectMenuTreeByUserId(1L);

            assertEquals(List.of(1L, 11930L), ids(tree), "五个业务模块的菜单全部不出现；只装业务页面的两处核心目录也清掉");
            assertEquals(List.of(100L), ids(tree.get(0).getChildren()));
        }
    }

    @Test
    void 五个模块都开着_原样返回() {
        when(baseMapper.selectMenuTreeAll()).thenReturn(menus());
        try (MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(T);
            when(gate.closedModuleKeys(T)).thenReturn(Set.of());

            List<SysMenu> tree = service.selectMenuTreeByUserId(1L);

            assertEquals(List.of(1L, 12000L, 9000L, 9067L, 11930L, 11940L), ids(tree));
            assertEquals(List.of(100L, 11950L), ids(tree.get(0).getChildren()));
        }
    }

    @Test
    void 过滤只在生成侧边栏这一处_纯函数本身不改调用方的列表() {
        List<SysMenu> flat = menus();

        List<SysMenu> kept = ModuleMenuTree.dropClosed(flat, Set.of(ModuleKeys.MISSION));

        assertEquals(14, flat.size(), "原列表不被改动");
        assertEquals(12, kept.size());
        verify(gate, never()).closedModuleKeys(any());
    }

    private static List<Long> ids(List<SysMenu> menus) {
        return menus.stream().map(SysMenu::getMenuId).toList();
    }

    private static SysMenu menu(long id, long parentId, String type, String moduleKey) {
        SysMenu menu = new SysMenu();
        menu.setMenuId(id);
        menu.setParentId(parentId);
        menu.setMenuType(type);
        menu.setModuleKey(moduleKey);
        menu.setOrderNum(0);
        return menu;
    }
}

package org.dromara.system.service.impl;

import com.smartdock.shared.demo.service.DemoAccountService;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.convert.Convert;
import cn.hutool.core.lang.tree.Tree;
import cn.hutool.core.util.ObjectUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleRegistry;
import com.smartdock.shared.module.support.ModuleMenuTree;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.Constants;
import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.StreamUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.core.utils.TreeBuildUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.SysMenu;
import org.dromara.system.domain.SysRole;
import org.dromara.system.domain.SysRoleMenu;
import org.dromara.system.domain.SysTenantPackage;
import org.dromara.system.domain.bo.SysMenuBo;
import org.dromara.system.domain.vo.MetaVo;
import org.dromara.system.domain.vo.RouterVo;
import org.dromara.system.domain.vo.SysMenuVo;
import org.dromara.system.mapper.SysMenuMapper;
import org.dromara.system.mapper.SysRoleMapper;
import org.dromara.system.mapper.SysRoleMenuMapper;
import org.dromara.system.mapper.SysTenantPackageMapper;
import org.dromara.system.service.ISysMenuService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 菜单 业务层处理
 *
 * @author Lion Li
 */
@Slf4j
@Service
public class SysMenuServiceImpl implements ISysMenuService {

    private final SysMenuMapper baseMapper;
    private final SysRoleMapper roleMapper;
    private final SysRoleMenuMapper roleMenuMapper;
    private final SysTenantPackageMapper tenantPackageMapper;
    private final ModuleGate moduleGate;
    private final DeploymentService deploymentService;
    private final DemoAccountService demoAccountService;

    /** 保留 6 参构造兼容既有单测：不注入演示账号服务时不做演示菜单收窄 */
    public SysMenuServiceImpl(SysMenuMapper baseMapper, SysRoleMapper roleMapper, SysRoleMenuMapper roleMenuMapper,
                              SysTenantPackageMapper tenantPackageMapper, ModuleGate moduleGate,
                              DeploymentService deploymentService) {
        this(baseMapper, roleMapper, roleMenuMapper, tenantPackageMapper, moduleGate, deploymentService, null);
    }

    @Autowired
    public SysMenuServiceImpl(SysMenuMapper baseMapper, SysRoleMapper roleMapper, SysRoleMenuMapper roleMenuMapper,
                              SysTenantPackageMapper tenantPackageMapper, ModuleGate moduleGate,
                              DeploymentService deploymentService, DemoAccountService demoAccountService) {
        this.baseMapper = baseMapper;
        this.roleMapper = roleMapper;
        this.roleMenuMapper = roleMenuMapper;
        this.tenantPackageMapper = tenantPackageMapper;
        this.moduleGate = moduleGate;
        this.deploymentService = deploymentService;
        this.demoAccountService = demoAccountService;
    }

    /** 管理员（账号 1 或部署 owner）看全部菜单；部署 owner 在 Solo / Shared 下就是平台管理员 */
    private boolean seesAllMenus(Long userId) {
        return LoginHelper.isSuperAdmin(userId) || deploymentService.isDeploymentOwner(userId);
    }

    /**
     * 根据用户查询系统菜单列表
     *
     * @param userId 用户ID
     * @return 菜单列表
     */
    @Override
    public List<SysMenuVo> selectMenuList(Long userId) {
        return selectMenuList(new SysMenuBo(), userId);
    }

    /**
     * 查询系统菜单列表
     *
     * @param menu 菜单信息
     * @return 菜单列表
     */
    @Override
    public List<SysMenuVo> selectMenuList(SysMenuBo menu, Long userId) {
        List<SysMenuVo> menuList;
        LambdaQueryWrapper<SysMenu> wrapper = new LambdaQueryWrapper<>();
        // 管理员显示所有菜单信息 不是管理员 按用户id过滤菜单
        if (!seesAllMenus(userId)) {
            // 通过用户id获取角色id 通过角色id获取菜单id 然后in菜单
            wrapper.inSql(SysMenu::getMenuId, baseMapper.buildMenuByUserSql(userId));
        }
        menuList = baseMapper.selectVoList(
            wrapper.like(StringUtils.isNotBlank(menu.getMenuName()), SysMenu::getMenuName, menu.getMenuName())
                .eq(StringUtils.isNotBlank(menu.getVisible()), SysMenu::getVisible, menu.getVisible())
                .eq(StringUtils.isNotBlank(menu.getStatus()), SysMenu::getStatus, menu.getStatus())
                .eq(StringUtils.isNotBlank(menu.getMenuType()), SysMenu::getMenuType, menu.getMenuType())
                .eq(ObjectUtil.isNotNull(menu.getParentId()), SysMenu::getParentId, menu.getParentId())
                .orderByAsc(SysMenu::getParentId)
                .orderByAsc(SysMenu::getOrderNum));
        return menuList;
    }

    /**
     * 根据用户ID查询权限
     *
     * @param userId 用户ID
     * @return 权限列表
     */
    @Override
    public Set<String> selectMenuPermsByUserId(Long userId) {
        return baseMapper.selectMenuPermsByUserId(userId);
    }

    /**
     * 根据角色ID查询权限
     *
     * @param roleId 角色ID
     * @return 权限列表
     */
    @Override
    public Set<String> selectMenuPermsByRoleId(Long roleId) {
        return baseMapper.selectMenuPermsByRoleId(roleId);
    }

    /**
     * 根据用户ID查询菜单
     *
     * @param userId 用户ID
     * @return 菜单列表
     */
    @Override
    public List<SysMenu> selectMenuTreeByUserId(Long userId) {
        List<SysMenu> menus;
        if (seesAllMenus(userId)) {
            menus = baseMapper.selectMenuTreeAll();
        } else {
            LambdaQueryWrapper<SysMenu> wrapper = new LambdaQueryWrapper<>();
            menus = baseMapper.selectList(
                wrapper.in(SysMenu::getMenuType, SystemConstants.TYPE_DIR, SystemConstants.TYPE_MENU,
                        SystemConstants.TYPE_LABEL)
                    .eq(SysMenu::getStatus, SystemConstants.NORMAL)
                    .inSql(SysMenu::getMenuId, baseMapper.buildMenuByUserSql(userId))
                    .orderByAsc(SysMenu::getParentId)
                    .orderByAsc(SysMenu::getOrderNum));
        }
        // 平台转向（2026-12-14）：关着的业务模块，菜单不进路由。只在这一处过滤——
        // 菜单管理 / 角色授权 / 套餐编辑仍看全量，否则模块关着时保存一次角色，授权就被删了
        menus = ModuleMenuTree.dropClosed(menus, closedModuleKeys());
        // 演示模式 Q7-1：演示账号业务后台菜单只留画像与分析 / 任务中心 / AI 助手
        if (demoAccountService != null && demoAccountService.isCurrentLoginDemo()) {
            menus = DemoAccountService.filterDemoMenus(menus);
        }
        List<SysMenu> tree = getChildPerms(menus, Constants.TOP_PARENT_ID);
        ModuleMenuTree.dropEmptyDirectories(tree);
        return tree;
    }

    /**
     * 当前租户关着的业务模块。状态读不出来时按全部关闭处理（fail-closed）：核心菜单照常出来，业务菜单先不露。
     */
    private Set<String> closedModuleKeys() {
        try {
            return moduleGate.closedModuleKeys(TenantHelper.getTenantId());
        } catch (ModuleGateException e) {
            log.error("读取业务模块状态失败，本次按全部关闭生成菜单", e);
            return new HashSet<>(ModuleRegistry.moduleKeys());
        }
    }

    /**
     * 根据角色ID查询菜单树信息
     *
     * @param roleId 角色ID
     * @return 选中菜单列表
     */
    @Override
    public List<Long> selectMenuListByRoleId(Long roleId) {
        SysRole role = roleMapper.selectById(roleId);
        return baseMapper.selectMenuListByRoleId(roleId, role.getMenuCheckStrictly());
    }

    /**
     * 根据租户套餐ID查询菜单树信息
     *
     * @param packageId 租户套餐ID
     * @return 选中菜单列表
     */
    @Override
    public List<Long> selectMenuListByPackageId(Long packageId) {
        SysTenantPackage tenantPackage = tenantPackageMapper.selectById(packageId);
        List<Long> menuIds = StringUtils.splitTo(tenantPackage.getMenuIds(), Convert::toLong);
        if (CollUtil.isEmpty(menuIds)) {
            return List.of();
        }
        List<Long> parentIds = null;
        if (tenantPackage.getMenuCheckStrictly()) {
            parentIds = baseMapper.selectObjs(new LambdaQueryWrapper<SysMenu>()
                .select(SysMenu::getParentId)
                .in(SysMenu::getMenuId, menuIds), x -> {
                return Convert.toLong(x);
            });
        }
        return baseMapper.selectObjs(new LambdaQueryWrapper<SysMenu>()
            .select(SysMenu::getMenuId)
            .in(SysMenu::getMenuId, menuIds)
            .notIn(CollUtil.isNotEmpty(parentIds), SysMenu::getMenuId, parentIds), x -> {
            return Convert.toLong(x);
        });
    }

    private static final Pattern ENTRY_MENU_PATTERN = Pattern.compile("入口菜单=(\\d+)");

    /**
     * 从 remark 提取隐藏页的入口高亮路径（2026-12-26）。
     *
     * <p>约定两类 remark：以 {@code /} 开头时取第一个分隔符（{@code ；}、{@code ;}、空白或
     * {@code 入口菜单=}）之前的路径；只含 {@code 入口菜单=<id>} 时从本次构建路由已查出的菜单 Map
     * 推导入口菜单完整路由路径（父级 path 逐层拼到根）。找不到、成环或入口不是 M/C 时返回 null，
     * 不抛异常。全程只用内存数据，不回查数据库（避免 N+1，且天然带当前租户/角色可见范围）。</p>
     */
    static String extractActiveMenu(String remark, Map<Long, SysMenu> menuById) {
        if (remark == null || remark.isBlank()) {
            return null;
        }
        String text = remark.trim();
        if (text.startsWith("/")) {
            int end = text.length();
            int entryAt = text.indexOf("入口菜单=");
            if (entryAt >= 0) {
                end = Math.min(end, entryAt);
            }
            int sep = text.indexOf('；');
            if (sep >= 0) {
                end = Math.min(end, sep);
            }
            sep = text.indexOf(';');
            if (sep >= 0) {
                end = Math.min(end, sep);
            }
            for (int i = 0; i < end; i++) {
                if (Character.isWhitespace(text.charAt(i))) {
                    end = i;
                    break;
                }
            }
            // text 已 trim 且以 / 开头，end 至少到首字符：截出来的必然是绝对路径
            return text.substring(0, end).trim();
        }
        Matcher matcher = ENTRY_MENU_PATTERN.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        long entryId;
        try {
            entryId = Long.parseLong(matcher.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
        return resolveEntryPath(entryId, menuById);
    }

    private static String resolveEntryPath(long entryId, Map<Long, SysMenu> menuById) {
        if (menuById == null) {
            return null;
        }
        SysMenu entry = menuById.get(entryId);
        if (entry == null) {
            return null;
        }
        String entryType = entry.getMenuType();
        if (!SystemConstants.TYPE_DIR.equals(entryType) && !SystemConstants.TYPE_MENU.equals(entryType)) {
            return null;
        }
        List<String> chain = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        SysMenu current = entry;
        while (current != null) {
            Long id = current.getMenuId();
            if (id != null && !visited.add(id)) {
                return null;
            }
            chain.add(current.getPath());
            Long parentId = current.getParentId();
            if (parentId == null || parentId == 0L) {
                break;
            }
            SysMenu parent = menuById.get(parentId);
            if (parent == null) {
                return null;
            }
            current = parent;
        }
        Collections.reverse(chain);
        List<String> segments = new ArrayList<>();
        for (String raw : chain) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String path = raw.trim();
            if ("#".equals(path) || path.startsWith("http://") || path.startsWith("https://")) {
                continue;
            }
            for (String segment : path.split("/")) {
                if (!segment.isBlank()) {
                    segments.add(segment);
                }
            }
        }
        if (segments.isEmpty()) {
            return null;
        }
        return "/" + String.join("/", segments);
    }

    /** 把本次要构建路由的菜单树摊平成 id -> menu，供 remark 里 入口菜单= 推导路径，避免额外查询。 */
    static Map<Long, SysMenu> indexMenus(List<SysMenu> menus) {
        Map<Long, SysMenu> index = new HashMap<>();
        if (CollUtil.isEmpty(menus)) {
            return index;
        }
        Deque<SysMenu> stack = new ArrayDeque<>();
        // ArrayDeque 不收 null：逐个入队并跳过，根列表混进 null 时下面的判空才走得通
        for (SysMenu root : menus) {
            if (root != null) {
                stack.add(root);
            }
        }
        while (!stack.isEmpty()) {
            SysMenu menu = stack.pop();
            if (menu == null) {
                continue;
            }
            if (menu.getMenuId() != null) {
                index.put(menu.getMenuId(), menu);
            }
            List<SysMenu> children = menu.getChildren();
            if (CollUtil.isNotEmpty(children)) {
                for (SysMenu child : children) {
                    if (child != null) {
                        stack.push(child);
                    }
                }
            }
        }
        return index;
    }

    /**
     * 构建前端路由所需要的菜单
     * 路由name命名规则 path首字母转大写 + id
     *
     * @param menus 菜单列表
     * @return 路由列表
     */
    @Override
    public List<RouterVo> buildMenus(List<SysMenu> menus) {
        return buildMenus(menus, indexMenus(menus));
    }

    private List<RouterVo> buildMenus(List<SysMenu> menus, Map<Long, SysMenu> menuById) {
        List<RouterVo> routers = new LinkedList<>();
        for (SysMenu menu : menus) {
            String name = menu.getRouteName() + menu.getMenuId();
            RouterVo router = new RouterVo();
            router.setHidden("1".equals(menu.getVisible()));
            router.setName(name);
            router.setPath(menu.getRouterPath());
            router.setComponent(menu.getComponentInfo());
            router.setQuery(menu.getQueryParam());
            MetaVo meta = new MetaVo(menu.getMenuName(), menu.getIcon(), StringUtils.equals("1", menu.getIsCache()), menu.getPath(),
                extractActiveMenu(menu.getRemark(), menuById));
            meta.setMenuType(menu.getMenuType());
            router.setMeta(meta);
            List<SysMenu> cMenus = menu.getChildren();
            if (CollUtil.isNotEmpty(cMenus) && SystemConstants.TYPE_DIR.equals(menu.getMenuType())) {
                router.setAlwaysShow(true);
                router.setRedirect("noRedirect");
                router.setChildren(buildMenus(cMenus, menuById));
            } else if (menu.isMenuFrame()) {
                String frameName = StringUtils.capitalize(menu.getPath()) + menu.getMenuId();
                router.setMeta(null);
                List<RouterVo> childrenList = new ArrayList<>();
                RouterVo children = new RouterVo();
                children.setPath(menu.getPath());
                children.setComponent(menu.getComponent());
                children.setName(frameName);
                children.setMeta(new MetaVo(menu.getMenuName(), menu.getIcon(), StringUtils.equals("1", menu.getIsCache()), menu.getPath(),
                    extractActiveMenu(menu.getRemark(), menuById)));
                children.setQuery(menu.getQueryParam());
                childrenList.add(children);
                router.setChildren(childrenList);
            } else if (menu.getParentId().equals(Constants.TOP_PARENT_ID) && menu.isInnerLink()) {
                router.setMeta(new MetaVo(menu.getMenuName(), menu.getIcon()));
                router.setPath("/");
                List<RouterVo> childrenList = new ArrayList<>();
                RouterVo children = new RouterVo();
                String routerPath = SysMenu.innerLinkReplaceEach(menu.getPath());
                String innerLinkName = StringUtils.capitalize(routerPath) + menu.getMenuId();
                children.setPath(routerPath);
                children.setComponent(SystemConstants.INNER_LINK);
                children.setName(innerLinkName);
                children.setMeta(new MetaVo(menu.getMenuName(), menu.getIcon(), menu.getPath()));
                childrenList.add(children);
                router.setChildren(childrenList);
            }
            routers.add(router);
        }
        return routers;
    }

    /**
     * 构建前端所需要下拉树结构
     *
     * @param menus 菜单列表
     * @return 下拉树结构列表
     */
    @Override
    public List<Tree<Long>> buildMenuTreeSelect(List<SysMenuVo> menus) {
        if (CollUtil.isEmpty(menus)) {
            return CollUtil.newArrayList();
        }
        return TreeBuildUtils.build(menus, (menu, tree) -> {
            Tree<Long> menuTree = tree.setId(menu.getMenuId())
                .setParentId(menu.getParentId())
                .setName(menu.getMenuName())
                .setWeight(menu.getOrderNum());
            menuTree.put("menuType", menu.getMenuType());
            menuTree.put("icon", menu.getIcon());
            menuTree.put("visible", menu.getVisible());
            menuTree.put("status", menu.getStatus());
        });
    }

    /**
     * 根据菜单ID查询信息
     *
     * @param menuId 菜单ID
     * @return 菜单信息
     */
    @Override
    public SysMenuVo selectMenuById(Long menuId) {
        return baseMapper.selectVoById(menuId);
    }

    /**
     * 是否存在菜单子节点
     *
     * @param menuId 菜单ID
     * @return 结果
     */
    @Override
    public boolean hasChildByMenuId(Long menuId) {
        return baseMapper.exists(new LambdaQueryWrapper<SysMenu>().eq(SysMenu::getParentId, menuId));
    }

    /**
     * 是否存在菜单子节点
     *
     * @param menuIds 菜单ID串
     * @return 结果
     */
    @Override
    public boolean hasChildByMenuId(List<Long> menuIds) {
        return baseMapper.exists(new LambdaQueryWrapper<SysMenu>().in(SysMenu::getParentId, menuIds).notIn(SysMenu::getMenuId, menuIds));
    }

    /**
     * 查询菜单使用数量
     *
     * @param menuId 菜单ID
     * @return 结果
     */
    @Override
    public boolean checkMenuExistRole(Long menuId) {
        return roleMenuMapper.exists(new LambdaQueryWrapper<SysRoleMenu>().eq(SysRoleMenu::getMenuId, menuId));
    }

    /**
     * 新增保存菜单信息
     *
     * @param bo 菜单信息
     * @return 结果
     */
    @Override
    public int insertMenu(SysMenuBo bo) {
        SysMenu menu = MapstructUtils.convert(bo, SysMenu.class);
        return baseMapper.insert(menu);
    }

    /**
     * 修改保存菜单信息
     *
     * @param bo 菜单信息
     * @return 结果
     */
    @Override
    public int updateMenu(SysMenuBo bo) {
        SysMenu menu = MapstructUtils.convert(bo, SysMenu.class);
        return baseMapper.updateById(menu);
    }

    /**
     * 删除菜单管理信息
     *
     * @param menuId 菜单ID
     * @return 结果
     */
    @Override
    public int deleteMenuById(Long menuId) {
        return baseMapper.deleteById(menuId);
    }

    /**
     * 批量删除菜单管理信息
     *
     * @param menuIds 菜单ID串
     * @return 结果
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteMenuById(List<Long> menuIds) {
        baseMapper.deleteByIds(menuIds);
        roleMenuMapper.deleteByMenuIds(menuIds);
    }

    /**
     * 校验菜单名称是否唯一
     *
     * @param menu 菜单信息
     * @return 结果
     */
    @Override
    public boolean checkMenuNameUnique(SysMenuBo menu) {
        boolean exist = baseMapper.exists(new LambdaQueryWrapper<SysMenu>()
            .eq(SysMenu::getMenuName, menu.getMenuName())
            .eq(SysMenu::getParentId, menu.getParentId())
            .ne(ObjectUtil.isNotNull(menu.getMenuId()), SysMenu::getMenuId, menu.getMenuId()));
        return !exist;
    }

    /**
     * 校验路由名称是否唯一
     *
     * @param menuBo 菜单信息
     * @return 结果
     */
    @Override
    public boolean checkRouteConfigUnique(SysMenuBo menuBo) {
        SysMenu menu = MapstructUtils.convert(menuBo, SysMenu.class);
        if (SystemConstants.TYPE_BUTTON.equals(menu.getMenuType())) {
            return true;
        }
        long menuId = ObjectUtil.isNull(menu.getMenuId()) ? -1L : menu.getMenuId();
        Long parentId = menu.getParentId();
        String path = menu.getPath();
        String routeName = StringUtils.isEmpty(menu.getRouteName()) ? path : menu.getRouteName();
        List<SysMenu> sysMenuList = baseMapper.selectList(
            new LambdaQueryWrapper<SysMenu>()
                .in(SysMenu::getMenuType, SystemConstants.TYPE_DIR, SystemConstants.TYPE_MENU)
                .and(w ->
                    w.eq(SysMenu::getPath, path).or().eq(SysMenu::getPath, routeName)
                ));
        for (SysMenu sysMenu : sysMenuList) {
            if (!sysMenu.getMenuId().equals(menuId)) {
                Long dbParentId = sysMenu.getParentId();
                String dbPath = sysMenu.getPath();
                String dbRouteName = StringUtils.isEmpty(sysMenu.getRouteName()) ? dbPath : sysMenu.getRouteName();
                if (StringUtils.equalsAnyIgnoreCase(path, dbPath) && parentId.equals(dbParentId)) {
                    log.warn("[同级路由冲突] 同级下已存在相同路由路径 '{}'，冲突菜单：{}", dbPath, sysMenu.getMenuName());
                    return false;
                } else if (StringUtils.equalsAnyIgnoreCase(path, dbPath)
                    && Constants.TOP_PARENT_ID.equals(parentId)
                    && Constants.TOP_PARENT_ID.equals(dbParentId)) {
                    log.warn("[根目录路由冲突] 根目录下路由 '{}' 必须唯一，已被菜单 '{}' 占用", path, sysMenu.getMenuName());
                    return false;
                } else if (StringUtils.equalsAnyIgnoreCase(routeName, dbRouteName)
                    && sysMenu.getMenuType().equals(menu.getMenuType())) {
                    log.warn("[路由名称冲突] 路由名称 '{}' 需全局唯一，已被菜单 '{}' 使用", routeName, sysMenu.getMenuName());
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 根据父节点的ID获取所有子节点
     *
     * @param list     分类表
     * @param parentId 传入的父节点ID
     * @return String
     */
    private List<SysMenu> getChildPerms(List<SysMenu> list, Long parentId) {
        List<SysMenu> returnList = new ArrayList<>();
        for (SysMenu t : list) {
            // 一、根据传入的某个父节点ID,遍历该父节点的所有子节点
            if (t.getParentId().equals(parentId)) {
                recursionFn(list, t);
                returnList.add(t);
            }
        }
        return returnList;
    }

    /**
     * 递归列表
     */
    private void recursionFn(List<SysMenu> list, SysMenu t) {
        // 得到子节点列表
        List<SysMenu> childList = StreamUtils.filter(list, n -> n.getParentId().equals(t.getMenuId()));
        t.setChildren(childList);
        for (SysMenu tChild : childList) {
            // 判断是否有子节点
            if (list.stream().anyMatch(n -> n.getParentId().equals(tChild.getMenuId()))) {
                recursionFn(list, tChild);
            }
        }
    }

}

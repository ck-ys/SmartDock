import { describe, expect, it } from 'vitest';
import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { RouteRecordRaw } from 'vue-router';
import { countGroupItems, findAncestorChain, findMenuItemByPath, groupIndex, isHashGroupItem, isLabelItem, resolveMenuPath } from './sidebarMenu';
import { buildMemberSidebarRoutes, getSidebarRoutersForUser, isMemberOnly, memberGroupTitleForPath, resolveNavType } from './memberNav';
import { NavTypeEnum } from '@/enums/NavTypeEnum';

const read = (rel: string) => readFileSync(resolve(__dirname, rel), 'utf8');

/** 模拟迁移后的后端菜单树（仅测试需要的片段） */
const adminTree = (): RouteRecordRaw[] =>
  [
    { path: '/index', meta: { title: '首页', menuType: 'C' } },
    {
      path: '/tenant',
      meta: { title: '平台运营', menuType: 'M' },
      alwaysShow: true,
      children: [
        { path: 'ai-config', meta: { title: 'AI 模型与钥匙', menuType: 'C' } },
        { path: 'ai-usage', meta: { title: '用量与成本', menuType: 'C' } },
        { path: 'hidden-bill', hidden: true, meta: { title: '隐藏账单', menuType: 'C' } }
      ]
    },
    {
      path: '/ai',
      meta: { title: 'AI 助手', menuType: 'M' },
      alwaysShow: true,
      children: [
        { path: 'memory', meta: { title: '记忆', menuType: 'C' } },
        { path: 'assistant-caps', meta: { title: '能力中心', menuType: 'C' } },
        { path: 'assistant', hidden: true, meta: { title: '会话', menuType: 'C' } }
      ]
    },
    {
      path: '/smartdock',
      meta: { title: '任务中心', menuType: 'M' },
      alwaysShow: true,
      children: [
        { path: 'todo', meta: { title: '我的待办', menuType: 'C' } },
        { path: 'my-notice', meta: { title: '我的消息', menuType: 'C' } },
        { path: 'dashboard', meta: { title: '数据看板', menuType: 'C' } }
      ]
    },
    {
      path: '/system',
      meta: { title: '系统', menuType: 'M' },
      alwaysShow: true,
      children: [
        { path: '#', meta: { title: '旧文字标签', menuType: 'L' } },
        {
          path: '#',
          meta: { title: '后台管理', menuType: 'M' },
          alwaysShow: true,
          children: [
            { path: 'user', meta: { title: '用户管理', menuType: 'C' } },
            { path: 'role', meta: { title: '角色管理', menuType: 'C' } }
          ]
        },
        {
          path: '#',
          meta: { title: '支持与反馈', menuType: 'M' },
          alwaysShow: true,
          children: [
            { path: 'announcement', meta: { title: '公告', menuType: 'C' } },
            { path: 'changelog', meta: { title: '更新日志', menuType: 'C' } },
            { path: 'feedback', meta: { title: '反馈', menuType: 'C' } }
          ]
        },
        { path: 'ai-usage-admin-only', hidden: false, meta: { title: '平台设置', menuType: 'C' } },
        { path: 'settings', hidden: true, meta: { title: '部署形态', menuType: 'C' } }
      ]
    }
  ] as unknown as RouteRecordRaw[];

describe('侧栏分组纯函数（Q1-1）', () => {
  it('L 是静态标签；M path="#" 是可折叠小组而不是标签', () => {
    const system = adminTree().find((r) => r.path === '/system')!;
    const [label, group] = system.children!;
    expect(isLabelItem(label)).toBe(true);
    expect(isHashGroupItem(label)).toBe(false);
    expect(isHashGroupItem(group)).toBe(true);
    expect(isLabelItem(group)).toBe(false);
  });

  it('groupIndex 唯一且不以 / 开头、不是 URL 路径', () => {
    const system = adminTree().find((r) => r.path === '/system')!;
    const groups = system.children!.filter((c) => c.path === '#');
    const idx1 = groupIndex('/system', groups[1]);
    const idx2 = groupIndex('/system', groups[2]);
    expect(idx1).not.toBe(idx2);
    expect(idx1.startsWith('group:')).toBe(true);
    expect(idx1.startsWith('/')).toBe(false);
  });

  it('resolveMenuPath 支持绝对子路径、# 不占 URL 段', () => {
    expect(resolveMenuPath('user', '/system')).toBe('/system/user');
    expect(resolveMenuPath('/smartdock/todo', '/member-group')).toBe('/smartdock/todo');
    expect(resolveMenuPath('', '/system')).toBe('/system');
  });

  it('countGroupItems 只数可见非 L 页面', () => {
    const system = adminTree().find((r) => r.path === '/system')!;
    expect(countGroupItems(system.children)).toBe(6);
    expect(countGroupItems(system.children![1].children)).toBe(2);
  });

  it('findAncestorChain 只给出当前路由祖先链', () => {
    const tree = adminTree();
    expect(findAncestorChain(tree, '/system/user')).toEqual(['/system', groupIndex('/system', tree[4].children![1])]);
    expect(findAncestorChain(tree, '/tenant/ai-config')).toEqual(['/tenant']);
    expect(findAncestorChain(tree, '/index')).toEqual([]);
  });

  it('findMenuItemByPath 按绝对路径定位到分组内的页面', () => {
    expect(findMenuItemByPath(adminTree(), '/system/user')?.meta?.title).toBe('用户管理');
    expect(findMenuItemByPath(adminTree(), '/system/announcement')?.meta?.title).toBe('公告');
  });

  it('SidebarItem.vue 将 M/# 与 L 拆开，M/# 渲染 el-sub-menu 且带条目数', () => {
    const src = read('SidebarItem.vue');
    expect(src).toContain('isLabelItem');
    expect(src).toContain('isHashGroup');
    expect(src).toContain('groupIndex');
    expect(src).toContain('hashGroupCount');
    expect(src).not.toContain("item.meta?.menuType === 'L' || item.path === '#'");
  });
});

describe('成员轻量侧栏 memberNav（Q7-1）', () => {
  it('isMemberOnly 只对纯 member 角色为真', () => {
    expect(isMemberOnly(['member'])).toBe(true);
    expect(isMemberOnly(['member', 'admin'])).toBe(false);
    expect(isMemberOnly(['superadmin'])).toBe(false);
    expect(isMemberOnly([])).toBe(false);
  });

  it('纯成员得到 3 组 6 页（含绝对路径定位），不显示首页/记忆/能力中心/平台设置', () => {
    const result = getSidebarRoutersForUser(adminTree(), ['member']);
    const titles = result.map((g) => g.meta?.title);
    expect(titles).toEqual(['我的工作', '用量', '公告与帮助']);
    const childPaths = result.flatMap((g) => (g.children || []).map((c) => c.path));
    expect(childPaths).toEqual([
      '/smartdock/todo',
      '/smartdock/my-notice',
      '/smartdock/dashboard',
      '/tenant/ai-usage',
      '/system/announcement',
      '/system/changelog'
    ]);
    const allTitles = JSON.stringify(result);
    for (const forbidden of ['首页', '记忆', '能力中心', '会话', '平台设置', '部署形态']) {
      expect(allTitles).not.toContain(forbidden);
    }
    // 分组本身用 M + '#'（可折叠小组），子项是带完整绝对路径的叶子
    expect(result.every((g) => g.path === '#' && g.meta?.menuType === 'M' && !isLabelItem(g))).toBe(true);
    expect(findAncestorChain(result, '/smartdock/todo')).toHaveLength(1);
  });

  it('成员侧栏 3 个分组各有图标：现有 svg 图标名、互不相同、不是不存在的 folder', () => {
    const result = getSidebarRoutersForUser(adminTree(), ['member']);
    const icons = result.map((g) => g.meta?.icon);
    expect(icons.every((i) => typeof i === 'string' && (i as string).length > 0)).toBe(true);
    expect(new Set(icons).size).toBe(icons.length);
    expect(icons).not.toContain('folder');
    for (const icon of icons) {
      const file = resolve(__dirname, `../../../assets/icons/svg/${icon}.svg`);
      expect(existsSync(file), `缺少图标文件 ${icon}.svg`).toBe(true);
    }
    // SidebarItem 的 M 型分组（path='#'）标题会渲染 meta.icon
    const item = read('SidebarItem.vue');
    expect(item).toMatch(/el-sub-menu v-else-if="isHashGroup"[\s\S]*?<svg-icon v-if="item\.meta\.icon" :icon-class="item\.meta\.icon" \/>/);
  });

  it('空分组不显示：缺用量页权限时不出现「用量」组', () => {
    const partial = adminTree().filter((r) => r.path !== '/tenant');
    const result = buildMemberSidebarRoutes(partial);
    expect(result.map((g) => g.meta?.title)).toEqual(['我的工作', '公告与帮助']);
  });

  it('管理员/多角色保留原始完整路由（原引用、不重组）', () => {
    const raw = adminTree();
    expect(getSidebarRoutersForUser(raw, ['admin'])).toBe(raw);
    expect(getSidebarRoutersForUser(raw, ['member', 'tenant_admin'])).toBe(raw);
    expect(getSidebarRoutersForUser(raw, ['superadmin'])).toBe(raw);
  });

  it('纯成员一律按 LEFT 布局渲染：历史保存的 TOP/MIX 不绕过 memberNav', () => {
    expect(resolveNavType(NavTypeEnum.LEFT, ['member'])).toBe(NavTypeEnum.LEFT);
    expect(resolveNavType(NavTypeEnum.TOP, ['member'])).toBe(NavTypeEnum.LEFT);
    expect(resolveNavType(NavTypeEnum.MIX, ['member'])).toBe(NavTypeEnum.LEFT);
    expect(resolveNavType(NavTypeEnum.TOP, ['member', 'admin'])).toBe(NavTypeEnum.TOP);
    expect(resolveNavType(NavTypeEnum.MIX, ['superadmin'])).toBe(NavTypeEnum.MIX);
  });

  it('成员面包屑父级用小组名：和侧栏 3 组同一口径，非成员页不命中', () => {
    expect(memberGroupTitleForPath('/smartdock/todo')).toBe('我的工作');
    expect(memberGroupTitleForPath('/tenant/ai-usage/')).toBe('用量');
    expect(memberGroupTitleForPath('/system/changelog')).toBe('公告与帮助');
    expect(memberGroupTitleForPath('/system/user')).toBeUndefined();
    expect(memberGroupTitleForPath('')).toBeUndefined();
    const bc = read('../../../components/Breadcrumb/index.vue');
    expect(bc).toContain('isMemberOnly(userStore.roles)');
    expect(bc).toContain('memberGroupTitleForPath(route.path)');
  });

  it('壳层接线：Navbar 用 resolveNavType；成员侧栏始终可见，不渲染 TOP/MIX 选项', () => {
    const navbar = read('../Navbar.vue');
    expect(navbar).toContain('resolveNavType(settingsStore.navType, userStore.roles)');
    const layout = read('../../index.vue');
    expect(layout).toContain('v-if="!sidebarHidden"');
    expect(layout).toContain('const sidebarHidden = computed(() => (memberOnly.value ? false : sidebar.value.hide));');
    const settings = read('../Settings/index.vue');
    expect(settings).toContain('v-if="!memberOnly" content="混合菜单"');
    expect(settings).toContain('v-if="!memberOnly" content="顶部菜单"');
    expect(settings).toContain('handleNavType(NavTypeEnum.LEFT)');
  });

  it('Sidebar/index.vue 接入成员过滤、祖先链展开、滚动与键盘增强，不再被 localStorage 覆盖', () => {
    const src = read('index.vue');
    expect(src).toContain('getSidebarRoutersForUser');
    expect(src).toContain('findAncestorChain');
    expect(src).toContain('scrollIntoView');
    expect(src).toContain("setAttribute('tabindex', '0')");
    expect(src).toContain('onSidebarKeydown');
    expect(src).not.toContain('restoreOpenedMenus');
    // 展开记忆不再落 localStorage：读它的 restoreOpenedMenus 删了以后，写者与 store 里的状态一并删掉
    expect(src).not.toContain('setOpenedMenus');
    expect(read('../../../store/modules/app.ts')).not.toContain('sidebarOpenedMenus');
  });

  it('收起态不自动展开祖先链：收起时 open() 弹出的是浮层，会盖在手机档内容上（390 实测回归）', () => {
    const src = read('index.vue');
    const body = src.slice(src.indexOf('const openActiveChain'), src.indexOf('// 侧栏被收起时'));
    expect(body.length).toBeGreaterThan(0);
    // 调度前判一次（手机档抽屉没拉开时直接不排程）、nextTick 里真正 open 之前再判一次（排程后状态变了也不弹）；两处都钉在位置上
    expect(body).toMatch(
      /const openActiveChain = \(attempt = 0\) => \{\s*clearTimeout\(openChainTimer\);\s*if \(isCollapse\.value\) return;\s*nextTick\(\(\) => \{\s*if \(isCollapse\.value\) return;\s*const chain = findAncestorChain\(/
    );
    // 侧栏被收起时把当前链关掉，不留一份「已打开」的分组给收起态
    expect(src).toMatch(/watch\(isCollapse, \(collapsed\) => \{\s*if \(collapsed\) closeActiveChain\(\);\s*else openActiveChain\(\);/);
  });

  it('sidebar.scss 覆盖父级选中背景、hover 用 --app-side-hover、focus-visible 有轮廓', () => {
    const scss = read('../../../assets/styles/sidebar.scss');
    expect(scss).toContain('.el-sub-menu.is-active > .el-sub-menu__title');
    expect(scss).toContain('background-color: transparent !important');
    expect(scss).toContain('var(--app-side-hover)');
    expect(scss).toContain(':focus-visible');
  });
});

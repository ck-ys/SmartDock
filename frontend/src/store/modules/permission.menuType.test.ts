import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';

/**
 * Q9-1 菜单规矩：后端返回的 L 型节点是侧栏文字分隔，不是可点页面。
 * 重写路由（真正注册给 vue-router 的路由）必须剔除 L；侧栏路由保留 L 供 SidebarItem 画标题，
 * 但清掉 component/children/redirect，避免被当成可加载、可展开的页面。
 */

const mocks = vi.hoisted(() => ({
  getRouters: vi.fn(),
  addRoute: vi.fn()
}));

vi.mock('@/router', () => ({
  default: { addRoute: mocks.addRoute },
  constantRoutes: [],
  dynamicRoutes: []
}));
vi.mock('@/store', () => ({ default: {} }));
vi.mock('@/api/menu', () => ({ getRouters: mocks.getRouters }));
vi.mock('@/plugins/auth', () => ({ default: { hasPermiOr: vi.fn(), hasRoleOr: vi.fn() } }));
vi.mock('@/layout/index.vue', () => ({ default: { name: 'Layout', render: () => null } }));
vi.mock('@/components/ParentView/index.vue', () => ({ default: { name: 'ParentView', render: () => null } }));
vi.mock('@/layout/components/InnerLink/index.vue', () => ({ default: { name: 'InnerLink', render: () => null } }));
vi.mock('@/utils/createCustomNameComponent', () => ({ createCustomNameComponent: () => ({ render: () => null }) }));
vi.mock('element-plus/es', () => ({ ElNotification: vi.fn() }));

import { usePermissionStore } from './permission';

const menusWithLabel = () => [
  {
    name: 'System',
    path: '/system',
    component: 'Layout',
    redirect: 'noRedirect',
    meta: { title: '系统', icon: 'system', noCache: false, menuType: 'M' },
    children: [
      {
        name: 'GroupAdmin',
        path: '#',
        component: 'ParentView',
        meta: { title: '后台管理', icon: '#', noCache: false, menuType: 'L' },
        children: []
      },
      {
        name: 'SysUser',
        path: 'user',
        component: 'system/user/index',
        meta: { title: '用户管理', icon: 'user', noCache: false, menuType: 'C' }
      }
    ]
  }
];

const flattenMetaTypes = (routes: any[]): string[] =>
  routes.flatMap((route) => [
    route.meta?.menuType,
    ...(Array.isArray(route.children) ? flattenMetaTypes(route.children) : [])
  ]);

beforeEach(() => {
  setActivePinia(createPinia());
  mocks.getRouters.mockReset();
  mocks.addRoute.mockReset();
});

describe('菜单 L 型文字分隔（Q9-1）', () => {
  it('重写路由剔除 L，侧栏保留 L 但清掉组件/子路由/重定向', async () => {
    mocks.getRouters.mockResolvedValue({ data: menusWithLabel() });
    const store = usePermissionStore();

    const rewriteRoutes = await store.generateRoutes();

    // 重写路由：L 不在任何层级里，正常页面照常保留
    expect(flattenMetaTypes(rewriteRoutes)).not.toContain('L');
    expect(flattenMetaTypes(rewriteRoutes)).toContain('C');
    // 侧栏路由：L 还在，供 SidebarItem 渲染文字标题；但不能带组件/子路由/重定向
    const sidebarL = store.getSidebarRoutes()[0].children?.find((r: any) => r.meta?.menuType === 'L') as any;
    expect(sidebarL).toBeTruthy();
    expect(sidebarL.meta.title).toBe('后台管理');
    expect(sidebarL.component).toBeUndefined();
    expect(sidebarL.children).toBeUndefined();
    expect(sidebarL.redirect).toBeUndefined();
  });
});

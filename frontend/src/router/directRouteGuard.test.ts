import { beforeEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';

vi.stubGlobal('sessionStorage', {
  getItem: () => null,
  setItem: () => {},
  removeItem: () => {},
  clear: () => {}
});

const mocks = vi.hoisted(() => ({
  perms: [] as string[]
}));

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return { ...actual, createWebHistory: () => actual.createMemoryHistory() };
});
vi.mock('@/layout/index.vue', () => ({ default: { name: 'Layout', render: () => null } }));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ permissions: mocks.perms }) }));
vi.mock('@/views/smartdock/profile/detail.vue', () => ({ default: { name: 'ProfileDetail', render: () => null } }));
vi.mock('@/views/smartdock/audit/index.vue', () => ({ default: { name: 'AuditIndex', render: () => null } }));

import router, { constantRoutes, hasRoutePermissions } from './index';

describe('Q1.7 成员直链无权限隐藏路由统一落 /403，管理员不误伤', () => {
  beforeEach(() => {
    mocks.perms = [];
  });

  it('hasRoutePermissions：无权限 false、有任一权限 true、通配 *:*:* true、空要求 true', () => {
    expect(hasRoutePermissions(['agentws:workspace:use'], ['profile:score:query'])).toBe(false);
    expect(hasRoutePermissions(['profile:score:query'], ['profile:score:query'])).toBe(true);
    expect(hasRoutePermissions(['*:*:*'], ['smartdock:audit:audit'])).toBe(true);
    expect(hasRoutePermissions([], [])).toBe(true);
  });

  it('成员直链 /review-task、/insight/profile-detail/dcs/1 及旧地址 /profile-detail/dcs/1 都落 /403，不渲染业务页', async () => {
    mocks.perms = ['agentws:workspace:use', 'smartdock:submission:submit'];
    await router.push('/review-task');
    expect(router.currentRoute.value.path).toBe('/403');
    expect(router.currentRoute.value.name).not.toBe('DirectReviewTask');

    await router.push('/insight/profile-detail/dcs/1');
    expect(router.currentRoute.value.path).toBe('/403');
    expect(router.currentRoute.value.name).not.toBe('ProfileDetail');

    await router.push('/profile-detail/dcs/1');
    expect(router.currentRoute.value.path).toBe('/403');
  }, 20000);

  it('带对应权限的账号可以正常进入两条直链，标题统一为「审核队列」', async () => {
    mocks.perms = ['smartdock:audit:audit'];
    await router.push('/review-task');
    expect(router.currentRoute.value.name).toBe('DirectReviewTask');
    expect(router.currentRoute.value.meta.title).toBe('审核队列');

    mocks.perms = ['profile:score:query'];
    await router.push('/insight/profile-detail/dcs/1');
    expect(router.currentRoute.value.name).toBe('ProfileDetail');
  });

  it('源码接线：/review-task 带 permissions 与「审核队列」标题，两条路由挂权限守卫', () => {
    const src = fs.readFileSync(path.join(__dirname, 'index.ts'), 'utf8');
    expect(src).toContain("title: '审核队列'");
    expect(src).not.toContain("title: '审核事项'");
    const reviewBlock = constantRoutes.find((r) => r.path === '/review-task') as any;
    expect(reviewBlock).toBeDefined();
    const profileBlock = constantRoutes.find((r) => r.path === '/insight/profile-detail') as any;
    expect(profileBlock?.permissions || reviewBlock?.children?.[0]?.permissions).toBeTruthy();
  });
});

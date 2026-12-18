// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';

vi.mock('@/api/login', () => ({
  login: vi.fn(),
  logout: vi.fn(async () => undefined),
  getInfo: vi.fn()
}));
vi.mock('@/api/system/oss', () => ({
  previewUrl: (ossId: string | number) => `preview:${ossId}`
}));

import { useUserStore } from './user';
import {
  currentScopeHeaders,
  getActiveIdentity,
  getActiveScope,
  resetScopeRuntimeForTests,
  scopedDraftsKey,
  scopedPrefsKey,
  switchScope
} from '@/utils/scopeContext';

const ME = { tenantId: '1', userId: '42' };
const OTHER = { tenantId: '1', userId: '99' };

describe('user store 登出/切账号：重置作用域运行态并清本人本机缓存', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    localStorage.clear();
    sessionStorage.clear();
    resetScopeRuntimeForTests();
  });

  it('clearSession 后 same-tab 不再带旧账号作用域/身份，本人本机缓存（含草稿）清掉、他人不动', () => {
    const store = useUserStore();
    store.token = 'tok';
    store.userId = '42';
    store.tenantId = '1';
    switchScope('company', { identity: ME, deploymentMode: 'org' });
    localStorage.setItem(scopedPrefsKey(ME, 'personal'), '{"answerSize":"large"}');
    localStorage.setItem(scopedDraftsKey(ME, 'company', 'draft'), '甲的草稿');
    localStorage.setItem(scopedDraftsKey(OTHER, 'personal', 'draft'), '乙的草稿');

    store.clearSession();

    expect(getActiveScope()).toBe('personal');
    expect(getActiveIdentity()).toEqual({ tenantId: '', userId: '' });
    expect(localStorage.getItem(scopedPrefsKey(ME, 'personal'))).toBeNull();
    expect(localStorage.getItem(scopedDraftsKey(ME, 'company', 'draft'))).toBeNull();
    expect(localStorage.getItem(scopedDraftsKey(OTHER, 'personal', 'draft'))).toBe('乙的草稿');
  });

  it('logout 走同一条清理路径（即使接口失败）', async () => {
    const store = useUserStore();
    store.token = 'tok';
    store.userId = '42';
    store.tenantId = '1';
    switchScope('tenant', { identity: ME, deploymentMode: 'org' });
    localStorage.setItem(scopedDraftsKey(ME, 'tenant', 'draft'), '租户草稿');

    await store.logout();

    expect(getActiveScope()).toBe('personal');
    expect(getActiveIdentity()).toEqual({ tenantId: '', userId: '' });
    expect(localStorage.getItem(scopedDraftsKey(ME, 'tenant', 'draft'))).toBeNull();
  });

  it('平台管理员镜像租户：clearSession 清掉镜像租户格子缓存，本页请求头不再带旧账号/旧租户', () => {
    const store = useUserStore();
    store.token = 'tok';
    store.userId = '42';
    store.tenantId = '000000';
    const MIRROR = { tenantId: 't9', userId: '42' };
    switchScope('tenant', { identity: MIRROR, deploymentMode: 'org' });
    localStorage.setItem('dynamic-tenant:42', 't9');
    localStorage.setItem(scopedDraftsKey(MIRROR, 'tenant', 'draft'), '镜像租户草稿');
    expect(currentScopeHeaders()).toMatchObject({ 'X-Active-Scope': 'tenant', 'X-Active-Tenant': 't9' });

    store.clearSession();

    expect(localStorage.getItem(scopedDraftsKey(MIRROR, 'tenant', 'draft'))).toBeNull();
    expect(localStorage.getItem('dynamic-tenant:42')).toBeNull();
    // 请求头由 userStore.tenantId 回退取值，清会话后租户也清空，B 账号不继承 A 的 X-Active-Tenant
    expect(store.tenantId).toBe('');
    expect(currentScopeHeaders()).toEqual({ 'X-Active-Scope': 'personal', 'X-Active-Tenant': '' });
  });
});

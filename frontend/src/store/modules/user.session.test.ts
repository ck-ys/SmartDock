// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';

/**
 * 平台转向 P2 修复的 store 守卫（2026-12-14）：
 * 改密成功后会话已被服务端踢掉，前端必须「只清本地、不发登出」；登出接口失败也要照常清。
 *
 * <p>用真 user store + 真 auth/租户镜像（jsdom 提供 localStorage），只把两个 HTTP 接口换成假函数：
 * 断言最终可观察状态（token / 角色 / 权限 / 两个改密标记 / 本地租户镜像），不碰组件渲染。</p>
 */
vi.mock('@/api/login', () => ({
  login: vi.fn(),
  logout: vi.fn(),
  getInfo: vi.fn()
}));
vi.mock('@/api/system/oss', () => ({
  previewUrl: (ossId: string | number) => `preview:${ossId}`
}));

import { logout as logoutApi } from '@/api/login';
import { getToken, setToken } from '@/utils/auth';
import { tenantMirrorKey } from '@/composables/tenantMirror';
import { useUserStore } from './user';

function seedLoggedIn(store: ReturnType<typeof useUserStore>, userId = '42') {
  store.token = 'token-before-clear';
  store.userId = userId;
  store.roles = ['member'];
  store.permissions = ['smartdock:fileReview:list'];
  store.pwdChangeRequired = true;
  store.defaultPwdPrompt = true;
  store.defaultPwdDismissed = true;
  setToken('token-before-clear');
  localStorage.setItem(tenantMirrorKey(userId), '900001');
}

function expectCleared(store: ReturnType<typeof useUserStore>) {
  expect(store.token).toBe('');
  expect(store.roles).toEqual([]);
  expect(store.permissions).toEqual([]);
  expect(store.pwdChangeRequired).toBe(false);
  expect(store.defaultPwdPrompt).toBe(false);
  expect(store.defaultPwdDismissed).toBe(false);
  expect(getToken()).toBeNull();
}

describe('user store · clearSession 只清本地', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    localStorage.clear();
    sessionStorage.clear();
    vi.mocked(logoutApi).mockReset();
  });

  it('清掉 token/角色/权限/两个改密标记与本人租户镜像，但不发登出请求', () => {
    const store = useUserStore();
    seedLoggedIn(store);
    localStorage.setItem(tenantMirrorKey('99'), '900002');

    store.clearSession();

    expectCleared(store);
    expect(localStorage.getItem(tenantMirrorKey('42'))).toBeNull();
    expect(localStorage.getItem(tenantMirrorKey('99'))).toBe('900002');
    expect(logoutApi).not.toHaveBeenCalled();
  });

  it('没有 userId 时也能清本地，不抛异常', () => {
    const store = useUserStore();
    store.token = 'token-before-clear';
    setToken('token-before-clear');

    expect(() => store.clearSession()).not.toThrow();
    expectCleared(store);
    expect(logoutApi).not.toHaveBeenCalled();
  });
});

describe('user store · logout 失败也照常清本地', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    localStorage.clear();
    sessionStorage.clear();
    vi.mocked(logoutApi).mockReset();
  });

  it('登出接口报错（会话已被服务端踢掉）→ 不向上抛，本地照常清', async () => {
    vi.mocked(logoutApi).mockRejectedValueOnce(new Error('登录状态已过期'));
    const store = useUserStore();
    seedLoggedIn(store);

    await expect(store.logout()).resolves.toBeUndefined();

    expectCleared(store);
    expect(logoutApi).toHaveBeenCalledTimes(1);
  });

  it('登出接口成功 → 同样清本地', async () => {
    vi.mocked(logoutApi).mockResolvedValueOnce(undefined as never);
    const store = useUserStore();
    seedLoggedIn(store);

    await store.logout();

    expectCleared(store);
    expect(logoutApi).toHaveBeenCalledTimes(1);
  });
});

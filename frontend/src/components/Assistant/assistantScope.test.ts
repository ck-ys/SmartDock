import { beforeEach, describe, expect, it, vi } from 'vitest';
import { resetScopeRuntimeForTests } from '@/utils/scopeContext';

const store = new Map<string, string>();
vi.stubGlobal('localStorage', {
  getItem: (k: string) => store.get(k) ?? null,
  setItem: (k: string, v: string) => store.set(k, String(v)),
  removeItem: (k: string) => store.delete(k)
});

const { identityFromUser } = await import('./assistantScope');

beforeEach(() => {
  store.clear();
  resetScopeRuntimeForTests();
});

describe('assistantScope 身份解析（平台管理员选中租户镜像优先）', () => {
  it('有动态租户镜像时取实际选中租户，而不是登录默认租户', () => {
    store.set('dynamic-tenant:7', 't9');
    expect(identityFromUser({ tenantId: '000000', userId: 7 })).toEqual({ tenantId: 't9', userId: '7' });
  });

  it('没有镜像时回默认租户；空用户的镜像不串用', () => {
    store.set('dynamic-tenant:8', 't8');
    expect(identityFromUser({ tenantId: '000000', userId: '7' })).toEqual({ tenantId: '000000', userId: '7' });
    expect(identityFromUser({ tenantId: '000000', userId: '' }).tenantId).toBe('000000');
  });
});

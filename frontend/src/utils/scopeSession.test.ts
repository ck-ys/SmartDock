import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  currentScopeEpoch,
  getActiveIdentity,
  getActiveScope,
  registerInflight,
  resetScopeRuntimeForTests,
  resetScopeSession,
  scopedDraftsKey,
  scopedPrefsKey,
  subscribeScopeChange,
  switchScope
} from '@/utils/scopeContext';

class MemStorage {
  private map = new Map<string, string>();
  get length() {
    return this.map.size;
  }
  key(i: number) {
    return [...this.map.keys()][i] ?? null;
  }
  getItem(k: string) {
    return this.map.has(k) ? (this.map.get(k) as string) : null;
  }
  setItem(k: string, v: string) {
    this.map.set(k, String(v));
  }
  removeItem(k: string) {
    this.map.delete(k);
  }
}

const ME = { tenantId: 't1', userId: '7' };
const OTHER = { tenantId: 't1', userId: '8' };

describe('登出/切账号：resetScopeSession 重置运行态并清本人本机缓存', () => {
  beforeEach(() => resetScopeRuntimeForTests());

  it('取消旧在途、清本人各作用域缓存（含对应旧键）、不动他人、active 回个人空身份并广播 reset', () => {
    const storage = new MemStorage();
    switchScope('company', { identity: ME, deploymentMode: 'org', storage });
    storage.setItem(scopedPrefsKey(ME, 'personal'), '{"answerSize":"large"}');
    storage.setItem(scopedDraftsKey(ME, 'personal', 'draft'), '个人草稿');
    storage.setItem(scopedDraftsKey(ME, 'company', 'draft'), '公司草稿');
    storage.setItem(scopedDraftsKey(OTHER, 'personal', 'draft'), '别人的');
    storage.setItem('smartdock-agent-drafts:v1:7:draft', '旧键随本机缓存清掉');
    storage.setItem('smartdock-agent-drafts:v1:8:draft', '别人的旧键保留');
    const cancel = vi.fn();
    registerInflight('company', { cancel });
    const events: Array<{ reason: string; to: string; epoch: number }> = [];
    const off = subscribeScopeChange((e) => events.push({ reason: e.reason, to: e.to, epoch: e.epoch }));
    const before = currentScopeEpoch();

    const res = resetScopeSession({ identity: ME, storage });

    expect(cancel).toHaveBeenCalledTimes(1);
    expect(res.cancelled).toBe(1);
    expect(res.cleared.length).toBeGreaterThanOrEqual(4);
    expect(storage.getItem(scopedPrefsKey(ME, 'personal'))).toBeNull();
    expect(storage.getItem(scopedDraftsKey(ME, 'personal', 'draft'))).toBeNull();
    expect(storage.getItem(scopedDraftsKey(ME, 'company', 'draft'))).toBeNull();
    expect(storage.getItem(scopedDraftsKey(OTHER, 'personal', 'draft'))).toBe('别人的');
    expect(storage.getItem('smartdock-agent-drafts:v1:7:draft')).toBeNull();
    expect(storage.getItem('smartdock-agent-drafts:v1:8:draft')).toBe('别人的旧键保留');
    expect(getActiveScope()).toBe('personal');
    expect(getActiveIdentity()).toEqual({ tenantId: '', userId: '' });
    expect(currentScopeEpoch()).toBeGreaterThan(before);
    expect(events.at(-1)).toMatchObject({ reason: 'reset', to: 'personal' });
    off();
  });

  it('没有身份也能重置（不抛）', () => {
    switchScope('tenant', { identity: ME, deploymentMode: 'org' });
    expect(() => resetScopeSession({ storage: new MemStorage() })).not.toThrow();
    expect(getActiveScope()).toBe('personal');
  });

  it('平台管理员镜像租户：登出时传入登录租户也能清掉当前运行态镜像租户格子的缓存', () => {
    const storage = new MemStorage();
    const MIRROR = { tenantId: 't9', userId: '7' };
    switchScope('tenant', { identity: MIRROR, deploymentMode: 'org', storage });
    storage.setItem(scopedDraftsKey(MIRROR, 'tenant', 'draft'), '镜像租户草稿');
    // 登录租户是 000000，镜像租户是 t9：两处缓存都要按本人清掉
    const res = resetScopeSession({ identity: { tenantId: '000000', userId: '7' }, storage });
    expect(res.cleared).toContain(scopedDraftsKey(MIRROR, 'tenant', 'draft'));
    expect(storage.getItem(scopedDraftsKey(MIRROR, 'tenant', 'draft'))).toBeNull();
  });
});

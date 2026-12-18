import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  availableScopes,
  buildScopeHeaders,
  cancelInflight,
  clearScope,
  currentScopeEpoch,
  getActiveScope,
  isScopeEpochCurrent,
  loadLastScene,
  migrateLegacyKeys,
  readScopedJson,
  registerInflight,
  resetScopeRuntimeForTests,
  resolveActiveTenantForRequest,
  readSelectedTenantMirror,
  resolveDefaultScope,
  saveLastScene,
  scopeKey,
  scopedDraftsKey,
  scopedFavsKey,
  scopedPinsKey,
  scopedPrefsKey,
  scopedSceneKey,
  switchScope,
  trackInflightScope,
  writeScopedJson
} from './scopeContext';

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
  clear() {
    this.map.clear();
  }
  keys() {
    return [...this.map.keys()];
  }
}

const ID = { tenantId: 't1', userId: '7' };

describe('scopeContext 作用域与默认值（Q2/Q3）', () => {
  beforeEach(() => resetScopeRuntimeForTests());

  it('三段固定为 personal / company / tenant；Solo 隐藏 company', () => {
    expect(availableScopes('org')).toEqual(['personal', 'company', 'tenant']);
    expect(availableScopes('shared')).toEqual(['personal', 'company', 'tenant']);
    expect(availableScopes('solo')).toEqual(['personal', 'tenant']);
    expect(availableScopes(null)).toEqual(['personal', 'company', 'tenant']);
  });

  it('冷启动默认落个人；企业后台 ?scope=tenant 落租户；Solo 下 company 回退个人', () => {
    expect(resolveDefaultScope({ queryScope: undefined })).toBe('personal');
    expect(resolveDefaultScope({ queryScope: 'tenant' })).toBe('tenant');
    expect(resolveDefaultScope({ queryScope: 'tenant', deploymentMode: 'solo' })).toBe('tenant');
    expect(resolveDefaultScope({ queryScope: 'company', deploymentMode: 'solo' })).toBe('personal');
    expect(resolveDefaultScope({ queryScope: 'company', deploymentMode: 'shared' })).toBe('company');
  });

  it('切换默认 keep 不弹窗：取消旧作用域在途请求、epoch 前进、迟到结果被丢弃、只影响旧作用域句柄', () => {
    const oldCancel = vi.fn();
    const otherCancel = vi.fn();
    trackInflightScope('personal', registerInflight('personal', { cancel: oldCancel }));
    registerInflight('company', { cancel: otherCancel });

    const beforeEpoch = currentScopeEpoch();
    const res = switchScope('company', { identity: ID, deploymentMode: 'org' });
    expect(res.accepted).toBe(true);
    expect(res.from).toBe('personal');
    expect(res.to).toBe('company');
    expect(res.cancelled).toBe(1);
    expect(oldCancel).toHaveBeenCalledTimes(1);
    expect(otherCancel).not.toHaveBeenCalled();
    expect(getActiveScope()).toBe('company');
    expect(isScopeEpochCurrent(beforeEpoch)).toBe(false);
    expect(isScopeEpochCurrent(res.epoch)).toBe(true);
  });

  it('Solo 不接受切到 company；切同一作用域不取消句柄', () => {
    const cancel = vi.fn();
    registerInflight('personal', { cancel });
    const rejected = switchScope('company', { identity: ID, deploymentMode: 'solo' });
    expect(rejected.accepted).toBe(false);
    expect(rejected.to).toBe('personal');
    expect(cancel).not.toHaveBeenCalled();

    const same = switchScope('personal', { identity: ID, deploymentMode: 'solo' });
    expect(same.accepted).toBe(true);
    expect(same.cancelled).toBe(0);
  });

  it('cancelInflight 可指定作用域，返回取消数并清空登记', () => {
    const a = vi.fn();
    const b = vi.fn();
    registerInflight('tenant', { cancel: a });
    registerInflight('tenant', { cancel: b });
    expect(cancelInflight('tenant')).toBe(2);
    expect(a).toHaveBeenCalledTimes(1);
    expect(b).toHaveBeenCalledTimes(1);
    expect(cancelInflight('tenant')).toBe(0);
  });
});

describe('scopeContext 分 key 持久化（tenantId:userId:scope）', () => {
  beforeEach(() => resetScopeRuntimeForTests());

  it('偏好 / 草稿 / 收藏 / 置顶 / 上次现场的 key 都带 tenantId:userId:scope', () => {
    expect(scopeKey(ID, 'personal')).toBe('t1:7:personal');
    expect(scopedPrefsKey(ID, 'personal')).toBe('smartdock-agent-prefs:v1:t1:7:personal');
    expect(scopedDraftsKey(ID, 'company', 'thread-9')).toBe('smartdock-agent-drafts:v1:t1:7:company:thread-9');
    expect(scopedFavsKey(ID, 'tenant')).toBe('assistant:favs:t1:7:tenant');
    expect(scopedPinsKey(ID, 'personal')).toBe('assistant:pins:t1:7:personal');
    expect(scopedSceneKey(ID, 'tenant')).toBe('smartdock-agent-scene:v1:t1:7:tenant');
  });

  it('各作用域各存各的：切换后读目标作用域，切回读回上次现场，不串作用域', () => {
    const storage = new MemStorage();
    writeScopedJson('prefs', ID, 'personal', { sendKey: 'enter' }, storage);
    writeScopedJson('prefs', ID, 'company', { sendKey: 'ctrl-enter' }, storage);
    expect(readScopedJson('prefs', ID, 'personal', storage, {})).toEqual({ sendKey: 'enter' });
    expect(readScopedJson('prefs', ID, 'company', storage, {})).toEqual({ sendKey: 'ctrl-enter' });
    expect(readScopedJson('prefs', ID, 'tenant', storage, {})).toEqual({});

    saveLastScene(ID, 'personal', { section: 'general', draft: 'hello' }, storage);
    saveLastScene(ID, 'company', { section: 'skills' }, storage);
    expect(loadLastScene<{ section: string; draft?: string }>(ID, 'personal', storage)).toMatchObject({
      section: 'general',
      draft: 'hello'
    });
    expect(loadLastScene<{ section: string }>(ID, 'company', storage)?.section).toBe('skills');
    expect(loadLastScene(ID, 'tenant', storage)).toBeNull();
  });

  it('手动 clearScope 清当前用户当前作用域新键 + 对应旧键；不动别的用户 / 作用域 / 无关键', () => {
    const storage = new MemStorage();
    writeScopedJson('prefs', ID, 'personal', { a: 1 }, storage);
    saveLastScene(ID, 'personal', { section: 'general' }, storage);
    storage.setItem(scopedPrefsKey(ID, 'company'), '{"b":2}');
    storage.setItem(scopedPrefsKey({ tenantId: 't1', userId: '8' }, 'personal'), '{"c":3}');
    storage.setItem('smartdock-agent-prefs:v1:7', '{"legacy":true}');
    storage.setItem('smartdock-agent-drafts:v1:7:draft', 'old-draft');
    storage.setItem('assistant:pins:7', '["old-pin"]');
    storage.setItem('assistant:lastUse:7', 'old-lastuse');
    storage.setItem('smartdock-agent-prefs:v1:8', '{"other":true}');
    storage.setItem('assistant:favs', '["global"]');
    storage.setItem('server-side-row-hash', 'unchanged');

    const res = clearScope(ID, 'personal', { storage });
    expect(res.key).toBe('t1:7:personal');
    expect(res.removed.length).toBeGreaterThanOrEqual(6);
    expect(storage.getItem(scopedPrefsKey(ID, 'personal'))).toBeNull();
    expect(storage.getItem(scopedSceneKey(ID, 'personal'))).toBeNull();
    // 对应旧键一并清掉
    expect(storage.getItem('smartdock-agent-prefs:v1:7')).toBeNull();
    expect(storage.getItem('smartdock-agent-drafts:v1:7:draft')).toBeNull();
    expect(storage.getItem('assistant:pins:7')).toBeNull();
    expect(storage.getItem('assistant:lastUse:7')).toBeNull();
    // 别的格子、别人旧键、全局旧键、无关键一个都不动
    expect(storage.getItem(scopedPrefsKey(ID, 'company'))).toBe('{"b":2}');
    expect(storage.getItem(scopedPrefsKey({ tenantId: 't1', userId: '8' }, 'personal'))).toBe('{"c":3}');
    expect(storage.getItem('smartdock-agent-prefs:v1:8')).toBe('{"other":true}');
    expect(storage.getItem('assistant:favs')).toBe('["global"]');
    expect(storage.getItem('server-side-row-hash')).toBe('unchanged');
  });
});

describe('scopeContext 旧 key 迁移（只迁本人键，全局键不动）', () => {
  beforeEach(() => resetScopeRuntimeForTests());

  it('只迁本人名下旧键到 tenantId:userId:personal，全局键 / 他人键 / 未知键保原样，旧键暂留', () => {
    const storage = new MemStorage();
    storage.setItem('smartdock-agent-prefs:v1:7', '{"sendKey":"enter"}');
    storage.setItem('smartdock-agent-drafts:v1:7:draft', 'hello');
    storage.setItem('assistant:pins:7', '["c1"]');
    storage.setItem('assistant:skill:7:thread-1', 'skill-a');
    storage.setItem('assistant:lastUse:7', '2026-12-16');
    // 全局键：不属于第一个登录账号
    storage.setItem('assistant:favs', '["q1"]');
    storage.setItem('assistant:favs:migrated', '1');
    storage.setItem('assistant:pins', '["global"]');
    // 他人键 / 未知键
    storage.setItem('smartdock-agent-prefs:v1:8', '{"sendKey":"ctrl-enter"}');
    storage.setItem('unrelated:key', 'keep');

    const res = migrateLegacyKeys(ID, storage);
    const pairs = Object.fromEntries(res.migrated.map((m) => [m.from, m.to]));
    expect(pairs['smartdock-agent-prefs:v1:7']).toBe('smartdock-agent-prefs:v1:t1:7:personal');
    expect(pairs['smartdock-agent-drafts:v1:7:draft']).toBe('smartdock-agent-drafts:v1:t1:7:personal:draft');
    expect(pairs['assistant:pins:7']).toBe('assistant:pins:t1:7:personal');
    expect(pairs['assistant:skill:7:thread-1']).toBe('assistant:skill:t1:7:personal:thread-1');
    expect(pairs['assistant:lastUse:7']).toBe('assistant:lastUse:t1:7:personal');

    expect(storage.getItem('smartdock-agent-prefs:v1:t1:7:personal')).toBe('{"sendKey":"enter"}');
    expect(storage.getItem('smartdock-agent-drafts:v1:t1:7:personal:draft')).toBe('hello');
    expect(storage.getItem('assistant:pins:t1:7:personal')).toBe('["c1"]');
    expect(storage.getItem('assistant:skill:t1:7:personal:thread-1')).toBe('skill-a');
    expect(storage.getItem('assistant:lastUse:t1:7:personal')).toBe('2026-12-16');

    // 旧键保留一个版本（本次不删）
    expect(storage.getItem('smartdock-agent-prefs:v1:7')).toBe('{"sendKey":"enter"}');
    // 全局键不归第一个登录账号
    expect(storage.getItem('assistant:favs:t1:7:personal')).toBeNull();
    expect(storage.getItem('assistant:favs')).toBe('["q1"]');
    expect(storage.getItem('assistant:favs:migrated')).toBe('1');
    expect(storage.getItem('assistant:pins:t1:7:personal')).toBe('["c1"]');
    // 他人与未知键不动
    expect(storage.getItem('smartdock-agent-prefs:v1:8')).toBe('{"sendKey":"ctrl-enter"}');
    expect(storage.getItem('smartdock-agent-prefs:v1:t1:8:personal')).toBeNull();
    expect(storage.getItem('unrelated:key')).toBe('keep');
  });

  it('目标新键已存在时不覆盖；重复迁移幂等', () => {
    const storage = new MemStorage();
    storage.setItem('smartdock-agent-prefs:v1:7', '{"old":1}');
    storage.setItem('smartdock-agent-prefs:v1:t1:7:personal', '{"new":2}');
    const first = migrateLegacyKeys(ID, storage);
    expect(first.migrated).toEqual([]);
    expect(first.skipped.map((s) => s.from)).toContain('smartdock-agent-prefs:v1:7');
    expect(storage.getItem('smartdock-agent-prefs:v1:t1:7:personal')).toBe('{"new":2}');

    const storage2 = new MemStorage();
    storage2.setItem('assistant:lastUse:7', 'x');
    expect(migrateLegacyKeys(ID, storage2).migrated.length).toBe(1);
    expect(migrateLegacyKeys(ID, storage2).migrated.length).toBe(0);
  });
});

describe('scopeContext 请求头与当前租户（平台管理员取选中租户）', () => {
  it('X-Active-Scope 与 X-Active-Tenant 来自当前作用域 / 当前租户', () => {
    expect(buildScopeHeaders('company', 't9')).toEqual({
      'X-Active-Scope': 'company',
      'X-Active-Tenant': 't9'
    });
    expect(buildScopeHeaders('personal', '')).toEqual({
      'X-Active-Scope': 'personal',
      'X-Active-Tenant': ''
    });
  });

  it('平台管理员选中租户镜像优先于默认租户；没有镜像回默认', () => {
    expect(resolveActiveTenantForRequest({ defaultTenantId: '000000', mirrorTenantId: 't9' })).toBe('t9');
    expect(resolveActiveTenantForRequest({ defaultTenantId: '000000', mirrorTenantId: '' })).toBe('000000');
    expect(resolveActiveTenantForRequest({ defaultTenantId: '000000', mirrorTenantId: null })).toBe('000000');
  });

  it('动态租户镜像读取与 tenantMirror 同 key（dynamic-tenant:<userId>）', () => {
    const storage = new MemStorage();
    storage.setItem('dynamic-tenant:7', 't9');
    expect(readSelectedTenantMirror('7', storage)).toBe('t9');
    expect(readSelectedTenantMirror('8', storage)).toBe('');
    expect(readSelectedTenantMirror('', storage)).toBe('');
  });
});

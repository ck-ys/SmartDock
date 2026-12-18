// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from 'vitest';
import {
  SCOPE_SYNC_STORAGE_KEY,
  buildScopeHeaders,
  currentScopeHeaders,
  getActiveIdentity,
  getActiveScope,
  resetScopeRuntimeForTests,
  subscribeScopeChange,
  switchScope
} from '@/utils/scopeContext';

const ID = { tenantId: 't1', userId: '7' };

beforeEach(() => {
  resetScopeRuntimeForTests();
  localStorage.clear();
  localStorage.setItem('phase-marker', '1');
});

describe('多标签页作用域同步（storage 事件 + 同步键）', () => {
  it('本页切作用域会写入同步键，携带目标作用域与身份', () => {
    switchScope('company', { identity: ID, deploymentMode: 'org' });
    const raw = localStorage.getItem(SCOPE_SYNC_STORAGE_KEY);
    expect(raw).toBeTruthy();
    const msg = JSON.parse(raw as string);
    expect(msg.scope).toBe('company');
    expect(msg.identity).toEqual(ID);
  });

  it('收到其它标签页的 storage 消息后更新运行态、epoch 并广播给订阅者', () => {
    const events: Array<{ to: string; reason: string; epoch: number }> = [];
    const off = subscribeScopeChange((e) => events.push({ to: e.to, reason: e.reason, epoch: e.epoch }));
    const payload = {
      v: 1,
      kind: 'switch',
      scope: 'tenant',
      identity: { tenantId: 't9', userId: '8' },
      ts: Date.now(),
      source: 'other-tab'
    };
    window.dispatchEvent(
      new StorageEvent('storage', { key: SCOPE_SYNC_STORAGE_KEY, newValue: JSON.stringify(payload) })
    );
    expect(getActiveScope()).toBe('tenant');
    expect(getActiveIdentity()).toEqual({ tenantId: 't9', userId: '8' });
    expect(events.some((e) => e.to === 'tenant' && e.reason === 'scope')).toBe(true);
    off();
  });

  it('无关 key / 同值消息不改变运行态', () => {
    const before = getActiveScope();
    window.dispatchEvent(new StorageEvent('storage', { key: 'unrelated', newValue: '{"scope":"tenant"}' }));
    expect(getActiveScope()).toBe(before);
    const same = { v: 1, kind: 'switch', scope: before, identity: { tenantId: '', userId: '' }, ts: Date.now(), source: 'other' };
    window.dispatchEvent(new StorageEvent('storage', { key: SCOPE_SYNC_STORAGE_KEY, newValue: JSON.stringify(same) }));
    expect(getActiveScope()).toBe(before);
  });

  it('收到其它标签页切换后，本页请求头构建（currentScopeHeaders/buildScopeHeaders）立即取新作用域与新租户', () => {
    const payload = {
      v: 1,
      kind: 'switch',
      scope: 'company',
      identity: { tenantId: 't9', userId: '7' },
      ts: Date.now(),
      source: 'other-tab'
    };
    window.dispatchEvent(
      new StorageEvent('storage', { key: SCOPE_SYNC_STORAGE_KEY, newValue: JSON.stringify(payload) })
    );
    expect(currentScopeHeaders()).toEqual({ 'X-Active-Scope': 'company', 'X-Active-Tenant': 't9' });
    expect(buildScopeHeaders(getActiveScope(), getActiveIdentity().tenantId)).toEqual({
      'X-Active-Scope': 'company',
      'X-Active-Tenant': 't9'
    });
  });

  it('收到其它标签页 reset 后，本页作用域头回到个人空身份', () => {
    switchScope('company', { identity: ID, deploymentMode: 'org' });
    const payload = {
      v: 1,
      kind: 'reset',
      scope: 'personal',
      identity: { tenantId: '', userId: '' },
      ts: Date.now(),
      source: 'other-tab'
    };
    window.dispatchEvent(
      new StorageEvent('storage', { key: SCOPE_SYNC_STORAGE_KEY, newValue: JSON.stringify(payload) })
    );
    expect(getActiveScope()).toBe('personal');
    expect(getActiveIdentity()).toEqual({ tenantId: '', userId: '' });
    expect(currentScopeHeaders()).toEqual({ 'X-Active-Scope': 'personal', 'X-Active-Tenant': '' });
  });
});

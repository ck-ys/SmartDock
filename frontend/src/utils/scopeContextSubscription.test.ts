import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  currentScopeEpoch,
  getActiveIdentity,
  getActiveScope,
  registerInflight,
  resetScopeRuntimeForTests,
  scopedAssistantKey,
  subscribeScopeChange,
  switchScope,
  type ScopeChangeEvent
} from './scopeContext';

const ID = { tenantId: 't1', userId: '7' };

describe('scopeContext 订阅与助手分键（Q2/Q3/Q7 补口）', () => {
  beforeEach(() => resetScopeRuntimeForTests());
  afterEach(() => resetScopeRuntimeForTests());

  it('scopedAssistantKey 输出 assistant:<name>:tenantId:userId:scope[:suffix]（与旧 key 迁移目标一致）', () => {
    expect(scopedAssistantKey('skill', ID, 'personal', 'thread-1')).toBe('assistant:skill:t1:7:personal:thread-1');
    expect(scopedAssistantKey('lastUse', ID, 'company')).toBe('assistant:lastUse:t1:7:company');
    expect(scopedAssistantKey('thread', ID, 'tenant')).toBe('assistant:thread:t1:7:tenant');
  });

  it('switchScope 真实切换时同步广播事件（含 from/to/epoch/identity/cancelled），退订后不再收', () => {
    const events: ScopeChangeEvent[] = [];
    const off = subscribeScopeChange((ev) => events.push(ev));
    const cancel = vi.fn();
    registerInflight('personal', { cancel });
    const res = switchScope('company', { identity: ID, deploymentMode: 'org' });
    expect(res.accepted).toBe(true);
    expect(events).toHaveLength(1);
    expect(events[0]).toMatchObject({
      from: 'personal',
      to: 'company',
      epoch: res.epoch,
      identity: ID,
      cancelled: 1,
      mode: 'keep',
      reason: 'scope'
    });
    expect(cancel).toHaveBeenCalledTimes(1);
    off();
    switchScope('tenant', { identity: ID, deploymentMode: 'org' });
    expect(events).toHaveLength(1);
  });

  it('同作用域同身份不广播、不前进 epoch；仅身份变化（切账号/切单位）会广播并前进 epoch', () => {
    switchScope('personal', { identity: ID, deploymentMode: 'org' });
    const epoch0 = currentScopeEpoch();
    const events: ScopeChangeEvent[] = [];
    const off = subscribeScopeChange((ev) => events.push(ev));
    switchScope('personal', { identity: ID, deploymentMode: 'org' });
    expect(events).toHaveLength(0);
    expect(currentScopeEpoch()).toBe(epoch0);

    const nextId = { tenantId: 't2', userId: '9' };
    const res = switchScope('personal', { identity: nextId, deploymentMode: 'org' });
    expect(res.accepted).toBe(true);
    expect(res.epoch).toBeGreaterThan(epoch0);
    expect(events).toHaveLength(1);
    expect(events[0]).toMatchObject({ from: 'personal', to: 'personal', reason: 'identity', identity: nextId });
    expect(getActiveIdentity()).toEqual(nextId);
    expect(getActiveScope()).toBe('personal');
    off();
  });

  it('Solo 拒绝切 company 不广播；mode=clear 事件带 mode=clear', () => {
    const events: ScopeChangeEvent[] = [];
    const off = subscribeScopeChange((ev) => events.push(ev));
    const rejected = switchScope('company', { identity: ID, deploymentMode: 'solo' });
    expect(rejected.accepted).toBe(false);
    expect(events).toHaveLength(0);

    const res = switchScope('tenant', { identity: ID, deploymentMode: 'solo', mode: 'clear' });
    expect(res.accepted).toBe(true);
    expect(events).toHaveLength(1);
    expect(events[0].mode).toBe('clear');
    off();
  });

  it('resetScopeRuntimeForTests 清空订阅与 epoch（测试隔离）', () => {
    const listener = vi.fn();
    subscribeScopeChange(listener);
    resetScopeRuntimeForTests();
    switchScope('company', { identity: ID, deploymentMode: 'org' });
    expect(listener).not.toHaveBeenCalled();
  });
});

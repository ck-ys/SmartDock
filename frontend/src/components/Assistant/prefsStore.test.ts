import { describe, expect, it, vi } from 'vitest';
import { nextTick } from 'vue';
import { scopedPrefsKey } from '@/utils/scopeContext';

const store = new Map<string, string>();
vi.stubGlobal('localStorage', {
  getItem: (k: string) => store.get(k) ?? null,
  setItem: (k: string, v: string) => store.set(k, String(v)),
  removeItem: (k: string) => store.delete(k)
});

const { getAgentPrefs, lastUseKey, motionReduced } = await import('./prefsStore');

const ID = { tenantId: 't1', userId: '1' };
const raw = (identity: { tenantId: string; userId: string }) =>
  JSON.parse(store.get(scopedPrefsKey(identity, 'personal')) ?? '{}');

describe('prefsStore（设置页「常规」八项）', () => {
  it('默认值：Enter 发送、边生成边显示、提问 5 分钟自动继续', () => {
    const p = getAgentPrefs(ID);
    expect(p.sendKey).toBe('enter');
    expect(p.streamOutput).toBe(true);
    expect(p.askAutoContinue).toBe(true);
    expect(p.toolsOpen).toBe(false);
    expect(p.motion).toBe('system');
    expect(p.answerSize).toBe('standard');
    expect(p.answerPreference).toBe('');
  });

  it('改一项立即落盘（按 tenantId:userId:scope 分 key），且不污染别人', async () => {
    getAgentPrefs(ID).answerSize = 'large';
    await nextTick();
    expect(raw(ID).answerSize).toBe('large');
    expect(store.has(scopedPrefsKey(ID, 'personal'))).toBe(true);
    expect(store.has('smartdock-agent-prefs:v1:1')).toBe(false);

    const other = { tenantId: 't1', userId: '2' };
    expect(getAgentPrefs(other).answerSize).toBe('standard');
    expect(store.has(scopedPrefsKey(other, 'personal'))).toBe(false);
  });

  it('同一用户拿到同一份 reactive（改一处，别处跟着变）', () => {
    const A = { tenantId: 't1', userId: '3' };
    const a = getAgentPrefs(A);
    const b = getAgentPrefs(A);
    a.sendKey = 'ctrl-enter';
    expect(b.sendKey).toBe('ctrl-enter');
  });

  it('旧存档缺字段用默认值补齐（不出现 undefined 档位）', async () => {
    const A4 = { tenantId: 't1', userId: '4' };
    store.set(scopedPrefsKey(A4, 'personal'), JSON.stringify({ toolsOpen: true }));
    const p = getAgentPrefs(A4);
    expect(p.toolsOpen).toBe(true);
    expect(p.streamOutput).toBe(true);
  });

  it('分作用域不串：company 与 personal 是两份格子', () => {
    const A5 = { tenantId: 't1', userId: '5' };
    const personal = getAgentPrefs(A5, 'personal');
    const company = getAgentPrefs(A5, 'company');
    personal.answerSize = 'large';
    expect(company.answerSize).toBe('standard');
    expect(personal.answerSize).toBe('large');
  });

  it('动效档位：减弱恒真，标准恒假，跟随系统看系统偏好', () => {
    const A6 = { tenantId: 't1', userId: '6' };
    const p = getAgentPrefs(A6);
    p.motion = 'reduced';
    expect(motionReduced(p)).toBe(true);
    p.motion = 'full';
    expect(motionReduced(p)).toBe(false);
  });

  it('上次使用时间按身份+作用域分键', () => {
    expect(lastUseKey(ID, 'personal')).toBe('assistant:lastUse:t1:1:personal');
    expect(lastUseKey(ID, 'company')).toBe('assistant:lastUse:t1:1:company');
    expect(lastUseKey(ID, 'personal')).not.toBe(lastUseKey({ tenantId: 't1', userId: '2' }, 'personal'));
  });
});

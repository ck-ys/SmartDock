import { describe, expect, it, vi } from 'vitest';
import { nextTick } from 'vue';

/* 多轮审查回修（2026-12-26）：自动保存按格子串行、失败待补推不被更早请求的成功误清。 */

type Pending = { payload: { answerPreference: string }; resolve: () => void; reject: (e?: unknown) => void };

const h = vi.hoisted(() => ({
  pending: [] as Pending[],
  remote: {
    saved: true,
    sendKey: 'enter',
    streamOutput: true,
    toolsOpen: false,
    autoRetry: true,
    motion: 'system',
    answerSize: 'standard',
    askAutoContinue: true,
    answerPreference: ''
  }
}));

vi.mock('@/api/smartdock/assistant', () => ({
  getAssistantUserPref: () => Promise.resolve({ data: { ...h.remote } }),
  saveAssistantUserPref: (payload: Pending['payload']) =>
    new Promise<void>((resolve, reject) => {
      h.pending.push({ payload, resolve, reject });
    })
}));

const store = new Map<string, string>();
vi.stubGlobal('localStorage', {
  getItem: (k: string) => store.get(k) ?? null,
  setItem: (k: string, v: string) => store.set(k, String(v)),
  removeItem: (k: string) => store.delete(k)
});

const { getAgentPrefs } = await import('./prefsStore');

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
async function drain(): Promise<void> {
  for (let i = 0; i < 4; i++) {
    await nextTick();
    await new Promise((r) => setTimeout(r, 0));
  }
}

describe('prefsStore 自动保存并发顺序', () => {
  it('前一次保存未返回时，后一次改动排队等待，不并发抢跑', async () => {
    const p = getAgentPrefs('order-a');
    await drain();
    const start = h.pending.length;
    p.answerPreference = '先给结论';
    await wait(850);
    await drain();
    expect(h.pending.length - start).toBe(1);

    p.answerPreference = '分点回答';
    await wait(850);
    await drain();
    // 第一条还在途：第二条只能排队，不能同时发出去（否则旧请求后落库会把新值盖回旧值）
    expect(h.pending.length - start).toBe(1);

    h.pending[start].resolve();
    await drain();
    expect(h.pending.length - start).toBe(2);
    expect(h.pending[start + 1].payload.answerPreference).toBe('分点回答');

    h.pending[start + 1].resolve();
    await drain();
  });

  it('后一次失败留下的待补推，不被更早那次保存的成功回调误清；再进页面会补推', async () => {
    const p = getAgentPrefs('order-b');
    await drain();
    const start = h.pending.length;
    p.answerPreference = '第一版';
    await wait(850);
    await drain();
    expect(h.pending.length - start).toBe(1);

    p.answerPreference = '第二版';
    await wait(850);
    await drain();

    const beforeFinish = h.pending.length - start;
    if (beforeFinish === 2) {
      // 旧实现并发：第二版先失败留 pendingPush，第一版后成功把它的待补推清掉
      h.pending[start + 1].reject(new Error('network'));
      await drain();
      h.pending[start].resolve();
      await drain();
    } else {
      // 新实现串行：第一版先成功，再发第二版；第二版失败留下待补推
      expect(beforeFinish).toBe(1);
      h.pending[start].resolve();
      await drain();
      expect(h.pending.length - start).toBe(2);
      expect(h.pending[start + 1].payload.answerPreference).toBe('第二版');
      h.pending[start + 1].reject(new Error('network'));
      await drain();
    }

    // 再进页面：待补推还在 → 800ms 后补发一次（payload 是当前值「第二版」）
    getAgentPrefs('order-b');
    await wait(850);
    await drain();
    expect(h.pending.length - start).toBe(3);
    expect(h.pending[start + 2].payload.answerPreference).toBe('第二版');
    h.pending[start + 2].resolve();
    await drain();
  });
});

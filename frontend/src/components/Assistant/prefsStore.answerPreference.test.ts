import { beforeEach, describe, expect, it, vi } from 'vitest';
import { nextTick } from 'vue';

/* 第二轮数据边界审查 P1：新前端未拉完/拉取失败/只改别的设置时，整份 PUT 不能把云端回答偏好顺手清空。
   规则：回答偏好只在用户本次改过（含显式清空）时才带；未改过省略该字段，由后端保留库中原值。 */

type Payload = {
  sendKey?: string;
  streamOutput?: boolean;
  answerSize?: string;
  answerPreference?: string;
};
type Remote = {
  saved: boolean;
  sendKey: string;
  streamOutput: boolean;
  toolsOpen: boolean;
  autoRetry: boolean;
  motion: string;
  answerSize: string;
  askAutoContinue: boolean;
  answerPreference: string;
};

const h = vi.hoisted(() => ({
  saved: [] as Payload[],
  getImpl: null as null | (() => Promise<unknown>)
}));

vi.mock('@/api/smartdock/assistant', () => ({
  getAssistantUserPref: () =>
    h.getImpl ? h.getImpl() : Promise.resolve({ data: { saved: false } }),
  saveAssistantUserPref: (p: Payload) => {
    h.saved.push({ ...p });
    return Promise.resolve();
  }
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
async function afterDebounce(): Promise<void> {
  await wait(850);
  await drain();
}

const REMOTE: Remote = {
  saved: true,
  sendKey: 'enter',
  streamOutput: true,
  toolsOpen: false,
  autoRetry: true,
  motion: 'system',
  answerSize: 'standard',
  askAutoContinue: true,
  answerPreference: '云端偏好'
};

describe('prefsStore 回答偏好省略/显式提交', () => {
  beforeEach(() => {
    h.saved.length = 0;
    h.getImpl = null;
  });

  it('拉取在途时改别的设置：推送不带回答偏好；拉回后只补显示不覆盖本地改动、也不回推', async () => {
    let resolveGet!: (v: unknown) => void;
    h.getImpl = () => new Promise((r) => (resolveGet = r));
    const p = getAgentPrefs('ap-pending');
    await drain();

    p.sendKey = 'ctrl-enter';
    await afterDebounce();
    const before = h.saved.length;
    expect(before).toBe(1);
    expect('answerPreference' in h.saved[before - 1]).toBe(false);

    resolveGet({ data: { ...REMOTE } });
    await drain();
    await afterDebounce();
    expect(p.sendKey).toBe('ctrl-enter');
    expect(p.answerPreference).toBe('云端偏好');
    expect(h.saved.length).toBe(before);
  });

  it('拉取失败时改别的设置：不带回答偏好；显式改/清空才带；保存成功后再改别的项仍不带', async () => {
    h.getImpl = () => Promise.reject(new Error('offline'));
    const p = getAgentPrefs('ap-fail');
    await drain();

    p.streamOutput = false;
    await afterDebounce();
    expect(h.saved.length).toBe(1);
    expect('answerPreference' in h.saved[0]).toBe(false);

    p.answerPreference = '分点回答';
    await afterDebounce();
    expect(h.saved.length).toBe(2);
    expect(h.saved[1].answerPreference).toBe('分点回答');

    p.sendKey = 'ctrl-enter';
    await afterDebounce();
    expect(h.saved.length).toBe(3);
    expect('answerPreference' in h.saved[2]).toBe(false);

    p.answerPreference = '';
    await afterDebounce();
    expect(h.saved.length).toBe(4);
    expect(h.saved[3].answerPreference).toBe('');
  });

  it('拉取成功后只改别的设置：不带回答偏好（避免陈旧标签页覆盖云端）', async () => {
    h.getImpl = () => Promise.resolve({ data: { ...REMOTE } });
    const p = getAgentPrefs('ap-stale');
    await drain();
    await afterDebounce();
    expect(p.answerPreference).toBe('云端偏好');

    p.answerSize = 'large';
    await afterDebounce();
    expect(h.saved.length).toBe(1);
    expect(h.saved[0].answerSize).toBe('large');
    expect('answerPreference' in h.saved[0]).toBe(false);
  });
});

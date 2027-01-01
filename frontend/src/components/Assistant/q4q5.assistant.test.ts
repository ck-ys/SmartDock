import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { AguiHandlers } from '@/api/smartdock/assistant/types';

let liveHandlers: AguiHandlers | null = null;
let resolveDone: ((r: 'finished' | 'error' | 'stopped' | 'disconnected') => void) | null = null;
let startCalls = 0;
const inputs: Array<{ forwardedProps?: Record<string, unknown> }> = [];
let issueResponder: ((runId?: string) => unknown) | null = null;

vi.mock('@/api/smartdock/assistant/folder', () => ({
  listFolders: vi.fn(async () => []),
  getFolderInfo: vi.fn(async () => null),
  renameFolder: vi.fn(),
  pinFolder: vi.fn(),
  archiveFolder: vi.fn(),
  updateFolderIcon: vi.fn()
}));
vi.mock('@/api/smartdock/ai', () => ({
  issueAssistantFullAccessTicket: async () => ({
    code: 200,
    data: { ticket: 'tk-test', expiresAt: Date.now() + 1_800_000, ttlSeconds: 1800 }
  })
}));
vi.mock('@/utils/auth', () => ({ getToken: () => 'test-token' }));
vi.mock('@/api/smartdock/assistant/aguiClient', () => ({
  createAguiClient: () => ({
    startTurn: (input: { forwardedProps?: Record<string, unknown> }, handlers: AguiHandlers) => {
      liveHandlers = handlers;
      inputs.push(input);
      startCalls += 1;
      const done = new Promise<'finished' | 'error' | 'stopped' | 'disconnected'>((resolve) => {
        resolveDone = resolve;
      });
      return { stop: () => undefined, done };
    }
  })
}));
vi.mock('@/api/smartdock/assistant', () => ({
  getPendingHitl: async () => ({ data: [] as unknown[] }),
  getPendingAskUser: async () => ({ data: [] as unknown[] }),
  getConversationTodo: async () => ({ code: 200, msg: 'ok', data: [] }),
  getFollowups: async () => ({ code: 200, msg: 'ok', data: {} }),
  getRunIssue: async (runId?: string) =>
    issueResponder ? issueResponder(runId) : { code: 200, msg: 'ok', data: null },
  revokeAssistantAction: async () => ({ code: 200, msg: '操作成功', data: '已撤回' }),
  getAssistantPlanState: async () => ({ code: 200, msg: 'ok', data: { status: 'none' } }),
  getConversationByThread: async () => ({ code: 200, msg: 'ok', data: null }),
  listMessages: async () => ({ code: 200, msg: 'ok', data: [] }),
  rewindPreflight: async () => ({ code: 200, msg: 'ok', data: null }),
  rewindConversation: async () => ({ code: 200, msg: 'ok', data: null })
}));

import { ASSISTANT_ISSUE_COPY, isQuotaDailyError, useAssistant, type UseAssistantOptions } from './useAssistant';
import { scopedAssistantKey } from '@/utils/scopeContext';

const DAILY_MSG = '今天的免费额度已用完（服务商回了 429），明天恢复；请换一个模型再问';
const DAILY_MSG_SHORT = '今天的免费次数已用完，明天恢复';

const storageMap = new Map<string, string>();
const storage = {
  getItem: (k: string) => storageMap.get(k) ?? null,
  setItem: (k: string, v: string) => void storageMap.set(k, String(v)),
  removeItem: (k: string) => void storageMap.delete(k)
};

async function flushMicrotasks(times = 10) {
  for (let i = 0; i < times; i += 1) {
    await Promise.resolve();
  }
}

function makeAssistant(extra: Partial<UseAssistantOptions> = {}) {
  let draft = '';
  return useAssistant({
    ticker: (fn: () => void) => {
      void fn;
      return () => undefined;
    },
    onToast: () => undefined,
    getDraft: () => draft,
    clearDraft: () => {
      draft = '';
    },
    ...extra
  });
}

async function startTurn(a: ReturnType<typeof useAssistant>, q = '问一下') {
  a.state.gateDone = true;
  a.send(q);
  await Promise.resolve();
  return a.cur()!;
}

beforeEach(() => {
  storageMap.clear();
  liveHandlers = null;
  resolveDone = null;
  startCalls = 0;
  inputs.length = 0;
  issueResponder = null;
  vi.stubGlobal('localStorage', storage);
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe('Q4 quota_daily 识别与错误状态', () => {
  it('纯函数识别：quota_daily 码与固定中文话术命中（rate 码带免费额度话术也按每日额度处理）；普通 429 不命中', () => {
    expect(isQuotaDailyError('quota_daily', 'anything')).toBe(true);
    expect(isQuotaDailyError('429', DAILY_MSG)).toBe(true);
    expect(isQuotaDailyError('429', DAILY_MSG_SHORT)).toBe(true);
    expect(isQuotaDailyError('', DAILY_MSG)).toBe(true);
    expect(isQuotaDailyError('rate', DAILY_MSG)).toBe(true);

    expect(isQuotaDailyError('429', '请求太频繁')).toBe(false);
    expect(isQuotaDailyError('429', '管理员已暂停你的 AI 助手使用，如有疑问请联系管理员')).toBe(false);
    expect(isQuotaDailyError('429', '今日对话额度已用完（每人每日 20 回合），明日 0 点自动恢复')).toBe(false);
  });

  it('ASSISTANT_ISSUE_COPY.quota_daily 有条目且不复用旧 quota/wait/retry 动作', () => {
    expect(ASSISTANT_ISSUE_COPY.quota_daily).toBeTruthy();
    expect(ASSISTANT_ISSUE_COPY.quota_daily.text).toBe('这个模型今天的免费次数已用完，明天恢复');
    expect(ASSISTANT_ISSUE_COPY.quota_daily.action).toBe('quotaDaily');
  });

  it.each([
    ['quota_daily', DAILY_MSG],
    ['429', DAILY_MSG],
    ['429', DAILY_MSG_SHORT]
  ])('onRunError（code=%s）：写 issueCode=quota_daily，不走限流/倒计时/自动重试', async (code, msg) => {
    const a = makeAssistant();
    const turn = await startTurn(a, '再问一次');
    liveHandlers!.onRunError?.(msg, code);
    resolveDone?.('finished');
    await flushMicrotasks();
    expect(a.state.sending).toBe(false);
    expect(turn.phase).toBe('error');
    expect(turn.issueCode).toBe('quota_daily');
    expect(turn.errorDetail).toBe(msg);
    expect(turn.rateLimited ?? false).toBe(false);
    expect(turn.retryAfterAt).toBeUndefined();
    expect(turn.autoRetried).toBeFalsy();
    expect(a.state.turns).toHaveLength(1);
  });

  it('Q4 不自动重试：错误后等待 1.2 秒仍只有一轮', async () => {
    vi.useFakeTimers();
    const a = makeAssistant();
    a.state.gateDone = true;
    a.send('再问一次');
    await flushMicrotasks(2);
    liveHandlers!.onRunError?.(DAILY_MSG, 'quota_daily');
    resolveDone?.('finished');
    await flushMicrotasks();
    expect(a.state.sending).toBe(false);
    vi.advanceTimersByTime(1200);
    await flushMicrotasks();
    expect(startCalls).toBe(1);
    expect(a.state.turns).toHaveLength(1);
  });

  it('普通 429 仍按限流处理（rateLimited / retryAfterAt / 60 秒提示）', async () => {
    const a = makeAssistant();
    const turn = await startTurn(a, '再问一次');
    liveHandlers!.onRunError?.('请求太频繁', '429', { retryAfter: 12, status: 429 });
    resolveDone?.('finished');
    await flushMicrotasks();
    expect(turn.phase).toBe('error');
    expect(turn.issueCode).toBeUndefined();
    expect(turn.rateLimited).toBe(true);
    expect(turn.errorMsg).toBe('请求太频繁，被限流了');
    expect(turn.retryAfterAt).toBeTruthy();
  });

  it('scheduleIssuePull：error 轮无正文时拉回 quota_daily 并写入 issueCode/issueDetail', async () => {
    vi.useFakeTimers();
    issueResponder = () => ({
      code: 200,
      msg: 'ok',
      data: { id: 'i1', code: 'quota_daily', detail: 'OpenRouter 429 free-models-per-day' }
    });
    const a = makeAssistant();
    a.state.gateDone = true;
    a.send('问一下');
    await flushMicrotasks(2);
    const turn = a.cur()!;
    expect(turn.issueCode).toBeUndefined();
    resolveDone?.('disconnected');
    await flushMicrotasks();
    expect(turn.phase).toBe('error');
    expect(turn.issueCode).toBeUndefined();
    vi.advanceTimersByTime(1500);
    await flushMicrotasks(12);
    expect(turn.issueCode).toBe('quota_daily');
    expect(turn.issueDetail).toBe('OpenRouter 429 free-models-per-day');
    expect(turn.phase).toBe('error');
    expect(turn.rateLimited ?? false).toBe(false);
  });

  it('scheduleIssuePull：拉回 rate 码时补 60 秒限流等待态，不误报 quota_daily', async () => {
    vi.useFakeTimers();
    issueResponder = () => ({
      code: 200,
      msg: 'ok',
      data: { id: 'i2', code: 'rate', detail: 'RateLimitException 429 please retry in 60s' }
    });
    const a = makeAssistant();
    a.state.gateDone = true;
    a.send('问一下');
    await flushMicrotasks(2);
    const turn = a.cur()!;
    resolveDone?.('disconnected');
    await flushMicrotasks();
    expect(turn.phase).toBe('error');
    vi.advanceTimersByTime(1500);
    await flushMicrotasks(12);
    expect(turn.issueCode).toBe('rate');
    expect(turn.rateLimited).toBe(true);
    expect(turn.retryAfterAt).toBeTruthy();
    expect(turn.errorMsg).toBe(ASSISTANT_ISSUE_COPY.rate.text);
  });
});

describe('Q5 modelPin scope key 与发送注入', () => {
  it('新任务（无 threadId、草稿态）按租户+账号+范围读 pin 注入；旧对话维键不读', async () => {
    const key = scopedAssistantKey('modelPin', { tenantId: 't1', userId: 'u1' }, 'personal');
    expect(key).toBe('assistant:modelPin:t1:u1:personal');
    storage.setItem(`${key}:th-old`, 'old-model');

    const a = makeAssistant({ identity: { tenantId: 't1', userId: 'u1' }, scope: 'personal' });
    a.state.gateDone = true;
    a.state.draftMode = true;
    a.state.threadId = '';
    a.send('新任务');
    await flushMicrotasks(2);
    expect(inputs[0].forwardedProps?.modelConfigId).toBeUndefined();
    resolveDone?.('finished');
    await flushMicrotasks();

    storage.setItem(key, '900');
    a.state.threadId = '';
    a.state.draftMode = true;
    a.send('新任务二');
    await flushMicrotasks(2);
    expect(inputs[1].forwardedProps?.modelConfigId).toBe('900');
    resolveDone?.('finished');
    await flushMicrotasks();
  });

  it.each([
    ['不同账号', { tenantId: 't1', userId: 'u2' }, 'personal' as const],
    ['不同租户', { tenantId: 't2', userId: 'u1' }, 'personal' as const],
    ['不同作用域', { tenantId: 't1', userId: 'u1' }, 'tenant' as const]
  ])('隔离：%s 不串用 u1/t1/personal 的 pin', async (_label, identity, scope) => {
    storage.setItem(scopedAssistantKey('modelPin', { tenantId: 't1', userId: 'u1' }, 'personal'), '900');
    const a = makeAssistant({ identity, scope });
    const turn = await startTurn(a, '新任务');
    expect(turn.question).toBe('新任务');
    expect(inputs[0].forwardedProps?.modelConfigId).toBeUndefined();
  });

  it('确认补跑（resume）同样按 scope key 读取当前 pin 注入 modelConfigId', async () => {
    const key = scopedAssistantKey('modelPin', { tenantId: 't1', userId: 'u1' }, 'personal');
    storage.setItem(key, '900');
    const a = makeAssistant({ identity: { tenantId: 't1', userId: 'u1' }, scope: 'personal' });
    a.state.gateDone = true;
    a.send('导出');
    await flushMicrotasks(2);
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [
        {
          id: 'th:call1',
          toolCallId: 'call1',
          reason: 'tool_call',
          message: '确认执行',
          metadata: { toolName: 'confirm_export', toolInput: {} }
        }
      ]
    });
    resolveDone?.('finished');
    await flushMicrotasks();
    expect(a.cur()!.phase).toBe('waiting');

    storage.setItem(key, '901');
    void a.resolveHitl(true);
    await vi.waitFor(() => expect(inputs.length).toBe(2));
    expect(inputs[1].forwardedProps?.modelConfigId).toBe('901');
    liveHandlers!.onFinished?.(undefined);
    resolveDone?.('finished');
    await flushMicrotasks();
  });
});

import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { AguiHandlers } from '@/api/smartdock/assistant/types';
import { OPENING_BLOCKED_MSG, createOpeningGuard } from './assistantOpening';

let liveHandlers: AguiHandlers | null = null;
let resolveDone: ((r: 'finished' | 'error' | 'stopped' | 'disconnected') => void) | null = null;
let stopCalls = 0;
let startCalls = 0;
let lastInput: { threadId?: string } | null = null;
const stopRunCalls: Array<[string, string | undefined]> = vi.hoisted(() => []);

// 项目工作区（FE-2）：useAssistant 现引入 folderWorkspaceStore→folder API→request→router→window；node 环境需挡住这条请求链，断言不变
vi.mock('@/api/smartdock/assistant/folder', () => ({
  listFolders: vi.fn(async () => []),
  getFolderInfo: vi.fn(async () => null),
  renameFolder: vi.fn(),
  pinFolder: vi.fn(),
  archiveFolder: vi.fn(),
  updateFolderIcon: vi.fn()
}));
vi.mock('@/api/smartdock/assistant/aguiClient', () => ({
  createAguiClient: () => ({
    startTurn: (input: { threadId?: string }, handlers: AguiHandlers) => {
      startCalls += 1;
      liveHandlers = handlers;
      lastInput = input;
      const done = new Promise<'finished' | 'error' | 'stopped' | 'disconnected'>((resolve) => {
        resolveDone = resolve;
      });
      return {
        stop: () => {
          stopCalls += 1;
        },
        done
      };
    }
  })
}));

vi.mock('@/api/smartdock/assistant', () => ({
  getPendingHitl: async () => ({ data: [] as unknown[] }),
  getPendingAskUser: async () => ({ data: null }),
  getConversationTodo: async () => ({ code: 200, msg: 'ok', data: [] }),
  getFollowups: async () => ({ code: 200, msg: 'ok', data: {} }),
  getRunIssue: async () => ({ code: 200, msg: 'ok', data: null }),
  revokeAssistantAction: async () => ({ code: 200, msg: 'ok', data: '' }),
  getAssistantPlanState: async () => ({ code: 200, msg: 'ok', data: { status: 'none' } }),
  stopAssistantRun: async (threadId: string, runId?: string) => {
    stopRunCalls.push([threadId, runId]);
  }
}));

import { useAssistant } from './useAssistant';

function setup() {
  const toasts: string[] = [];
  const a = useAssistant({
    ticker: () => () => undefined,
    onToast: (t) => toasts.push(t)
  });
  return { a, toasts };
}

beforeEach(() => {
  liveHandlers = null;
  resolveDone = null;
  stopCalls = 0;
  startCalls = 0;
  lastInput = null;
  stopRunCalls.length = 0;
  vi.clearAllTimers();
});

/**
 * B2：加载期禁发 / 防串 threadId——状态机入口必须挡住发送，
 * 加载完成后恢复用新会话 threadId 发送（旧 threadId 不会被带出去）。
 */
describe('B2 useAssistant opening 发送闸', () => {
  it('慢加载期间点发送被拦、不带旧 threadId；commit 后可以发且发到新会话', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.state.threadId = 'old-thread';
    const guard = createOpeningGuard<string>({
      setOpening: (o) => {
        a.state.opening = o;
      }
    });

    // 模拟点击另一个会话后历史还在路上（opening=true，state.threadId 还没切）
    const mySeq = guard.begin('new-thread', 'new-thread');
    a.send('加载中点发送');
    expect(startCalls).toBe(0);
    expect(a.state.turns).toHaveLength(0);
    expect(a.state.queue).toHaveLength(0);
    expect(a.state.threadId).toBe('old-thread');
    expect(toasts).toContain(OPENING_BLOCKED_MSG);

    // 模拟 applyHistory 完成：threadId 换成新会话，再 commit 撤下 opening
    a.state.threadId = 'new-thread';
    expect(guard.commit(mySeq)).toBe(true);
    expect(a.state.opening).toBe(false);
    a.send('加载完成后的问题');
    await Promise.resolve();
    expect(startCalls).toBe(1);
    expect(lastInput?.threadId).toBe('new-thread');
    expect(a.cur()?.question).toBe('加载完成后的问题');

    resolveDone?.('stopped');
    await Promise.resolve();
  });

  it('stop 真正幂等：连点只发一次停止；newSession({ skipStop: true }) 不二次 stop 且清 opening', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('一轮');
    await Promise.resolve();
    a.stop();
    a.stop();
    expect(stopCalls).toBe(1);
    await vi.waitFor(() => expect(stopRunCalls.length).toBe(1));

    a.state.opening = true;
    a.newSession({ skipStop: true });
    expect(stopCalls).toBe(1);
    expect(a.state.opening).toBe(false);
    expect(a.state.sending).toBe(false);
    expect(a.state.turns).toHaveLength(0);

    resolveDone?.('stopped');
    await Promise.resolve();
  });
});

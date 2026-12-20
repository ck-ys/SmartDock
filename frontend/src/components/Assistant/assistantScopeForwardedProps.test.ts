/**
 * 作用域随 AGUI run 上行（Q8/Q19 + BE-SCOPE 补口）。
 *
 * 后端 AssistantRefreshGuardAdapterFactory 的 syncMentionedSkills 从本条 run 的
 * forwardedProps.activeScope / active_scope 读取作用域（白名单归一，非法回落 tenant）。
 * 前端两处 startTurn（runTurn 与 HITL resume）都必须显式带上当前作用域，
 * 否则运行时作用域回落 tenant。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import type { AguiHandlers } from '@/api/smartdock/assistant/types';

let liveHandlers: AguiHandlers | null = null;
let resolveDone: ((r: 'finished' | 'error' | 'stopped' | 'disconnected') => void) | null = null;
const inputs: Array<{ resume?: unknown; forwardedProps?: Record<string, unknown> }> = [];

// 项目工作区（FE-2）：useAssistant 现引入 folderWorkspaceStore→folder API→request→router→window；node 环境需挡住这条请求链，断言不变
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
vi.mock('@/api/smartdock/assistant/aguiClient', () => ({
  createAguiClient: () => ({
    startTurn: (input: { resume?: unknown; forwardedProps?: Record<string, unknown> }, handlers: AguiHandlers) => {
      liveHandlers = handlers;
      inputs.push(input);
      const done = new Promise<'finished' | 'error' | 'stopped' | 'disconnected'>((resolve) => {
        resolveDone = resolve;
      });
      return { stop: () => undefined, done };
    }
  })
}));
vi.mock('@/api/smartdock/assistant', () => ({
  getPendingHitl: async () => ({ data: [] as unknown[] }),
  getConversationTodo: async () => ({ code: 200, msg: 'ok', data: [] }),
  getFollowups: async () => ({ code: 200, msg: 'ok', data: {} }),
  getAssistantPlanState: async () => ({ code: 200, msg: 'ok', data: { status: 'none' } }),
  stopAssistantRun: async () => undefined,
  revokeAssistantAction: async () => ({ code: 200, msg: '操作成功', data: '已撤回' })
}));

import { useAssistant } from './useAssistant';
import { getActiveScope, resetScopeRuntimeForTests, switchScope } from '@/utils/scopeContext';

function makeAssistant() {
  return useAssistant({
    ticker: (fn: () => void) => {
      void fn;
      return () => undefined;
    },
    onToast: () => undefined,
    getDraft: () => '',
    clearDraft: () => undefined
  });
}

function interruptAskTool(toolName: string, callId: string) {
  liveHandlers!.onFinished?.({
    type: 'interrupt',
    interrupts: [
      {
        id: `th-1:${callId}`,
        toolCallId: callId,
        reason: 'tool_call',
        message: '确认执行',
        metadata: { toolName, toolInput: {} }
      }
    ]
  });
}

beforeEach(() => {
  inputs.length = 0;
  liveHandlers = null;
  resolveDone = null;
  resetScopeRuntimeForTests();
});

afterEach(() => {
  resetScopeRuntimeForTests();
});

describe('AGUI forwardedProps 携带当前作用域 activeScope', () => {
  it('runTurn：默认 personal，切换作用域后下一发跟新作用域（与请求头同源 getActiveScope）', async () => {
    const a = makeAssistant();
    a.state.gateDone = true;

    a.send('第一条');
    await vi.waitFor(() => expect(inputs.length).toBe(1));
    expect(inputs[0].forwardedProps?.activeScope).toBe('personal');
    resolveDone?.('finished');
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    switchScope('company', { identity: { tenantId: 't1', userId: '7' }, deploymentMode: 'org' });
    expect(getActiveScope()).toBe('company');
    a.send('第二条');
    await vi.waitFor(() => expect(inputs.length).toBe(2));
    expect(inputs[1].forwardedProps?.activeScope).toBe('company');
    resolveDone?.('finished');
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('HITL 确认补跑（resume）：resolveHitl 的 forwardedProps 同样携带 activeScope', async () => {
    const a = makeAssistant();
    a.state.gateDone = true;
    switchScope('tenant', { identity: { tenantId: 't1', userId: '7' }, deploymentMode: 'org' });

    a.send('帮我导出');
    await vi.waitFor(() => expect(inputs.length).toBe(1));
    expect(inputs[0].forwardedProps?.activeScope).toBe('tenant');
    interruptAskTool('confirm_export', 'call_scope_1');
    resolveDone?.('finished');
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    void a.resolveHitl(true);
    await vi.waitFor(() => expect(inputs.length).toBe(2));
    expect(inputs[1].forwardedProps?.resumeRound).toBe(true);
    expect(inputs[1].forwardedProps?.activeScope).toBe('tenant');
    liveHandlers!.onFinished?.(undefined);
    resolveDone?.('finished');
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });
});

describe('源码接线守卫：两处 startTurn 的 forwardedProps 均注入 activeScope', () => {
  const HERE = path.dirname(fileURLToPath(import.meta.url));
  const SRC = fs.readFileSync(path.join(HERE, 'useAssistant.ts'), 'utf8');

  function forwardedBlocks(src: string): string[] {
    const blocks: string[] = [];
    const marker = 'forwardedProps: {';
    let idx = src.indexOf(marker);
    while (idx >= 0) {
      const start = src.indexOf('{', idx);
      let depth = 0;
      let i = start;
      for (; i < src.length; i += 1) {
        const ch = src[i];
        if (ch === '{') depth += 1;
        else if (ch === '}') {
          depth -= 1;
          if (depth === 0) {
            i += 1;
            break;
          }
        }
      }
      blocks.push(src.slice(idx, i));
      idx = src.indexOf(marker, i);
    }
    return blocks;
  }

  it('恰好两处 forwardedProps（runTurn 与 HITL resume），每处都带 activeScope: getActiveScope()', () => {
    const blocks = forwardedBlocks(SRC);
    expect(blocks).toHaveLength(2);
    for (const block of blocks) {
      expect(block).toContain('activeScope: getActiveScope()');
    }
    expect((SRC.match(/client\.startTurn\(/g) || []).length).toBe(2);
    // resume 那一块必须带 resumeRound，并同时带作用域（防止只改 runTurn 漏补跑）
    const resumeBlock = blocks.find((b) => b.includes('resumeRound: true'));
    expect(resumeBlock).toBeTruthy();
    expect(resumeBlock).toContain('activeScope: getActiveScope()');
  });

  it('续看 attach 路径不构造 forwardedProps，作用域由请求头携带（aguiClient attach 带 scopeRequestHeaders）', () => {
    const attachFn = SRC.slice(SRC.indexOf('function attachRunning('), SRC.indexOf('function resumeStreamingPlaceholder('));
    expect(attachFn).toMatch(/client\s+\.attach\(/);
    expect(attachFn).not.toContain('forwardedProps');
    const agui = fs.readFileSync(path.resolve(HERE, '../../api/smartdock/assistant/aguiClient.ts'), 'utf8');
    const attachAt = agui.indexOf('function attach(');
    const attachSrc = agui.slice(attachAt);
    expect(attachSrc).toContain('...scopeRequestHeaders()');
  });
});

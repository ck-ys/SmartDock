/**
 * 项目工作区（契约 §6.1）：每条 run 的 folderId 注入。
 *
 * 纯函数 folderIdForRun 决定带哪个项目；两处 forwardedProps（runTurn 与 HITL resume）
 * 都必须走它，Composer 的 fwdProps 不再重复塞 folderId。
 * 本文件在 node 环境跑：按现有 useAssistant 测试同样 mock 掉会拉起请求封装的模块。
 */
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it, vi } from 'vitest';

vi.mock('@/api/smartdock/assistant', () => ({
  getPendingHitl: async () => ({ data: [] }),
  getPendingAskUser: async () => null,
  getConversationTodo: async () => ({ code: 200, msg: 'ok', data: [] }),
  getFollowups: async () => ({ code: 200, msg: 'ok', data: {} }),
  getRunIssue: async () => null,
  revokeAssistantAction: async () => ({ code: 200, msg: 'ok', data: '' }),
  getAssistantPlanState: async () => ({ code: 200, msg: 'ok', data: { status: 'none' } })
}));
vi.mock('@/api/smartdock/assistant/aguiClient', () => ({
  createAguiClient: () => ({ startTurn: () => ({ stop: () => undefined, done: Promise.resolve('finished') }) })
}));
vi.mock('@/api/smartdock/ai', () => ({
  issueAssistantFullAccessTicket: async () => ({ code: 200, data: { ticket: '', expiresAt: 0, ttlSeconds: 0 } })
}));
vi.mock('./folderWorkspaceStore', () => ({
  folderWorkspace: { draftMode: true, draftFolderId: null, threadId: null, threadFolderId: null }
}));

import { folderIdForRun } from './useAssistant';

describe('folderIdForRun', () => {
  it('草稿态：返回 draftFolderId（未选项目为 null）', () => {
    expect(
      folderIdForRun(
        { draftMode: true, draftFolderId: 'f-1', threadId: null, threadFolderId: null },
        'draft-thread'
      )
    ).toBe('f-1');
    expect(
      folderIdForRun(
        { draftMode: true, draftFolderId: null, threadId: null, threadFolderId: null },
        'draft-thread'
      )
    ).toBeNull();
  });

  it('非草稿且共享状态指向当前会话：返回该会话所属项目', () => {
    expect(
      folderIdForRun(
        { draftMode: false, draftFolderId: 'stale-draft', threadId: 't-1', threadFolderId: 'f-2' },
        't-1'
      )
    ).toBe('f-2');
  });

  it('非草稿但共享状态已是别的会话：返回 null（不把别的项目串进来）', () => {
    expect(
      folderIdForRun(
        { draftMode: false, draftFolderId: 'f-1', threadId: 't-other', threadFolderId: 'f-2' },
        't-1'
      )
    ).toBeNull();
  });

  it('非草稿普通任务（threadFolderId 为 null）返回 null', () => {
    expect(
      folderIdForRun(
        { draftMode: false, draftFolderId: 'f-1', threadId: 't-1', threadFolderId: null },
        't-1'
      )
    ).toBeNull();
  });
});

describe('useAssistant / Composer 源码接线守卫', () => {
  const src = readFileSync(resolve(__dirname, 'useAssistant.ts'), 'utf8');
  const composer = readFileSync(resolve(__dirname, 'Composer.vue'), 'utf8');

  function forwardedBlocks(text: string): string[] {
    const blocks: string[] = [];
    const marker = 'forwardedProps: {';
    let idx = text.indexOf(marker);
    while (idx >= 0) {
      const start = text.indexOf('{', idx);
      let depth = 0;
      let i = start;
      for (; i < text.length; i += 1) {
        const ch = text[i];
        if (ch === '{') depth += 1;
        else if (ch === '}') {
          depth -= 1;
          if (depth === 0) {
            i += 1;
            break;
          }
        }
      }
      blocks.push(text.slice(idx, i));
      idx = text.indexOf(marker, i);
    }
    return blocks;
  }

  it('useAssistant 引入 folderWorkspace 并导出 folderIdForRun', () => {
    expect(src).toContain("import { folderWorkspace } from './folderWorkspaceStore';");
    expect(src).toContain('export function folderIdForRun(');
  });

  it('两处 forwardedProps 都注入 folderId，且 ...fwd 仍在注入之后', () => {
    const blocks = forwardedBlocks(src);
    expect(blocks).toHaveLength(2);
    // 运行入口有几处，就必须有几份带项目编号的 forwardedProps：多出一条不带项目的 startTurn 等于悄悄开一条无项目的任务
    expect(src.split('client.startTurn(').length - 1, 'client.startTurn 调用处个数').toBe(2);
    for (const block of blocks) {
      expect(block).toContain('folderIdForRun(folderWorkspace, state.threadId)');
    }
    const runBlock = blocks.find((b) => b.includes('planDecision'));
    expect(runBlock).toBeTruthy();
    expect(runBlock!.indexOf('folderIdForRun(folderWorkspace, state.threadId)')).toBeLessThan(
      runBlock!.indexOf('...fwd')
    );
    const resumeBlock = blocks.find((b) => b.includes('resumeRound: true'));
    expect(resumeBlock).toBeTruthy();
    expect(resumeBlock).toContain('folderIdForRun(folderWorkspace, state.threadId)');
  });

  it('Composer 的 fwdProps 不再塞 folderId（唯一来源是 useAssistant）', () => {
    const start = composer.indexOf('function fwdProps()');
    const end = composer.indexOf('function onInput(', start);
    expect(start).toBeGreaterThan(-1);
    const body = composer.slice(start, end > start ? end : start + 600);
    expect(body).not.toContain('folderId');
  });
});

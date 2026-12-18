/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import TurnBlock from './TurnBlock.vue';
import type { AssistantStep, AssistantTurn } from './useAssistant';
import { turnFixture } from '@/views/dev/galleryFixtures';

/**
 * 本轮改动摘要条（2026-12-11 文件改动摘要拍板 Q1-1 / Q2-1 / Q3-1 / Q4-1）——组件行为测试。
 *
 * 纯函数有 turnFiles.test.ts；这里守的是「接线」：摘要条真的渲染、行差真的取、
 * 大文件显示「—」而不是 +0、全部回滚后按钮真的消失、会话运行中按钮禁用。
 * 浏览器级门禁（.workshop/tmp/20261211-turnfiles-shots.cjs）继续覆盖真实 DOM 与截图。
 */
vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return {
    ...actual,
    ElMessage: Object.assign(vi.fn(), { success: vi.fn(), error: vi.fn() }),
    ElMessageBox: { ...actual.ElMessageBox, confirm: vi.fn(() => Promise.resolve()) }
  };
});
vi.mock('@/api/smartdock/assistant/workspaceFile', () => ({
  getWorkspaceFileContent: vi.fn(),
  listWorkspaceFileVersions: vi.fn(),
  restoreWorkspaceFile: vi.fn()
}));
vi.mock('@/api/smartdock/assistant', () => ({
  submitFeedback: vi.fn(),
  listConversations: vi.fn(),
  listMessages: vi.fn(),
  exportAssistantReport: vi.fn(),
  listAssistantFavorites: vi.fn(),
  addAssistantFavorite: vi.fn(),
  removeAssistantFavorite: vi.fn()
}));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ userId: 'u-test' }) }));
// 回合块自 Q2/Q7 起订阅作用域变化（initFavsScope / reloadFavs / resetMcpCatalog 是作用域接线，不是这里测的行为）：给空实现，断言范围不变
vi.mock('./mcpCatalog', () => ({
  ensureMcpCatalog: vi.fn(),
  resetMcpCatalog: vi.fn(),
  mcpServerOf: () => ''
}));
vi.mock('./favStore', () => ({
  initFavsScope: vi.fn(),
  reloadFavs: vi.fn(),
  useFavs: () => ({ has: () => false, add: () => false, remove: () => false })
}));

import { ElMessageBox } from 'element-plus';
import { getWorkspaceFileContent, listWorkspaceFileVersions, restoreWorkspaceFile } from '@/api/smartdock/assistant/workspaceFile';

const contentMock = getWorkspaceFileContent as unknown as ReturnType<typeof vi.fn>;
const versionsMock = listWorkspaceFileVersions as unknown as ReturnType<typeof vi.fn>;
const restoreMock = restoreWorkspaceFile as unknown as ReturnType<typeof vi.fn>;
const confirmMock = (ElMessageBox as unknown as { confirm: ReturnType<typeof vi.fn> }).confirm;

function step(name: string, result: unknown, status: AssistantStep['status'] = 'ok'): AssistantStep {
  return {
    id: `${name}-${status}`,
    name,
    verb: name,
    argsText: '',
    brief: '',
    resultFull: typeof result === 'string' ? result : JSON.stringify(result),
    status,
    startedAt: 0,
    durMs: 1
  };
}

function writeFile(path: string, version?: number, lines = 10): Record<string, unknown> {
  return { ok: true, path, name: path.split('/').pop(), bytes: 100, lines, version, modifiedAt: Date.now(), message: '已写入' };
}

const oldLines = Array.from({ length: 38 }, (_, i) => `第 ${String(i + 1).padStart(2, '0')} 行：周报内容占位`);
const newLines = oldLines.slice();
newLines[19] = '第 20 行：风险改为数据库迁移待复核';
newLines.push('附：下周计划 1', '附：下周计划 2', '附：下周计划 3', '附：下周计划 4');

function turnWithFiles(): AssistantTurn {
  return {
    ...turnFixture,
    steps: [
      step('write_file', writeFile('notes/weekly-report.md', 2, 38)),
      step('edit_file', writeFile('notes/weekly-report.md', 3, 42)),
      step('write_file', writeFile('notes/meeting.md', 1, 3)),
      step('write_file', '{"ok":false,"message":"磁盘满了"}', 'err')
    ]
  };
}

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function mount(turn: AssistantTurn, opts: { threadBusy?: boolean } = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () =>
      h(TurnBlock, {
        turn,
        now: Date.now(),
        threadId: 't-cas',
        autoLoadDiffs: true,
        threadBusy: opts.threadBusy ?? false
      })
  });
  app.component('el-popover', {
    name: 'ElPopover',
    setup(_props, { slots }) {
      return () => h('div', slots.default ? slots.default() : []);
    }
  });
  app.mount(host);
  await flush();
  return host;
}

function text(root: HTMLElement): string {
  return (root.textContent ?? '').replace(/\s+/g, ' ');
}

beforeEach(() => {
  vi.clearAllMocks();
  contentMock.mockImplementation(async (_thread: string, _path: string, version?: number | null) => ({
    content: version === 1 ? oldLines.join('\n') : newLines.join('\n'),
    lines: version === 1 ? 38 : 42,
    truncated: false
  }));
  versionsMock.mockResolvedValue([{ version: 1 }, { version: 2 }, { version: 3 }]);
  restoreMock.mockResolvedValue({});
  confirmMock.mockResolvedValue('confirm');
});

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('TurnBlock 本轮改动摘要条：接线行为', () => {
  it('抬头报文件数与失败数、合计行差；展开后每个文件一行', async () => {
    const root = await mount(turnWithFiles());
    const head = root.querySelector('.tfc-head') as HTMLElement;
    expect(head).toBeTruthy();
    expect(text(head)).toContain('本轮改动 2 个文件');
    expect(text(head)).toContain('1 个写入失败');
    expect(text(head)).toContain('+8');
    expect(text(head)).toContain('−1');
    expect(root.querySelector('.tfc-list')).toBeNull();

    (head as HTMLButtonElement).click();
    await flush();
    const rows = root.querySelectorAll('.tfc-row');
    expect(rows.length).toBe(2);
    expect(text(rows[0] as HTMLElement)).toContain('+5');
    expect(text(rows[0] as HTMLElement)).toContain('−1');
    expect(text(rows[1] as HTMLElement)).toContain('新建 · 需手动删除');
    expect(text(rows[1] as HTMLElement)).toContain('+3');
  });

  it('大文件超过 3000 行：显示「—」和原因，不渲染 +0 假数字', async () => {
    contentMock.mockImplementation(async () => ({
      content: Array.from({ length: 3001 }, (_, i) => `第 ${i + 1} 行`).join('\n'),
      lines: 3001,
      truncated: false
    }));
    const root = await mount(turnWithFiles());
    (root.querySelector('.tfc-head') as HTMLButtonElement).click();
    await flush(16);
    const weekly = root.querySelectorAll('.tfc-row')[0] as HTMLElement;
    expect(text(weekly)).toContain('—');
    expect(text(weekly)).not.toContain('+0');
    expect((weekly.querySelector('.tfc-diff') as HTMLElement).getAttribute('title')).toContain('3000 行');
    const head = text(root.querySelector('.tfc-head') as HTMLElement);
    expect(head).not.toContain('+0');
    expect(head).toContain('1 个未比');
  });

  it('回滚只还原已有文件：带期望当前版本；全部回滚后按钮消失并说明', async () => {
    const root = await mount(turnWithFiles());
    (root.querySelector('.tfc-head') as HTMLButtonElement).click();
    await flush();
    const button = root.querySelector('.tfc-rollback') as HTMLButtonElement;
    expect(button).toBeTruthy();
    expect(text(button)).toContain('1 个文件');

    button.click();
    await flush(16);
    // Q4 预检弹窗（三张板并行）：先只读预检，再点确认才写入
    const confirm = document.querySelector('.rpd-confirm') as HTMLButtonElement;
    expect(confirm).toBeTruthy();
    expect(confirm.disabled).toBe(false);
    confirm.click();
    await flush(16);
    expect(restoreMock).toHaveBeenCalledWith('t-cas', 'notes/weekly-report.md', 1, 3);
    expect(root.querySelector('.tfc-rollback')).toBeNull();
    expect(text(root.querySelector('.tfc-foot') as HTMLElement)).toContain('旧文件都已回滚');
    expect(text(root.querySelectorAll('.tfc-row')[0] as HTMLElement)).toContain('已回滚');
  });

  it('对话还在运行时回滚按钮禁用（不与进行中的写入抢）', async () => {
    const root = await mount(turnWithFiles(), { threadBusy: true });
    (root.querySelector('.tfc-head') as HTMLButtonElement).click();
    await flush();
    const button = root.querySelector('.tfc-rollback') as HTMLButtonElement;
    expect(button).toBeTruthy();
    expect(button.disabled).toBe(true);
  });
});

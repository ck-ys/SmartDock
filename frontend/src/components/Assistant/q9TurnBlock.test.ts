/**
 * @vitest-environment jsdom
 *
 * Q9 过程行重构组件验收（2026-12-27 拍板 Q9 ★ 方案 1）：
 * 单行保目标、展开完整结果/错误/参数/行内 diff、运行中可展开、
 * 停止/拒绝状态词、投票本地持久化与失败回滚、空回答不复制问题、
 * 等回答不计时、思考收起单行摘要、组内子步键盘可达与状态感知动词、MCP 首调补拉。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import TurnBlock from './TurnBlock.vue';
import type { AssistantStep, AssistantTurn } from './useAssistant';
import { turnFixture } from '@/views/dev/galleryFixtures';
import { filePanel } from './filePanel';
import { submitFeedback } from '@/api/smartdock/assistant';
import { ensureMcpCatalog } from './mcpCatalog';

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
  submitFeedback: vi.fn(() => Promise.resolve()),
  listConversations: vi.fn(() => Promise.resolve({ rows: [] })),
  listMessages: vi.fn(() => Promise.resolve({ data: [] })),
  exportAssistantReport: vi.fn(),
  listAssistantFavorites: vi.fn(),
  addAssistantFavorite: vi.fn(),
  removeAssistantFavorite: vi.fn()
}));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ userId: 'u-test', roles: [] }) }));
vi.mock('./mcpCatalog', () => ({
  ensureMcpCatalog: vi.fn(() => Promise.resolve()),
  resetMcpCatalog: vi.fn(),
  mcpServerOf: () => ''
}));
vi.mock('./favStore', () => ({
  initFavsStore: vi.fn(),
  initFavsScope: vi.fn(),
  reloadFavs: vi.fn(),
  useFavs: () => ({ has: () => false, add: () => false, remove: () => false })
}));

function step(over: Partial<AssistantStep> & Pick<AssistantStep, 'id' | 'name'>): AssistantStep {
  return {
    verb: over.name,
    argsText: '',
    brief: '',
    resultFull: '',
    status: 'ok',
    startedAt: 0,
    durMs: 0,
    ...over
  };
}

function baseTurn(over: Partial<AssistantTurn> = {}): AssistantTurn {
  return {
    ...turnFixture,
    phase: 'done',
    thinkSegs: [],
    thinkText: '',
    steps: [],
    textSegs: [],
    bufText: '',
    shownLen: 0,
    streamDone: true,
    answerHtml: '',
    toolCalls: 0,
    askUsers: [],
    ...over
  };
}

async function flush(times = 12): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

function txt(el: Element | null): string {
  return (el?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function mount(turn: AssistantTurn, threadId = 't-q9'): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () => h(TurnBlock, { turn, now: Date.now(), threadId, autoLoadDiffs: false })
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

beforeEach(() => {
  vi.clearAllMocks();
  localStorage.clear();
  filePanel.state.hosted = false;
});

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  delete (navigator as any).clipboard;
});

describe('Q9-02 展开明细：完整结果 + 完整错误 + 全部参数 + 复制 + 行内 diff', () => {
  it('单步展开后显示全部参数（不止 8 个）、完整结果（不截断）、复制结果、查看调用详情', async () => {
    const args: Record<string, string | number> = { query: '审计' };
    for (let i = 0; i < 10; i++) args[`k${i}`] = `值${i}`;
    const longResult = '开头' + 'x'.repeat(420) + '尾部标记';
    const s = step({
      id: 's-full',
      name: 'query_audit_log',
      verb: '查询审计',
      argsText: JSON.stringify(args),
      brief: '短摘要',
      resultFull: longResult,
      status: 'ok'
    });
    const root = await mount(baseTurn({ steps: [s], toolCalls: 1 }));
    const row = root.querySelector('.prow-single .prow') as HTMLElement;
    row.click();
    await flush();
    const detail = root.querySelector('.prow-single .s-det') as HTMLElement;
    expect(detail).toBeTruthy();
    // 参数不再只取前 8 个
    const paramCount = detail.querySelectorAll('.sd-kv .sd-p').length;
    expect(paramCount).toBeGreaterThanOrEqual(11);
    expect(txt(detail)).toContain('k9');
    // 完整结果（不截断）与复制按钮
    const full = detail.querySelector('.sd-full') as HTMLElement;
    expect(full).toBeTruthy();
    expect(full.textContent).toContain('尾部标记');
    expect(full.textContent!.length).toBeGreaterThan(300);
    expect(txt(detail.querySelector('.sd-copy'))).toBe('复制结果');
    // 原始 JSON 收进第二层「查看调用详情」
    expect(txt(detail.querySelector('.sd-raw summary'))).toBe('查看调用详情');
    // 写文件正文不再被替换成「N 字（正文在文件里）」
    expect(txt(detail)).not.toContain('正文在文件里');

    const writeText = vi.fn(() => Promise.resolve());
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    (detail.querySelector('.sd-copy') as HTMLElement).click();
    await flush();
    expect(writeText).toHaveBeenCalledWith(longResult);
  });

  it('错误超过 300 字完整展示，不截断，并有复制错误按钮', async () => {
    const msg = '失败原因开头' + 'y'.repeat(420) + '错误末尾标记';
    const s = step({
      id: 's-err-long',
      name: 'execute',
      verb: '执行命令',
      argsText: JSON.stringify({ command: 'node bad.cjs' }),
      resultFull: JSON.stringify({ ok: false, message: msg }),
      status: 'err'
    });
    const root = await mount(baseTurn({ steps: [s], toolCalls: 1 }));
    // 失败终态自动展开
    await flush();
    const errText = root.querySelector('.sd-err .sd-t') as HTMLElement;
    expect(errText).toBeTruthy();
    expect(errText.textContent).toContain('错误末尾标记');
    expect(txt(root.querySelector('.sd-err .sd-copy'))).toBe('复制错误');
  });

  it('edit_file 展开出带行号的行内 diff，文件名可点开文件栏，另有「查看完整差异」', async () => {
    filePanel.state.hosted = true;
    const openSpy = vi.spyOn(filePanel, 'openSaved').mockImplementation(() => undefined);
    const s = step({
      id: 'e-diff',
      name: 'edit_file',
      verb: '改文件',
      argsText: JSON.stringify({ path: 'docs/a.md', old_text: '一\n二\n三', new_text: '一\n二改\n三\n四' }),
      brief: '替换 1 处',
      resultFull: JSON.stringify({ ok: true, path: 'docs/a.md', version: 2 }),
      status: 'ok'
    });
    const root = await mount(baseTurn({ steps: [s], toolCalls: 1 }));
    (root.querySelector('.prow-single .prow') as HTMLElement).click();
    await flush();
    const card = root.querySelector('.kdiff-card') as HTMLElement;
    expect(card).toBeTruthy();
    expect(txt(card.querySelector('.kdc-h'))).toContain('a.md');
    expect(card.querySelector('.kdc-file')?.getAttribute('title')).toBe('docs/a.md');
    const rows = Array.from(card.querySelectorAll('.kdc-row')).map((el) => txt(el));
    expect(rows.some((r) => r.includes('−') && r.includes('二'))).toBe(true);
    expect(rows.some((r) => r.includes('+') && r.includes('二改'))).toBe(true);
    expect(rows.some((r) => r.includes('+') && r.includes('四'))).toBe(true);
    const fileName = card.querySelector('.kdc-file') as HTMLElement;
    expect(fileName.tagName).toBe('BUTTON');
    fileName.click();
    await flush();
    expect(openSpy).toHaveBeenCalledWith({ path: 'docs/a.md', version: null });
    expect(txt(card.querySelector('.kdc-full'))).toBe('查看完整差异');
  });
});

describe('Q9-17 运行中可展开详情', () => {
  it('运行中的执行步骤点开能看到参数与等待结果占位', async () => {
    const s = step({
      id: 'run-exec',
      name: 'execute',
      verb: '执行命令',
      argsText: JSON.stringify({ command: 'node gate.cjs --all' }),
      status: 'run'
    });
    const root = await mount(baseTurn({ phase: 'acting', steps: [s], toolCalls: 1 }));
    const row = root.querySelector('.prow-single .prow') as HTMLElement;
    expect(row.getAttribute('aria-expanded')).toBe('false');
    row.click();
    await flush();
    expect(row.getAttribute('aria-expanded')).toBe('true');
    const detail = root.querySelector('.prow-single .s-det') as HTMLElement;
    expect(detail).toBeTruthy();
    expect(txt(detail)).toContain('node gate.cjs --all');
    expect(txt(detail.querySelector('.sd-empty'))).toBe('等待结果…');
  });
});

describe('Q9-03 拒绝 / 停止独立状态', () => {
  it('denied 步骤显示「已拒绝」，不画成失败', async () => {
    const s = step({
      id: 'denied-1',
      name: 'execute',
      verb: '执行命令',
      argsText: JSON.stringify({ command: 'rm -rf /' }),
      resultFull: '用户拒绝执行',
      status: 'denied'
    });
    const root = await mount(baseTurn({ steps: [s], toolCalls: 1 }));
    const single = root.querySelector('.prow-single') as HTMLElement;
    expect(txt(single.querySelector('.prow-state'))).toBe('已拒绝');
    expect(single.querySelector('.failword')).toBeNull();
    expect(single.querySelector('.st-err')).toBeNull();
  });

  it('停止回合残留 run 步骤显示中性「执行 … 已停止」，不写已完成', async () => {
    const s = step({
      id: 'stopped-1',
      name: 'execute',
      verb: '执行命令',
      argsText: JSON.stringify({ command: 'node long.cjs' }),
      status: 'run'
    });
    const root = await mount(baseTurn({ phase: 'stopped', steps: [s], toolCalls: 1 }));
    const single = root.querySelector('.prow-single') as HTMLElement;
    expect(txt(single.querySelector('.prow-main'))).toBe('执行 node long.cjs');
    expect(txt(single.querySelector('.prow-state'))).toBe('已停止');
    expect(txt(single)).not.toContain('已执行');
    expect(single.querySelector('.shimmer')).toBeNull();
    expect(single.querySelector('.spin')).toBeNull();
  });
});

describe('Q9-15 / Q9-16 / Q9-20 组内子步：状态感知动词、键盘可达、并行取最新运行', () => {
  it('并行运行取最新一条（倒序）做组头当前步骤；子步行 role=button/tabindex/aria-expanded 且 Enter 可展开', async () => {
    const first = step({
      id: 'p1',
      name: 'execute',
      verb: '执行命令',
      argsText: JSON.stringify({ command: 'node first.cjs' }),
      status: 'run',
      seq: 1
    });
    const second = step({
      id: 'p2',
      name: 'read_file',
      verb: '读文件',
      argsText: JSON.stringify({ path: 'b.md' }),
      status: 'run',
      seq: 2
    });
    const root = await mount(baseTurn({ phase: 'acting', steps: [first, second], toolCalls: 2 }));
    const head = root.querySelector('.titem .prow') as HTMLElement;
    // 并行时取最新一条运行中的步骤（读取 b.md），不是第一条
    expect(txt(head.querySelector('.shimmer'))).toBe('读取 b.md');
    head.click();
    await flush();
    const kids = Array.from(root.querySelectorAll('.prow-detail .kid[data-step-id]')) as HTMLElement[];
    expect(kids).toHaveLength(2);
    for (const kid of kids) {
      expect(kid.getAttribute('role')).toBe('button');
      expect(kid.getAttribute('tabindex')).toBe('0');
      expect(kid.getAttribute('aria-expanded')).toBe('false');
    }
    // Q9-15：运行中子步动词不带「已」；有「进行中」文字状态
    expect(txt(kids[0].querySelector('.kv'))).toBe('执行');
    expect(txt(kids[0].querySelector('.krun'))).toBe('进行中');
    expect(txt(kids[1].querySelector('.kv'))).toBe('读取');
    // Q9-16：键盘 Enter 展开子步明细
    kids[1].dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await flush();
    expect(kids[1].getAttribute('aria-expanded')).toBe('true');
    expect(kids[1].parentElement?.querySelector('.kid-det')).toBeTruthy();
  });

  it('停止回合的组内子步按状态显示中性动词 +「已停止」文字，不冒充已完成', async () => {
    const stoppedRead = step({
      id: 'st-r',
      name: 'read_file',
      verb: '读文件',
      argsText: JSON.stringify({ path: 'a.md' }),
      status: 'stopped',
      seq: 1
    });
    const runningExec = step({
      id: 'st-e',
      name: 'execute',
      verb: '执行命令',
      argsText: JSON.stringify({ command: 'node x.cjs' }),
      status: 'run',
      seq: 2
    });
    const root = await mount(baseTurn({ phase: 'stopped', steps: [stoppedRead, runningExec], toolCalls: 2 }));
    const head = root.querySelector('.titem .prow') as HTMLElement;
    // 组头显示暂停态当前步骤 + 已停止
    expect(txt(head.querySelector('.prow-main'))).toBe('执行 node x.cjs');
    expect(txt(head.querySelector('.prow-state'))).toBe('已停止');
    head.click();
    await flush();
    const kids = Array.from(root.querySelectorAll('.prow-detail .kid[data-step-id]')) as HTMLElement[];
    expect(kids).toHaveLength(2);
    expect(txt(kids[0].querySelector('.kv'))).toBe('读取');
    expect(txt(kids[0])).not.toContain('已读取');
    expect(txt(kids[0])).toContain('已停止');
    expect(txt(kids[1].querySelector('.kv'))).toBe('执行');
    expect(txt(kids[1])).toContain('已停止');
  });

  it('Q9-20：组后出现更晚可见项（正文）即按关闭态出统计文案，即使回合仍在运行', async () => {
    const exec1 = step({
      id: 'c1',
      name: 'execute',
      verb: '执行命令',
      argsText: JSON.stringify({ command: 'node one.cjs' }),
      status: 'ok',
      seq: 1
    });
    const exec2 = step({
      id: 'c2',
      name: 'execute',
      verb: '执行命令',
      argsText: JSON.stringify({ command: 'node two.cjs' }),
      status: 'ok',
      seq: 2
    });
    const root = await mount(
      baseTurn({
        phase: 'acting',
        steps: [exec1, exec2],
        textSegs: [{ id: 'tx', text: '中间说一句', seq: 3, done: true }],
        bufText: '中间说一句',
        shownLen: 5,
        toolCalls: 2
      })
    );
    const head = root.querySelector('.titem .prow') as HTMLElement;
    expect(txt(head.querySelector('.prow-main'))).toBe('已执行 2 命令');
  });
});

describe('Q9-01 / Q9-06 单行保留目标 + 单行文件名可点', () => {
  it('单条执行保留命令目标；单行 read_file 文件名可点开右栏且不触发展开', async () => {
    filePanel.state.hosted = true;
    const openSpy = vi.spyOn(filePanel, 'openSaved').mockImplementation(() => undefined);
    const exec = step({
      id: 'one-exec',
      name: 'execute',
      verb: '执行命令',
      argsText: JSON.stringify({ command: 'node gate.cjs --all' }),
      brief: '退出码 0',
      resultFull: '{"ok":true}',
      status: 'ok'
    });
    const root = await mount(baseTurn({ steps: [exec], toolCalls: 1 }));
    expect(txt(root.querySelector('.prow-single .prow-main'))).toBe('已执行 node gate.cjs --all');
    app?.unmount();
    host?.remove();

    const read = step({
      id: 'one-read',
      name: 'read_file',
      verb: '读文件',
      argsText: JSON.stringify({ path: 'docs/a.md' }),
      status: 'ok'
    });
    const root2 = await mount(baseTurn({ steps: [read], toolCalls: 1 }));
    expect(txt(root2.querySelector('.prow-single .prow-main'))).toBe('已读取');
    const chip = root2.querySelector('.prow-single .fchip-n') as HTMLElement;
    expect(chip.getAttribute('role')).toBe('link');
    chip.click();
    await flush();
    expect(openSpy).toHaveBeenCalledWith({ path: 'docs/a.md', version: null });
    expect(root2.querySelector('.prow-single .s-det')).toBeNull();
  });
});

describe('Q9-09 投票本地持久化 + 同向撤销 + 失败回滚', () => {
  it('点赞后 aria-pressed=true 且落 localStorage；同向再点撤销并清存储', async () => {
    const turn = baseTurn({ id: 'v1', question: '问题内容', bufText: '回答内容', phase: 'done' });
    const root = await mount(turn, 't-vote');
    const up = root.querySelector('button[aria-label="点赞"]') as HTMLElement;
    const down = root.querySelector('button[aria-label="点踩"]') as HTMLElement;
    expect(up.getAttribute('aria-pressed')).toBe('false');
    expect(down.getAttribute('aria-pressed')).toBe('false');
    up.click();
    await flush();
    expect(up.getAttribute('aria-pressed')).toBe('true');
    expect(submitFeedback).toHaveBeenCalledTimes(1);
    const keys = Object.keys(localStorage).filter((k) => k.startsWith('sd_assistant_vote_'));
    expect(keys).toHaveLength(1);
    expect(localStorage.getItem(keys[0])).toBe('UP');
    // 同向再点撤销
    up.click();
    await flush();
    expect(up.getAttribute('aria-pressed')).toBe('false');
    expect(localStorage.getItem(keys[0])).toBeNull();
  });

  it('提交失败时高亮回滚，不落本地存储', async () => {
    vi.mocked(submitFeedback).mockRejectedValueOnce(new Error('网络失败'));
    const turn = baseTurn({ id: 'v2', question: '问题二', bufText: '回答二', phase: 'done' });
    const root = await mount(turn, 't-vote');
    const up = root.querySelector('button[aria-label="点赞"]') as HTMLElement;
    up.click();
    await flush(20);
    expect(up.getAttribute('aria-pressed')).toBe('false');
    expect(Object.keys(localStorage).filter((k) => k.startsWith('sd_assistant_vote_'))).toHaveLength(0);
  });
});

describe('Q9-10 复制回答不拿用户问题冒充', () => {
  it('空回答 / 纯工具轮点复制不写剪贴板，也不出现「已复制」', async () => {
    const writeText = vi.fn(() => Promise.resolve());
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    const turn = baseTurn({
      id: 'copy-empty',
      question: '我的问题不该被复制',
      bufText: '',
      steps: [step({ id: 'x1', name: 'execute', verb: '执行命令', argsText: '{"command":"ls"}', status: 'ok' })],
      toolCalls: 1
    });
    const root = await mount(turn);
    const copyBtn = root.querySelector('.foot .fua-b') as HTMLElement;
    copyBtn.click();
    await flush();
    expect(writeText).not.toHaveBeenCalled();
    expect(txt(root.querySelector('.foot'))).not.toContain('已复制');
  });

  it('有回答时复制的是回答正文，不是用户问题', async () => {
    const writeText = vi.fn(() => Promise.resolve());
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    const turn = baseTurn({ id: 'copy-ok', question: '用户问题', bufText: '助手回答正文', phase: 'done' });
    const root = await mount(turn);
    (root.querySelector('.foot .fua-b') as HTMLElement).click();
    await flush();
    expect(writeText).toHaveBeenCalledWith('助手回答正文');
  });
});

describe('Q9-12 / Q9-14 等回答状态与思考收起单行', () => {
  it('ask_user 挂起时状态条显示「等你回答」，不计时、不显示进行中脉冲', async () => {
    const turn = baseTurn({
      phase: 'acting',
      askUsers: [{ id: 'ask-1', questions: [], remainingMs: 60000 }],
      startedAt: Date.now() - 5000
    });
    const root = await mount(turn);
    const stat = root.querySelector('.tstat') as HTMLElement;
    expect(txt(stat)).toContain('等你回答');
    expect(txt(stat)).not.toContain('正在');
    expect(stat.querySelector('.ts-d')).toBeNull();
    expect(stat.querySelector('.px')).toBeNull();
  });

  it('思考流式收起态只显示最新一行摘要', async () => {
    const turn = baseTurn({
      phase: 'acting',
      streamDone: false,
      thinkSegs: [{ id: 'th-1', text: '第一行思考\n第二行最新思考', done: false, startedAt: 0, durMs: 0, seq: 1 }]
    });
    const root = await mount(turn);
    const live = root.querySelector('.tk-live') as HTMLElement;
    expect(live).toBeTruthy();
    expect(txt(live)).toBe('第二行最新思考');
    expect(root.querySelector('.tk-b')).toBeNull();
  });
});

describe('Q9-07 MCP 目录首调补拉', () => {
  it('出现未登记的普通步骤时强制刷新 MCP 目录一次（不循环打接口）', async () => {
    vi.mocked(ensureMcpCatalog).mockClear();
    const unknown = step({
      id: 'mcp-1',
      name: 'read_directory',
      verb: 'read directory',
      argsText: '{"path":"/" }',
      status: 'ok'
    });
    await mount(baseTurn({ steps: [unknown], toolCalls: 1 }));
    await flush();
    const calls = vi.mocked(ensureMcpCatalog).mock.calls.filter((c) => c[0] === true);
    expect(calls.length).toBe(1);
  });
});

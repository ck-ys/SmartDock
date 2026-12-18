import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';
import FilePanel from './FilePanel.vue';
import { filePanel } from './filePanel';
import type { ReviewStepLike, ReviewTurnLike } from './reviewGroups';

/**
 * 答案区小样（答案区板 Q1-1 / Q2-1 / Q3-1 / Q5-1，2026-12-17）：
 * 右栏「文件 / 审查」双页签 + 审查页本轮/全部回合 + 内嵌逐行 diff + 文件页签搜索/仅看变更/刷新/引用。
 *
 * @vitest-environment jsdom
 */
vi.mock('@/api/smartdock/assistant/workspaceFile', () => ({
  getWorkspaceFileContent: vi.fn(),
  listWorkspaceFileVersions: vi.fn(),
  listWorkspaceFilesWithDirs: vi.fn(),
  getWorkspaceDocInfo: vi.fn(async () => null),
  downloadWorkspaceFile: vi.fn()
}));
vi.mock('@/api/smartdock/assistant/conversion', () => ({
  listConversionTasks: vi.fn(async () => []),
  retryConversion: vi.fn(async () => ({}))
}));
import {
  getWorkspaceFileContent,
  listWorkspaceFileVersions,
  listWorkspaceFilesWithDirs
} from '@/api/smartdock/assistant/workspaceFile';

const contentMock = getWorkspaceFileContent as unknown as ReturnType<typeof vi.fn>;
const versionsMock = listWorkspaceFileVersions as unknown as ReturnType<typeof vi.fn>;
const dirsMock = listWorkspaceFilesWithDirs as unknown as ReturnType<typeof vi.fn>;

const V1 = ['# 周报', '第一段', '旧内容 1', '旧内容 2', '结尾', ''].join('\n');
const V2 = ['# 周报', '第一段', '新内容 1', '新内容 2', '结尾', ''].join('\n');
const V3 = ['# 周报', '第一段', '新内容 1', '新内容 2', '风险：数据库迁移待复核', '结尾', ''].join('\n');
const WEEKLY: Record<string, string> = { 1: V1, 2: V2, 3: V3 };

function step(name: string, result: unknown, status = 'ok', argsText = ''): ReviewStepLike {
  return {
    name,
    status,
    argsText,
    resultFull: typeof result === 'string' ? result : JSON.stringify(result),
    brief: ''
  };
}
function write(path: string, version?: number, lines = 10): Record<string, unknown> {
  return { ok: true, path, name: path.split('/').pop(), version, bytes: 100, lines };
}
function turn(id: string, steps: ReviewStepLike[]): ReviewTurnLike {
  return { id, question: 'q', startedAt: Date.now(), steps };
}

function reviewTurns(): ReviewTurnLike[] {
  return [
    // 第 1 轮：历史摘要被截断，路径都没留下 → 记录不全
    turn('t1', [step('write_file', '{"ok":true,"path":"notes/lost.md')]),
    // 第 2 轮：weekly 改到第 2 版（基线第 1 版）；新建 plan.md（第 1 版，2 行）
    turn('t2', [
      step('write_file', write('notes/weekly-report.md', 2, 5)),
      step('write_file', write('notes/plan.md', 1, 2))
    ]),
    // 第 3 轮（本轮）：weekly 改到第 3 版（基线第 2 版）；新建 meeting.md（3 行）；1 个写入失败
    turn('t3', [
      step('edit_file', write('notes/weekly-report.md', 3, 6)),
      step('write_file', write('notes/meeting.md', 1, 3)),
      step('write_file', '{"ok":false,"message":"磁盘满了"}', 'err')
    ])
  ];
}

function makeContent(path: string, version: number) {
  const content =
    path === 'notes/weekly-report.md'
      ? (WEEKLY[String(version)] ?? '')
      : path === 'notes/meeting.md'
        ? ['# 会议纪要', '结论：继续推进', '下一步', ''].join('\n')
        : '';
  return {
    path,
    name: path.split('/').pop() ?? path,
    ext: path.split('.').pop() ?? '',
    content,
    truncated: false,
    totalBytes: content.length,
    lines: content ? content.split('\n').length - 1 : 0,
    bytes: content.length,
    version,
    totalVersions: 3,
    current: true,
    writtenAt: Date.now()
  };
}

let app: App | null = null;

async function flush(times = 12): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(props: Record<string, unknown> = {}, emitted: Record<string, unknown[][]> = {}): Promise<HTMLElement> {
  const host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () =>
      h(FilePanel, {
        ...props,
        onQuote: (q: unknown) => (emitted.quote ??= []).push([q]),
        onRetry: () => (emitted.retry ??= []).push([]),
        onClose: () => (emitted.close ??= []).push([])
      })
  });
  app.mount(host);
  await flush();
  return host;
}

function buttonByText(root: ParentNode, sel: string, text: string): HTMLButtonElement {
  const el = Array.from(root.querySelectorAll<HTMLButtonElement>(sel)).find((b) => (b.textContent ?? '').includes(text));
  expect(el, `找不到含「${text}」的 ${sel}`).toBeTruthy();
  return el!;
}

beforeEach(() => {
  if (app) {
    app.unmount();
    app = null;
  }
  document.body.innerHTML = '';
  filePanel.close();
  filePanel.clear();
  filePanel.setThread('t-review');
  contentMock.mockReset();
  versionsMock.mockReset();
  dirsMock.mockReset();
  contentMock.mockImplementation(async (_tid: string, path: string, version?: number) => makeContent(path, version ?? 1));
  versionsMock.mockImplementation(async () => [
    { version: 1, writtenAt: 1, bytes: 1, lines: 1 },
    { version: 2, writtenAt: 2, bytes: 1, lines: 1 },
    { version: 3, writtenAt: 3, bytes: 1, lines: 1 }
  ]);
  dirsMock.mockResolvedValue({ files: [], dirs: [] });
});

afterEach(() => {
  if (app) {
    app.unmount();
    app = null;
  }
});

describe('右栏双页签：文件 / 审查', () => {
  it('顶部出现「文件 / 审查」页签；审查角标标全部回合文件条数；文件页签能力保留', async () => {
    filePanel.openList();
    filePanel.setFiles([
      { path: 'notes/weekly-report.md', name: 'weekly-report.md', ext: 'md', bytes: 100, lines: 5, version: 3, modifiedAt: 1 }
    ]);
    const host = await mount({ turns: reviewTurns() });
    const tabs = Array.from(host.querySelectorAll<HTMLButtonElement>('.fp-wtab'));
    // 图标接线板 Q4（2026-12-18）：页签前的 ▤ 字符换成 14px 文稿图标（img.fp-ic），文字仍是「文件」
    expect(tabs.map((t) => t.textContent?.replace(/\s+/g, ' ').trim())).toEqual(['文件', '审查 4']);
    // 图标接线板 Q4：▤ 字符已移除，换成 img.fp-ic（vitest 里 ?url 资源内联为 svg data URL）
    expect(host.textContent ?? '').not.toContain('▤');
    expect(tabs[0].querySelector('img.fp-ic')?.getAttribute('src') ?? '').toMatch(/^(data:image\/svg\+xml|.*document)/);
    expect(host.querySelector('.fp-wtab-badge')?.textContent).toBe('4');
    // 默认仍在「文件」页签：文件清单照旧、原有预览能力入口还在
    expect(host.querySelector('.fp-list')).not.toBeNull();
    expect(host.querySelector('.fp-head')).not.toBeNull();
    expect(host.querySelector('.fp-title')?.textContent).toBe('文件');
  });

  it('切到「审查」默认本轮改动：只列当前回合；新建文件行差直接用工具行数，不额外取内容', async () => {
    filePanel.openList();
    filePanel.setFiles([]);
    const host = await mount({ turns: reviewTurns() });
    buttonByText(host, '.fp-wtab', '审查').click();
    await flush();

    expect(buttonByText(host, '.fp-rseg', '本轮改动 2')).toBeTruthy();
    expect(buttonByText(host, '.fp-rseg', '全部回合 4')).toBeTruthy();
    const rows = Array.from(host.querySelectorAll('.fp-rrow'));
    expect(rows.map((r) => r.querySelector('.fp-rrow-path')?.textContent)).toEqual([
      'notes/weekly-report.md',
      'notes/meeting.md'
    ]);
    // weekly 3 vs 2：+1 −0（要取两版内容）；meeting 新建 3 行：+3 −0（不取内容）
    expect(rows[0].querySelector('.fp-rrow-stat')?.textContent?.replace(/\s+/g, ' ').trim()).toBe('+1 −0');
    expect(rows[1].querySelector('.fp-rrow-stat')?.textContent?.replace(/\s+/g, ' ').trim()).toBe('+3 −0');
    expect(contentMock).toHaveBeenCalledWith('t-review', 'notes/weekly-report.md', 2);
    expect(contentMock).toHaveBeenCalledWith('t-review', 'notes/weekly-report.md', 3);
    expect(contentMock.mock.calls.some((c) => c[1] === 'notes/meeting.md')).toBe(false);
  });

  it('全部回合：按新→旧列回合；历史缺失如实标「未记录到文件改动 · 记录不全」，不编数字', async () => {
    filePanel.openList();
    filePanel.setFiles([
      { path: 'notes/weekly-report.md', name: 'weekly-report.md', ext: 'md', bytes: 100, lines: 5, version: 3, modifiedAt: 1 },
      { path: 'notes/plan.md', name: 'plan.md', ext: 'md', bytes: 10, lines: 2, version: 1, modifiedAt: 1 },
      { path: 'notes/meeting.md', name: 'meeting.md', ext: 'md', bytes: 10, lines: 3, version: 1, modifiedAt: 1 }
    ]);
    const host = await mount({ turns: reviewTurns() });
    buttonByText(host, '.fp-wtab', '审查').click();
    await flush();
    buttonByText(host, '.fp-rseg', '全部回合').click();
    await flush();

    const roundHeads = Array.from(host.querySelectorAll('.fp-rround-hd')).map((el) => (el.textContent ?? '').replace(/\s+/g, ' ').trim());
    const headsJoined = roundHeads.join('|');
    expect(headsJoined).toContain('第 3 轮');
    expect(headsJoined).toContain('第 2 轮');
    expect(headsJoined).toContain('第 1 轮');
    expect(headsJoined.indexOf('第 3 轮')).toBeLessThan(headsJoined.indexOf('第 1 轮'));
    const inc = host.querySelector('.fp-rincomplete');
    expect(inc?.textContent).toContain('未记录到文件改动');
    expect(inc?.textContent).toContain('记录不全');
    expect(host.textContent).toContain('历史回合从工具结果摘要恢复');
    // 第 1 轮是缺失，不能给 +0 −0 或 +N 这样的假数字
    expect(host.querySelector('.fp-rincomplete .fp-rrow-stat')).toBeNull();
  });

  it('「本轮」无写入：显示「本轮没有改文件」；没有回合：显示空态', async () => {
    filePanel.openList();
    filePanel.setFiles([]);
    const host = await mount({ turns: [turn('t1', [step('read_file', write('a.md', 1))])] });
    buttonByText(host, '.fp-wtab', '审查').click();
    await flush();
    const nochange = host.querySelector('[data-review-state="nochange"]');
    expect(nochange?.textContent).toContain('本轮没有改文件');

    buttonByText(host, '.fp-rseg', '全部回合').click();
    await flush();
    expect(host.querySelector('[data-review-state="empty"]')?.textContent).toContain('还没有文件改动记录');

    app!.unmount();
    app = null;
    document.body.innerHTML = '';
    filePanel.setThread('t-review');
    filePanel.openList();
    filePanel.setFiles([]);
    const host2 = await mount({ turns: [] });
    buttonByText(host2, '.fp-wtab', '审查').click();
    await flush();
    expect(host2.querySelector('[data-review-state="empty"]')?.textContent).toContain('还没有会话回合');
  });

  it('审查加载态：行差还在取数时显示加载提示与占位', async () => {
    filePanel.openList();
    filePanel.setFiles([]);
    contentMock.mockImplementation(
      () =>
        new Promise(() => {
          /* 永不回包：停在加载态 */
        })
    );
    const host = await mount({ turns: reviewTurns() });
    buttonByText(host, '.fp-wtab', '审查').click();
    await flush(3);
    expect(host.querySelector('[data-review-state="loading"]')).not.toBeNull();
    const weekly = Array.from(host.querySelectorAll('.fp-rrow')).find((r) =>
      (r.textContent ?? '').includes('weekly-report')
    );
    expect(weekly?.querySelector('.fp-rrow-stat')?.textContent?.trim()).toBe('…');
  });

  it('审查失败态：取内容失败时行显示「读取失败」，进 diff 显示错误并可重试', async () => {
    filePanel.openList();
    filePanel.setFiles([]);
    contentMock.mockRejectedValue(new Error('boom'));
    const host = await mount({ turns: reviewTurns() });
    buttonByText(host, '.fp-wtab', '审查').click();
    await flush();
    const weekly = Array.from(host.querySelectorAll('.fp-rrow')).find((r) =>
      (r.textContent ?? '').includes('weekly-report')
    );
    expect(weekly?.querySelector('.fp-rrow-stat')?.textContent?.trim()).toBe('读取失败');

    contentMock.mockReset();
    contentMock.mockRejectedValue(new Error('boom'));
    (weekly!.querySelector('.fp-rrow-main') as HTMLElement).click();
    await flush();
    const err = host.querySelector('.fp-diff [data-review-state="error"]');
    expect(err?.textContent).toContain('内容没读出来');
    const retry = host.querySelector('.fp-diff [data-review-state="error"] .fp-retry') as HTMLButtonElement;
    expect(retry).not.toBeNull();
    contentMock.mockImplementation(async (_tid: string, path: string, version?: number) => makeContent(path, version ?? 1));
    retry.click();
    await flush();
    expect(host.querySelector('.fp-diffmeta')?.textContent).toContain('第 2 版 → 第 3 版 · +1 −0');
  });
});

describe('内嵌 diff 视图', () => {
  it('点文件行切到 diff：左上「← 审查」、顶部「第 X 版 → 第 Y 版 · +A −B」、红删绿增带行号', async () => {
    filePanel.openList();
    filePanel.setFiles([]);
    const host = await mount({ turns: reviewTurns() });
    buttonByText(host, '.fp-wtab', '审查').click();
    await flush();
    const row = Array.from(host.querySelectorAll('.fp-rrow-main')).find((b) => (b.textContent ?? '').includes('weekly-report'));
    (row as HTMLElement).click();
    await flush();

    expect(host.querySelector('.fp-rback')?.textContent).toContain('← 审查');
    expect(host.querySelector('.fp-diffmeta')?.textContent).toContain('第 2 版 → 第 3 版 · +1 −0');
    const adds = Array.from(host.querySelectorAll('.fp-drow.is-add'));
    expect(adds.map((r) => r.querySelector('.fp-dtext')?.textContent)).toContain('风险：数据库迁移待复核');
    const addRow = adds.find((r) => (r.textContent ?? '').includes('风险：数据库迁移待复核'))!;
    expect(addRow.querySelector('.fp-dln-n')?.textContent).toBe('5');
    expect(addRow.querySelector('.fp-dln-o')?.textContent).toBe('');
    expect(host.querySelector('.fp-drow.is-hunk')?.textContent).toMatch(/^@@ -\d+,\d+ \+\d+,\d+ @@$/);
    (host.querySelector('.fp-rback') as HTMLElement).click();
    await flush();
    expect(host.querySelector('.fp-rback')).toBeNull();
    expect(host.querySelectorAll('.fp-rrow').length).toBe(2);
  });

  it('版本切换：下拉里改对比版本会重取那一版内容并更新顶部版本对与行差', async () => {
    filePanel.openList();
    filePanel.setFiles([]);
    const host = await mount({ turns: reviewTurns() });
    buttonByText(host, '.fp-wtab', '审查').click();
    await flush();
    const row = Array.from(host.querySelectorAll('.fp-rrow-main')).find((b) => (b.textContent ?? '').includes('weekly-report'));
    (row as HTMLElement).click();
    await flush();

    const oldSel = host.querySelector('.fp-diff-old') as HTMLSelectElement;
    const newSel = host.querySelector('.fp-diff-new') as HTMLSelectElement;
    expect(oldSel.value).toBe('2');
    expect(newSel.value).toBe('3');
    expect(Array.from(oldSel.options).map((o) => o.value)).toContain('1');
    contentMock.mockClear();
    oldSel.value = '1';
    oldSel.dispatchEvent(new Event('change'));
    await flush();
    expect(contentMock).toHaveBeenCalledWith('t-review', 'notes/weekly-report.md', 1);
    expect(contentMock).toHaveBeenCalledWith('t-review', 'notes/weekly-report.md', 3);
    expect(host.querySelector('.fp-diffmeta')?.textContent).toContain('第 1 版 → 第 3 版 · +3 −2');
  });

  it('无法逐行预览：二进制文件给提示而不是硬算', async () => {
    filePanel.openList();
    filePanel.setFiles([]);
    const turns = [turn('t1', [step('write_file', write('docs/pic.png', 1, 0))])];
    const host = await mount({ turns });
    buttonByText(host, '.fp-wtab', '审查').click();
    await flush();
    // 行上直接显示 — 而不是假数字
    expect(host.querySelector('.fp-rrow-stat')?.textContent?.trim()).toBe('—');
    (host.querySelector('.fp-rrow-main') as HTMLElement).click();
    await flush();
    expect(host.querySelector('[data-review-state="na"]')?.textContent).toContain('无法逐行预览');
    expect(host.querySelector('.fp-diffmeta')?.textContent).toContain('第 1 版');
  });

  it('新建文件（第 1 版）：顶部写「新建 · 第 1 版 · +N −0」，全部行标绿', async () => {
    filePanel.openList();
    filePanel.setFiles([]);
    const host = await mount({ turns: reviewTurns() });
    buttonByText(host, '.fp-wtab', '审查').click();
    await flush();
    const row = Array.from(host.querySelectorAll('.fp-rrow-main')).find((b) => (b.textContent ?? '').includes('meeting'));
    (row as HTMLElement).click();
    await flush();
    expect(host.querySelector('.fp-diffmeta')?.textContent).toContain('新建 · 第 1 版 · +3 −0');
    expect(host.querySelectorAll('.fp-drow.is-add')).toHaveLength(3);
    expect(contentMock).toHaveBeenCalledWith('t-review', 'notes/meeting.md', 1);
  });
});

describe('文件页签工具栏：搜索 / 仅看变更 / 刷新 / 每行引用', () => {
  function listFiles() {
    filePanel.setFiles([
      { path: 'notes/weekly-report.md', name: 'weekly-report.md', ext: 'md', bytes: 100, lines: 5, version: 3, modifiedAt: 1 },
      { path: 'input/费用.xlsx', name: '费用.xlsx', ext: 'xlsx', bytes: 100, lines: 0, version: 1, modifiedAt: 1, original: true }
    ]);
    filePanel.openList();
  }

  it('搜索按路径/文件名过滤；无匹配给空态文案', async () => {
    listFiles();
    const host = await mount({ turns: reviewTurns() });
    const input = host.querySelector('.fp-search') as HTMLInputElement;
    expect(input).not.toBeNull();
    input.value = 'weekly';
    input.dispatchEvent(new Event('input'));
    await flush();
    expect(Array.from(host.querySelectorAll('.fp-row .fp-item-name')).map((e) => e.textContent)).toEqual(['weekly-report.md']);
    input.value = '不存在的文件';
    input.dispatchEvent(new Event('input'));
    await flush();
    expect(host.textContent).toContain('没有匹配的文件');
  });

  it('仅看变更：排除上传原件并写明口径；刷新发 retry；每行「引用」发 quote', async () => {
    listFiles();
    const emitted: Record<string, unknown[][]> = {};
    const host = await mount({ turns: reviewTurns() }, emitted);
    expect(host.querySelectorAll('.fp-row').length).toBe(2);
    const toggle = host.querySelector('.fp-chg') as HTMLButtonElement;
    expect(toggle.textContent).toContain('仅看变更');
    toggle.click();
    await flush();
    expect(Array.from(host.querySelectorAll('.fp-row .fp-item-name')).map((e) => e.textContent)).toEqual(['weekly-report.md']);
    expect(host.querySelector('.fp-filter-note')?.textContent).toContain('非上传原件');
    expect(host.querySelector('.fp-filter-note')?.textContent).toContain('不是 Git diff');

    (host.querySelector('.fp-refresh') as HTMLButtonElement).click();
    expect(emitted.retry).toHaveLength(1);

    (host.querySelector('.fp-row .fp-quote') as HTMLButtonElement).click();
    expect(emitted.quote).toEqual([[{ path: 'notes/weekly-report.md', version: 3 }]]);
  });

  it('审查页文件行也有「引用」入口（带版本号）', async () => {
    filePanel.openList();
    filePanel.setFiles([]);
    const emitted: Record<string, unknown[][]> = {};
    const host = await mount({ turns: reviewTurns() }, emitted);
    buttonByText(host, '.fp-wtab', '审查').click();
    await flush();
    const meetingRow = Array.from(host.querySelectorAll('.fp-rrow')).find((r) => (r.textContent ?? '').includes('meeting'));
    (meetingRow!.querySelector('.fp-rquote') as HTMLButtonElement).click();
    expect(emitted.quote).toEqual([[{ path: 'notes/meeting.md', version: 1 }]]);
  });
});

// @vitest-environment jsdom
/**
 * 完整只读子会话（WP-E）：
 * 任务框 → 事件时间线 → 待办面板 → 已编辑文件卡片 → 运行中提示 → 底部只读胶囊 → 只读说明；
 * 没有输入框、没有停止、没有确认/计划/回滚等可交互控件。
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { createApp, h, nextTick } from 'vue';
import SubagentChildView from './SubagentChildView.vue';
import type { EventVo, RunVo } from './subagentTypes';
import { DEFAULT_TOOL_OPTIONS } from '@/views/smartdock/agent/settingsCapability/subagentSettings';

const CHILD_VIEW_SRC = readFileSync(resolve(__dirname, 'SubagentChildView.vue'), 'utf8');
const childViewStyle = () => CHILD_VIEW_SRC.slice(CHILD_VIEW_SRC.indexOf('<style'));

function subRun(over: Partial<RunVo> = {}): RunVo {
  return {
    runId: 'r1',
    defId: 1,
    slug: 'general-purpose',
    name: '实现登录页',
    color: 'blue',
    parentThreadId: 't1',
    parentRunId: 'p1',
    status: 'running',
    taskText: '实现登录页并补测试',
    latestAction: '正在编辑 src/Login.vue',
    resultSummary: null,
    errorMessage: null,
    todoItems: [],
    editedFiles: [],
    startedAt: 1_000,
    endedAt: null,
    elapsedMs: 0,
    updatedAt: 1_000,
    ...over
  };
}

function ev(seq: number, type: string, payload: Record<string, unknown>): EventVo {
  return { seq, type, payload, createdAt: 1_000 + seq };
}

async function flush() {
  await nextTick();
  await Promise.resolve();
  await nextTick();
}

async function mount(props: { runId: string } & Record<string, unknown>) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const app = createApp({ render: () => h(SubagentChildView, props) });
  app.mount(host);
  await flush();
  return { host, app };
}

afterEach(() => {
  if (vi.isFakeTimers()) {
    vi.useRealTimers();
  }
  document.body.innerHTML = '';
});

describe('SubagentChildView：完整只读内容', () => {
  it('任务框、工具时间线、待办、已编辑文件 diff、运行提示、底部胶囊、只读说明都渲染；无输入框/无停止', async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-19T00:00:00Z'));
    const base = Date.now();
    const diffRows = [
      { type: 'add', text: '+ const a = 1' },
      { type: 'del', text: '- const a = 0' },
      ...Array.from({ length: 12 }, (_, i) => ({ type: 'same', text: ` line ${i + 1}` }))
    ];
    const run = subRun({ startedAt: base - 65_000 });
    const events: EventVo[] = [
      ev(1, 'text', { delta: '先看一下现有组件' }),
      ev(2, 'tool_call', { tool: 'read_file', args: { path: 'src/Login.vue' }, callId: 'c1' }),
      ev(3, 'tool_result', { tool: 'read_file', callId: 'c1', ok: true, durationMs: 420, summary: 'ok' }),
      ev(4, 'tool_call', { tool: 'run_cmd', args: { cmd: 'npm test' }, callId: 'c2' }),
      ev(5, 'tool_result', { tool: 'run_cmd', callId: 'c2', ok: false, durationMs: 1_250, summary: 'fail' }),
      ev(6, 'todo', {
        items: [
          { content: '读组件', status: 'completed', priority: 'medium' },
          { content: '写页面', status: 'in_progress', priority: 'high' },
          { content: '跑测试', status: 'pending', priority: 'low' }
        ]
      }),
      ev(7, 'file_edit', { path: 'src/Login.vue', added: 12, removed: 3, version: 2, diff: diffRows })
    ];
    const { host, app } = await mount({ runId: 'r1', run, events });
    try {
      const root = host.querySelector('.sc')!;
      // 只读：没有任何可输入/可点击控件
      expect(host.querySelector('input, textarea, select, button, [contenteditable="true"]')).toBeNull();

      // 顶部：头像首字 / 名称 / 状态词 + 耗时（不加额外只读徽标/说明行）
      expect(root.querySelector('.sc-av')?.textContent?.trim()).toBe('实');
      expect(root.querySelector('.sc-name')?.textContent).toBe('实现登录页');
      expect(root.querySelector('.sc-readonly-badge')).toBeNull();
      expect(root.querySelector('.sc-hd-sub')).toBeNull();
      expect(root.querySelector('.sc-status')?.textContent).toContain('运行中');
      expect(root.querySelector('.sc-elapsed')?.textContent).toBe('· 1 分 5 秒');

      // 任务框
      expect(root.querySelector('.sc-task .sc-sec-cap')?.textContent).toBe('任务');
      expect(root.querySelector('.sc-task-text')?.textContent).toBe('实现登录页并补测试');

      // 时间线：文本 + 两条工具步骤（工具名/参数摘要/耗时/成功失败标志）
      expect(root.querySelector('.sc-text')?.textContent).toBe('先看一下现有组件');
      const tools = Array.from(root.querySelectorAll('.sc-tool'));
      expect(tools).toHaveLength(2);
      expect(tools[0].classList.contains('st-ok')).toBe(true);
      // Q5：已登记工具显示中文名（与设置页「可用工具」同一份 DEFAULT_TOOL_OPTIONS），title 保留英文原名
      expect(tools[0].querySelector('.sc-tool-name')?.textContent).toBe('读文件');
      expect(tools[0].querySelector('.sc-tool-name')?.getAttribute('title')).toBe('read_file');
      expect(tools[0].querySelector('.sc-tool-args')?.textContent).toContain('src/Login.vue');
      expect(tools[0].querySelector('.sc-tool-dur')?.textContent).toBe('0.4s');
      expect(tools[0].querySelector('.sc-tool-flag')?.textContent).toBe('✓');
      expect(tools[1].classList.contains('st-err')).toBe(true);
      expect(tools[1].querySelector('.sc-tool-name')?.textContent).toBe('run_cmd');
      expect(tools[1].querySelector('.sc-tool-args')?.textContent).toContain('npm test');
      expect(tools[1].querySelector('.sc-tool-dur')?.textContent).toBe('1.3s');
      expect(tools[1].querySelector('.sc-tool-flag')?.textContent).toBe('✗ 失败');

      // 待办面板：标题 + 状态徽标 + done/total，已完成 ✓ 划线、进行中 →、待处理 ○
      const todos = root.querySelector('.sc-todos')!;
      expect(todos.querySelector('.sc-card-hd b')?.textContent).toBe('待办');
      expect(todos.querySelector('.sc-badge')?.textContent).toBe('处理中');
      expect(todos.querySelector('.sc-count')?.textContent).toBe('1/3');
      const items = Array.from(todos.querySelectorAll('.sc-todo'));
      expect(items.map((li) => li.className)).toEqual(['sc-todo is-completed', 'sc-todo is-in_progress', 'sc-todo is-pending']);
      expect(items.map((li) => li.querySelector('.sc-todo-mark')?.textContent)).toEqual(['✓', '→', '○']);
      expect(items.map((li) => li.querySelector('.sc-todo-text')?.textContent)).toEqual(['读组件', '写页面', '跑测试']);

      // 已编辑文件卡片：路径 + +N / −M + diff 最多 12 行，add/del/same 三类行
      const file = root.querySelector('.sc-file')!;
      expect(file.querySelector('.sc-file-cap')?.textContent).toContain('已编辑');
      expect(file.querySelector('.sc-file-path')?.textContent).toBe('src/Login.vue');
      expect(file.querySelector('.sc-file-stat .add')?.textContent).toBe('+12');
      expect(file.querySelector('.sc-file-stat .del')?.textContent).toBe('−3');
      const rows = Array.from(file.querySelectorAll('.sc-drow'));
      expect(rows).toHaveLength(12);
      expect(rows[0].classList.contains('is-add')).toBe(true);
      expect(rows[1].classList.contains('is-del')).toBe(true);
      expect(rows[2].classList.contains('is-same')).toBe(true);
      expect(rows.map((r) => r.textContent)).toEqual(diffRows.slice(0, 12).map((r) => r.text));

      // 运行中提示
      const live = root.querySelector('.sc-live')!;
      expect(live.querySelector('.sc-live-dot')).toBeTruthy();
      expect(live.querySelector('.sc-live-text')?.textContent).toBe('正在编辑 src/Login.vue');

      // 底部只读胶囊
      const caps = Array.from(root.querySelectorAll('.sc-cap')).map((c) => c.textContent?.replace(/\s+/g, ' ').trim());
      expect(caps).toContain('待办 处理中 1/3');
      expect(caps).toContain('文件 1 +12 −3');

      // 只读说明
      const note = root.querySelector('.sc-readonly-note')?.textContent ?? '';
      expect(note).toContain('只读回看');
      expect(note).toContain('没有输入框');
      expect(note).toContain('不能替它改待办或停止');
      expect(note).toContain('停止回主对话活跃中胶囊');
      expect(note).toContain('手机档不提供子智能体目录');
      expect(note).not.toContain('活动胶囊');

      // 运行中耗时独立秒级时钟
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(root.querySelector('.sc-elapsed')?.textContent).toBe('· 1 分 6 秒');
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('终态 completed：状态已完成、无运行中提示、耗时定格、待办徽标已完成', async () => {
    const run = subRun({
      status: 'completed',
      latestAction: '',
      resultSummary: '登录页已完成',
      startedAt: 1_000,
      endedAt: 13_000,
      elapsedMs: 12_000,
      todoItems: [
        { content: '读组件', status: 'completed', priority: 'medium' },
        { content: '写页面', status: 'completed', priority: 'medium' }
      ]
    });
    const events: EventVo[] = [ev(1, 'result', { summary: '登录页已完成' })];
    const { host, app } = await mount({ runId: 'r1', run, events });
    try {
      const root = host.querySelector('.sc')!;
      expect(root.querySelector('.sc-status')?.textContent).toContain('已完成');
      expect(root.querySelector('.sc-elapsed')?.textContent).toBe('· 12 秒');
      expect(root.querySelector('.sc-live')).toBeNull();
      expect(root.querySelector('.sc-badge')?.textContent).toBe('已完成');
      expect(root.querySelector('.sc-count')?.textContent).toBe('2/2');
      expect(root.querySelector('.sc-result')?.textContent).toContain('登录页已完成');
      expect(root.querySelectorAll('.sc-cap').length).toBe(1);
      expect(root.querySelector('.sc-cap')?.textContent?.replace(/\s+/g, ' ').trim()).toBe('待办 已完成 2/2');
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('文本事件与 result 事件内容相同：只渲染一次正文，不再叠一张重复的结果卡', async () => {
    const run = subRun({ status: 'completed', latestAction: '', resultSummary: '当前会话文件夹为空。', startedAt: 1_000, endedAt: 3_000, elapsedMs: 2_000 });
    const events: EventVo[] = [
      ev(1, 'text', { delta: '当前会话文件夹为空。' }),
      ev(2, 'result', { summary: '当前会话文件夹为空。' })
    ];
    const { host, app } = await mount({ runId: 'r1', run, events });
    try {
      expect(host.querySelectorAll('.sc-text')).toHaveLength(1);
      expect(host.querySelectorAll('.sc-text')[0].textContent).toBe('当前会话文件夹为空。');
      expect(host.querySelector('.sc-result')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('无 run 时按 loading / error / empty 显示状态，不渲染输入框', async () => {
    for (const [props, expected] of [
      [{ runId: 'x', run: null, events: [], loading: true }, '正在加载子会话…'],
      [{ runId: 'x', run: null, events: [], error: '网络不可用' }, '子会话加载失败：网络不可用'],
      [{ runId: 'x', run: null, events: [] }, '这条子会话不存在或已失效']
    ] as const) {
      const { host, app } = await mount(props);
      try {
        expect(host.querySelector('.sc-state')?.textContent?.trim()).toBe(expected);
        expect(host.querySelector('input, textarea, button')).toBeNull();
      } finally {
        app.unmount();
        host.remove();
      }
    }
  });
});

describe('SubagentChildView：Q5 压扁必修（jsdom 量不到布局，读源码守卫规则存在）', () => {
  it('滚动容器 .sc 是纵向 flex + overflow:auto，直接子块一律声明不许压，卡片保留 overflow:hidden', () => {
    const style = childViewStyle();
    // 滚动容器本身：纵向 flex + 内部滚动（高度不够时应滚动，而不是把子块压扁）
    expect(style).toMatch(/\.sc\s*\{[^}]*display:\s*flex;[^}]*flex-direction:\s*column;[^}]*min-height:\s*0;[^}]*overflow:\s*auto;/);
    // 子块不许压：flex: none（= flex: 0 0 auto）或 flex-shrink: 0
    expect(style).toMatch(/\.sc\s*>\s*\*\s*\{[^}]*flex:\s*none\s*;[^}]*\}/);
    // 卡片自身圆角裁切保留
    expect(style).toMatch(/\.sc-card\s*\{[^}]*overflow:\s*hidden;/);
  });
});

describe('SubagentChildView：Q5 工具中文名', () => {
  it('已登记工具显示与设置页同一份中文名、title 为英文原名；未登记工具照旧显示英文原名', async () => {
    const run = subRun({ status: 'completed', startedAt: 1_000, endedAt: 2_000, elapsedMs: 1_000 });
    const events: EventVo[] = [];
    let seq = 0;
    for (const t of DEFAULT_TOOL_OPTIONS) {
      const callId = 'c' + ++seq;
      events.push(ev(++seq, 'tool_call', { tool: t.name, args: {}, callId }));
      events.push(ev(++seq, 'tool_result', { tool: t.name, callId, ok: true, durationMs: 10, summary: 'ok' }));
    }
    events.push(ev(++seq, 'tool_call', { tool: 'run_cmd', args: {}, callId: 'raw-1' }));
    events.push(ev(++seq, 'tool_result', { tool: 'run_cmd', callId: 'raw-1', ok: true, durationMs: 10, summary: 'ok' }));
    const { host, app } = await mount({ runId: 'r1', run, events });
    try {
      const rows = Array.from(host.querySelectorAll('.sc-tool'));
      expect(rows).toHaveLength(DEFAULT_TOOL_OPTIONS.length + 1);
      DEFAULT_TOOL_OPTIONS.forEach((t, i) => {
        const name = rows[i].querySelector('.sc-tool-name');
        expect(name?.textContent).toBe(t.label);
        expect(name?.getAttribute('title')).toBe(t.name);
      });
      const unknown = rows[DEFAULT_TOOL_OPTIONS.length].querySelector('.sc-tool-name');
      expect(unknown?.textContent).toBe('run_cmd');
      expect(unknown?.getAttribute('title')).toBe('run_cmd');
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('守卫：子会话页直接引用设置页同一份 DEFAULT_TOOL_OPTIONS（不另抄一份），表里每个工具都有非空中文名', () => {
    expect(CHILD_VIEW_SRC).toMatch(
      /import\s*\{[^}]*\bDEFAULT_TOOL_OPTIONS\b[^}]*\}\s*from\s*['"]@\/views\/smartdock\/agent\/settingsCapability\/subagentSettings['"]/
    );
    // 不另抄一份本地对照表（出现写死的 read_file → 读文件 映射就会红）
    expect(CHILD_VIEW_SRC).not.toMatch(/read_file['"]\s*:\s*['"]读文件/);
    expect(DEFAULT_TOOL_OPTIONS.length).toBeGreaterThanOrEqual(8);
    for (const t of DEFAULT_TOOL_OPTIONS) {
      expect(t.name.trim()).not.toBe('');
      expect(t.label.trim()).not.toBe('');
    }
  });
});

describe('SubagentChildView：Q5 改动行数提示', () => {
  async function mountDiff(len: number) {
    const run = subRun({ status: 'completed', startedAt: 1_000, endedAt: 2_000, elapsedMs: 1_000 });
    const diff = Array.from({ length: len }, (_, i) => ({ type: 'same', text: ` line ${i + 1}` }));
    const events: EventVo[] = [ev(1, 'file_edit', { path: 'src/Login.vue', added: 12, removed: 3, version: 2, diff })];
    return mount({ runId: 'r1', run, events });
  }

  it('超过 12 行时在改动列表末尾显示「只显示前 12 行，共 N 行」', async () => {
    for (const [len, text] of [
      [16, '只显示前 12 行，共 16 行'],
      [13, '只显示前 12 行，共 13 行']
    ] as const) {
      const { host, app } = await mountDiff(len);
      try {
        const file = host.querySelector('.sc-file')!;
        expect(file.querySelectorAll('.sc-drow')).toHaveLength(12);
        const more = file.querySelector('.sc-diff-more');
        expect(more?.textContent?.trim()).toBe(text);
        expect(file.querySelector('.sc-diff')?.lastElementChild?.classList.contains('sc-diff-more')).toBe(true);
      } finally {
        app.unmount();
        host.remove();
      }
    }
  });

  it('12 行及以内不显示行数提示', async () => {
    for (const len of [12, 3]) {
      const { host, app } = await mountDiff(len);
      try {
        expect(host.querySelectorAll('.sc-drow')).toHaveLength(len);
        expect(host.querySelector('.sc-diff-more')).toBeNull();
      } finally {
        app.unmount();
        host.remove();
      }
    }
  });
});

describe('SubagentChildView：Q5 手机档半句只在手机档', () => {
  it('只读说明：桌面档以句号收尾；「；手机档不提供子智能体目录。」单独包在 .sc-note-mobile 里；正文 + 手机档半句拼回来仍是原文', async () => {
    const run = subRun({ status: 'completed', startedAt: 1_000, endedAt: 2_000, elapsedMs: 1_000 });
    const { host, app } = await mount({ runId: 'r1', run, events: [] });
    try {
      const note = host.querySelector('.sc-readonly-note')!;
      const mobile = note.querySelector('.sc-note-mobile');
      const desktopEnd = note.querySelector('.sc-note-desktop');
      expect(mobile?.textContent).toBe('；手机档不提供子智能体目录。');
      // 桌面档可见的正文（span 之外的文本节点）停在「活跃中胶囊」，后面由 .sc-note-desktop 补句号——不能以分号收尾
      const lead = Array.from(note.childNodes)
        .filter((n) => n.nodeType === Node.TEXT_NODE)
        .map((n) => n.textContent ?? '')
        .join('');
      expect(lead).toBe('只读回看：子智能体自己设置待办、改文件的过程实时可见；没有输入框，不能替它改待办或停止，停止回主对话活跃中胶囊');
      expect(desktopEnd?.textContent).toBe('。');
      expect(`${lead}${desktopEnd?.textContent ?? ''}`).toMatch(/。$/);
      // 正文 + 手机档 span = 原文整句（subagentWiring.test.ts 钉住的那句）；桌面档句号与手机档半句二选一，不叠加
      expect(`${lead}${mobile?.textContent ?? ''}`).toBe(
        '只读回看：子智能体自己设置待办、改文件的过程实时可见；没有输入框，不能替它改待办或停止，停止回主对话活跃中胶囊；手机档不提供子智能体目录。'
      );
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('守卫：.sc-note-mobile 桌面默认隐藏、<768px（max-width: 767px）媒体查询里才显示；句末句号 .sc-note-desktop 在同一媒体查询里隐藏', () => {
    // 先剥掉 CSS 注释再定位：注释里出现花括号或「@media」字样不会把截块带偏
    const style = childViewStyle().replace(/\/\*[\s\S]*?\*\//g, '');
    expect(style).toMatch(/\.sc-note-mobile\s*\{[^}]*display:\s*none\s*;/);
    expect(style).toMatch(/\.sc-note-desktop\s*\{[^}]*display:\s*inline\s*;/);
    // 整份样式只有这一个 767px 媒体查询块；取出整块（按花括号配对），两条规则都必须在块里
    const needle = '@media (max-width: 767px)';
    expect(style.split(needle).length - 1, '767px 媒体查询只能有一块').toBe(1);
    const head = style.indexOf(needle);
    const open = style.indexOf('{', head);
    let depth = 0;
    let block = '';
    for (let j = open; j < style.length; j++) {
      if (style[j] === '{') depth++;
      else if (style[j] === '}') {
        depth--;
        if (depth === 0) {
          block = style.slice(open + 1, j);
          break;
        }
      }
    }
    expect(block).toMatch(/^\s*\.sc-note-mobile\s*\{[^}]*display:\s*inline\s*;/);
    expect(block).toMatch(/\.sc-note-desktop\s*\{[^}]*display:\s*none\s*;/);
  });
});

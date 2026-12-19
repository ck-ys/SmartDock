// @vitest-environment jsdom
/**
 * 完整只读子会话（WP-E）：
 * 任务框 → 事件时间线 → 待办面板 → 已编辑文件卡片 → 运行中提示 → 底部只读胶囊 → 只读说明；
 * 没有输入框、没有停止、没有确认/计划/回滚等可交互控件。
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import SubagentChildView from './SubagentChildView.vue';
import type { EventVo, RunVo } from './subagentTypes';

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
      expect(tools[0].querySelector('.sc-tool-name')?.textContent).toBe('read_file');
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

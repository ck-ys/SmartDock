import { beforeEach, describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { createApp, h, nextTick } from 'vue';
import TodoTrace from './TodoTrace.vue';
import McpTrace from './McpTrace.vue';
import type { AssistantStep } from './useAssistant';

/**
 * Q10 轨迹行组件（2026-12-11 批 3）：待办行解析真实入参、MCP 行显示服务名与结果块；
 * 入参解析失败 / 无结果时不画假清单、不画空结果。
 * @vitest-environment jsdom
 */
function step(patch: Partial<AssistantStep>): AssistantStep {
  return {
    id: 's1',
    name: 'todo_write',
    verb: '更新清单',
    argsText: '',
    brief: '',
    resultFull: '',
    status: 'ok',
    startedAt: 0,
    durMs: 0,
    ...patch
  };
}

async function mount(comp: Parameters<typeof h>[0], props: Record<string, unknown>): Promise<HTMLElement> {
  const host = document.createElement('div');
  document.body.appendChild(host);
  createApp({ render: () => h(comp, props) }).mount(host);
  await nextTick();
  await nextTick();
  return host;
}

describe('Q10 待办轨迹行', () => {
  beforeEach(() => {
    document.body.innerHTML = '';
  });

  it('折叠态只显示「待办 + 当前步骤 + 完成数」，不铺清单', async () => {
    const args = JSON.stringify({
      todos: JSON.stringify([
        { content: '查未交名单', status: 'completed', priority: 'high' },
        { content: '发送催办', status: 'in_progress', priority: 'medium' }
      ])
    });
    const root = await mount(TodoTrace, { step: step({ argsText: args }), open: false });
    expect(root.textContent).toContain('待办');
    expect(root.textContent).toContain('发送催办');
    expect(root.textContent).toContain('1/2');
    expect(root.textContent).not.toContain('查未交名单');
  });

  it('展开态列出每条清单，完成项带删除线类', async () => {
    const args = JSON.stringify({
      todos: JSON.stringify([
        { content: '查未交名单', status: 'completed', priority: 'high' },
        { content: '发送催办', status: 'in_progress', priority: 'medium' }
      ])
    });
    const root = await mount(TodoTrace, { step: step({ argsText: args }), open: true });
    expect(root.textContent).toContain('查未交名单');
    expect(root.textContent).toContain('发送催办');
    expect(root.querySelectorAll('.td-item').length).toBe(2);
    expect(root.querySelector('.td-tx.done')?.textContent).toContain('查未交名单');
  });

  it('入参解析失败：不可点、不画空清单，退回一行原文', async () => {
    const root = await mount(TodoTrace, { step: step({ argsText: 'not-json', brief: '清单已更新' }), open: false });
    expect(root.querySelector('.td-list')).toBeNull();
    expect(root.querySelector('.trow-h')?.hasAttribute('disabled')).toBe(true);
  });

  it('Q4-1/Q7-1：待办行挂 is-todo 变体（「待办」深、当前项与 2/4 浅，与普通轨迹行相反）', async () => {
    const args = JSON.stringify({
      todos: JSON.stringify([
        { content: '查未交名单', status: 'completed', priority: 'high' },
        { content: '发送催办', status: 'in_progress', priority: 'medium' }
      ])
    });
    const root = await mount(TodoTrace, { step: step({ argsText: args }), open: false });
    const row = root.querySelector('.trow')!;
    expect(row.className).toContain('is-todo');
    // 源码守卫：变体颜色规则真的写在组件样式里（jsdom 不解析 scoped 样式，不冒充计算样式）
    const src = fs.readFileSync(path.resolve(__dirname, 'TraceRow.vue'), 'utf8');
    expect(src).toMatch(/\.trow\.is-todo\s+\.trow-cat\s*\{[^}]*var\(--dcs-text-secondary\)/);
    expect(src).toMatch(/\.trow\.is-todo\s+\.trow-main,\s*\.trow\.is-todo\s+\.trow-meta,\s*\.trow\.is-todo\s+\.trow-chev\s*\{[^}]*color-foreground-subtlest/);
  });
});

describe('Q10 MCP 轨迹行', () => {
  beforeEach(() => {
    document.body.innerHTML = '';
  });

  it('行头显示服务名与动作名（Q9-24 / D-22 走中文动作映射，不直出英文原名）；展开显示完整结果卡 + 复制按钮', async () => {
    const root = await mount(McpTrace, {
      step: step({ name: 'read_directory', verb: 'read directory', status: 'ok', durMs: 1200 }),
      server: 'filesystem',
      open: true,
      duration: '1.2 秒',
      params: [{ k: '路径', raw: 'path', v: '/work' }],
      brief: '共 3 个文件',
      raw: '{"files":[]}',
      errorText: ''
    });
    expect(root.textContent).toContain('MCP · filesystem');
    expect(root.textContent).toContain('读目录');
    expect(root.textContent).not.toContain('read directory');
    expect(root.textContent).not.toContain('read_directory');
    expect(root.textContent).toContain('1.2 秒');
    expect(root.querySelector('.mcp-out')?.textContent).toContain('共 3 个文件');
    expect(root.querySelector('.mcp-copy')?.textContent).toContain('复制结果');
    expect(root.querySelector('.mcp-raw summary')?.textContent).toBe('查看调用详情');
  });

  it('Q9-24：ACT 词典命中的 MCP 工具主文案用中文；运行中空结果显示等待占位', async () => {
    const root = await mount(McpTrace, {
      step: step({ name: 'read_file', verb: '调用工具', status: 'run' }),
      server: 'filesystem',
      open: true,
      duration: '',
      params: [],
      brief: '',
      raw: '',
      errorText: ''
    });
    expect(root.textContent).toContain('读归档');
    expect(root.querySelector('.mcp-empty')?.textContent).toContain('等待结果…');
    expect(root.querySelector('.mcp-copy')).toBeNull();
  });

  it('Q9-03 / Q9-24：已拒绝 / 已停止用状态词标识并显示在行头 meta', async () => {
    const root = await mount(McpTrace, {
      step: step({ name: 'read_directory', verb: 'read directory', status: 'run' }),
      server: 'filesystem',
      open: false,
      duration: '',
      params: [],
      brief: '',
      raw: '',
      errorText: '',
      stateWord: '已停止'
    });
    expect(root.querySelector('.trow-meta')?.textContent).toContain('已停止');
    expect(root.querySelector('.trow')?.className).not.toContain('st-err');
  });

  it('失败：行头红态 + 展开显示错误原文（可复制），不显示结果卡', async () => {
    const root = await mount(McpTrace, {
      step: step({ name: 'read_directory', verb: 'read directory', status: 'err' }),
      server: 'filesystem',
      open: true,
      duration: '',
      params: [],
      brief: '',
      raw: '',
      errorText: '连接超时'
    });
    expect(root.querySelector('.trow')?.className).toContain('st-err');
    expect(root.querySelector('.mcp-err')?.textContent).toContain('连接超时');
    expect(root.querySelector('.mcp-copy')?.textContent).toContain('复制错误');
    expect(root.querySelector('.mcp-out')).toBeNull();
  });
});

describe('Q9-03 StatPanel 状态图标：已拒绝 / 已停止中性降级（不冒充完成对勾）', () => {
  const src = fs.readFileSync(path.resolve(__dirname, 'StatPanel.vue'), 'utf8');

  it('步骤行与文件行对 denied/stopped 用中性图标与状态词，不给 check', () => {
    expect(src).toMatch(/s\.status === 'denied' \|\| s\.status === 'stopped'" name="minus"/);
    expect(src).toContain('stepStateSuffix(s.status)');
    expect(src).toMatch(/function stepStateSuffix\(status\?: string\): string \{[\s\S]*?status === 'denied'[\s\S]*?' · 已拒绝'[\s\S]*?status === 'stopped'[\s\S]*?' · 已停止'/);
    // 文件分区映射：denied / stopped 落 idle（中性），不再归 ok 给绿勾
    expect(src).toMatch(/status: s\.status === 'err' \? 'err' : s\.status === 'run' \? 'run' : s\.status === 'ok' \? 'ok' : 'idle'/);
    expect(src).toMatch(/r\.status === 'idle'" name="minus"/);
  });
});

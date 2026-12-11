import { beforeEach, describe, expect, it } from 'vitest';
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
});

describe('Q10 MCP 轨迹行', () => {
  beforeEach(() => {
    document.body.innerHTML = '';
  });

  it('行头显示服务名与工具名；展开显示短结果卡', async () => {
    const root = await mount(McpTrace, {
      step: step({ name: 'read_directory', verb: 'read directory', status: 'ok', durMs: 1200 }),
      server: 'filesystem',
      open: true,
      duration: '1.2 秒',
      params: [{ k: '路径', raw: 'path', v: '/work' }],
      brief: '共 3 个文件',
      raw: '',
      errorText: ''
    });
    expect(root.textContent).toContain('MCP · filesystem');
    expect(root.textContent).toContain('read_directory');
    expect(root.textContent).toContain('1.2 秒');
    expect(root.querySelector('.mcp-out')?.textContent).toContain('共 3 个文件');
  });

  it('失败：行头红态 + 展开显示错误原文，不显示结果卡', async () => {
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
    expect(root.querySelector('.mcp-out')).toBeNull();
  });
});

import { describe, expect, it } from 'vitest';
import { buildToolServerMap, categorySummary, parseTodoArgs, toolCategory } from './trace';

/**
 * Q10 轨迹行数据适配（2026-12-11 批 3）：分类只按工具名，待办只认 todo_write 入参，
 * MCP 只认账本里的真实工具名——三条都不猜、不补协议里没有的字段。
 */
describe('轨迹行：工具类别', () => {
  it('写操作优先于读：act_remind / create_task 都算修改', () => {
    expect(toolCategory('write_file')).toBe('write');
    expect(toolCategory('edit_file')).toBe('write');
    expect(toolCategory('act_create_mission')).toBe('write');
    expect(toolCategory('act_remind')).toBe('write');
    expect(toolCategory('todo_write')).toBe('write');
  });

  it('执行类与查阅类', () => {
    expect(toolCategory('execute')).toBe('exec');
    expect(toolCategory('job_output')).toBe('exec');
    expect(toolCategory('query_my_todos')).toBe('read');
    expect(toolCategory('read_file')).toBe('read');
    expect(toolCategory('web_search')).toBe('read');
  });

  it('未知 / 空名走其它，不硬塞进三类', () => {
    expect(toolCategory('ask_user')).toBe('other');
    expect(toolCategory('submit_plan')).toBe('other');
    expect(toolCategory('')).toBe('other');
  });

  it('组头统计按固定顺序且省略空类别', () => {
    expect(categorySummary(['query_my_todos', 'read_file', 'execute', 'write_file'])).toBe('查阅 2 · 执行 1 · 修改 1');
    expect(categorySummary(['execute', 'job_output'])).toBe('执行 2');
    expect(categorySummary([])).toBe('');
  });
});

describe('轨迹行：待办入参', () => {
  it('标准形态：todos 是 JSON 字符串', () => {
    const args = JSON.stringify({
      todos: JSON.stringify([
        { content: '查未交名单', status: 'in_progress', priority: 'high' },
        { content: '发送催办', status: 'pending', priority: 'medium' }
      ])
    });
    expect(parseTodoArgs(args)).toEqual([
      { content: '查未交名单', status: 'in_progress', priority: 'high' },
      { content: '发送催办', status: 'pending', priority: 'medium' }
    ]);
  });

  it('兼容直接传数组（越过 schema）', () => {
    const args = JSON.stringify({ todos: [{ content: '汇总', status: 'completed' }] });
    expect(parseTodoArgs(args)?.[0]).toEqual({ content: '汇总', status: 'completed', priority: 'medium' });
  });

  it('坏 JSON / 空清单 / 缺 content 一律返回 null（调用方降级，不画空清单）', () => {
    expect(parseTodoArgs('not-json')).toBeNull();
    expect(parseTodoArgs('{"todos":"[]"}')).toBeNull();
    expect(parseTodoArgs('{"todos":"[{\\"status\\":\\"pending\\"}]"}')).toBeNull();
    expect(parseTodoArgs('')).toBeNull();
  });
});

describe('轨迹行：MCP 工具名映射', () => {
  it('同一工具名只认第一个服务，空工具名不进表', () => {
    const map = buildToolServerMap([
      { serverName: 'filesystem', tools: ['read_directory', ''] },
      { serverName: 'github', tools: ['read_directory', 'list_issues'] }
    ]);
    expect(map).toEqual({ read_directory: 'filesystem', list_issues: 'github' });
  });

  it('没有 tools / 全是空串时返回空表（不冒充有 MCP）', () => {
    expect(buildToolServerMap([{ serverName: 'x' }, { serverName: 'y', tools: [''] }])).toEqual({});
  });
});

/**
 * OPS-01 删除确认文案纯函数单测：
 * 单条写名称（取不到名字退回编号），多条列前 3 个名字 +「等 N 项」。
 */
import { describe, expect, it } from 'vitest';
import { buildDeleteConfirmMessage, DELETE_CONFIRM_MAX_NAMES } from './deleteConfirm';

describe('删除确认文案（OPS-01）', () => {
  it('单条：写名称不写编号', () => {
    expect(buildDeleteConfirmMessage('角色', [{ id: 1, name: '超管' }])).toBe('是否确认删除角色「超管」？');
    expect(buildDeleteConfirmMessage('公告', [{ id: 9, name: '系统维护通知' }])).toBe('是否确认删除公告「系统维护通知」？');
  });

  it('单条取不到名字：退回编号，不出现空引号', () => {
    expect(buildDeleteConfirmMessage('角色', [{ id: 123, name: '' }])).toBe('是否确认删除角色编号「123」？');
    expect(buildDeleteConfirmMessage('参数', [{ id: 7 }])).toBe('是否确认删除参数编号「7」？');
    expect(buildDeleteConfirmMessage('参数', [{ id: 8, name: '   ' }])).toBe('是否确认删除参数编号「8」？');
  });

  it('两条：都列名字，不加「等 N 项」', () => {
    expect(
      buildDeleteConfirmMessage('角色', [
        { id: 1, name: '超管' },
        { id: 2, name: '运营' }
      ])
    ).toBe('是否确认删除角色「超管」、「运营」？');
  });

  it('三条：全部列出，不加「等 N 项」', () => {
    expect(
      buildDeleteConfirmMessage('字典类型', [
        { id: 1, name: '用户性别' },
        { id: 2, name: '菜单状态' },
        { id: 3, name: '系统开关' }
      ])
    ).toBe('是否确认删除字典类型「用户性别」、「菜单状态」、「系统开关」？');
  });

  it('超过 3 条：只列前 3 个名字 +「等 N 项」，N 是总数不是剩余数', () => {
    const targets = [
      { id: 1, name: '一' },
      { id: 2, name: '二' },
      { id: 3, name: '三' },
      { id: 4, name: '四' },
      { id: 5, name: '五' }
    ];
    expect(DELETE_CONFIRM_MAX_NAMES).toBe(3);
    expect(buildDeleteConfirmMessage('角色', targets)).toBe('是否确认删除角色「一」、「二」、「三」等 5 项？');
  });

  it('空列表：只给实体名，不崩', () => {
    expect(buildDeleteConfirmMessage('角色', [])).toBe('是否确认删除角色？');
  });
});

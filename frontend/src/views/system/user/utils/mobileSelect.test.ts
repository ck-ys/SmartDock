/**
 * Q7 手机档用户管理：角色标签 / 选择模式 / 批量删除纯函数。
 * 纯函数不碰浏览器对象，node 环境可直接单测。
 */
import { describe, expect, it } from 'vitest';
import {
  buildMobileBatchDeletePayload,
  countMobileSelection,
  isAllMobileSelectableSelected,
  isMobileUserSelected,
  mobileRoleTags,
  selectableMobileRows,
  selectableMobileUserIds,
  selectedMobileRows,
  toggleMobileUserSelection
} from './mobileSelect';

interface Row {
  userId: string | number;
  nickName?: string;
  roles?: Array<{ roleId?: string | number; roleName?: string }>;
}

const rows: Row[] = [
  { userId: 1, nickName: 'owner', roles: [{ roleId: 1, roleName: '超级管理员' }] },
  { userId: '100', nickName: 'alice', roles: [{ roleId: 2, roleName: '成员' }, { roleId: 3, roleName: '演示成员' }] },
  { userId: 101, nickName: 'bob', roles: [] },
  { userId: 102, nickName: 'carol' }
];
const isProtected = (row: Row) => String(row.userId) === '1';

describe('手机卡片角色标签', () => {
  it('有角色时按原顺序返回 roleId / roleName，姓名旁可直接渲染', () => {
    expect(mobileRoleTags(rows[1])).toEqual([
      { roleId: 2, roleName: '成员' },
      { roleId: 3, roleName: '演示成员' }
    ]);
  });

  it('无角色、空数组或空白角色名不渲染；roleId 缺失时用下标兜底 key', () => {
    expect(mobileRoleTags(rows[2])).toEqual([]);
    expect(mobileRoleTags(rows[3])).toEqual([]);
    expect(mobileRoleTags({ roles: [{ roleName: '  ' }, { roleName: ' 成员 ' }] })).toEqual([{ roleId: 1, roleName: '成员' }]);
    expect(mobileRoleTags(null)).toEqual([]);
    expect(mobileRoleTags(undefined)).toEqual([]);
  });
});

describe('受保护用户过滤与全选目标', () => {
  it('可勾选行排除受保护账号（owner / 账号 1），只取当前页', () => {
    expect(selectableMobileRows(rows, isProtected).map((row) => row.userId)).toEqual(['100', 101, 102]);
    expect(selectableMobileUserIds(rows, isProtected)).toEqual(['100', 101, 102]);
    expect(selectableMobileRows(null, isProtected)).toEqual([]);
    expect(selectableMobileUserIds(undefined, isProtected)).toEqual([]);
  });

  it('全选只覆盖当前页可勾选用户；没有可勾选用户时不算全选', () => {
    expect(isAllMobileSelectableSelected(rows, ['100', 101, 102], isProtected)).toBe(true);
    expect(isAllMobileSelectableSelected(rows, ['100', 101], isProtected)).toBe(false);
    expect(isAllMobileSelectableSelected(rows, [1, '100', 101, 102], isProtected)).toBe(true);
    expect(isAllMobileSelectableSelected([rows[0]], [1], isProtected)).toBe(false);
    expect(isAllMobileSelectableSelected([], [], isProtected)).toBe(false);
  });
});

describe('单个勾选切换与计数', () => {
  it('勾选 / 取消勾选；number 与 string 形式的同一 id 视为同一个人', () => {
    expect(toggleMobileUserSelection([], rows[1], isProtected, true)).toEqual(['100']);
    expect(toggleMobileUserSelection(['100'], rows[2], isProtected, true)).toEqual(['100', 101]);
    expect(toggleMobileUserSelection(['100', 101], rows[2], isProtected, false)).toEqual(['100']);
    expect(toggleMobileUserSelection([100], { userId: '100' }, isProtected)).toEqual([]);
    expect(toggleMobileUserSelection([], { userId: 100 }, isProtected)).toEqual([100]);
  });

  it('受保护账号不可勾：无论 checked 传什么都保持原选择', () => {
    expect(toggleMobileUserSelection([], rows[0], isProtected, true)).toEqual([]);
    expect(toggleMobileUserSelection(['100'], rows[0], isProtected, true)).toEqual(['100']);
  });

  it('已选 id 对应当前页仍存在且可勾的行，跨页 / 刷新残留旧 id 自动丢弃', () => {
    expect(selectedMobileRows(rows, [1, '100', 999], isProtected).map((row) => row.userId)).toEqual(['100']);
    expect(countMobileSelection(rows, [1, '100', 999], isProtected)).toBe(1);
    expect(countMobileSelection(rows, [], isProtected)).toBe(0);
    expect(isMobileUserSelected(['100'], rows[1])).toBe(true);
    expect(isMobileUserSelected([100], { userId: '100' })).toBe(true);
    expect(isMobileUserSelected(['100'], rows[2])).toBe(false);
  });

  it('批量删除入参只含当前页可勾选选中行，写入 ids / selectedRows 用', () => {
    const payload = buildMobileBatchDeletePayload(rows, [1, '100', 101, 999], isProtected);
    expect(payload.ids).toEqual(['100', 101]);
    expect(payload.rows.map((row) => row.userId)).toEqual(['100', 101]);
    expect(buildMobileBatchDeletePayload(rows, [], isProtected)).toEqual({ ids: [], rows: [] });
  });
});

/**
 * 用户管理页 Q6-1 样板纯函数（列宽预算 / 状态文案 / 行内更多操作）。
 * 纯函数不碰浏览器对象，node 环境可直接单测。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import {
  USER_DEFAULT_COLUMN_MIN_WIDTHS,
  defaultUserColumnVisibility,
  hasUserRowMoreActions,
  userDefaultColumnsWidth,
  userStatusMeta
} from './tablePolicy';

describe('用户状态文案（文字 + 小圆点）', () => {
  it('0 正常 / 1 停用，未知值回退占位', () => {
    expect(userStatusMeta('0')).toEqual({ label: '正常', tone: 'success' });
    expect(userStatusMeta(0)).toEqual({ label: '正常', tone: 'success' });
    expect(userStatusMeta('1')).toEqual({ label: '停用', tone: 'muted' });
    expect(userStatusMeta(undefined)).toEqual({ label: '—', tone: 'muted' });
    expect(userStatusMeta('9')).toEqual({ label: '—', tone: 'muted' });
  });
});

describe('默认列显隐（1440 列宽预算）', () => {
  it('1440：编号/级别/创建时间默认收起，部门与角色保留', () => {
    expect(defaultUserColumnVisibility(1440)).toEqual({
      userId: false,
      userName: true,
      nickName: true,
      deptName: true,
      roleNames: true,
      phonenumber: true,
      userLevel: false,
      status: true,
      createTime: false
    });
  });
  it('1440 以下：部门与角色也默认收起，只留核心列', () => {
    expect(defaultUserColumnVisibility(1280)).toMatchObject({ deptName: false, roleNames: false, status: true });
    expect(defaultUserColumnVisibility(390)).toMatchObject({ deptName: false, roleNames: false, status: true });
  });
  it('桌面默认可见列最小宽度合计不超过 920px（含部门树后表格可用宽）', () => {
    expect(userDefaultColumnsWidth()).toBe(Object.values(USER_DEFAULT_COLUMN_MIN_WIDTHS).reduce((sum, w) => sum + w, 0));
    expect(userDefaultColumnsWidth()).toBeLessThanOrEqual(920);
    expect(userDefaultColumnsWidth()).toBeGreaterThan(700);
  });
});

describe('行内「更多」下拉可见性', () => {
  it('受保护账号（owner / 账号 1）只有可转交时才显示更多', () => {
    expect(hasUserRowMoreActions({ protectedUser: true, canAuthRole: false, canTransfer: true, canResetPwd: false, canCleanup: false })).toBe(true);
    expect(hasUserRowMoreActions({ protectedUser: true, canAuthRole: false, canTransfer: false, canResetPwd: true, canCleanup: true })).toBe(false);
  });
  it('普通账号有分配角色、重置密码或离场清理权限时显示更多', () => {
    expect(hasUserRowMoreActions({ protectedUser: false, canAuthRole: false, canTransfer: false, canResetPwd: true, canCleanup: false })).toBe(true);
    expect(hasUserRowMoreActions({ protectedUser: false, canAuthRole: false, canTransfer: false, canResetPwd: false, canCleanup: true })).toBe(true);
    expect(hasUserRowMoreActions({ protectedUser: false, canAuthRole: false, canTransfer: false, canResetPwd: false, canCleanup: false })).toBe(false);
  });

  it('只有编辑权限（没有重置密码 / 离场清理）的账号也显示更多：下拉里有「分配角色」', () => {
    expect(hasUserRowMoreActions({ protectedUser: false, canAuthRole: true, canTransfer: false, canResetPwd: false, canCleanup: false })).toBe(true);
  });

  it('页面把四个下拉项的条件与模板逐条对齐（分配角色与转交都叠加编辑权限）', () => {
    const page = readFileSync(resolve(__dirname, '../index.vue'), 'utf8');
    const block = page.slice(page.indexOf('const hasUserRowMoreActions = (row: UserVO) => {'), page.indexOf('const loading = ref(true)'));
    expect(block).toContain("const canEdit = checkPermi(['system:user:edit']);");
    expect(block).toContain('canAuthRole: !protectedUser && canEdit,');
    expect(block).toContain('canTransfer: canTransferRow(row) && canEdit,');
  });
});

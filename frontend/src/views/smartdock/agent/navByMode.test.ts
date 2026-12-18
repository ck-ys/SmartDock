import { describe, expect, it } from 'vitest';
import { ENTERPRISE_USER_MANAGE_PATH, visibleManage, showAdminEntry, type NavContext } from './navByMode';

/** 工单 F2 §7：三种形态 × {owner, 超管, 普通成员} 的输出 */
const OWNER: NavContext = { isOwner: true, isSuperAdmin: false };
const SUPER: NavContext = { isOwner: false, isSuperAdmin: true };
const MEMBER: NavContext = { isOwner: false, isSuperAdmin: false };
const BASE = ['models', 'usage', 'settings'];
const ORG_ALL = ['users', 'tenants', 'packages', 'matrix', 'audit', 'models', 'usage', 'settings'];

describe('navByMode 按形态收放管理组', () => {
  it('Solo：管理组只留模型与钥匙 / 用量 / 系统设置', () => {
    expect(visibleManage('solo', OWNER)).toEqual(BASE);
    expect(visibleManage('solo', SUPER)).toEqual(BASE);
  });

  it('Shared：owner 多一个企业后台用户管理入口；平台超管仍只有基础管理组', () => {
    expect(visibleManage('shared', OWNER)).toEqual([...BASE, 'users']);
    expect(visibleManage('shared', SUPER)).toEqual(BASE);
  });

  it('Org：管理组全开且顺序固定', () => {
    expect(visibleManage('org', OWNER)).toEqual(ORG_ALL);
    expect(visibleManage('org', SUPER)).toEqual(ORG_ALL);
  });

  it('普通成员在任何形态下都没有管理组', () => {
    for (const mode of ['solo', 'shared', 'org'] as const) {
      expect(visibleManage(mode, MEMBER)).toEqual([]);
      expect(showAdminEntry(mode, MEMBER)).toBe(false);
    }
  });

  it('owner 或超管才有「管理」组', () => {
    for (const mode of ['solo', 'shared', 'org'] as const) {
      expect(showAdminEntry(mode, OWNER)).toBe(true);
      expect(showAdminEntry(mode, SUPER)).toBe(true);
    }
  });

  it('返回的是新数组，调用方改动不会污染内部常量', () => {
    const list = visibleManage('solo', OWNER);
    list.push('users');
    expect(visibleManage('solo', OWNER)).toEqual(BASE);
  });

  it('用户管理入口指向真实的企业后台路由，不再留成员页死路由', () => {
    expect(ENTERPRISE_USER_MANAGE_PATH).toBe('/system/user');
    expect(visibleManage('shared', OWNER)).not.toContain('members');
    expect(visibleManage('org', OWNER)).not.toContain('members');
  });
});

import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { resolveTenantAdminLinks, TENANT_ADMIN_LINKS } from './tenantAdminLinks';
import {
  isHomeAdminActor,
  MEMBER_START_CARDS,
  resolveMemberStartCards,
  resolveStartGuide,
  START_GUIDE_STEPS
} from './startGuide';

const HERE = path.dirname(fileURLToPath(import.meta.url));

describe('Q3-1 企业后台开始使用与租户入口', () => {
  it('开始使用 4 步固定指向真实页面，且顺序正确', () => {
    expect(START_GUIDE_STEPS.map((s) => s.to)).toEqual([
      '/tenant/business-modules',
      '/tenant/ai-config',
      '/system/user',
      '/agent/deployment'
    ]);
    expect(START_GUIDE_STEPS.map((s) => s.permission)).toEqual([
      'smartdock:module:edit',
      'smartdock:ai:list',
      'system:user:list',
      'agentws:workspace:use'
    ]);
  });

  it('owner 四步全可点；租户管理员没开模块权限时该步锁定，其余可用', () => {
    expect(resolveStartGuide(['*:*:*']).every((s) => s.allowed)).toBe(true);
    const tenantAdmin = resolveStartGuide([
      'smartdock:ai:list',
      'system:user:list',
      'agentws:workspace:use'
    ]);
    expect(tenantAdmin.map((s) => s.allowed)).toEqual([false, true, true, true]);
    expect(tenantAdmin.filter((s) => !s.allowed).every((s) => !!s.action && !!s.to)).toBe(true);
  });

  it('租户管理三个入口指向真实企业后台路径，权限串与菜单一致', () => {
    expect(TENANT_ADMIN_LINKS.map((l) => l.to)).toEqual([
      '/tenant/ai-config',
      '/system/user',
      '/tenant/business-modules'
    ]);
    expect(TENANT_ADMIN_LINKS.map((l) => l.permission)).toEqual([
      'smartdock:ai:list',
      'system:user:list',
      'smartdock:module:edit'
    ]);
    expect(resolveTenantAdminLinks(['*:*:*']).every((l) => l.allowed)).toBe(true);
    expect(resolveTenantAdminLinks(['system:user:list', 'smartdock:ai:list']).map((l) => l.allowed)).toEqual([
      true,
      true,
      false
    ]);
    expect(resolveTenantAdminLinks([]).every((l) => !l.allowed)).toBe(true);
  });

  it('首页渲染：管理员无权限步骤只显示「找管理员」；旧文案「联系 owner」已清零；设置页同样只叫「找管理员」', () => {
    const index = fs.readFileSync(path.resolve(HERE, '../../index.vue'), 'utf8');
    expect(index).toContain('v-if="step.allowed"');
    expect(index).toContain('找管理员');
    expect(index).not.toContain('联系 owner');
    expect(index).toContain('resolveStartGuide(userStore.permissions || [])');
    const settings = fs.readFileSync(path.resolve(HERE, 'settings.vue'), 'utf8');
    expect(settings).toContain('找管理员');
    expect(settings).not.toContain('联系 owner');
    const template = settings.slice(0, settings.indexOf('</main>'));
    expect(template).not.toContain('set-scope-seg');
    expect(template).not.toContain('set-navfoot');
    expect(template).toContain('v-for="g in navGroups"');
    expect(settings).toContain('buildSettingsNavGroups(');
    expect(settings).toContain('const next = resolveSettingsRouteSection(rawS)');
  });

  it('Q2 方案 1：成员首页三件事卡固定指向成员能进的真实页面', () => {
    expect(MEMBER_START_CARDS.map((c) => c.title)).toEqual(['问 AI 助手', '看我的待办', '查我的用量']);
    expect(MEMBER_START_CARDS.map((c) => c.to)).toEqual(['/agent', '/smartdock/todo', '/tenant/ai-usage']);
    expect(MEMBER_START_CARDS.map((c) => c.action)).toEqual(['打开工作台', '去看待办', '去看用量']);
    expect(MEMBER_START_CARDS.map((c) => c.permission)).toEqual([
      'agentws:workspace:use',
      'smartdock:submission:submit',
      'smartdock:usage:view'
    ]);
    expect(MEMBER_START_CARDS.every((c) => !!c.desc)).toBe(true);
  });

  it('Q6-1 D23：成员用量卡只介绍今日用量和本月估算成本，不再承诺积分', () => {
    expect(MEMBER_START_CARDS.find((c) => c.key === 'usage')?.desc).toBe('查今天的用量和本月估算成本，只看自己的。');
    expect(MEMBER_START_CARDS.map((c) => c.desc).join('')).not.toContain('积分');
  });

  it('Q2 方案 1：成员三件事按真实权限收放；有权限才显示入口', () => {
    expect(resolveMemberStartCards(['*:*:*']).map((c) => c.allowed)).toEqual([true, true, true]);
    expect(resolveMemberStartCards(['smartdock:submission:submit', 'smartdock:usage:view']).map((c) => c.allowed)).toEqual([
      false,
      true,
      true
    ]);
    expect(resolveMemberStartCards([]).map((c) => c.allowed)).toEqual([false, false, false]);
  });

  it('Q2 方案 1：管理员与成员判定——超管/管理角色/管理首页权限算管理员，普通成员不算', () => {
    expect(isHomeAdminActor({ permissions: ['*:*:*'], roles: ['superadmin'] })).toBe(true);
    expect(isHomeAdminActor({ permissions: [], roles: ['superadmin'] })).toBe(true);
    expect(isHomeAdminActor({ permissions: [], roles: ['admin'] })).toBe(true);
    expect(isHomeAdminActor({ permissions: ['smartdock:ai:list'], roles: ['member'] })).toBe(true);
    expect(isHomeAdminActor({ permissions: ['smartdock:module:edit'], roles: ['member'] })).toBe(true);
    expect(isHomeAdminActor({ permissions: ['system:user:list'], roles: ['member'] })).toBe(true);
    expect(
      isHomeAdminActor({
        permissions: ['agentws:workspace:use', 'smartdock:submission:submit', 'smartdock:usage:view', 'smartdock:assistant:use'],
        roles: ['member']
      })
    ).toBe(false);
    expect(isHomeAdminActor({ permissions: [], roles: [] })).toBe(false);
  });

  it('后台「系统设置」菜单落地页立刻转部署形态页，不复制第二套表单', () => {
    const gateway = fs.readFileSync(path.resolve(HERE, 'SettingsGateway.vue'), 'utf8');
    expect(gateway).toContain("path: '/agent/deployment'");
    expect(gateway).not.toContain('ProviderKeysCard');
    expect(gateway).not.toContain('el-form');
  });

  it('Q8B：首页「开始使用」保留 4 步与链接，只增加收起 / 展开入口', () => {
    const index = fs.readFileSync(path.resolve(HERE, '../../index.vue'), 'utf8');
    expect(index).toContain('v-for="(step, idx) in startSteps"');
    expect(index).toContain('startGuideCollapsed');
    expect(index).toContain("startGuideCollapsed ? '展开' : '收起'");
    expect(index).toContain('v-if="!startGuideCollapsed"');
  });
});

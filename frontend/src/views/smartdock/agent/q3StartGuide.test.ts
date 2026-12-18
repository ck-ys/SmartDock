import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { resolveTenantAdminLinks, TENANT_ADMIN_LINKS } from './tenantAdminLinks';
import { resolveStartGuide, START_GUIDE_STEPS } from './startGuide';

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

  it('首页渲染：无权限只显示「找管理员 / 联系 owner」并隐藏按钮；设置页左栏分个人 / 智能体两组', () => {
    const index = fs.readFileSync(path.resolve(HERE, '../../index.vue'), 'utf8');
    expect(index).toContain('v-if="step.allowed"');
    expect(index).toContain('找管理员 / 联系 owner');
    expect(index).toContain('resolveStartGuide(userStore.permissions || [])');
    const settings = fs.readFileSync(path.resolve(HERE, 'settings.vue'), 'utf8');
    const template = settings.slice(0, settings.indexOf('</main>'));
    expect(template).not.toContain('set-scope-seg');
    expect(template).not.toContain('set-navfoot');
    expect(template).toContain('v-for="g in navGroups"');
    expect(settings).toContain('buildSettingsNavGroups(');
    expect(settings).toContain('const next = resolveSettingsRouteSection(rawS)');
  });

  it('后台「系统设置」菜单落地页立刻转部署形态页，不复制第二套表单', () => {
    const gateway = fs.readFileSync(path.resolve(HERE, 'SettingsGateway.vue'), 'utf8');
    expect(gateway).toContain("path: '/agent/deployment'");
    expect(gateway).not.toContain('ProviderKeysCard');
    expect(gateway).not.toContain('el-form');
  });
});

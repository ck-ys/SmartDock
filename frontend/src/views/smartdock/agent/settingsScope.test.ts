import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  buildSettingsNav,
  isPlatformAdminActor,
  resolveRuntimeAccess,
  resolveSettingsSection,
  resolveTenantExtraRows,
  resolveTenantSensitiveRows,
  sectionScope
} from './settingsScope';
import { resolveTenantAdminLinks } from './tenantAdminLinks';

const MEMBER = {
  userId: 7,
  roles: ['member'],
  permissions: ['agentws:workspace:use', 'smartdock:assistant:caps']
};

const OWNER_SOLO = {
  userId: 2,
  roles: ['owner'],
  permissions: ['*:*:*'],
  isOwner: true
};

const OWNER_SHARED = {
  userId: 2,
  roles: ['owner'],
  permissions: ['agentws:workspace:use', 'smartdock:ai:list', 'smartdock:assistant:config'],
  isOwner: true
};

const ORG_PLATFORM_ADMIN = {
  userId: 9,
  roles: ['platform_admin'],
  permissions: ['agentws:workspace:use', 'smartdock:assistant:config'],
  isOwner: false
};

const SUPER = {
  userId: 1,
  roles: ['superadmin'],
  permissions: ['*:*:*']
};

const TENANT_ADMIN = {
  userId: 11,
  roles: ['admin'],
  permissions: ['agentws:workspace:use', 'system:user:list', 'smartdock:assistant:config', 'smartdock:ai:list']
};

describe('设置分节作用域（Q2/Q5）', () => {
  it('个人 / 团队·公司 / 租户分节归属；Solo 能力并入租户分组', () => {
    expect(sectionScope('general', 'shared')).toBe('personal');
    expect(sectionScope('appearance', 'shared')).toBe('personal');
    expect(sectionScope('skills', 'shared')).toBe('company');
    expect(sectionScope('tools', 'shared')).toBe('company');
    expect(sectionScope('mcp', 'shared')).toBe('company');
    expect(sectionScope('audit', 'shared')).toBe('company');
    expect(sectionScope('deployment', 'shared')).toBe('tenant');
    expect(sectionScope('runtime', 'shared')).toBe('tenant');
    expect(sectionScope('tenant', 'shared')).toBe('tenant');
    expect(sectionScope('skills', 'solo')).toBe('tenant');
    expect(sectionScope('model', 'solo')).toBe('tenant');
    expect(sectionScope('memory', 'solo')).toBe('personal');
  });

  it('resolveSettingsSection 认新分节、兼容 deploy、?scope=tenant 落租户、非法回 general', () => {
    expect(resolveSettingsSection('skills')).toBe('skills');
    expect(resolveSettingsSection('deployment')).toBe('deployment');
    expect(resolveSettingsSection('runtime')).toBe('runtime');
    expect(resolveSettingsSection('deploy')).toBe('deployment');
    expect(resolveSettingsSection(undefined, 'tenant')).toBe('tenant');
    expect(resolveSettingsSection('mcp', 'tenant')).toBe('mcp');
    expect(resolveSettingsSection('nope')).toBe('general');
  });

  it('平台管理员判定：超管 / owner / Org platform_admin 是；普通成员不是', () => {
    expect(isPlatformAdminActor({ ...SUPER, mode: 'org' })).toBe(true);
    expect(isPlatformAdminActor({ ...OWNER_SOLO, mode: 'solo' })).toBe(true);
    expect(isPlatformAdminActor({ ...OWNER_SHARED, mode: 'shared' })).toBe(true);
    expect(isPlatformAdminActor({ ...ORG_PLATFORM_ADMIN, mode: 'org' })).toBe(true);
    expect(isPlatformAdminActor({ ...ORG_PLATFORM_ADMIN, mode: 'solo' })).toBe(false);
    expect(isPlatformAdminActor({ ...MEMBER, mode: 'org' })).toBe(false);
  });
});

describe('左栏按作用域分区（Q5/Q6）', () => {
  it('非 Solo 分个人 / 团队·公司 / 租户三组；Solo 隐藏团队·公司并把能力并入租户组', () => {
    const shared = buildSettingsNav({ ...OWNER_SHARED, mode: 'shared', runtimeAccess: 'readonly' });
    expect(shared.map((g) => g.label)).toEqual(['个人', '团队·公司', '租户']);
    expect(shared.map((g) => g.scope)).toEqual(['personal', 'company', 'tenant']);
    expect(shared[0].items.map((i) => i.section)).toEqual(
      expect.arrayContaining(['general', 'appearance', 'memory', 'security'])
    );
    expect(shared[1].items.map((i) => i.section)).toEqual(
      expect.arrayContaining(['skills', 'tools', 'mcp', 'audit'])
    );
    // 平台级项带「平台级」徽标；部署形态在租户组
    const deploy = shared[2].items.find((i) => i.section === 'deployment');
    expect(deploy?.label).toBe('部署形态');
    expect(deploy?.platform).toBe(true);
    expect(deploy?.badge).toContain('平台级');

    const solo = buildSettingsNav({ ...OWNER_SOLO, mode: 'solo', runtimeAccess: 'readonly' });
    expect(solo.map((g) => g.scope)).toEqual(['personal', 'tenant']);
    expect(solo.some((g) => g.scope === 'company')).toBe(false);
    const tenantSections = solo.find((g) => g.scope === 'tenant')!.items.map((i) => i.section);
    expect(tenantSections).toEqual(expect.arrayContaining(['skills', 'tools', 'mcp', 'audit', 'model', 'deployment']));
  });

  it('普通成员租户组不出现敏感外链与三档开关，部署形态可见只读、环境页隐藏', () => {
    const nav = buildSettingsNav({ ...MEMBER, mode: 'org', runtimeAccess: 'hidden' });
    const tenant = nav.find((g) => g.scope === 'tenant')!;
    expect(tenant.items.some((i) => i.section === 'runtime')).toBe(false);
    expect(tenant.items.some((i) => i.to === '/tenant/ai-config')).toBe(false);
    expect(tenant.items.some((i) => i.to === '/system/user')).toBe(false);
    expect(tenant.items.some((i) => i.to === '/tenant/account-billing')).toBe(false);
    expect(tenant.items.some((i) => i.to === '/ai/assistant-admin?tab=caps')).toBe(false);
    // 部署形态仍然可见（只读提示在面板内），标平台级
    const deploy = tenant.items.find((i) => i.section === 'deployment');
    expect(deploy?.platform).toBe(true);
    // 个人用量与成本（本人）不隐藏；管理员视角另叫「用量与成本」并标注将在企业后台打开（WS-12）
    const usageSelf = nav[0].items.find((i) => i.key === 'usage-self');
    expect(usageSelf?.label).toBe('用量与成本（本人）');
    expect(usageSelf?.hint).toBeUndefined();
    // 审计不在左栏/搜索显示（无权限）
    expect(nav.flatMap((g) => g.items).some((i) => i.section === 'audit')).toBe(false);
  });

  it('Solo 侧栏只有唯一一个「模型与钥匙」入口，且每组内 label 唯一', () => {
    const solo = buildSettingsNav({ ...OWNER_SOLO, mode: 'solo', runtimeAccess: 'readonly' });
    const Items = solo.flatMap((g) => g.items);
    expect(Items.filter((i) => i.label === '模型与钥匙')).toHaveLength(1);
    expect(Items.find((i) => i.label === '模型与钥匙')?.section).toBe('model');
    for (const group of solo) {
      const labels = group.items.map((i) => i.label);
      expect(new Set(labels).size).toBe(labels.length);
    }
    const shared = buildSettingsNav({ ...OWNER_SHARED, mode: 'shared', runtimeAccess: 'readonly' });
    for (const group of shared) {
      const labels = group.items.map((i) => i.label);
      expect(new Set(labels).size).toBe(labels.length);
    }
  });

  it('超管/平台管理员租户组包含模型/成员/额度/计费/能力权限/用量/部署/环境，环境按权限可见', () => {
    const nav = buildSettingsNav({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    const tenant = nav.find((g) => g.scope === 'tenant')!;
    const tos = tenant.items.map((i) => i.to).filter(Boolean);
    expect(tos).toEqual(
      expect.arrayContaining([
        '/tenant/ai-config',
        '/system/user',
        '/ai/assistant-admin?tab=rules',
        '/ai/assistant-admin?tab=caps',
        '/tenant/account-billing',
        '/tenant/ai-usage'
      ])
    );
    expect(tenant.items.some((i) => i.section === 'runtime' && i.platform)).toBe(true);
  });
});

describe('普通成员敏感项占位（Q6）', () => {
  it('模型钥匙 / 成员 / 额度设计 / 计费四项成员隐藏数值只留「由管理员管理」', () => {
    const rows = resolveTenantSensitiveRows({ ...MEMBER, mode: 'org' });
    expect(rows.map((r) => r.key)).toEqual(['model', 'members', 'quota', 'billing']);
    expect(rows.every((r) => r.allowed === false)).toBe(true);
    expect(rows.every((r) => r.placeholder === '由管理员管理')).toBe(true);
  });

  it('有权限的租户管理员能看到具体入口；能力三档开关只给管理员', () => {
    const rows = resolveTenantSensitiveRows({ ...TENANT_ADMIN, mode: 'org' });
    expect(rows.filter((r) => r.allowed).map((r) => r.key)).toEqual(
      expect.arrayContaining(['model', 'members', 'quota'])
    );
    const extras = resolveTenantExtraRows({ ...TENANT_ADMIN, mode: 'org' });
    expect(extras.some((r) => r.key === 'caps' && r.allowed)).toBe(true);
    const memberExtras = resolveTenantExtraRows({ ...MEMBER, mode: 'org' });
    expect(memberExtras.some((r) => r.key === 'caps')).toBe(false);
  });
});

describe('租户管理入口去重与死代码清理（Q3）', () => {
  const HERE = path.dirname(fileURLToPath(import.meta.url));
  const source = fs.readFileSync(path.join(HERE, 'settingsScope.ts'), 'utf8');

  it('业务模块只在 tenantAdminLinks 保留，resolveTenantExtraRows 与左栏都不再返回 modules 重复行', () => {
    expect(resolveTenantAdminLinks(['*:*:*']).map((l) => l.key)).toContain('modules');
    const extras = resolveTenantExtraRows({ ...SUPER, mode: 'org' });
    expect(extras.map((r) => r.key)).not.toContain('modules');
    expect(extras.some((r) => r.to === '/tenant/business-modules')).toBe(false);
    const withModulePerm = resolveTenantExtraRows({
      userId: 31,
      roles: ['admin'],
      permissions: ['smartdock:module:edit', 'smartdock:assistant:config'],
      mode: 'org'
    });
    expect(withModulePerm.some((r) => String(r.key) === 'modules')).toBe(false);
    const nav = buildSettingsNav({
      userId: 31,
      roles: ['admin'],
      permissions: ['*:*:*'],
      mode: 'org',
      runtimeAccess: 'hidden'
    });
    const navItems = nav.flatMap((g) => g.items);
    expect(navItems.some((i) => i.key === 'tenant-modules')).toBe(false);
    expect(navItems.some((i) => i.to === '/tenant/business-modules')).toBe(false);
  });

  it('死代码清理：buildSettingsNav 只保留一份 companyItems 组装', () => {
    expect((source.match(/const companyItems/g) || []).length).toBe(1);
    expect(source).not.toMatch(/else \{\s*const companyItems/);
  });
});

describe('用量与成本租户入口权限（与 ai-usage/usage.ts 一致）', () => {
  const OLD_AI_PERMS = {
    userId: 21,
    roles: ['admin'],
    permissions: ['smartdock:ai-config:query', 'smartdock:ai:list'],
    mode: 'org' as const
  };
  const USAGE_TENANT = {
    userId: 22,
    roles: ['admin'],
    permissions: ['smartdock:usage:tenant'],
    mode: 'org' as const
  };
  const USAGE_PLATFORM = {
    userId: 23,
    roles: ['admin'],
    permissions: ['smartdock:usage:platform'],
    mode: 'org' as const
  };

  it('旧权限 smartdock:ai-config:query / smartdock:ai:list 不再作为用量汇总门槛', () => {
    expect(resolveTenantExtraRows({ ...OLD_AI_PERMS }).some((r) => r.key === 'usage')).toBe(false);
    const nav = buildSettingsNav({ ...OLD_AI_PERMS, runtimeAccess: 'hidden' });
    const nonPersonal = nav.filter((g) => g.scope !== 'personal').flatMap((g) => g.items);
    expect(nonPersonal.some((i) => i.to === '/tenant/ai-usage')).toBe(false);
    expect(nonPersonal.some((i) => i.key === 'tenant-usage' || i.key === 'usage-company')).toBe(false);
  });

  it('新权限 smartdock:usage:tenant / smartdock:usage:platform 与超管/平台管理员可看用量入口', () => {
    expect(resolveTenantExtraRows({ ...USAGE_TENANT }).some((r) => r.key === 'usage' && r.allowed)).toBe(true);
    expect(resolveTenantExtraRows({ ...USAGE_PLATFORM }).some((r) => r.key === 'usage' && r.allowed)).toBe(true);
    expect(resolveTenantExtraRows({ ...SUPER, mode: 'org' }).some((r) => r.key === 'usage')).toBe(true);
    expect(
      resolveTenantExtraRows({ userId: 1, roles: [], permissions: [], mode: 'org' }).some((r) => r.key === 'usage')
    ).toBe(true);
    expect(resolveTenantExtraRows({ ...ORG_PLATFORM_ADMIN, mode: 'org' }).some((r) => r.key === 'usage')).toBe(true);
    const nav = buildSettingsNav({ ...USAGE_TENANT, runtimeAccess: 'hidden' });
    const items = nav.flatMap((g) => g.items);
    expect(items.some((i) => i.key === 'tenant-usage' && i.to === '/tenant/ai-usage')).toBe(true);
    expect(items.some((i) => i.key === 'usage-company' && i.to === '/tenant/ai-usage')).toBe(true);
  });

  it('WS-12 管理员视角个人用量入口叫「用量与成本」并标「将在企业后台打开」', () => {
    for (const actor of [
      { ...SUPER },
      { userId: 22, roles: ['admin'], permissions: ['smartdock:usage:tenant'], mode: 'org' as const },
      { ...ORG_PLATFORM_ADMIN, mode: 'org' as const }
    ]) {
      const nav = buildSettingsNav({ ...actor, runtimeAccess: 'hidden' });
      const usage = nav.find((g) => g.scope === 'personal')!.items.find((i) => i.key === 'usage-self');
      expect(usage?.label).toBe('用量与成本');
      expect(usage?.hint).toBe('将在企业后台打开');
      expect(usage?.to).toBe('/tenant/ai-usage');
    }
  });
});

describe('Q17 环境与运行角色×部署形态权限', () => {
  it('平台超管 / Org 平台管理员可改；Solo / Shared owner 只读；租户管理员与成员不可见', () => {
    expect(resolveRuntimeAccess({ ...SUPER, mode: 'solo' })).toBe('edit');
    expect(resolveRuntimeAccess({ ...SUPER, mode: 'org' })).toBe('edit');
    expect(resolveRuntimeAccess({ ...ORG_PLATFORM_ADMIN, mode: 'org' })).toBe('edit');
    expect(resolveRuntimeAccess({ ...OWNER_SOLO, mode: 'solo' })).toBe('readonly');
    expect(resolveRuntimeAccess({ ...OWNER_SHARED, mode: 'shared' })).toBe('readonly');
    expect(resolveRuntimeAccess({ ...TENANT_ADMIN, mode: 'org' })).toBe('hidden');
    expect(resolveRuntimeAccess({ ...MEMBER, mode: 'org' })).toBe('hidden');
    expect(resolveRuntimeAccess({ ...MEMBER, mode: 'solo' })).toBe('hidden');
  });

  it('抽取超 2 天降级（degraded）时编辑权限降为只读；隐藏仍隐藏', () => {
    expect(resolveRuntimeAccess({ ...SUPER, mode: 'org', degraded: true })).toBe('readonly');
    expect(resolveRuntimeAccess({ ...ORG_PLATFORM_ADMIN, mode: 'org', degraded: true })).toBe('readonly');
    expect(resolveRuntimeAccess({ ...MEMBER, mode: 'org', degraded: true })).toBe('hidden');
  });
});

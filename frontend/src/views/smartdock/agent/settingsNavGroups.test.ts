import { describe, expect, it } from 'vitest';
import {
  AGENT_SETTINGS_SECTIONS,
  buildSettingsNavGroups,
  canManageAgentSection,
  isAgentSettingsSection,
  isMobileNavAtEnd,
  resolveSettingsRouteSection,
  settingsSectionQuery,
  type SettingsNavGroupView
} from './settingsNavGroups';
import { resolveTenantExtraRows, resolveTenantSensitiveRows } from './settingsScope';
import { TENANT_ADMIN_LINKS } from './tenantAdminLinks';

/**
 * 2026-12-17 设置页左栏 Q1-1 / Q7-1：个人 + 智能体两组；
 * 2026-12-19 子智能体 + 联网搜索批 Q2/Q5/Q10：智能体组扩为六项，顺序照 mock：
 * 子智能体 / 行为与工具 / 技能 / 工具 / MCP / 沙箱环境；成员只读可见、管理员可操作。
 * 2026-12-23 外接知识库批 Q1-1：MCP 后、沙箱环境前插入第 7 项「知识库」，写权限 = assistant:config。
 * 2026-12-26 拍板 Q4-1（有意变更，非回归）：恢复「工作区 → 模型设置」组与 ?s=model 深链，
 * 推翻旧断言 resolveSettingsRouteSection('model') === 'general'；普通成员可见只读项（readOnly=true）。
 * 2026-12-31 拍板 Q3-1（有意变更，非回归）：管理员首组补回「管理」6 个企业后台外链入口，
 * 管理员由三组变四组；普通成员无管理组仍三组；左栏仍不显示作用域徽标。
 */
const SUPER = {
  userId: 1,
  roles: ['superadmin'],
  permissions: ['*:*:*']
};

const ORG_PLATFORM_ADMIN = {
  userId: 9,
  roles: ['platform_admin'],
  permissions: ['agentws:workspace:use', 'smartdock:assistant:config']
};

const MEMBER = {
  userId: 7,
  roles: ['member'],
  permissions: ['agentws:workspace:use', 'smartdock:assistant:caps']
};

const SUBAGENT_EDITOR = {
  userId: 12,
  roles: ['admin'],
  permissions: ['agentws:workspace:use', 'smartdock:assistant:subagent:edit']
};

const OWNER_SOLO = {
  userId: 2,
  roles: ['owner'],
  permissions: ['*:*:*'],
  isOwner: true
};

function groupOf(groups: SettingsNavGroupView[], key: SettingsNavGroupView['key']): SettingsNavGroupView {
  const g = groups.find((x) => x.key === key);
  expect(g, `缺少分组 ${key}`).toBeDefined();
  return g!;
}

const ADMIN_EXPECTED = [
  { key: 'admin-modules', label: '业务模块', icon: 'grid', to: '/tenant/business-modules' },
  { key: 'admin-model', label: '模型与钥匙', icon: 'zap', to: '/tenant/ai-config' },
  { key: 'admin-members', label: '成员与角色', icon: 'lock', to: '/system/user' },
  { key: 'admin-quota', label: '额度设计', icon: 'flag', to: '/ai/assistant-admin?tab=rules' },
  { key: 'admin-caps', label: '能力权限（三档开关）', icon: 'sparkles', to: '/ai/assistant-admin?tab=caps' },
  { key: 'admin-billing', label: '计费与钱包', icon: 'credit-card', to: '/tenant/account-billing' }
] as const;

describe('设置页新左栏分组（Q1-1）', () => {
  it('管理员分「管理」「个人」「工作区」「智能体」四组（Q3-1 首组管理；Q4-1 恢复工作区组）；个人 6 项（2026-12-27 Q8 加数据与统计）与智能体 7 项顺序不变', () => {
    const groups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    expect(groups.map((g) => g.label)).toEqual(['管理', '个人', '工作区', '智能体']);
    expect(groups.map((g) => g.key)).toEqual(['admin', 'personal', 'workspace', 'agent']);
    // 2026-12-27 对齐 ZCode 工作包 B（Q3-6）：用量项去「（本人）」作用域后缀（作用域词不上界面）
    // 2026-12-27 对齐 ZCode 板 Q8：分享管理收进「数据与统计」，个人组在账号与安全之后插入一项
    const personal = groupOf(groups, 'personal');
    expect(personal.items.map((i) => i.label)).toEqual(['常规', '外观', '记忆', '账号与安全', '数据与统计', '用量与成本']);
    expect(personal.items.map((i) => i.key)).toEqual(['general', 'appearance', 'memory', 'security', 'data', 'usage-self']);
    expect(personal.items.find((i) => i.key === 'usage-self')?.to).toBe('/tenant/ai-usage');
    // WS-12：管理员视角叫「用量与成本」并标注将在企业后台打开
    expect(personal.items.find((i) => i.key === 'usage-self')?.hint).toBe('将在企业后台打开');
    const workspace = groupOf(groups, 'workspace');
    expect(workspace.items).toHaveLength(1);
    expect(workspace.items[0]).toMatchObject({
      key: 'model',
      label: '模型设置',
      icon: 'zap',
      scope: 'personal',
      section: 'model',
      readOnly: false
    });
    expect(workspace.items[0].badge).toBeUndefined();
  });

  it('智能体七个一级分节：子智能体 / 行为与工具 / 技能 / 工具 / MCP / 知识库 / 沙箱环境，左栏不显示作用域徽标（含 Q3-1 管理组）', () => {
    const groups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    const agent = groupOf(groups, 'agent');
    expect(agent.items.map((i) => i.label)).toEqual(['子智能体', '行为与工具', '技能', '工具', 'MCP', '知识库', '沙箱环境']);
    expect(agent.items.map((i) => i.section)).toEqual(['subagents', 'behavior', 'skills', 'tools', 'mcp', 'knowledge', 'runtime']);
    expect(agent.items.every((i) => i.badge === undefined)).toBe(true);
    expect(groups.every((g) => g.items.every((i) => i.badge === undefined))).toBe(true);
    expect(agent.items.map((i) => i.icon)).toEqual(['bot', 'settings', 'sparkles', 'wrench', 'globe', 'book', 'timer']);
    expect(AGENT_SETTINGS_SECTIONS).toEqual(['subagents', 'behavior', 'skills', 'tools', 'mcp', 'knowledge', 'runtime']);
  });

  it('七个分节都有 ?s= 直达地址；常规不带参数', () => {
    expect(settingsSectionQuery('general')).toEqual({});
    expect(settingsSectionQuery('subagents')).toEqual({ s: 'subagents' });
    expect(settingsSectionQuery('behavior')).toEqual({ s: 'behavior' });
    expect(settingsSectionQuery('runtime')).toEqual({ s: 'runtime' });
    expect(settingsSectionQuery('skills')).toEqual({ s: 'skills' });
    expect(settingsSectionQuery('tools')).toEqual({ s: 'tools' });
    expect(settingsSectionQuery('mcp')).toEqual({ s: 'mcp' });
    expect(settingsSectionQuery('knowledge')).toEqual({ s: 'knowledge' });
    // Q4-1 有意恢复：?s=model 深链直达模型设置
    expect(settingsSectionQuery('model')).toEqual({ s: 'model' });
  });

  it('地址里的 ?s= 认模型设置与七个智能体分节（Q4-1）；其余旧管理分节与未知值仍落回常规', () => {
    for (const s of AGENT_SETTINGS_SECTIONS) {
      expect(isAgentSettingsSection(s)).toBe(true);
      expect(resolveSettingsRouteSection(s)).toBe(s);
    }
    expect(resolveSettingsRouteSection('general')).toBe('general');
    expect(resolveSettingsRouteSection('appearance')).toBe('appearance');
    expect(resolveSettingsRouteSection('memory')).toBe('memory');
    expect(resolveSettingsRouteSection('security')).toBe('security');
    // Q4-1 有意变更：旧断言 'model' -> 'general' 作废，现直达 model
    expect(resolveSettingsRouteSection('model')).toBe('model');
    expect(resolveSettingsRouteSection('deployment')).toBe('general');
    // Q3-1 不改路由行为：管理组入口全是外链，?s=tenant 仍落回常规
    expect(resolveSettingsRouteSection('tenant')).toBe('general');
    expect(resolveSettingsRouteSection('audit')).toBe('general');
    expect(resolveSettingsRouteSection('nope')).toBe('general');
    expect(resolveSettingsRouteSection(undefined)).toBe('general');
  });
});

describe('按角色分层（Q7-1）：成员只读可见，管理员可操作', () => {
  it('普通成员能看到工作区「模型设置」（只读）与七个智能体分节（全部只读），且无管理组', () => {
    const groups = buildSettingsNavGroups({ ...MEMBER, mode: 'org', runtimeAccess: 'hidden' });
    expect(groups.map((g) => g.label)).toEqual(['个人', '工作区', '智能体']);
    expect(groups.map((g) => g.key)).toEqual(['personal', 'workspace', 'agent']);
    const modelItem = groupOf(groups, 'workspace').items.find((i) => i.key === 'model');
    expect(modelItem).toBeDefined();
    expect(modelItem?.label).toBe('模型设置');
    expect(modelItem?.readOnly).toBe(true);
    expect(modelItem?.badge).toBeUndefined();
    const agent = groupOf(groups, 'agent');
    expect(agent.items.map((i) => i.label)).toEqual(['子智能体', '行为与工具', '技能', '工具', 'MCP', '知识库', '沙箱环境']);
    expect(agent.items.every((i) => i.readOnly === true)).toBe(true);
    // WS-12：成员视角同样去作用域后缀（Q3-6），不带管理员的外链标注
    const usage = groupOf(groups, 'personal').items.find((i) => i.key === 'usage-self');
    expect(usage?.label).toBe('用量与成本');
    expect(usage?.hint).toBeUndefined();
  });

  it('平台超管七项都可操作；Org 平台管理员可操作六项，MCP 按现有超管口径只读', () => {
    const superGroups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    expect(groupOf(superGroups, 'workspace').items.every((i) => i.readOnly === false)).toBe(true);
    expect(groupOf(superGroups, 'agent').items.every((i) => i.readOnly === false)).toBe(true);

    const orgGroups = buildSettingsNavGroups({ ...ORG_PLATFORM_ADMIN, mode: 'org', runtimeAccess: 'edit' });
    const orgReadOnly = Object.fromEntries(groupOf(orgGroups, 'agent').items.map((i) => [i.section, i.readOnly]));
    expect(orgReadOnly.runtime).toBe(false);
    expect(orgReadOnly.subagents).toBe(false);
    expect(orgReadOnly.behavior).toBe(false);
    expect(orgReadOnly.skills).toBe(false);
    expect(orgReadOnly.tools).toBe(false);
    expect(orgReadOnly.knowledge).toBe(false);
    expect(orgReadOnly.mcp).toBe(true);
  });

  it('子智能体编辑权限（subagent:edit）可管子智能体与行为与工具；不误放技能/工具/MCP/知识库', () => {
    expect(canManageAgentSection('subagents', { ...SUBAGENT_EDITOR, mode: 'org', runtimeAccess: 'hidden' })).toBe(true);
    expect(canManageAgentSection('behavior', { ...SUBAGENT_EDITOR, mode: 'org', runtimeAccess: 'hidden' })).toBe(true);
    expect(canManageAgentSection('skills', { ...SUBAGENT_EDITOR, mode: 'org', runtimeAccess: 'hidden' })).toBe(false);
    expect(canManageAgentSection('tools', { ...SUBAGENT_EDITOR, mode: 'org', runtimeAccess: 'hidden' })).toBe(false);
    expect(canManageAgentSection('mcp', { ...SUBAGENT_EDITOR, mode: 'org', runtimeAccess: 'hidden' })).toBe(false);
    expect(canManageAgentSection('knowledge', { ...SUBAGENT_EDITOR, mode: 'org', runtimeAccess: 'hidden' })).toBe(false);
    expect(canManageAgentSection('subagents', { ...MEMBER, mode: 'org', runtimeAccess: 'hidden' })).toBe(false);
    expect(canManageAgentSection('behavior', { ...MEMBER, mode: 'org', runtimeAccess: 'hidden' })).toBe(false);
    expect(canManageAgentSection('knowledge', { ...MEMBER, mode: 'org', runtimeAccess: 'hidden' })).toBe(false);
  });

  it('只有 assistant:config 的自定义角色不能写子智能体定义（与后端写端点同口径），可写行为开关与知识库连接', () => {
    const configOnly = {
      userId: 18,
      roles: ['custom'],
      permissions: ['agentws:workspace:use', 'smartdock:assistant:config']
    };
    expect(canManageAgentSection('subagents', { ...configOnly, mode: 'org', runtimeAccess: 'hidden' })).toBe(false);
    expect(canManageAgentSection('behavior', { ...configOnly, mode: 'org', runtimeAccess: 'hidden' })).toBe(true);
    expect(canManageAgentSection('knowledge', { ...configOnly, mode: 'org', runtimeAccess: 'hidden' })).toBe(true);
  });

  it('Solo/Shared owner 只有 runtime 只读口径；只读权限时运行环境不可操作', () => {
    const groups = buildSettingsNavGroups({ ...OWNER_SOLO, mode: 'solo', runtimeAccess: 'readonly' });
    const agent = groupOf(groups, 'agent');
    expect(agent.items.find((i) => i.section === 'runtime')?.readOnly).toBe(true);
    expect(canManageAgentSection('runtime', { ...OWNER_SOLO, mode: 'solo', runtimeAccess: 'readonly' })).toBe(false);
    expect(canManageAgentSection('runtime', { ...SUPER, mode: 'org', runtimeAccess: 'edit' })).toBe(true);
  });
});

describe('Q4-1 模型设置导航可见性与只读标记', () => {
  it('管理员 / 有 ai 权限者模型项 readOnly=false；普通成员 readOnly=true 且各组均不显示作用域徽标', () => {
    for (const actor of [SUPER, { userId: 3, roles: ['custom'], permissions: ['agentws:workspace:use', 'smartdock:ai:list'] }]) {
      const groups = buildSettingsNavGroups({ ...actor, mode: 'org', runtimeAccess: 'edit' });
      expect(groupOf(groups, 'workspace').items[0].readOnly).toBe(false);
      expect(groups.every((g) => g.items.every((i) => i.badge === undefined))).toBe(true);
    }
    const memberGroups = buildSettingsNavGroups({ ...MEMBER, mode: 'org', runtimeAccess: 'hidden' });
    expect(groupOf(memberGroups, 'workspace').items[0].readOnly).toBe(true);
    expect(memberGroups.every((g) => g.items.every((i) => i.badge === undefined))).toBe(true);
  });
});

describe('Q3-1 设置左栏管理组（2026-12-31）', () => {
  it('管理员 4 组、首组「管理」6 项按板面顺序与图标；6 项都是 to 外链、无 badge 无 hint', () => {
    const groups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    expect(groups.map((g) => g.key)).toEqual(['admin', 'personal', 'workspace', 'agent']);
    const admin = groupOf(groups, 'admin');
    expect(admin.label).toBe('管理');
    expect(admin.items.map((i) => i.key)).toEqual(ADMIN_EXPECTED.map((i) => i.key));
    expect(admin.items.map((i) => i.label)).toEqual(ADMIN_EXPECTED.map((i) => i.label));
    expect(admin.items.map((i) => i.icon)).toEqual(ADMIN_EXPECTED.map((i) => i.icon));
    expect(admin.items.map((i) => i.to)).toEqual(ADMIN_EXPECTED.map((i) => i.to));
    expect(admin.items.every((i) => i.scope === 'tenant')).toBe(true);
    expect(admin.items.every((i) => i.section === undefined)).toBe(true);
    expect(admin.items.every((i) => i.badge === undefined)).toBe(true);
    expect(admin.items.every((i) => i.hint === undefined)).toBe(true);
  });

  it('跳转目标与权限串和 tenantAdminLinks.ts / settingsScope.ts 一致（不新建路径、不重复放用量）', () => {
    const admin = groupOf(buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' }), 'admin');
    const modules = TENANT_ADMIN_LINKS.find((l) => l.key === 'modules');
    expect(modules?.permission).toBe('smartdock:module:edit');
    const sensitive = resolveTenantSensitiveRows({ ...SUPER, mode: 'org' });
    const extra = resolveTenantExtraRows({ ...SUPER, mode: 'org' });
    const byKey = Object.fromEntries(admin.items.map((i) => [i.key, i]));
    expect(byKey['admin-modules'].to).toBe(modules?.to);
    expect(byKey['admin-model'].to).toBe(sensitive.find((r) => r.key === 'model')?.to);
    expect(byKey['admin-members'].to).toBe(sensitive.find((r) => r.key === 'members')?.to);
    expect(byKey['admin-quota'].to).toBe(sensitive.find((r) => r.key === 'quota')?.to);
    expect(byKey['admin-caps'].to).toBe(extra.find((r) => r.key === 'caps')?.to);
    expect(byKey['admin-billing'].to).toBe(sensitive.find((r) => r.key === 'billing')?.to);
    // 管理组不重复放「用量与成本（按人汇总）」（个人组已有同目标入口）
    expect(admin.items.some((i) => i.key.includes('usage'))).toBe(false);
  });

  it('普通成员（MEMBER）无管理组，仍保持个人 / 工作区 / 智能体三组；空权限同样无管理组', () => {
    const groups = buildSettingsNavGroups({ ...MEMBER, mode: 'org', runtimeAccess: 'hidden' });
    expect(groups.map((g) => g.key)).toEqual(['personal', 'workspace', 'agent']);
    expect(groups.some((g) => g.key === 'admin')).toBe(false);
    const none = buildSettingsNavGroups({ userId: 8, roles: ['member'], permissions: [], mode: 'org', runtimeAccess: 'hidden' });
    expect(none.map((g) => g.key)).toEqual(['personal', 'workspace', 'agent']);
  });

  it('按权限逐项过滤：缺哪个权限就少哪一项；assistant:config 同时放行额度设计与能力权限，仅 quota:edit 不单独放行额度设计（目标页菜单需 assistant:config）', () => {
    const keysFor = (permissions: string[]) =>
      buildSettingsNavGroups({ userId: 21, roles: ['custom'], permissions, mode: 'org', runtimeAccess: 'hidden' })
        .flatMap((g) => g.items)
        .map((i) => i.key)
        .filter((k) => k.startsWith('admin-'));

    const full = ['smartdock:module:edit', 'smartdock:ai:list', 'system:user:list', 'smartdock:assistant:config', 'smartdock:wallet:list'];
    expect(keysFor(full)).toEqual(ADMIN_EXPECTED.map((i) => i.key));
    // 缺业务模块
    expect(keysFor(full.filter((p) => p !== 'smartdock:module:edit'))).toEqual([
      'admin-model',
      'admin-members',
      'admin-quota',
      'admin-caps',
      'admin-billing'
    ]);
    // 缺模型与钥匙
    expect(keysFor(full.filter((p) => p !== 'smartdock:ai:list'))).toEqual([
      'admin-modules',
      'admin-members',
      'admin-quota',
      'admin-caps',
      'admin-billing'
    ]);
    // 缺成员与角色
    expect(keysFor(full.filter((p) => p !== 'system:user:list'))).toEqual([
      'admin-modules',
      'admin-model',
      'admin-quota',
      'admin-caps',
      'admin-billing'
    ]);
    // 缺计费与钱包
    expect(keysFor(full.filter((p) => p !== 'smartdock:wallet:list'))).toEqual([
      'admin-modules',
      'admin-model',
      'admin-members',
      'admin-quota',
      'admin-caps'
    ]);
    // 缺 assistant:config 时能力权限与额度设计都消失（settingsScope 同口径）
    expect(keysFor(full.filter((p) => p !== 'smartdock:assistant:config'))).toEqual([
      'admin-modules',
      'admin-model',
      'admin-members',
      'admin-billing'
    ]);
    // 只给 quota:edit：目标页 /ai/assistant-admin 菜单需 assistant:config，不单独放行额度设计（不连带能力权限）
    expect(keysFor(['smartdock:assistant:quota:edit'])).toEqual([]);
    // 只给 assistant:config：额度设计 + 能力权限（settingsScope 同口径）
    expect(keysFor(['smartdock:assistant:config'])).toEqual(['admin-quota', 'admin-caps']);
    // 逐项单权限：除 assistant:config 连带额度设计外均只出现自身
    expect(keysFor(['smartdock:module:edit'])).toEqual(['admin-modules']);
    expect(keysFor(['smartdock:ai:list'])).toEqual(['admin-model']);
    expect(keysFor(['system:user:list'])).toEqual(['admin-members']);
    expect(keysFor(['smartdock:wallet:list'])).toEqual(['admin-billing']);
    // 平台管理员角色仍按权限串放行业务模块（tenantAdminLinks 同口径：只有通配或显式权限）
    const orgAdmin = groupOf(buildSettingsNavGroups({ ...ORG_PLATFORM_ADMIN, mode: 'org', runtimeAccess: 'edit' }), 'admin');
    expect(orgAdmin.items.map((i) => i.key)).toEqual(['admin-model', 'admin-members', 'admin-quota', 'admin-caps', 'admin-billing']);
  });

  it('2027-01-01 审查回修：计费模块关闭时隐藏「计费与钱包」入口，开启或模块状态未加载时保留', () => {
    const closed = groupOf(
      buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit', moduleEnabled: { billing: false } }),
      'admin'
    );
    expect(closed.items.map((i) => i.key)).toEqual([
      'admin-modules',
      'admin-model',
      'admin-members',
      'admin-quota',
      'admin-caps'
    ]);
    const open = groupOf(
      buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit', moduleEnabled: { billing: true } }),
      'admin'
    );
    expect(open.items.map((i) => i.key)).toEqual(ADMIN_EXPECTED.map((i) => i.key));
  });
});

describe('Q6-1 手机档顶部分节条（2026-12-28）', () => {
  it('抽屉可见入口：管理员 20 个（管理 6 + 个人 6 + 工作区 1 + 智能体 7 = 13 个分节 + 7 个外链），普通成员 14 个（13 个分节 + 1 个外链）', () => {
    const superGroups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    expect(superGroups.map((g) => g.items.length)).toEqual([6, 6, 1, 7]);
    const superVisible = superGroups.flatMap((g) => g.items).filter((it) => it.ready !== false);
    expect(superVisible).toHaveLength(20);
    expect(superVisible.filter((it) => it.to)).toHaveLength(7);
    expect(superVisible.filter((it) => it.to).map((it) => it.key)).toEqual([
      'admin-modules',
      'admin-model',
      'admin-members',
      'admin-quota',
      'admin-caps',
      'admin-billing',
      'usage-self'
    ]);
    expect(superVisible.filter((it) => it.section)).toHaveLength(13);

    const memberGroups = buildSettingsNavGroups({ ...MEMBER, mode: 'org', runtimeAccess: 'hidden' });
    expect(memberGroups.map((g) => g.items.length)).toEqual([6, 1, 7]);
    const memberVisible = memberGroups.flatMap((g) => g.items).filter((it) => it.ready !== false);
    expect(memberVisible).toHaveLength(14);
    expect(memberVisible.filter((it) => it.to)).toHaveLength(1);
    expect(memberVisible.find((it) => it.to)?.key).toBe('usage-self');
    expect(memberVisible.filter((it) => it.section)).toHaveLength(13);
  });

  it('分节条滚到最右 / 无溢出时判定为末尾（1px 容差），用于切换右端渐隐', () => {
    expect(isMobileNavAtEnd(0, 350, 800)).toBe(false);
    expect(isMobileNavAtEnd(448, 350, 800)).toBe(false);
    expect(isMobileNavAtEnd(449, 350, 800)).toBe(true);
    expect(isMobileNavAtEnd(450, 350, 800)).toBe(true);
    expect(isMobileNavAtEnd(0, 390, 390)).toBe(true);
    expect(isMobileNavAtEnd(0, 390, 391)).toBe(true);
    expect(isMobileNavAtEnd(0, 390, 392)).toBe(false);
  });
});

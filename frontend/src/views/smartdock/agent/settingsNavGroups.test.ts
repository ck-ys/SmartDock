import { describe, expect, it } from 'vitest';
import {
  AGENT_SETTINGS_SECTIONS,
  buildSettingsNavGroups,
  canManageAgentSection,
  isAgentSettingsSection,
  resolveSettingsRouteSection,
  settingsSectionQuery
} from './settingsNavGroups';

/**
 * 2026-12-17 设置页左栏 Q1-1 / Q7-1：个人 + 智能体两组；
 * 沙箱环境 / 技能 / 工具 / MCP 四个一级分节可 ?s= 直达，成员只读可见、管理员可操作。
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

const OWNER_SOLO = {
  userId: 2,
  roles: ['owner'],
  permissions: ['*:*:*'],
  isOwner: true
};

describe('设置页新左栏分组（Q1-1）', () => {
  it('分「个人」「智能体」两组；个人 5 项保持不变', () => {
    const groups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    expect(groups.map((g) => g.label)).toEqual(['个人', '智能体']);
    expect(groups[0].items.map((i) => i.label)).toEqual(['常规', '外观', '记忆', '账号与安全', '用量与成本（本人）']);
    expect(groups[0].items.map((i) => i.key)).toEqual(['general', 'appearance', 'memory', 'security', 'usage-self']);
    expect(groups[0].items.find((i) => i.key === 'usage-self')?.to).toBe('/tenant/ai-usage');
  });

  it('智能体四个一级分节：沙箱环境 / 技能 / 工具 / MCP，左栏不显示作用域徽标', () => {
    const groups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    const agent = groups[1];
    expect(agent.items.map((i) => i.label)).toEqual(['沙箱环境', '技能', '工具', 'MCP']);
    expect(agent.items.map((i) => i.section)).toEqual(['runtime', 'skills', 'tools', 'mcp']);
    expect(agent.items.every((i) => i.badge === undefined)).toBe(true);
    expect(groups[0].items.every((i) => i.badge === undefined)).toBe(true);
    expect(AGENT_SETTINGS_SECTIONS).toEqual(['runtime', 'skills', 'tools', 'mcp']);
  });

  it('四个分节都有 ?s=runtime|skills|tools|mcp 直达地址；常规不带参数', () => {
    expect(settingsSectionQuery('general')).toEqual({});
    expect(settingsSectionQuery('runtime')).toEqual({ s: 'runtime' });
    expect(settingsSectionQuery('skills')).toEqual({ s: 'skills' });
    expect(settingsSectionQuery('tools')).toEqual({ s: 'tools' });
    expect(settingsSectionQuery('mcp')).toEqual({ s: 'mcp' });
  });

  it('地址里的 ?s= 认四个智能体分节；旧管理分节与未知值仍落回常规', () => {
    for (const s of AGENT_SETTINGS_SECTIONS) {
      expect(isAgentSettingsSection(s)).toBe(true);
      expect(resolveSettingsRouteSection(s)).toBe(s);
    }
    expect(resolveSettingsRouteSection('general')).toBe('general');
    expect(resolveSettingsRouteSection('appearance')).toBe('appearance');
    expect(resolveSettingsRouteSection('memory')).toBe('memory');
    expect(resolveSettingsRouteSection('security')).toBe('security');
    expect(resolveSettingsRouteSection('deployment')).toBe('general');
    expect(resolveSettingsRouteSection('model')).toBe('general');
    expect(resolveSettingsRouteSection('tenant')).toBe('general');
    expect(resolveSettingsRouteSection('audit')).toBe('general');
    expect(resolveSettingsRouteSection('nope')).toBe('general');
    expect(resolveSettingsRouteSection(undefined)).toBe('general');
  });
});

describe('按角色分层（Q7-1）：成员只读可见，管理员可操作', () => {
  it('普通成员仍能看到四个分节，但全部标记只读', () => {
    const groups = buildSettingsNavGroups({ ...MEMBER, mode: 'org', runtimeAccess: 'hidden' });
    const agent = groups[1];
    expect(agent.items.map((i) => i.label)).toEqual(['沙箱环境', '技能', '工具', 'MCP']);
    expect(agent.items.every((i) => i.readOnly === true)).toBe(true);
  });

  it('平台超管四项都可操作；Org 平台管理员可操作沙箱/技能/工具，MCP 按现有超管口径只读', () => {
    const superGroups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    expect(superGroups[1].items.every((i) => i.readOnly === false)).toBe(true);

    const orgGroups = buildSettingsNavGroups({ ...ORG_PLATFORM_ADMIN, mode: 'org', runtimeAccess: 'edit' });
    const orgReadOnly = Object.fromEntries(orgGroups[1].items.map((i) => [i.section, i.readOnly]));
    expect(orgReadOnly.runtime).toBe(false);
    expect(orgReadOnly.skills).toBe(false);
    expect(orgReadOnly.tools).toBe(false);
    expect(orgReadOnly.mcp).toBe(true);
  });

  it('Solo/Shared owner 只有 runtime 只读口径；只读权限时运行环境不可操作', () => {
    const groups = buildSettingsNavGroups({ ...OWNER_SOLO, mode: 'solo', runtimeAccess: 'readonly' });
    const agent = groups[1];
    expect(agent.items.find((i) => i.section === 'runtime')?.readOnly).toBe(true);
    expect(canManageAgentSection('runtime', { ...OWNER_SOLO, mode: 'solo', runtimeAccess: 'readonly' })).toBe(false);
    expect(canManageAgentSection('runtime', { ...SUPER, mode: 'org', runtimeAccess: 'edit' })).toBe(true);
  });
});

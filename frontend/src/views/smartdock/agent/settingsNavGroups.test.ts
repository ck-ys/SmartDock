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
 * 2026-12-19 子智能体 + 联网搜索批 Q2/Q5/Q10：智能体组扩为六项，顺序照 mock：
 * 子智能体 / 行为与工具 / 技能 / 工具 / MCP / 沙箱环境；成员只读可见、管理员可操作。
 * 2026-12-23 外接知识库批 Q1-1：MCP 后、沙箱环境前插入第 7 项「知识库」，写权限 = assistant:config。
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

describe('设置页新左栏分组（Q1-1）', () => {
  it('分「个人」「智能体」两组；个人 5 项保持不变', () => {
    const groups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    expect(groups.map((g) => g.label)).toEqual(['个人', '智能体']);
    expect(groups[0].items.map((i) => i.label)).toEqual(['常规', '外观', '记忆', '账号与安全', '用量与成本（本人）']);
    expect(groups[0].items.map((i) => i.key)).toEqual(['general', 'appearance', 'memory', 'security', 'usage-self']);
    expect(groups[0].items.find((i) => i.key === 'usage-self')?.to).toBe('/tenant/ai-usage');
  });

  it('智能体七个一级分节：子智能体 / 行为与工具 / 技能 / 工具 / MCP / 知识库 / 沙箱环境，左栏不显示作用域徽标', () => {
    const groups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    const agent = groups[1];
    expect(agent.items.map((i) => i.label)).toEqual(['子智能体', '行为与工具', '技能', '工具', 'MCP', '知识库', '沙箱环境']);
    expect(agent.items.map((i) => i.section)).toEqual(['subagents', 'behavior', 'skills', 'tools', 'mcp', 'knowledge', 'runtime']);
    expect(agent.items.every((i) => i.badge === undefined)).toBe(true);
    expect(groups[0].items.every((i) => i.badge === undefined)).toBe(true);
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
  });

  it('地址里的 ?s= 认七个智能体分节；旧管理分节与未知值仍落回常规', () => {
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
  it('普通成员仍能看到七个分节，但全部标记只读', () => {
    const groups = buildSettingsNavGroups({ ...MEMBER, mode: 'org', runtimeAccess: 'hidden' });
    const agent = groups[1];
    expect(agent.items.map((i) => i.label)).toEqual(['子智能体', '行为与工具', '技能', '工具', 'MCP', '知识库', '沙箱环境']);
    expect(agent.items.every((i) => i.readOnly === true)).toBe(true);
  });

  it('平台超管七项都可操作；Org 平台管理员可操作六项，MCP 按现有超管口径只读', () => {
    const superGroups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    expect(superGroups[1].items.every((i) => i.readOnly === false)).toBe(true);

    const orgGroups = buildSettingsNavGroups({ ...ORG_PLATFORM_ADMIN, mode: 'org', runtimeAccess: 'edit' });
    const orgReadOnly = Object.fromEntries(orgGroups[1].items.map((i) => [i.section, i.readOnly]));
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
    const agent = groups[1];
    expect(agent.items.find((i) => i.section === 'runtime')?.readOnly).toBe(true);
    expect(canManageAgentSection('runtime', { ...OWNER_SOLO, mode: 'solo', runtimeAccess: 'readonly' })).toBe(false);
    expect(canManageAgentSection('runtime', { ...SUPER, mode: 'org', runtimeAccess: 'edit' })).toBe(true);
  });
});

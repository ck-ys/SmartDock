import { describe, expect, it } from 'vitest';
import {
  AGENT_SETTINGS_SECTIONS,
  buildSettingsNavGroups,
  canManageAgentSection,
  isAgentSettingsSection,
  isMobileNavAtEnd,
  resolveSettingsRouteSection,
  settingsSectionQuery
} from './settingsNavGroups';

/**
 * 2026-12-17 设置页左栏 Q1-1 / Q7-1：个人 + 智能体两组；
 * 2026-12-19 子智能体 + 联网搜索批 Q2/Q5/Q10：智能体组扩为六项，顺序照 mock：
 * 子智能体 / 行为与工具 / 技能 / 工具 / MCP / 沙箱环境；成员只读可见、管理员可操作。
 * 2026-12-23 外接知识库批 Q1-1：MCP 后、沙箱环境前插入第 7 项「知识库」，写权限 = assistant:config。
 * 2026-12-26 拍板 Q4-1（有意变更，非回归）：恢复「工作区 → 模型设置」组与 ?s=model 深链，
 * 推翻旧断言 resolveSettingsRouteSection('model') === 'general'；普通成员可见只读项（readOnly=true）。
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
  it('分「个人」「工作区」「智能体」三组（Q4-1 恢复工作区组）；个人 6 项（2026-12-27 Q8 加数据与统计）与智能体 7 项顺序不变', () => {
    const groups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    expect(groups.map((g) => g.label)).toEqual(['个人', '工作区', '智能体']);
    expect(groups.map((g) => g.key)).toEqual(['personal', 'workspace', 'agent']);
    // 2026-12-27 对齐 ZCode 工作包 B（Q3-6）：用量项去「（本人）」作用域后缀（作用域词不上界面）
    // 2026-12-27 对齐 ZCode 板 Q8：分享管理收进「数据与统计」，个人组在账号与安全之后插入一项
    expect(groups[0].items.map((i) => i.label)).toEqual(['常规', '外观', '记忆', '账号与安全', '数据与统计', '用量与成本']);
    expect(groups[0].items.map((i) => i.key)).toEqual(['general', 'appearance', 'memory', 'security', 'data', 'usage-self']);
    expect(groups[0].items.find((i) => i.key === 'usage-self')?.to).toBe('/tenant/ai-usage');
    // WS-12：管理员视角叫「用量与成本」并标注将在企业后台打开
    expect(groups[0].items.find((i) => i.key === 'usage-self')?.hint).toBe('将在企业后台打开');
    const workspace = groups[1];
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

  it('智能体七个一级分节：子智能体 / 行为与工具 / 技能 / 工具 / MCP / 知识库 / 沙箱环境，左栏不显示作用域徽标', () => {
    const groups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    const agent = groups[2];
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
    expect(resolveSettingsRouteSection('tenant')).toBe('general');
    expect(resolveSettingsRouteSection('audit')).toBe('general');
    expect(resolveSettingsRouteSection('nope')).toBe('general');
    expect(resolveSettingsRouteSection(undefined)).toBe('general');
  });
});

describe('按角色分层（Q7-1）：成员只读可见，管理员可操作', () => {
  it('普通成员能看到工作区「模型设置」（只读）与七个智能体分节（全部只读）', () => {
    const groups = buildSettingsNavGroups({ ...MEMBER, mode: 'org', runtimeAccess: 'hidden' });
    expect(groups.map((g) => g.label)).toEqual(['个人', '工作区', '智能体']);
    const modelItem = groups[1].items.find((i) => i.key === 'model');
    expect(modelItem).toBeDefined();
    expect(modelItem?.label).toBe('模型设置');
    expect(modelItem?.readOnly).toBe(true);
    expect(modelItem?.badge).toBeUndefined();
    const agent = groups[2];
    expect(agent.items.map((i) => i.label)).toEqual(['子智能体', '行为与工具', '技能', '工具', 'MCP', '知识库', '沙箱环境']);
    expect(agent.items.every((i) => i.readOnly === true)).toBe(true);
    // WS-12：成员视角同样去作用域后缀（Q3-6），不带管理员的外链标注
    const usage = groups[0].items.find((i) => i.key === 'usage-self');
    expect(usage?.label).toBe('用量与成本');
    expect(usage?.hint).toBeUndefined();
  });

  it('平台超管七项都可操作；Org 平台管理员可操作六项，MCP 按现有超管口径只读', () => {
    const superGroups = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' });
    expect(superGroups[1].items.every((i) => i.readOnly === false)).toBe(true);
    expect(superGroups[2].items.every((i) => i.readOnly === false)).toBe(true);

    const orgGroups = buildSettingsNavGroups({ ...ORG_PLATFORM_ADMIN, mode: 'org', runtimeAccess: 'edit' });
    const orgReadOnly = Object.fromEntries(orgGroups[2].items.map((i) => [i.section, i.readOnly]));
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
    const agent = groups[2];
    expect(agent.items.find((i) => i.section === 'runtime')?.readOnly).toBe(true);
    expect(canManageAgentSection('runtime', { ...OWNER_SOLO, mode: 'solo', runtimeAccess: 'readonly' })).toBe(false);
    expect(canManageAgentSection('runtime', { ...SUPER, mode: 'org', runtimeAccess: 'edit' })).toBe(true);
  });
});

describe('Q4-1 模型设置导航可见性与只读标记', () => {
  it('管理员 / 有 ai 权限者模型项 readOnly=false；普通成员 readOnly=true 且三组均不显示作用域徽标', () => {
    for (const actor of [SUPER, { userId: 3, roles: ['custom'], permissions: ['agentws:workspace:use', 'smartdock:ai:list'] }]) {
      const groups = buildSettingsNavGroups({ ...actor, mode: 'org', runtimeAccess: 'edit' });
      expect(groups[1].items[0].readOnly).toBe(false);
      expect(groups.every((g) => g.items.every((i) => i.badge === undefined))).toBe(true);
    }
    const memberGroups = buildSettingsNavGroups({ ...MEMBER, mode: 'org', runtimeAccess: 'hidden' });
    expect(memberGroups[1].items[0].readOnly).toBe(true);
    expect(memberGroups.every((g) => g.items.every((i) => i.badge === undefined))).toBe(true);
  });
});

describe('Q6-1 手机档顶部分节条（2026-12-28）', () => {
  it('抽屉可见入口共 14 个：个人 6 + 工作区 1 + 智能体 7（13 个分节 + 1 个外链）', () => {
    for (const actor of [SUPER, MEMBER]) {
      const groups = buildSettingsNavGroups({ ...actor, mode: 'org', runtimeAccess: actor === SUPER ? 'edit' : 'hidden' });
      expect(groups.map((g) => g.items.length)).toEqual([6, 1, 7]);
      const visible = groups.flatMap((g) => g.items).filter((it) => it.ready !== false);
      expect(visible).toHaveLength(14);
      expect(visible.filter((it) => it.to)).toHaveLength(1);
      expect(visible.find((it) => it.to)?.key).toBe('usage-self');
      expect(visible.filter((it) => it.section)).toHaveLength(13);
    }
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

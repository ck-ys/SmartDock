/**
 * 设置页新左栏分组（2026-12-17 三张板并行 Q1-1 / Q7-1；2026-12-19 子智能体批 Q2/Q5/Q10 扩为六项；
 * 2026-12-23 外接知识库批 Q1-1 在 MCP 后、沙箱环境前插入第 7 项「知识库」）：
 * 「个人」保留常规 / 外观 / 记忆 / 账号与安全 / 用量与成本；
 * 「智能体」按 mock 顺序放子智能体 / 行为与工具 / 技能 / 工具 / MCP / 知识库 / 沙箱环境。
 * 只做显示与导航决策（成员只读可见、管理员可操作）；接口权限仍然后端校验；
 * 左栏不显示作用域徽标（2026-12-19 用户打回，沿用 12-17「只留个人设置、删徽标」结论）。
 */
import {
  buildSettingsNav,
  hasSettingsPerm,
  isPlatformAdminActor,
  resolveSettingsSection,
  type RuntimeAccess,
  type SettingsActorInput,
  type SettingsNavItem,
  type SettingsSectionKey
} from './settingsScope';

export type AgentSettingsSection = 'subagents' | 'behavior' | 'skills' | 'tools' | 'mcp' | 'knowledge' | 'runtime';

export const AGENT_SETTINGS_SECTIONS: readonly AgentSettingsSection[] = ['subagents', 'behavior', 'skills', 'tools', 'mcp', 'knowledge', 'runtime'];

const PERSONAL_ROUTE_SECTIONS: readonly SettingsSectionKey[] = ['general', 'appearance', 'memory', 'security'];

export interface AgentSettingsNavItem extends SettingsNavItem {
  /** 只读可见（普通成员 / 只读权限）；false 表示管理员可操作 */
  readOnly?: boolean;
}

export interface SettingsNavGroupView {
  key: 'personal' | 'agent';
  label: '个人' | '智能体';
  items: AgentSettingsNavItem[];
}

export function isAgentSettingsSection(value: unknown): value is AgentSettingsSection {
  return typeof value === 'string' && (AGENT_SETTINGS_SECTIONS as readonly string[]).includes(value);
}

/** 地址里的 ?s= 只接受设置页现有分节（个人四项 + 智能体七项）；旧管理分节与未知值落回常规 */
export function resolveSettingsRouteSection(rawS: unknown): SettingsSectionKey {
  const requested = resolveSettingsSection(rawS, undefined);
  if (PERSONAL_ROUTE_SECTIONS.includes(requested)) return requested;
  if (isAgentSettingsSection(requested)) return requested;
  return 'general';
}

/** 分节对应的地址查询串；常规不带参数，其余 ?s=<section> */
export function settingsSectionQuery(section: SettingsSectionKey): Record<string, string> {
  return section === 'general' ? {} : { s: section };
}

export function canManageAgentSection(section: AgentSettingsSection, input: SettingsActorInput & { runtimeAccess?: RuntimeAccess }): boolean {
  if (section === 'runtime') return input.runtimeAccess === 'edit';
  const perms = input.permissions ?? [];
  const platformAdmin = isPlatformAdminActor(input);
  const canConfig = platformAdmin || hasSettingsPerm(perms, 'smartdock:assistant:config');
  if (section === 'subagents') {
    // 定义写端点只认 subagent:edit（后端 canEdit 同口径），隐藏按钮只是辅助、注解兜底
    return platformAdmin || hasSettingsPerm(perms, 'smartdock:assistant:subagent:edit');
  }
  if (section === 'behavior') {
    // 行为开关 PUT 为 subagent:edit 或 assistant:config OR
    return canConfig || hasSettingsPerm(perms, 'smartdock:assistant:subagent:edit');
  }
  if (section === 'skills') {
    return canConfig || hasSettingsPerm(perms, 'smartdock:assistant:skill:edit');
  }
  if (section === 'tools') return canConfig;
  // 知识库连接写接口（PUT /connection、/connection/test、文档上传/重试/删除）只认 assistant:config
  if (section === 'knowledge') return canConfig;
  // MCP 写接口沿用后端 requireSuperAdmin 口径：超级管理员 + 配置权限
  return (input.roles ?? []).includes('superadmin') && canConfig;
}

export function buildSettingsNavGroups(input: SettingsActorInput & { runtimeAccess: RuntimeAccess }): SettingsNavGroupView[] {
  const personal = buildSettingsNav(input).find((g) => g.scope === 'personal');
  // 2026-12-19 用户打回：设置左栏不显示作用域徽标（个人/本租户/平台级都是后端作用域概念，不上界面）
  const personalItems: AgentSettingsNavItem[] = (personal?.items ?? []).map((it) => ({ ...it, badge: undefined }));

  const agentItems: AgentSettingsNavItem[] = AGENT_SETTINGS_SECTIONS.map((section) => {
    const readOnly = !canManageAgentSection(section, input);
    if (section === 'subagents') {
      return {
        key: 'subagents',
        label: '子智能体',
        icon: 'bot',
        scope: 'personal',
        section: 'subagents',
        readOnly
      };
    }
    if (section === 'behavior') {
      return {
        key: 'behavior',
        label: '行为与工具',
        icon: 'settings',
        scope: 'personal',
        section: 'behavior',
        readOnly
      };
    }
    if (section === 'runtime') {
      return {
        key: 'runtime',
        label: '沙箱环境',
        icon: 'timer',
        scope: 'personal',
        section: 'runtime',
        readOnly
      };
    }
    if (section === 'skills') {
      return {
        key: 'skills',
        label: '技能',
        icon: 'sparkles',
        scope: 'personal',
        section: 'skills',
        readOnly
      };
    }
    if (section === 'tools') {
      return {
        key: 'tools',
        label: '工具',
        icon: 'wrench',
        scope: 'personal',
        section: 'tools',
        readOnly
      };
    }
    if (section === 'knowledge') {
      return {
        key: 'knowledge',
        label: '知识库',
        icon: 'book',
        scope: 'personal',
        section: 'knowledge',
        readOnly
      };
    }
    return {
      key: 'mcp',
      label: 'MCP',
      icon: 'globe',
      scope: 'personal',
      section: 'mcp',
      readOnly
    };
  });

  return [
    { key: 'personal', label: '个人', items: personalItems },
    { key: 'agent', label: '智能体', items: agentItems }
  ];
}

/**
 * 设置壳作用域 / 权限 / 左栏分组的纯函数（Q2/Q4/Q5/Q6/Q17）。
 * 只做显示与导航决策；所有接口权限以后端为准，前端隐藏不等于权限。
 */
import type { DeployModeLike, ScopeKey } from '@/utils/scopeContext';
import { usageViewPermissions } from '@/views/smartdock/ai-usage/usage';

export type BaseSettingsSection = 'general' | 'model' | 'appearance' | 'memory' | 'security' | 'data' | 'tenant';

export type SettingsSectionKey =
  | BaseSettingsSection
  | 'deployment'
  | 'subagents'
  | 'behavior'
  | 'skills'
  | 'tools'
  | 'mcp'
  | 'knowledge'
  | 'audit'
  | 'runtime';

export const ALL_SETTINGS_SECTIONS: readonly SettingsSectionKey[] = [
  'general',
  'appearance',
  'memory',
  'security',
  'data',
  'model',
  'tenant',
  'deployment',
  'subagents',
  'behavior',
  'skills',
  'tools',
  'mcp',
  'knowledge',
  'audit',
  'runtime'
];

export const CAPABILITY_SECTIONS = ['skills', 'tools', 'mcp', 'audit'] as const;

const COMPANY_SECTIONS = new Set<SettingsSectionKey>(['subagents', 'behavior', 'skills', 'tools', 'mcp', 'knowledge', 'audit', 'model']);
const TENANT_SECTIONS = new Set<SettingsSectionKey>(['tenant', 'deployment', 'runtime']);

export function isSettingsSection(value: unknown): value is SettingsSectionKey {
  return typeof value === 'string' && (ALL_SETTINGS_SECTIONS as readonly string[]).includes(value);
}

export function isCapabilitySection(value: unknown): value is (typeof CAPABILITY_SECTIONS)[number] {
  return typeof value === 'string' && (CAPABILITY_SECTIONS as readonly string[]).includes(value);
}

/** 地址里的 ?s= 归一到设置分节；兼容旧 deploy；企业后台带 ?scope=tenant 无 s 时落租户 */
export function resolveSettingsSection(raw: unknown, queryScope?: unknown): SettingsSectionKey {
  const s = typeof raw === 'string' ? raw.trim() : '';
  if (s === 'deploy') return 'deployment';
  if (isSettingsSection(s)) return s;
  if (!s && queryScope === 'tenant') return 'tenant';
  return 'general';
}

/** 分节归属哪个作用域；Solo 无公司共享层，能力与模型并入租户分组（个人组不重复摆） */
export function sectionScope(section: SettingsSectionKey, mode: DeployModeLike): ScopeKey {
  if (COMPANY_SECTIONS.has(section)) return mode === 'solo' ? 'tenant' : 'company';
  if (TENANT_SECTIONS.has(section)) return 'tenant';
  return 'personal';
}

export type RuntimeAccess = 'edit' | 'readonly' | 'hidden';

export interface SettingsActorInput {
  userId?: string | number | null;
  roles?: readonly string[];
  permissions: readonly string[];
  isOwner?: boolean;
  /** 后端若显式下发平台管理员标记，可直接采用 */
  isPlatformAdmin?: boolean;
  mode?: DeployModeLike;
}

export function hasSettingsPerm(permissions: readonly string[], perm: string): boolean {
  return permissions.includes('*:*:*') || permissions.includes(perm);
}

/** 平台超管：userId=1（后端 SUPER_ADMIN_ID）或角色含 superadmin */
export function isSuperAdminActor(actor: Pick<SettingsActorInput, 'userId' | 'roles'>): boolean {
  if (String(actor.userId ?? '') === '1') return true;
  return (actor.roles ?? []).includes('superadmin');
}

/**
 * 平台管理员与后端 PlatformAdminResolver 对齐：
 * 平台超管 / deployment owner / Org 平台管理员（role=platform_admin）。
 * Solo / Shared 下不存在 platform_admin 角色（后端 hasPlatformAdminRole 返回 false）。
 */
export function isPlatformAdminActor(actor: SettingsActorInput): boolean {
  if (actor.isPlatformAdmin === true) return true;
  if (isSuperAdminActor(actor)) return true;
  if (actor.isOwner === true) return true;
  if (actor.mode === 'org' && (actor.roles ?? []).includes('platform_admin')) return true;
  return false;
}

/**
 * Q17 角色×部署形态权限矩阵：
 * - 平台超管 / Org 平台管理员（含 Org owner）可改参数/开关/检测/看日志
 * - Solo / Shared 的 owner 只读状态与实时指标
 * - 租户管理员（非 owner）与普通成员不显示环境页
 * - degraded（抽取超 2 天降级）时编辑降为只读；隐藏仍隐藏
 */
export function resolveRuntimeAccess(input: SettingsActorInput & { degraded?: boolean }): RuntimeAccess {
  let access: RuntimeAccess = 'hidden';
  if (isSuperAdminActor(input)) {
    access = 'edit';
  } else if (input.mode === 'org' && isPlatformAdminActor(input)) {
    access = 'edit';
  } else if ((input.mode === 'solo' || input.mode === 'shared') && input.isOwner === true) {
    access = 'readonly';
  }
  if (input.degraded && access === 'edit') return 'readonly';
  return access;
}

export interface ClampSettingsSectionCtx {
  runtimeAccess: RuntimeAccess;
  canAudit: boolean;
  canManageModels: boolean;
  /** 这个分节能不能摆在当前作用域下（调用方按「分节归属 + 权限」回答） */
  sectionAllowed: (key: SettingsSectionKey) => boolean;
  /** 当前作用域的默认分节 */
  fallback: SettingsSectionKey;
}

/**
 * 按地址进来的分节纠偏（?s= 来自手输 / 外部链接 / 浏览器前进后退，不经左栏）：
 * 环境页不可见落租户分节；没权限的审计落默认分节；分节不属于当前作用域也落默认分节——
 * （Q4-1 起模型分节普通成员也可看只读列表，不再因 canManageModels=false 落回默认分节）
 * 否则手输 ?s=skills&scope=tenant 就能把团队·公司的技能分节摆到租户作用域下，绕过左栏的分区规则。
 * 只管显示与导航，接口权限仍以后端为准。
 */
export function clampSettingsSection(requested: SettingsSectionKey, ctx: ClampSettingsSectionCtx): SettingsSectionKey {
  let next = requested;
  if (next === 'runtime' && ctx.runtimeAccess === 'hidden') next = 'tenant';
  if (next === 'audit' && !ctx.canAudit) next = ctx.fallback;
  if (!ctx.sectionAllowed(next)) next = ctx.fallback;
  return next;
}

export interface SettingsNavItem {
  key: string;
  label: string;
  icon: string;
  scope: ScopeKey;
  section?: SettingsSectionKey;
  to?: string;
  platform?: boolean;
  badge?: string;
  /** 导航行补充说明（用户可见短句，如「将在企业后台打开」；非后端作用域概念） */
  hint?: string;
  ready?: boolean;
}

export interface SettingsNavGroup {
  label: string;
  scope: ScopeKey;
  items: SettingsNavItem[];
}

export interface SettingsNavInput extends SettingsActorInput {
  runtimeAccess?: RuntimeAccess;
  degraded?: boolean;
}

const SCOPE_BADGE: Record<ScopeKey, string> = {
  personal: '个人',
  company: '团队·公司',
  tenant: '租户'
};

function permissionsOf(input: SettingsActorInput) {
  const perms = input.permissions ?? [];
  const platformAdmin = isPlatformAdminActor(input);
  const can = (perm: string) => platformAdmin || hasSettingsPerm(perms, perm);
  const usage = usageViewPermissions(perms);
  return {
    platformAdmin,
    canModel: can('smartdock:ai:list') || can('smartdock:ai:add') || can('smartdock:ai:edit'),
    canMembers: can('system:user:list'),
    canQuota: can('smartdock:assistant:config') || can('smartdock:assistant:quota:edit'),
    canCapsAdmin: can('smartdock:assistant:config'),
    canBilling: can('smartdock:wallet:list'),
    canUsageTenant: platformAdmin || usage.canViewByOperator,
    canAudit: can('smartdock:assistant:audit:query')
  };
}

/** 普通成员敏感项（模型与钥匙 / 成员与角色 / 额度设计 / 计费与钱包） */
export interface TenantSensitiveRow {
  key: 'model' | 'members' | 'quota' | 'billing';
  title: string;
  desc: string;
  to: string;
  permission: string;
  allowed: boolean;
  placeholder: string;
}

export function resolveTenantSensitiveRows(input: SettingsActorInput): TenantSensitiveRow[] {
  const perms = input.permissions ?? [];
  const platformAdmin = isPlatformAdminActor(input);
  const can = (perm: string) => platformAdmin || hasSettingsPerm(perms, perm);
  const rows: Array<Omit<TenantSensitiveRow, 'allowed' | 'placeholder'>> = [
    {
      key: 'model',
      title: '模型与钥匙',
      desc: '厂商、API 钥匙与模型参数（企业后台「AI 模型与钥匙」）',
      to: '/tenant/ai-config',
      permission: 'smartdock:ai:list'
    },
    {
      key: 'members',
      title: '成员与角色',
      desc: '邀请成员、分配角色、管理账号（企业后台「用户管理」）',
      to: '/system/user',
      permission: 'system:user:list'
    },
    {
      key: 'quota',
      title: '额度设计',
      desc: '租户默认额度与每人每天上限（企业后台「AI 助手管理 → 规则与预算」）',
      to: '/ai/assistant-admin?tab=rules',
      permission: 'smartdock:assistant:config'
    },
    {
      key: 'billing',
      title: '计费与钱包',
      desc: '充值、钱包与流水（企业后台「账户与账单」）',
      to: '/tenant/account-billing',
      permission: 'smartdock:wallet:list'
    }
  ];
  return rows.map((row) => {
    const allowed =
      platformAdmin ||
      hasSettingsPerm(perms, row.permission) ||
      (row.key === 'quota' && hasSettingsPerm(perms, 'smartdock:assistant:quota:edit'));
    return { ...row, allowed, placeholder: allowed ? '' : '由管理员管理' };
  });
}

export interface TenantExtraRow {
  key: 'caps' | 'usage';
  title: string;
  desc: string;
  to: string;
  allowed: boolean;
}

/** 能力三档开关（仅管理员可见）、租户汇总用量；业务模块入口由 tenantAdminLinks 单独提供（左栏/租户分节均不重复） */
export function resolveTenantExtraRows(input: SettingsActorInput): TenantExtraRow[] {
  const c = permissionsOf(input);
  const rows: TenantExtraRow[] = [];
  if (c.canCapsAdmin) {
    rows.push({
      key: 'caps',
      title: '能力权限（三档开关）',
      desc: '每项能力「成员可用 / 仅管理员 / 停用」（企业后台「AI 助手管理 → 能力权限」）',
      to: '/ai/assistant-admin?tab=caps',
      allowed: true
    });
  }
  if (c.canUsageTenant) {
    rows.push({
      key: 'usage',
      title: '用量与成本（按人汇总）',
      desc: '按人查看用量与成本（企业后台「AI 用量明细」）',
      to: '/tenant/ai-usage',
      allowed: true
    });
  }
  return rows;
}

/** 左栏按作用域分区；Solo 隐藏团队·公司并把能力项并入租户组 */
export function buildSettingsNav(input: SettingsNavInput): SettingsNavGroup[] {
  const mode = input.mode;
  const c = permissionsOf(input);
  const scope = input.runtimeAccess ?? resolveRuntimeAccess(input);
  const solo = mode === 'solo';

  const capabilityItems = (scopeKey: ScopeKey): SettingsNavItem[] => {
    const items: SettingsNavItem[] = [
      { key: 'skills', label: '技能', icon: 'sparkles', scope: scopeKey, section: 'skills', badge: SCOPE_BADGE[scopeKey] },
      { key: 'tools', label: '工具', icon: 'wrench', scope: scopeKey, section: 'tools', badge: SCOPE_BADGE[scopeKey] },
      { key: 'mcp', label: 'MCP 服务', icon: 'globe', scope: scopeKey, section: 'mcp', badge: SCOPE_BADGE[scopeKey] }
    ];
    if (c.canAudit) {
      items.push({ key: 'audit', label: '审计', icon: 'clipboard', scope: scopeKey, section: 'audit', badge: SCOPE_BADGE[scopeKey] });
    }
    return items;
  };

  const personal: SettingsNavGroup = {
    label: '个人',
    scope: 'personal',
    items: [
      { key: 'general', label: '常规', icon: 'settings', scope: 'personal', section: 'general', badge: '个人' },
      { key: 'appearance', label: '外观', icon: 'layers', scope: 'personal', section: 'appearance', badge: '个人' },
      { key: 'memory', label: '记忆', icon: 'brain', scope: 'personal', section: 'memory', badge: '个人' },
      { key: 'security', label: '账号与安全', icon: 'lock', scope: 'personal', section: 'security', badge: '个人' },
      {
        // 2026-12-27 对齐 ZCode 板 Q8：分享管理收在「数据与统计」分节（个人数据，人人可进）
        key: 'data',
        label: '数据与统计',
        icon: 'database',
        scope: 'personal',
        section: 'data',
        badge: '个人'
      },
      {
        key: 'usage-self',
        // 2026-12-27 对齐 ZCode 工作包 B（Q3-6）：去「（本人）」作用域后缀（作用域词不上界面，2026-12-19 已拍）
        // WS-12：管理员点开是全员用量并跳出工作台 → 标注将在企业后台打开（hint，见下）
        label: '用量与成本',
        icon: 'chart',
        scope: 'personal',
        to: '/tenant/ai-usage',
        badge: '个人',
        hint: c.canUsageTenant ? '将在企业后台打开' : undefined
      }
    ]
  };

  const tenantItems: SettingsNavItem[] = [];
  // 租户概览：所有成员都能进（普通成员看到「由管理员管理」占位；管理员是前往企业后台的入口）
  tenantItems.push({ key: 'tenant', label: '租户管理', icon: 'globe', scope: 'tenant', section: 'tenant', badge: '租户' });

  // 平台级项放租户页顶部
  tenantItems.push({
    key: 'deployment',
    label: '部署形态',
    icon: 'layers',
    scope: 'tenant',
    section: 'deployment',
    platform: true,
    badge: '平台级'
  });
  if (scope !== 'hidden') {
    tenantItems.push({
      key: 'runtime',
      label: '环境与运行',
      icon: 'timer',
      scope: 'tenant',
      section: 'runtime',
      platform: true,
      badge: scope === 'readonly' ? '平台级 · 只读' : '平台级'
    });
  }

  if (solo) {
    // Solo：团队·公司分组隐藏，能力与模型并入租户组
    tenantItems.push(...capabilityItems('tenant'));
    if (c.canModel) {
      tenantItems.push({
        key: 'model',
        label: '模型与钥匙',
        icon: 'zap',
        scope: 'tenant',
        section: 'model',
        badge: '租户'
      });
    }
  }

  // 管理员/平台管理员显式入口；普通成员不摆敏感值与三档开关；Solo 已有壳内「模型与钥匙」分节，不重复摆同名入口
  if (c.canModel && !solo) {
    tenantItems.push({
      key: 'tenant-model-link',
      label: '模型与钥匙',
      icon: 'zap',
      scope: 'tenant',
      to: '/tenant/ai-config',
      badge: '租户'
    });
  }
  if (c.canMembers) {
    tenantItems.push({
      key: 'tenant-members',
      label: '成员与角色',
      icon: 'lock',
      scope: 'tenant',
      to: '/system/user',
      badge: '租户'
    });
  }
  if (c.canQuota) {
    tenantItems.push({
      key: 'tenant-quota',
      label: '额度设计',
      icon: 'flag',
      scope: 'tenant',
      to: '/ai/assistant-admin?tab=rules',
      badge: '租户'
    });
  }
  if (c.canCapsAdmin) {
    tenantItems.push({
      key: 'tenant-caps',
      label: '能力权限（三档开关）',
      icon: 'sparkles',
      scope: 'tenant',
      to: '/ai/assistant-admin?tab=caps',
      badge: '租户'
    });
  }
  if (c.canBilling) {
    tenantItems.push({
      key: 'tenant-billing',
      label: '计费与钱包',
      icon: 'credit-card',
      scope: 'tenant',
      to: '/tenant/account-billing',
      badge: '租户'
    });
  }
  if (c.canUsageTenant) {
    tenantItems.push({
      key: 'tenant-usage',
      label: '用量与成本（按人汇总）',
      icon: 'chart',
      scope: 'tenant',
      to: '/tenant/ai-usage',
      badge: '租户'
    });
  }

  const tenant: SettingsNavGroup = { label: '租户', scope: 'tenant', items: tenantItems };
  if (solo) return [personal, tenant];

  const companyItems: SettingsNavItem[] = [...capabilityItems('company')];
  if (c.canModel) {
    companyItems.push({
      key: 'model',
      label: '模型与钥匙',
      icon: 'zap',
      scope: 'company',
      section: 'model',
      badge: '团队·公司'
    });
  }
  if (c.canUsageTenant) {
    companyItems.push({
      key: 'usage-company',
      label: '用量与成本（按人汇总）',
      icon: 'chart',
      scope: 'company',
      to: '/tenant/ai-usage',
      badge: '团队·公司'
    });
  }
  const company: SettingsNavGroup = { label: '团队·公司', scope: 'company', items: companyItems };
  return [personal, company, tenant];
}

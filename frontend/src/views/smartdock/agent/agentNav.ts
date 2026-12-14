import type { DeployMode } from '@/api/smartdock/deployment';
import { visibleManage, type ManageKey, type NavContext } from './navByMode';

/**
 * 智能体工作台左栏（平台转向 Q12，板图 mock-home / mock-manage-go）四组：
 * 能力（技能 / 工具 / MCP / 自动化）、业务（业务模块 N/5）、扩展（扩展市场，市场页建好才出现）、
 * 管理（按部署形态收放，见 navByMode）。这里只算「有哪些行、去哪、亮哪行」，
 * 不发请求、不碰路由实例——取数与跳转在 AgentSideNav.vue。
 */
export const CAPS_PATH = '/agent/caps';
export const MODULES_PATH = '/agent/modules';
export const MARKET_PATH = '/agent/market';
/** 待审收件箱（文件安全模块关着也保留的最小页，F4） */
export const INBOX_PATH = '/agent/review-inbox';

export type CapKey = 'skills' | 'tools' | 'mcp' | 'automation';

export interface AgentNavRow {
  key: string;
  label: string;
  /** IconSpan 字典里的名字 */
  icon: string;
  /** 去处：/agent/* 留在工作台；其余是旧后台页面（整页跳转） */
  to: string;
  /** 右侧计数文案；null = 不显示 */
  count: string | null;
  /** 悬停说明 */
  title: string;
}

export interface AgentNavGroups {
  capability: AgentNavRow[];
  business: AgentNavRow[];
  extension: AgentNavRow[];
  manage: AgentNavRow[];
}

export interface AgentNavInput {
  mode: DeployMode | null;
  ctx: NavContext;
  /** 当前登录者的权限串（含 *:*:* 即超管） */
  permissions: readonly string[];
  /** 能力计数：没取到 / 没权限传 null */
  counts: Partial<Record<CapKey, number | null>>;
  /** 已打开的模块数；目录没读出来传 null（只显示「业务模块」不带数） */
  openModules: number | null;
  totalModules: number;
  /** 市场页已建好（STEP 3），恒 true；回滚时置 false 即隐藏入口 */
  marketReady: boolean;
  /** 旧后台页面这个人到不到（按菜单权限）；/agent/* 由本函数自己放行 */
  reach: (to: string) => boolean;
}

interface RowMeta {
  label: string;
  icon: string;
  to: string;
  title: string;
}

const MANAGE_META: Record<ManageKey, RowMeta> = {
  models: { label: '模型与钥匙', icon: 'bot', to: '/tenant/ai-config', title: '接哪家模型、钥匙配没配（企业后台页）' },
  usage: { label: '用量与限额', icon: 'chart', to: '/tenant/ai-usage', title: '谁用了多少、花了多少（企业后台页）' },
  settings: { label: '系统设置', icon: 'settings', to: '/agent/settings', title: '外观、记忆、危险操作' },
  members: { label: '成员', icon: 'user', to: '/system/user', title: '成员账号与角色（企业后台页）' },
  tenants: { label: '租户', icon: 'briefcase', to: '/system/tenant', title: '各单位的账号与有效期（企业后台页）' },
  packages: { label: '套餐', icon: 'package', to: '/system/tenantPackage', title: '各单位能用哪些菜单（企业后台页）' },
  matrix: { label: '权限矩阵', icon: 'scale', to: '/system/role', title: '每个角色能做什么（企业后台页）' },
  audit: { label: '审计', icon: 'clipboard', to: `${CAPS_PATH}?s=audit`, title: '写操作审计与工具调用日志' }
};

const CAP_META: Record<CapKey, RowMeta> = {
  skills: { label: '技能', icon: 'sparkles', to: `${CAPS_PATH}?s=skills`, title: '助手按需取用的操作手册' },
  tools: { label: '工具', icon: 'wrench', to: `${CAPS_PATH}?s=tools`, title: '每一轮助手能拿到的工具，谁能用' },
  mcp: { label: 'MCP', icon: 'globe', to: `${CAPS_PATH}?s=mcp`, title: '外部服务（MCP）：挂了几个、谁能用' },
  automation: { label: '自动化', icon: 'timer', to: '/agent/automation', title: '到点替你跑一轮，结果进通知和会话' }
};

/** 与能力中心页同一口径：超管或有能力中心权限点才看得到技能 / 工具 / MCP / 审计 */
export function canSeeCaps(permissions: readonly string[]): boolean {
  return permissions.includes('*:*:*') || permissions.includes('smartdock:assistant:caps');
}

/** 待审收件箱入口：与收件箱页 allowed 同一口径（超管或有文件审核列表权限点） */
export function canSeeInbox(permissions: readonly string[]): boolean {
  return permissions.includes('*:*:*') || permissions.includes('smartdock:fileReview:list');
}

/** 工作台自己的地址（子路由 + 顶层设置页），不用问菜单权限 */
export function isAgentNavTarget(to: string): boolean {
  return to === '/agent' || to.startsWith('/agent/');
}

export function buildAgentNav(input: AgentNavInput): AgentNavGroups {
  const can = (p: string) => input.permissions.includes('*:*:*') || input.permissions.includes(p);
  const capsOk = canSeeCaps(input.permissions);
  const num = (n: number | null | undefined) => (n === null || n === undefined ? null : String(n));

  const capability: AgentNavRow[] = [];
  (['skills', 'tools', 'mcp'] as CapKey[]).forEach((key) => {
    if (capsOk) capability.push({ key, ...CAP_META[key], count: num(input.counts[key]) });
  });
  if (can('smartdock:assistant:automation')) {
    capability.push({ key: 'automation', ...CAP_META.automation, count: num(input.counts.automation) });
  }

  const business: AgentNavRow[] = [
    {
      key: 'modules',
      label: '业务模块',
      icon: 'layout',
      to: MODULES_PATH,
      count: input.openModules === null ? null : `${input.openModules} / ${input.totalModules}`,
      title: input.openModules === null ? '五个业务模块开没开' : `${input.openModules} / ${input.totalModules} 个已打开`
    }
  ];
  if (canSeeInbox(input.permissions)) {
    // 文件安全模块关着也留这一行：被拦下的上传要有出口（B4 / F4）
    business.push({
      key: 'inbox',
      label: '待审文件',
      icon: 'clipboard',
      to: INBOX_PATH,
      count: null,
      title: '文件安全关闭期间的待审收件箱：列表 / 通过 / 驳回'
    });
  }

  const extension: AgentNavRow[] = input.marketReady
    ? [{ key: 'market', label: '扩展市场', icon: 'package', to: MARKET_PATH, count: null, title: '技能、连接器、外部能力的安装与来源' }]
    : [];

  const manage: AgentNavRow[] = visibleManage(input.mode ?? 'solo', input.ctx)
    .filter((key) => key !== 'audit' || capsOk)
    .filter((key) => isAgentNavTarget(MANAGE_META[key].to.split('?')[0]) || input.reach(MANAGE_META[key].to))
    .map((key) => ({ key, ...MANAGE_META[key], count: null }));

  return { capability, business, extension, manage };
}

/** 是不是工作台的子页（主区换成路由子页；设置页是顶层整页，不算） */
export function isAgentSubview(path: string): boolean {
  return path !== '/agent' && path.startsWith('/agent/');
}

/** 子页名——顶栏面包屑与主区的无障碍标签共用；/agent 本身返回空串 */
export function agentSubviewLabel(path: string): string {
  if (path.startsWith('/agent/automation')) return '自动化';
  if (path.startsWith(MODULES_PATH)) return '业务模块';
  if (path.startsWith('/agent/deployment')) return '部署形态';
  if (path.startsWith(MARKET_PATH)) return '扩展市场';
  if (path.startsWith(INBOX_PATH)) return '待审文件';
  if (path.startsWith(CAPS_PATH)) return '能力中心';
  return '';
}

/** 现在亮哪一行：只认工作台里的地址；旧后台页面不显示工作台左栏，不用判 */
export function activeNavKey(path: string, section: unknown): string {
  if (path.startsWith('/agent/automation')) return 'automation';
  if (path === CAPS_PATH) {
    const s = typeof section === 'string' ? section : '';
    return s === 'skills' || s === 'tools' || s === 'mcp' || s === 'audit' ? s : '';
  }
  if (path.startsWith(MODULES_PATH)) return 'modules';
  if (path.startsWith(MARKET_PATH)) return 'market';
  if (path.startsWith(INBOX_PATH)) return 'inbox';
  if (path === '/agent/settings') return 'settings';
  return '';
}

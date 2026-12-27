/**
 * 智能体工作台左栏（2026-12-15 用户纠偏，对齐 ZCode 极简侧栏：
 * 2026-12-21 用户回执子板 Q1-3：左栏加一级「专家」，排导航第一）：
 * 只保留智能体自己的入口——专家 / 自动化 / 能力中心 / 扩展市场；业务模块、待审文件、
 * 模型与钥匙、成员、租户、套餐、权限矩阵等业务与后台管理入口全部回到企业后台。
 * 这里只算「有哪些行、去哪、亮哪行」，不发请求、不碰路由实例——取数与跳转在 AgentSideNav.vue。
 */
export const SETTINGS_PATH = '/agent/settings';
export const EXPERTS_PATH = '/agent/experts';
export const CAPS_PATH = '/agent/caps';
export const MODULES_PATH = '/agent/modules';
export const MARKET_PATH = '/agent/market';
/** 待审收件箱（文件安全模块关着也保留的最小页，F4）；入口已不在左栏，路由保留可深链 */
export const INBOX_PATH = '/agent/review-inbox';
/** Q6 会话管理（2026-12-27）：归档管理页 */
export const ARCHIVE_PATH = '/agent/archive';

export interface AgentNavRow {
  key: string;
  label: string;
  /** IconSpan 字典里的名字 */
  icon: string;
  /** 去处：/agent/* 留在工作台 */
  to: string;
  /** 悬停说明 */
  title: string;
}

export interface AgentNavGroups {
  primary: AgentNavRow[];
}

export interface AgentNavInput {
  /** 当前登录者的权限串（含 *:*:* 即超管） */
  permissions: readonly string[];
  /** 市场页已建好（STEP 3），恒 true；回滚时置 false 即隐藏入口 */
  marketReady: boolean;
}

/** 专家页 / 专家选择器同一口径：超管或智能助手使用权限 */
export function canSeeExperts(permissions: readonly string[]): boolean {
  return permissions.includes('*:*:*') || permissions.includes('smartdock:assistant:use');
}

/** 与能力中心页同一口径：超管或有能力中心权限点才看得到技能 / 工具 / MCP / 审计 */
export function canSeeCaps(permissions: readonly string[]): boolean {
  return permissions.includes('*:*:*') || permissions.includes('smartdock:assistant:caps');
}

/** 待审收件箱入口：与收件箱页 allowed 同一口径（超管或有文件审核列表权限点） */
export function canSeeInbox(permissions: readonly string[]): boolean {
  return permissions.includes('*:*:*') || permissions.includes('smartdock:fileReview:list');
}

/** Q10-09：手机档（≤992 左栏抽屉）收起管理导航（专家 / 自动化 / 能力中心 / 扩展市场），把抽屉让给任务列表 */
export function shouldHideAgentNav(isMobile: boolean): boolean {
  return Boolean(isMobile);
}

/** 工作台自己的地址（子路由 + 顶层设置页），不用问菜单权限 */
export function isAgentNavTarget(to: string): boolean {
  return to === '/agent' || to.startsWith('/agent/');
}

export function buildAgentNav(input: AgentNavInput): AgentNavGroups {
  const can = (p: string) => input.permissions.includes('*:*:*') || input.permissions.includes(p);
  const primary: AgentNavRow[] = [];

  if (canSeeExperts(input.permissions)) {
    primary.push({
      key: 'experts',
      label: '专家',
      icon: 'user',
      to: EXPERTS_PATH,
      title: '同租户可用的专家'
    });
  }
  if (can('smartdock:assistant:automation')) {
    primary.push({
      key: 'automation',
      label: '自动化',
      icon: 'timer',
      to: '/agent/automation',
      title: '到点替你跑一轮，结果进通知和会话'
    });
  }
  if (canSeeCaps(input.permissions)) {
    primary.push({
      key: 'caps',
      label: '能力中心',
      icon: 'sparkles',
      to: CAPS_PATH,
      title: '技能、工具与 MCP'
    });
  }
  if (input.marketReady) {
    primary.push({
      key: 'market',
      label: '扩展市场',
      icon: 'package',
      to: MARKET_PATH,
      title: '技能、连接器、外部能力的安装与来源'
    });
  }

  return { primary };
}

/** 是不是工作台的子页（主区换成路由子页；设置页是顶层整页，不算） */
export function isAgentSubview(path: string): boolean {
  return path !== '/agent' && path.startsWith('/agent/');
}

/** 子页名——顶栏面包屑与主区的无障碍标签共用；/agent 与顶层设置整页返回空串 */
export function agentSubviewLabel(path: string): string {
  if (path.startsWith(EXPERTS_PATH)) return '专家';
  if (path.startsWith('/agent/automation')) return '自动化';
  if (path.startsWith('/agent/caps')) return '能力中心';
  if (path.startsWith('/agent/deployment')) return '部署形态';
  if (path.startsWith(MODULES_PATH)) return '业务模块';
  if (path.startsWith(MARKET_PATH)) return '扩展市场';
  if (path.startsWith(INBOX_PATH)) return '待审文件';
  if (path.startsWith(ARCHIVE_PATH)) return '归档管理';
  return '';
}

/** 现在亮哪一行：只认工作台左栏那四行（专家 / 自动化 / 能力中心 / 扩展市场）；业务子页（业务模块 / 待审文件 / 部署形态）不在左栏，不亮；设置整页不在工作台壳内 */
export function activeNavKey(path: string, _section?: unknown): string {
  if (path.startsWith(EXPERTS_PATH)) return 'experts';
  if (path.startsWith('/agent/automation')) return 'automation';
  if (path.startsWith(CAPS_PATH)) return 'caps';
  if (path.startsWith(MARKET_PATH)) return 'market';
  return '';
}

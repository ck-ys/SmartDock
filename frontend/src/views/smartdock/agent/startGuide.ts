/**
 * 企业后台首页「开始使用」4 步（2026-12-16 业务走向板 Q3-1）。
 * 每步按真实菜单权限串收放：有权限给按钮，没权限只显示「找管理员」，不产生死链。
 * 2026-12-28 拍板 Q8：4 步与链接保持不变，首页可收起 / 展开（状态留在 index.vue 本地）。
 */
export interface StartGuideStep {
  key: 'modules' | 'ai' | 'members' | 'settings';
  title: string;
  desc: string;
  action: string;
  to: string;
  permission: string;
}

export const START_GUIDE_STEPS: readonly StartGuideStep[] = [
  {
    key: 'modules',
    title: '打开需要的业务模块',
    desc: '按需开启画像、任务、账单等能力；新装默认全关，老库升级按原有授权开启',
    action: '去业务模块',
    to: '/tenant/business-modules',
    permission: 'smartdock:module:edit'
  },
  {
    key: 'ai',
    title: '接入模型与钥匙',
    desc: '选厂商、填 API 钥匙、拉取或添加模型，保存即生效',
    action: '去 AI 模型与钥匙',
    to: '/tenant/ai-config',
    permission: 'smartdock:ai:list'
  },
  {
    key: 'members',
    title: '邀请或管理成员',
    desc: '给同事发 24 小时一次性邀请链接，或管理账号与角色',
    action: '去用户管理',
    to: '/system/user',
    permission: 'system:user:list'
  },
  {
    key: 'settings',
    title: '部署形态',
    desc: '当前是个人用、团队共用还是多人组织；平台级部署与运行环境在这里查看',
    action: '去部署形态',
    to: '/agent/deployment',
    permission: 'agentws:workspace:use'
  }
];

export function resolveStartGuide(perms: readonly string[]): Array<StartGuideStep & { allowed: boolean }> {
  const all = perms.includes('*:*:*');
  return START_GUIDE_STEPS.map((step) => ({ ...step, allowed: all || perms.includes(step.permission) }));
}

/**
 * Q2 方案 1：成员首页「从这里开始」三件事卡。
 * 目标路由与成员侧栏（memberNav）同一组真实页面，权限串与 sys_menu 一致；
 * 后端接口权限不变，这里只管入口显示与否。
 */
export interface MemberStartCard {
  key: 'ask' | 'todo' | 'usage';
  title: string;
  desc: string;
  action: string;
  to: string;
  permission: string;
}

export const MEMBER_START_CARDS: readonly MemberStartCard[] = [
  {
    key: 'ask',
    title: '问 AI 助手',
    desc: '查资料、写草稿、整理表格，直接开口。偏好和记忆都跟着你的账号走。',
    action: '打开工作台',
    to: '/agent',
    permission: 'agentws:workspace:use'
  },
  {
    key: 'todo',
    title: '看我的待办',
    desc: '今天该做什么、哪件逾期了，一眼看清。',
    action: '去看待办',
    to: '/smartdock/todo',
    permission: 'smartdock:submission:submit'
  },
  {
    key: 'usage',
    title: '查我的用量',
    desc: '本月用了多少积分、花了多少钱，只看自己的。',
    action: '去看用量',
    to: '/tenant/ai-usage',
    permission: 'smartdock:usage:view'
  }
];

export function resolveMemberStartCards(perms: readonly string[]): Array<MemberStartCard & { allowed: boolean }> {
  const all = perms.includes('*:*:*');
  return MEMBER_START_CARDS.map((card) => ({ ...card, allowed: all || perms.includes(card.permission) }));
}

export interface HomeActorInput {
  permissions?: readonly string[];
  roles?: readonly string[];
}

const HOME_ADMIN_ROLES = ['superadmin', 'admin', 'tenant_admin', 'platform_admin', 'owner'];
/** 管理员首页专属权限（与「开始使用」前三步 / 企业管理能力同口径；agentws:workspace:use 成员也有，不算管理员判据） */
const HOME_ADMIN_PERMS = [
  'smartdock:module:edit',
  'smartdock:ai:list',
  'smartdock:ai:add',
  'smartdock:ai:edit',
  'system:user:list',
  'smartdock:assistant:config',
  'smartdock:assistant:audit:query',
  'smartdock:assistant:skill:edit'
];

/** 首页视角判定：管理员（超管 / 管理角色 / 有管理首页权限）看到「开始使用」四步；其余按成员版渲染 */
export function isHomeAdminActor(actor: HomeActorInput): boolean {
  const perms = actor.permissions ?? [];
  if (perms.includes('*:*:*')) return true;
  const roles = actor.roles ?? [];
  if (roles.some((r) => HOME_ADMIN_ROLES.includes(r))) return true;
  return HOME_ADMIN_PERMS.some((p) => perms.includes(p));
}

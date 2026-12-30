/**
 * 平台转向（2026-12-14）：智能体工作台是新默认首页，旧企业后台整套保留，两个产品共用一次登录。
 * 这里只放「去哪个页面」的纯函数——路由表、路由守卫、工作台顶栏、左栏都用它，口径只写一份。
 */
import type { ModuleKey } from '@/api/smartdock/module';

export const AGENT_PERMISSION = 'agentws:workspace:use';
export const SUPER_PERMISSION = '*:*:*';
export const AGENT_PATH = '/agent';
/** 旧后台的首页（工作台）；根路径不进智能体时落这里 */
export const BACKEND_HOME_PATH = '/index';
/** 「进入企业后台」时优先回到的最后一次后台页面，存这个键 */
export const BACKEND_LAST_PATH_KEY = 'smartdock:backend:last-path';

/** 能不能进智能体工作台（与 `views/smartdock/agent/index.vue` 的权限自检同一条判据） */
export function canUseAgentWorkspace(permissions: ReadonlyArray<string> | undefined | null): boolean {
  if (!permissions || permissions.length === 0) return false;
  return permissions.includes(SUPER_PERMISSION) || permissions.includes(AGENT_PERMISSION);
}

/** 登录后默认落地：能进智能体的进智能体，其余进旧后台首页 */
export function landingPath(permissions: ReadonlyArray<string> | undefined | null): string {
  return canUseAgentWorkspace(permissions) ? AGENT_PATH : BACKEND_HOME_PATH;
}

/** `/agent`、`/agent/xxx`、`/agent/settings` 都算智能体这一侧 */
export function isAgentPath(path: string): boolean {
  return path === AGENT_PATH || path.startsWith(AGENT_PATH + '/');
}

/**
 * 去掉部署前缀，得到路由器眼里的页面路径（首帧前路由还没跑起来，只能从地址栏判）。
 * 本仓的 VITE_APP_CONTEXT_PATH 是 '/'（等于没有前缀）；留着这段是换部署路径时不用回来找。
 */
export function pathWithinBase(pathname: string, base: string): string {
  const prefix = String(base || '').replace(/\/+$/, '');
  if (!prefix) return pathname || '/';
  if (pathname === prefix || pathname.startsWith(prefix + '/')) return pathname.slice(prefix.length) || '/';
  return pathname || '/';
}

/**
 * 业务模块 → 企业后台路径前缀。
 * 用来认出「用户输了一个已经关闭的模块的旧地址」：菜单没了不等于页面不能输 URL。
 * 顺序有意义——文件安全的页面挂在风控目录下面（`/risk/file-review`），要先于风控匹配。
 * 清单与迁移脚本回填的 `sys_menu.module_key` 对应，改菜单路径时这里要跟着改。
 */
const MODULE_PATH_PREFIXES: ReadonlyArray<readonly [ModuleKey, ReadonlyArray<string>]> = [
  ['file_security', ['/risk/file-review']],
  ['mission', ['/smartdock/mission', '/smartdock/todo', '/smartdock/dashboard', '/smartdock/audit', '/review-task']],
  [
    'profile',
    [
      '/insight/',
      '/profile-analytics',
      '/profile-studio',
      '/profile-rfm',
      '/profile-segments',
      '/profile-review',
      '/profile-ops',
      '/profile-detail/',
      '/system/profile-ops',
      '/system/compliance',
      '/monitor/profile-ops',
      '/monitor/compliance'
    ]
  ],
  [
    'billing',
    [
      '/tenant/account-billing',
      '/tenant/tenant-wallet',
      '/tenant/service-charge-rule',
      '/tenant/wallet-payment-order',
      '/tenant/ai-credit',
      '/tenant/pricing-center',
      '/ai-credit'
    ]
  ],
  ['risk', ['/risk/']]
];

/** 去掉查询串与哈希，保证以 `/` 开头 */
function normalize(path: string): string {
  const bare = String(path || '').split(/[?#]/)[0];
  return bare.startsWith('/') ? bare : `/${bare}`;
}

/** 这个地址属于哪个业务模块；不属于五个模块的返回 null（核心页面） */
export function moduleOfPath(path: string): ModuleKey | null {
  const p = normalize(path).replace(/\/+$/, '') || '/';
  for (const [key, prefixes] of MODULE_PATH_PREFIXES) {
    for (const prefix of prefixes) {
      // 目录型前缀（以 / 结尾）只做前缀匹配；页面型前缀要整段相等或再多一层，免得近似名误伤
      if (prefix.endsWith('/')) {
        if (p.startsWith(prefix)) return key;
      } else if (p === prefix || p.startsWith(prefix + '/')) {
        return key;
      }
    }
  }
  return null;
}

export function isModulePath(path: string): boolean {
  return moduleOfPath(path) !== null;
}

type KeyValueStorage = Pick<Storage, 'getItem' | 'setItem'>;

/** 浏览器才有 localStorage（单测是 node 环境、隐私模式可能禁用）：拿不到就当没有 */
function browserStorage(): KeyValueStorage | null {
  try {
    return typeof localStorage === 'undefined' ? null : localStorage;
  } catch {
    return null;
  }
}

/** 「进入企业后台」优先回上次的后台页面；存进去的一定不是智能体自己的地址 */
export function rememberBackendPath(fullPath: string, storage: KeyValueStorage | null = browserStorage()): void {
  const bare = String(fullPath || '');
  if (!bare.startsWith('/') || isAgentPath(bare.split(/[?#]/)[0] || '')) return;
  if (bare.startsWith('/login') || bare.startsWith('/403') || bare.startsWith('/401')) return;
  try {
    storage?.setItem(BACKEND_LAST_PATH_KEY, bare);
  } catch {
    /* 写不进去：退化为回首页 */
  }
}

export function readBackendPath(storage: KeyValueStorage | null = browserStorage()): string {
  try {
    const saved = storage?.getItem(BACKEND_LAST_PATH_KEY);
    return saved && saved.startsWith('/') ? saved : '';
  } catch {
    return '';
  }
}

/**
 * 旧后台有没有菜单可看——「进入企业后台」按它显示：一个后台菜单都没有的人看不到这个按钮。
 * 入参是权限 store 里的动态菜单（不含前端写死的常量路由）——取 `getTopbarRoutes()`；
 * 不要取 `defaultRoutes`，那一份是「常量路由 + 菜单」拼起来的，恒为「有菜单」。
 * `hidden` 在 vue-router 的类型里不止布尔（string | number | boolean），所以这里不限定它的类型，只认「是不是 true」。
 */
export function hasBackendMenus(dynamicRoutes: ReadonlyArray<{ hidden?: unknown }> | undefined | null): boolean {
  if (!Array.isArray(dynamicRoutes)) return false;
  return dynamicRoutes.some((r) => !!r && r.hidden !== true);
}

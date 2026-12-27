/**
 * 工单5 N-05：未命中任何路由时区分「真不存在的网址（404）」与「应用里的地址但当前账号路由表没有（403）」。
 *
 * 后端 getRouters 按权限过滤菜单，前端拿不到全量菜单清单；但应用的一级命名空间（后台菜单目录 /
 * 静态路由前缀 / 旧地址兜底）是稳定的：命中这些前缀却没匹配到路由，说明可能是没权限或菜单被关，
 * 仍进壳层内 /403 说明页；完全不在已知命名空间里的地址就是真不存在，留在兜底路由渲染 404 页。
 */

/** 应用已知一级命名空间（后台菜单目录 + 静态路由前缀 + 首启/错误页等） */
export const KNOWN_APP_NAMESPACES: readonly string[] = [
  '/system',
  '/monitor',
  '/tenant',
  '/insight',
  '/smartdock',
  '/risk',
  '/support',
  '/ai',
  '/agent',
  '/user',
  '/agreement',
  '/index',
  '/review-task',
  '/redirect',
  '/login',
  '/register',
  '/social-callback',
  '/bootstrap',
  '/401',
  '/403',
  '/dev',
  '/workbench'
];

/** 历史地址前缀（静态 redirect / 旧书签覆盖过的一级路径）：同样算「应用里的地址」 */
export const KNOWN_LEGACY_PREFIXES: readonly string[] = [
  '/profile',
  '/notice',
  '/audit',
  '/ai-credit',
  '/profile-studio',
  '/profile-rfm',
  '/profile-segments',
  '/profile-review',
  '/profile-analytics',
  '/profile-detail',
  '/profile-ops'
];

/** 去掉查询串 / 哈希 / 尾部斜杠，保证以 `/` 开头 */
export function normalizeUnmatchedPath(path: string): string {
  const bare = String(path || '').split(/[?#]/)[0] || '';
  const withSlash = bare.startsWith('/') ? bare : `/${bare}`;
  if (withSlash.length > 1) {
    return withSlash.replace(/\/+$/, '') || '/';
  }
  return withSlash;
}

function matchesPrefix(path: string, prefix: string): boolean {
  return path === prefix || path.startsWith(prefix + '/');
}

/** 这个未命中的地址是否属于应用已知命名空间（属于 → 可能是没权限 / 菜单被关 → 403） */
export function isKnownAppPath(path: string): boolean {
  const p = normalizeUnmatchedPath(path);
  if (p === '/') return true;
  return KNOWN_APP_NAMESPACES.some((prefix) => matchesPrefix(p, prefix)) || KNOWN_LEGACY_PREFIXES.some((prefix) => matchesPrefix(p, prefix));
}

export type UnmatchedDestination = '/403' | '/404';

/** 未命中兜底时该给哪种提示：已知命名空间 → /403；未知地址 → /404 */
export function unmatchedDestination(path: string): UnmatchedDestination {
  return isKnownAppPath(path) ? '/403' : '/404';
}

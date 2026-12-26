import type { RouteRecordRaw } from 'vue-router';
import { getNormalPath } from '@/utils/ruoyi';
import { isExternal } from '@/utils/validate';
import { getSidebarRoutersForUser, isMemberOnly } from '@/layout/components/Sidebar/memberNav';

export interface CommandItem {
  path: string;
  title: string;
  group: string;
  icon?: string;
  haystack: string;
}

/**
 * 菜单树扁平化为命令面板条目（拍板 Q5-1）：
 * - 跳过 L 静态标签本身；path='#' 是折叠小组本身，不生成可跳项，只递归子项（不占 URL 段）。
 * - 不再丢弃 hidden=true 的路由：getRouters 已按权限过滤，有权限的隐藏页（通知公告、文件配置等）可搜可直达。
 * - 带 `:param` 的详情路由没有固定目标地址，不放进通用跳转列表（外链菜单的 https:// 自带冒号，不在此列）。
 */
export const collectCommandItems = (routes: RouteRecordRaw[], basePath = '', parents: string[] = []): CommandItem[] => {
  const items: CommandItem[] = [];
  routes.forEach((route) => {
    if (!route || route.meta?.menuType === 'L') return;
    const rawPath = String(route.path || '');
    const isGroup = rawPath === '#';
    const fullPath = isGroup
      ? basePath
      : isExternal(rawPath)
        ? rawPath
        : getNormalPath(rawPath.startsWith('/') ? rawPath : `${basePath}/${rawPath}`);
    const title = typeof route.meta?.title === 'string' ? route.meta.title : '';
    const icon = typeof route.meta?.icon === 'string' ? route.meta.icon : undefined;
    const nextParents = title && !isGroup && route.children?.length ? [...parents, title] : parents;

    if (route.children?.length) {
      items.push(...collectCommandItems(route.children, fullPath, nextParents));
      return;
    }
    if (!title || route.redirect === 'noRedirect') {
      return;
    }
    if (!isExternal(fullPath) && fullPath.includes(':')) {
      return;
    }
    const group = parents.join(' / ');
    items.push({
      path: fullPath,
      title,
      group,
      icon,
      haystack: `${title} ${group} ${fullPath}`.toLowerCase()
    });
  });
  return items;
};

/** 「首页」由前端常驻路由提供、不在后端菜单树里 */
export const HOME_COMMAND: CommandItem = {
  path: '/index',
  title: '首页',
  group: '',
  icon: 'dashboard',
  haystack: '首页 /index'
};

export const AGENT_WORKSPACE_COMMAND: CommandItem = {
  path: '/agent',
  title: '智能体工作台',
  group: '独立工作台',
  haystack: '智能体工作台 独立工作台 /agent'
};

/**
 * 命令面板 / 顶栏搜索的完整条目。menuRoutes 只认后端按权限下发的菜单树（permissionStore.getTopbarRoutes()）——
 * 侧栏用的是「前端常驻 + 后端菜单」合并树，常驻里的隐藏页（工作台子页 / 首次启动 / 403 / 个人中心）没有菜单权限，
 * 放开「隐藏但有权限的页面可搜」之后会被一起搜出来，还会绕过 agentws:workspace:use。
 */
export const buildCommandItems = (
  menuRoutes: RouteRecordRaw[],
  roles: readonly string[] | null | undefined,
  canUseWorkspace: boolean
): CommandItem[] => {
  const items = dedupeCommandItems(collectCommandItems(getSidebarRoutersForUser(menuRoutes, roles)));
  const seen = new Set(items.map((item) => item.path));
  // 成员轻量侧栏不含首页，命令面板同样不给
  if (!isMemberOnly(roles) && !seen.has(HOME_COMMAND.path)) items.unshift(HOME_COMMAND);
  // /agent 是独立壳的隐藏常驻路由，不在菜单树里；无工作台权限的账号不显示，避免点进去才吃 /403
  if (canUseWorkspace && !seen.has(AGENT_WORKSPACE_COMMAND.path)) items.push(AGENT_WORKSPACE_COMMAND);
  return items;
};

/** 去重（按目标路径） */
export const dedupeCommandItems = (items: CommandItem[]): CommandItem[] => {
  const seen = new Set<string>();
  return items.filter((item) => {
    if (seen.has(item.path)) return false;
    seen.add(item.path);
    return true;
  });
};

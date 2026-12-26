import type { RouteRecordRaw } from 'vue-router';
import { getNormalPath } from '@/utils/ruoyi';
import { isExternal } from '@/utils/validate';

export type SidebarMenuItem = RouteRecordRaw & {
  parentPath?: string;
};

/**
 * path='#' 是目录分组占位，不是 URL 段；meta.menuType='L' 才是纯文字标签。
 * 二者拆开：L 只做静态标签，M + '#' 是可折叠小组。
 */
type MenuItemLike = { path?: string; meta?: RouteRecordRaw['meta'] };

export const isLabelItem = (item: MenuItemLike): boolean => item.meta?.menuType === 'L';

export const isHashGroupItem = (item: MenuItemLike): boolean =>
  item.path === '#' && item.meta?.menuType !== 'L';

/** 菜单路由路径拼接：绝对子路径直接用，'#' 不拼进路径，其余接父级 basePath */
export const resolveMenuPath = (routePath: string, basePath = ''): string => {
  const raw = String(routePath || '');
  if (isExternal(raw)) return raw;
  if (isExternal(basePath)) return basePath;
  if (raw.startsWith('/')) return getNormalPath(raw);
  return getNormalPath(`${basePath}/${raw}`);
};

/** 小组唯一索引：不能是 URL 路径（避免撞页面路由或被当 activeMenu） */
export const groupIndex = (basePath: string, item: SidebarMenuItem, fallbackIndex = 0): string =>
  `group:${basePath || item.parentPath || ''}:${String(item.meta?.title || item.name || fallbackIndex)}`;

/** 统计小组内可见条目数（递归含嵌套小组的叶子与 L 标签不计为页面） */
export const countGroupItems = (items?: SidebarMenuItem[]): number => {
  if (!Array.isArray(items)) return 0;
  return items.reduce((sum, child) => {
    if (!child || child.hidden) return sum;
    if (isLabelItem(child)) return sum;
    if (child.children?.length) return sum + countGroupItems(child.children);
    return sum + 1;
  }, 0);
};

/** 某个 el-menu 索引（叶子完整路径）对应的路由树祖先展开链（父在前、子在后） */
const matchChain = (routes: SidebarMenuItem[], target: string, basePath: string): string[] | null => {
  for (const item of routes) {
    if (!item || item.hidden || isLabelItem(item)) continue;
    const rawPath = String(item.path || '');
    const isHash = rawPath === '#';
    const selfPath = isHash ? basePath : resolveMenuPath(rawPath, basePath);
    if (!item.children?.length) {
      if (!isHash && selfPath === target) return [];
      continue;
    }
    const sub = matchChain(item.children, target, isHash ? basePath : selfPath);
    if (sub !== null) {
      const selfIndex = isHash ? groupIndex(basePath, item) : selfPath;
      return [selfIndex, ...sub];
    }
  }
  return null;
};

export const findAncestorChain = (routes: SidebarMenuItem[], activePath: string, basePath = ''): string[] =>
  matchChain(routes, String(activePath || '').split('?')[0], basePath) || [];

/** 判断路径只用得到 path / children 两项：完整路由树、测试里的精简树都能传 */
type MenuPathLike = { path?: string; children?: readonly MenuPathLike[] };

/** 在菜单路由树里判断是否存在指向 targetPath 的叶子页面（含隐藏页；后端已按权限过滤） */
export const hasMenuRoutePath = (routes: ReadonlyArray<MenuPathLike>, targetPath: string, basePath = ''): boolean => {
  const join = (base: string, p: string) => getNormalPath(p.startsWith('/') ? p : `${base}/${p}`);
  for (const item of routes || []) {
    if (!item) continue;
    const isHash = item.path === '#';
    const full = isExternal(String(item.path || '')) ? String(item.path) : isHash ? basePath : join(basePath, String(item.path || ''));
    if ((!item.children || !item.children.length) && full === targetPath && !isHash) return true;
    if (item.children?.length && hasMenuRoutePath(item.children, targetPath, full)) return true;
  }
  return false;
};

export const findMenuItemByPath = (routes: SidebarMenuItem[], fullPath: string, basePath = ''): SidebarMenuItem | null => {
  const target = getNormalPath(fullPath);
  for (const item of routes) {
    if (!item || item.hidden || isLabelItem(item)) continue;
    const isHash = item.path === '#';
    const selfPath = isHash ? basePath : resolveMenuPath(String(item.path || ''), basePath);
    if (!isHash && !item.children?.length && getNormalPath(selfPath) === target) return item;
    if (item.children?.length) {
      const hit = findMenuItemByPath(item.children, target, isHash ? basePath : selfPath);
      if (hit) return hit;
    }
  }
  return null;
};

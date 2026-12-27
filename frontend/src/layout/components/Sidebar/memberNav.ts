import type { RouteRecordRaw } from 'vue-router';
import { NavTypeEnum } from '@/enums/NavTypeEnum';
import { findMenuItemByPath, type SidebarMenuItem } from './sidebarMenu';

export interface MemberNavGroup {
  key: string;
  title: string;
  /** 侧栏分组图标：现有 svg 图标名（assets/icons/svg/<icon>.svg），与后台菜单图标体系一致 */
  icon: string;
  paths: string[];
}

/**
 * 成员轻量侧栏（拍板 Q7-1）：只把已有权限的真实页面按 3 组重排显示，
 * 不改权限串、不增删后端路由；查不到的页跳过，空组不显示。
 */
export const MEMBER_NAV_GROUPS: readonly MemberNavGroup[] = [
  {
    key: 'work',
    title: '我的工作',
    icon: 'my-task',
    paths: ['/smartdock/todo', '/smartdock/my-notice', '/smartdock/dashboard']
  },
  {
    key: 'usage',
    title: '用量',
    icon: 'money',
    paths: ['/tenant/ai-usage']
  },
  {
    key: 'notice',
    title: '公告与帮助',
    icon: 'notification',
    paths: ['/system/announcement', '/system/changelog']
  }
];

/** 仅当用户只有 member 角色（不同时持有管理/其它角色）时走成员轻量侧栏 */
export const isMemberOnly = (roles?: readonly string[] | null): boolean => {
  const list = Array.isArray(roles) ? roles : [];
  return list.includes('member') && list.length === 1;
};

/** 成员页在轻量侧栏里所属的小组名（面包屑父级同口径，找不到返回 undefined） */
export const memberGroupTitleForPath = (path: string): string | undefined => {
  const normalized = String(path || '').replace(/\/+$/, '') || '/';
  return MEMBER_NAV_GROUPS.find((g) => g.paths.includes(normalized))?.title;
};

export const buildMemberSidebarRoutes = (sidebarRouters: RouteRecordRaw[]): RouteRecordRaw[] => {
  const source = (sidebarRouters || []) as SidebarMenuItem[];
  const groups: RouteRecordRaw[] = [];
  for (const spec of MEMBER_NAV_GROUPS) {
    const children: RouteRecordRaw[] = [];
    for (const path of spec.paths) {
      const found = findMenuItemByPath(source, path);
      if (found) {
        children.push({ ...found, path, children: undefined, redirect: undefined, hidden: false });
      }
    }
    if (!children.length) continue;
    groups.push({
      path: '#',
      name: `MemberNav${spec.key}`,
      alwaysShow: true,
      meta: { title: spec.title, icon: spec.icon, menuType: 'M' },
      children
    } as unknown as RouteRecordRaw);
  }
  return groups;
};

export const getSidebarRoutersForUser = (sidebarRouters: RouteRecordRaw[], roles?: readonly string[] | null): RouteRecordRaw[] =>
  isMemberOnly(roles) ? buildMemberSidebarRoutes(sidebarRouters) : sidebarRouters;

/**
 * 成员轻量后台只保留左侧菜单：TOP/MIX 的顶部菜单与侧栏子集联动尚未接成员 6 页口径，
 * 成员切过去会绕过 memberNav 或得到空侧栏，因此对 member 单角色一律按 LEFT 渲染。
 */
export const resolveNavType = (navType: NavTypeEnum, roles?: readonly string[] | null): NavTypeEnum =>
  isMemberOnly(roles) ? NavTypeEnum.LEFT : navType;

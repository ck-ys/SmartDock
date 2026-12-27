import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { RouteRecordRaw } from 'vue-router';
import { buildCommandItems, collectCommandItems, dedupeCommandItems } from './commandItems';
import { getSidebarRoutersForUser } from '@/layout/components/Sidebar/memberNav';

const sampleRoutes = (): RouteRecordRaw[] =>
  [
    { path: '/index', meta: { title: '首页' } },
    {
      path: '/system',
      meta: { title: '系统', menuType: 'M' },
      children: [
        { path: '#', meta: { title: '后台管理', menuType: 'M' }, alwaysShow: true, children: [
          { path: 'user', meta: { title: '用户管理', menuType: 'C' } },
          { path: 'user-auth/role/:userId', hidden: true, meta: { title: '分配角色详情' } }
        ] },
        { path: '#', meta: { title: '文字分隔', menuType: 'L' } },
        { path: 'oss', meta: { title: '文件管理', menuType: 'C' } },
        { path: 'oss-config/index', hidden: true, meta: { title: '文件配置管理', menuType: 'C' } },
        { path: 'notice', hidden: true, meta: { title: '通知公告', menuType: 'C' } },
        { path: 'role-auth/user/:roleId', hidden: true, meta: { title: '分配用户', menuType: 'C' } },
        { path: 'settings', hidden: true, meta: { title: '部署形态', menuType: 'C' } },
        { path: 'announcement', meta: { title: '公告', menuType: 'C' } },
        { path: 'changelog', meta: { title: '更新日志', menuType: 'C' } }
      ]
    },
    {
      path: '/ai',
      meta: { title: 'AI 助手', menuType: 'M' },
      children: [
        { path: 'memory', meta: { title: '记忆', menuType: 'C' } },
        { path: 'assistant-caps', hidden: true, meta: { title: '能力中心隐藏入口' } },
        { path: 'audit', hidden: true, meta: { title: '写操作审计', menuType: 'C' } },
        { path: 'conversion', hidden: true, meta: { title: '文档转换', menuType: 'C' } }
      ]
    },
    {
      path: '/tenant',
      meta: { title: '平台运营', menuType: 'M' },
      children: [{ path: 'ai-usage', meta: { title: '用量与成本', menuType: 'C' } }]
    }
  ] as unknown as RouteRecordRaw[];

describe('CommandPalette 扁平化 collectCommandItems（Q5-1）', () => {
  it('包含隐藏的 C 页面（文件配置/通知公告/写操作审计/文档转换/部署形态），路径拼接正确', () => {
    const items = collectCommandItems(sampleRoutes());
    const byTitle = Object.fromEntries(items.map((i) => [i.title, i]));
    expect(byTitle['文件配置管理'].path).toBe('/system/oss-config/index');
    expect(byTitle['通知公告'].path).toBe('/system/notice');
    expect(byTitle['写操作审计'].path).toBe('/ai/audit');
    expect(byTitle['文档转换'].path).toBe('/ai/conversion');
    expect(byTitle['部署形态'].path).toBe('/system/settings');
    expect(byTitle['文件配置管理'].group).toBe('系统');
  });

  it('跳过 L 标签与 # 分组本身，不把 # 拼进子项路径；带 :param 详情页不生成通用入口', () => {
    const items = collectCommandItems(sampleRoutes());
    const titles = items.map((i) => i.title);
    expect(titles).not.toContain('文字分隔');
    expect(titles).not.toContain('后台管理');
    expect(titles).not.toContain('分配角色详情');
    expect(titles).not.toContain('分配用户');
    expect(items.every((i) => !i.path.includes('#'))).toBe(true);
    expect(items.find((i) => i.title === '用户管理')?.path).toBe('/system/user');
    expect(items.find((i) => i.title === '用户管理')?.group).toBe('系统');
  });

  it('dedupeCommandItems 按 path 去重；成员经 memberNav 过滤后只搜到成员页', () => {
    const items = dedupeCommandItems([
      ...collectCommandItems(sampleRoutes()),
      { path: '/system/notice', title: '通知公告副本', group: '', haystack: '' }
    ]);
    expect(items.filter((i) => i.path === '/system/notice')).toHaveLength(1);

    const memberItems = collectCommandItems(getSidebarRoutersForUser(sampleRoutes(), ['member']));
    expect(memberItems.map((i) => i.path).sort()).toEqual(['/system/announcement', '/system/changelog', '/tenant/ai-usage'].sort());
  });

  it('buildCommandItems：只认后端菜单树——首页与工作台单独补，常驻隐藏路由（工作台子页/首次启动/403/个人中心）搜不到', () => {
    const plain = buildCommandItems(sampleRoutes(), ['admin'], false).map((i) => i.path);
    expect(plain[0]).toBe('/index');
    expect(plain).not.toContain('/agent');
    const withWorkspace = buildCommandItems(sampleRoutes(), ['admin'], true).map((i) => i.path);
    expect(withWorkspace[withWorkspace.length - 1]).toBe('/agent');
    for (const leak of ['/agent/automation', '/agent/settings', '/bootstrap', '/403', '/user/profile', '/review-task']) {
      expect(withWorkspace).not.toContain(leak);
    }
  });

  it('buildCommandItems：成员只搜成员页（不含首页），有工作台权限才多一条工作台', () => {
    const paths = (canUseWorkspace: boolean) => buildCommandItems(sampleRoutes(), ['member'], canUseWorkspace).map((i) => i.path);
    expect(paths(false).sort()).toEqual(['/system/announcement', '/system/changelog', '/tenant/ai-usage'].sort());
    expect(paths(true)).toContain('/agent');
  });

  it('外链菜单不被 :param 过滤误伤（https:// 自带冒号）', () => {
    const items = collectCommandItems([{ path: 'https://docs.example.com/x', meta: { title: '帮助文档', menuType: 'C' } }] as unknown as RouteRecordRaw[]);
    expect(items.map((i) => i.path)).toEqual(['https://docs.example.com/x']);
  });

  it('组件接线守卫：面板与顶栏搜索都只认 getTopbarRoutes()（后端菜单树），不喂合并了常驻路由的 getDefaultRoutes / 侧栏树，也不再跳过 hidden', () => {
    const palette = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
    const search = readFileSync(resolve(__dirname, '../../layout/components/TopBar/search.vue'), 'utf8');
    expect(palette).toContain('buildCommandItems(');
    expect(palette).toContain('buildCommandItems(permissionStore.getTopbarRoutes()');
    expect(palette).not.toContain('getDefaultRoutes()');
    expect(palette).not.toContain('getSidebarRoutes()');
    expect(palette).not.toContain('if (route.hidden)');
    expect(search).toContain('collectCommandItems(');
    expect(search).toContain('usePermissionStore().getTopbarRoutes()');
    expect(search).not.toContain('getDefaultRoutes()');
    expect(search).not.toContain('getSidebarRoutes()');
    expect(search).not.toContain('if (!r.hidden)');
  });
});

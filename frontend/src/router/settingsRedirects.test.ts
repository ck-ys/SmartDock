import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { legacySettingsRedirect, tenantMemoryRedirect } from './settingsRedirects';

const HERE = path.dirname(fileURLToPath(import.meta.url));

describe('设置旧地址兼容重定向（2026-12-18 大批次 2 Q8-1）', () => {
  it('/agent/caps?s=skills|tools|mcp|knowledge 重定向到设置页对应分节，并保留非敏感附加参数', () => {
    expect(legacySettingsRedirect('/agent/caps', { s: 'skills' })).toEqual({
      path: '/agent/settings',
      query: { s: 'skills' }
    });
    expect(legacySettingsRedirect('/agent/caps', { s: 'tools' })).toEqual({
      path: '/agent/settings',
      query: { s: 'tools' }
    });
    expect(legacySettingsRedirect('/agent/caps', { s: 'mcp' })).toEqual({
      path: '/agent/settings',
      query: { s: 'mcp' }
    });
    expect(legacySettingsRedirect('/agent/caps', { s: 'knowledge' })).toEqual({
      path: '/agent/settings',
      query: { s: 'knowledge' }
    });
    expect(legacySettingsRedirect('/agent/caps', { s: 'skills', skill: 'sk-1' })).toEqual({
      path: '/agent/settings',
      query: { s: 'skills', skill: 'sk-1' }
    });
    // 尾斜杠与非字符串值也按同一路径处理，值归一成字符串
    expect(legacySettingsRedirect('/agent/caps/', { s: 'tools', page: 2, flag: true })).toEqual({
      path: '/agent/settings',
      query: { s: 'tools', page: '2', flag: 'true' }
    });
  });

  it('重定向丢弃敏感参数（token / password / secret / cookie 等），不把隐私带到新地址', () => {
    expect(
      legacySettingsRedirect('/agent/caps', {
        s: 'skills',
        skill: 'sk-1',
        token: 'abc',
        access_token: 'xyz',
        password: 'p',
        secret: 's',
        api_key: 'k',
        cookie: 'c',
        authorization: 'Bearer x'
      })
    ).toEqual({
      path: '/agent/settings',
      query: { s: 'skills', skill: 'sk-1' }
    });
  });

  it('敏感参数判定不区分大小写；数组 query 取首个非空值、空数组丢弃', () => {
    expect(
      legacySettingsRedirect('/agent/caps', {
        s: 'skills',
        Token: 't',
        API_KEY: 'k',
        Cookie: 'c',
        Password: 'p',
        keep: ['x', 'y'],
        drop: []
      })
    ).toEqual({ path: '/agent/settings', query: { s: 'skills', keep: 'x' } });
  });

  it('/agent/deployment 保持独立页，不重定向进设置页', () => {
    expect(legacySettingsRedirect('/agent/deployment', { scope: 'tenant' })).toBeNull();
  });

  it('/agent/caps 的其它分节与空值不拦截（独立页原样承接，不 404）', () => {
    expect(legacySettingsRedirect('/agent/caps', { s: 'audit' })).toBeNull();
    expect(legacySettingsRedirect('/agent/caps', { s: 'memory' })).toBeNull();
    expect(legacySettingsRedirect('/agent/caps', {})).toBeNull();
    expect(legacySettingsRedirect('/agent/caps', { s: 'bogus' })).toBeNull();
    expect(legacySettingsRedirect('/agent/caps', undefined)).toBeNull();
    expect(legacySettingsRedirect('/agent/caps/', {})).toBeNull();
  });

  it('/agent/caps?s=automation 仍回工作台自动化页', () => {
    expect(legacySettingsRedirect('/agent/caps', { s: 'automation' })).toEqual({ path: '/agent/automation' });
    expect(legacySettingsRedirect('/agent/caps', { s: 'automation', token: 'x' })).toEqual({ path: '/agent/automation' });
  });

  it('一致性 P2-2：旧后台 /ai/assistant-caps 改道设置对应分节 / 自动化 / 概览页，并丢弃敏感参数', () => {
    expect(legacySettingsRedirect('/ai/assistant-caps', { s: 'skills' })).toEqual({
      path: '/agent/settings',
      query: { s: 'skills' }
    });
    expect(legacySettingsRedirect('/ai/assistant-caps', { s: 'tools', skill: 'sk-1' })).toEqual({
      path: '/agent/settings',
      query: { s: 'tools', skill: 'sk-1' }
    });
    expect(legacySettingsRedirect('/ai/assistant-caps', { s: 'mcp' })).toEqual({
      path: '/agent/settings',
      query: { s: 'mcp' }
    });
    expect(legacySettingsRedirect('/ai/assistant-caps', { s: 'memory', token: 'x' })).toEqual({
      path: '/agent/settings',
      query: { s: 'memory' }
    });
    expect(legacySettingsRedirect('/ai/assistant-caps', { s: 'automation' })).toEqual({ path: '/agent/automation' });
    expect(legacySettingsRedirect('/ai/assistant-caps', { s: 'audit' })).toEqual({
      path: '/ai/assistant-admin',
      query: { tab: 'ops' }
    });
    expect(legacySettingsRedirect('/ai/assistant-caps', {})).toEqual({ path: '/agent/caps' });
    expect(legacySettingsRedirect('/ai/assistant-caps/', { s: 'bogus', password: 'p' })).toEqual({ path: '/agent/caps' });
    // Q2.3：审计不再被改道去概览页 / 能力中心；菜单 11936 期望 remark 指向 /ai/assistant-audit
    expect(legacySettingsRedirect('/ai/assistant-audit', {})).toBeNull();
    expect(legacySettingsRedirect('/ai/assistant-audit', { s: 'audit' })).toBeNull();
  });

  it('全局导航守卫对 /ai/assistant-caps 调 legacySettingsRedirect 改道（旧六节管理页不再可达）', () => {
    const permission = fs.readFileSync(path.join(HERE, '../permission.ts'), 'utf8');
    expect(permission).toMatch(/import \{[^}]*legacySettingsRedirect[^}]*\} from '\.\/router\/settingsRedirects';/);
    expect(permission).toContain('const legacyCaps = legacySettingsRedirect(to.path, to.query);');
    expect(permission).toContain('return { path: legacyCaps.path, query: legacyCaps.query, replace: true };');
  });

  it('legacySettingsRedirect 不拦截 /ai/memory（它由 tenantMemoryRedirect 按权限处理）与 /user/profile?tab=resetPwd', () => {
    expect(legacySettingsRedirect('/ai/memory', {})).toBeNull();
    expect(legacySettingsRedirect('/user/profile', { tab: 'resetPwd' })).toBeNull();
    expect(legacySettingsRedirect('/agent/automation', {})).toBeNull();
    expect(legacySettingsRedirect('/agent/settings', { s: 'skills' })).toBeNull();
  });

  it('Q5 旧后台记忆链接 /ai/memory：无 smartdock:assistant:config 权限的成员去工作台设置记忆，有权限者留在后台', () => {
    const settingsTarget = { path: '/agent/settings', query: { s: 'memory' } };
    // 普通成员 / 只有个人记忆权限或菜单旧权限：一律去工作台设置
    expect(tenantMemoryRedirect('/ai/memory', [])).toEqual(settingsTarget);
    expect(tenantMemoryRedirect('/ai/memory', undefined)).toEqual(settingsTarget);
    expect(tenantMemoryRedirect('/ai/memory', ['smartdock:assistant:use', 'smartdock:assistant:memory:manage'])).toEqual(settingsTarget);
    expect(tenantMemoryRedirect('/ai/memory/', ['agentws:workspace:use'])).toEqual(settingsTarget);
    // 有租户配置权限或超管通配权限：留在 /ai/memory 新租户记忆页
    expect(tenantMemoryRedirect('/ai/memory', ['smartdock:assistant:config'])).toBeNull();
    expect(tenantMemoryRedirect('/ai/memory/', ['smartdock:assistant:config', 'smartdock:assistant:use'])).toBeNull();
    expect(tenantMemoryRedirect('/ai/memory', ['*:*:*'])).toBeNull();
    // 有权限但动态路由没有 /ai/memory（如 platform_admin 未授 11928）：也去工作台设置，不落 403
    expect(tenantMemoryRedirect('/ai/memory', ['*:*:*'], false)).toEqual(settingsTarget);
    expect(tenantMemoryRedirect('/ai/memory', ['smartdock:assistant:config'], false)).toEqual(settingsTarget);
    // 其它路径一律不动
    expect(tenantMemoryRedirect('/agent/settings', [])).toBeNull();
    expect(tenantMemoryRedirect('/ai/assistant-admin', [])).toBeNull();
  });

  it('permission.ts 在角色/权限加载后、404/403 判定前调 tenantMemoryRedirect', () => {
    const permission = fs.readFileSync(path.join(HERE, '../permission.ts'), 'utf8');
    expect(permission).toContain('tenantMemoryRedirect');
    const calls = [...permission.matchAll(/tenantMemoryRedirect\(to\.path, useUserStore\(\)\.permissions, hasMemoryRoute\(\)\)/g)];
    // 首登拉取分支 + 已登录分支各一处
    expect(calls).toHaveLength(2);
    expect(permission).toContain('function hasMemoryRoute(): boolean {');
    expect(permission).toContain("router.resolve('/ai/memory').matched.some((r) => r.path !== NOT_FOUND_ROUTE_PATH)");
    const addRouteAt = permission.indexOf('router.addRoute(route)');
    expect(calls[0]!.index).toBeGreaterThan(addRouteAt);
    const notFoundAt = permission.indexOf('last.path === NOT_FOUND_ROUTE_PATH');
    expect(notFoundAt).toBeGreaterThan(calls[1]!.index);
  });

  it('路由在 caps 路由上挂 beforeEnter 调旧地址重定向，旧能力中心组件与 deployment 独立路由都保留', () => {
    const router = fs.readFileSync(path.join(HERE, 'index.ts'), 'utf8');
    expect(router).toContain("import { legacySettingsRedirect } from './settingsRedirects'");
    expect(router).toContain("beforeEnter: (to) => legacySettingsRedirect('/agent/caps', to.query) ?? true");
    expect(router).toMatch(/path: 'deployment',\s*component: \(\) => import\('@\/views\/smartdock\/agent\/deployment\/index\.vue'\)/);
    expect(router).toMatch(/path: 'caps',\s*component: \(\) => import\('@\/views\/smartdock\/assistant\/caps\/index\.vue'\)/);
    expect(router).not.toMatch(/path: 'deployment',\s*redirect: \(to\) => legacySettingsRedirect/);
    expect(router).not.toMatch(/path: 'caps',\s*redirect: \(to\) => legacySettingsRedirect/);
  });
});

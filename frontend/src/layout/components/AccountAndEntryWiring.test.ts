import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { hasMenuRoutePath } from '@/layout/components/Sidebar/sidebarMenu';

const readRoot = (rel: string) => readFileSync(resolve(__dirname, '../..', rel), 'utf8');

describe('账号菜单、AppMain、公告入口与路由兜底（Q5-1 / Q1-1）', () => {
  it('AppMain 不再渲染顶部 DefaultPwdNotice 横幅', () => {
    const src = readRoot('layout/components/AppMain.vue');
    expect(src).not.toContain('DefaultPwdNotice');
  });

  it('UserMenu 含默认密码提醒与部署形态入口，跳转地址正确', () => {
    const src = readRoot('components/UserMenu/index.vue');
    expect(src).toContain('账号仍用默认密码 · 去修改');
    expect(src).toContain('部署形态');
    expect(src).toContain("command=\"resetPwd\"");
    expect(src).toContain("command=\"deploy\"");

    const composable = readRoot('composables/useAccountMenu.ts');
    expect(composable).toContain("router.push('/system/settings')");
    expect(composable).toContain("router.push('/user/profile?tab=resetPwd')");
    expect(composable).toContain('showDefaultPwdNotice');
    expect(composable).toContain("hasMenuRoutePath(permissionStore.getSidebarRoutes(), '/system/settings')");
  });

  it('hasMenuRoutePath 按真实菜单树判断部署形态，不因其它页或 # 分组误判', () => {
    const routes = [
      { path: '/system', children: [{ path: 'settings', meta: { title: '部署形态' } }] },
      { path: '/', children: [{ path: '/agent', meta: { title: '工作台' } }] }
    ];
    expect(hasMenuRoutePath(routes, '/system/settings')).toBe(true);
    const withoutDeploy = [{ path: '/ai', children: [{ path: 'memory' }] }];
    expect(hasMenuRoutePath(withoutDeploy, '/system/settings')).toBe(false);
  });

  it('公告页头给有 system:notice:list 权限者「发布 / 管理」按钮，详情页不重复', () => {
    const src = readRoot('views/smartdock/announcement/index.vue');
    expect(src).toContain(`v-hasPermi="['system:notice:list']"`);
    expect(src).toContain('发布 / 管理');
    expect(src).toContain("const NOTICE_MANAGE_ROUTE = '/system/announcement-manage'");
    expect(src).toContain('hasMenuRoutePath(routes, NOTICE_MANAGE_ROUTE) ? NOTICE_MANAGE_ROUTE : LEGACY_NOTICE_MANAGE_ROUTE');
    const articleSection = src.slice(src.indexOf('<article v-else-if="active"'));
    expect(articleSection).not.toContain('发布 / 管理');
  });

  it('旧通知地址重定向到 /smartdock/my-notice（不再指向不存在的 /system/my-notice）', () => {
    const router = readRoot('router/index.ts');
    const matches = router.match(/path: '\/(?:smartdock\/)?notice', redirect: '[^']+'/g) || [];
    expect(matches).toHaveLength(2);
    expect(matches[0]).toBe("path: '/notice', redirect: '/smartdock/my-notice'");
    expect(matches[1]).toBe("path: '/smartdock/notice', redirect: '/smartdock/my-notice'");
    expect(router).not.toContain('/system/my-notice');
  });

  it('工作台 /agent 顶栏下的 DefaultPwdNotice 保留不动', () => {
    const agentPage = readRoot('views/smartdock/agent/index.vue');
    expect(agentPage).toContain('<DefaultPwdNotice');
  });

  it('文件管理页含文件管理/文件配置页签并复用 config.vue，旧跳转按钮改为切页签', () => {
    const oss = readRoot('views/system/oss/index.vue');
    expect(oss).toContain('label="文件管理"');
    expect(oss).toContain('label="文件配置"');
    expect(oss).toContain("import OssConfigPanel from './config.vue'");
    expect(oss).not.toContain("router.push('/system/oss-config/index')");
  });
});

describe('阻断入口未配置空态（应用监控 / 任务调度中心）', () => {
  it.each([
    ['monitor/admin/index.vue', 'VITE_APP_MONITOR_ADMIN', '应用监控'],
    ['monitor/snailjob/index.vue', 'VITE_APP_SNAILJOB_ADMIN', '任务调度中心']
  ])('%s：无地址时不渲染 iframe、显示未接入说明，有地址才挂 iframe', (file, envKey, title) => {
    const src = readRoot(`views/${file}`);
    expect(src).toContain(title);
    expect(src).toContain('未接入');
    expect(src).toContain(`import.meta.env.${envKey}`);
    expect(src).toContain('<i-frame');
    expect(src).toMatch(/<i-frame[\s\S]*?\/>[\s\S]*?<el-empty v-else/);
    expect(src).toContain('v-if="url"');
  });

  it('任务调度中心空态给出真实下一步：联系部署管理员配置地址，不写假「去配置」', () => {
    const src = readRoot('views/monitor/snailjob/index.vue');
    expect(src).toContain('当前部署未接入任务调度中心；请联系部署管理员配置地址。');
    expect(src).not.toContain('配置对应地址后，控制台会在这里打开。');
    expect(src).not.toContain('去配置');
  });

  it.each(['.env.development', '.env.production'])('%s 两个监控地址默认置空', (envFile) => {
    const env = readFileSync(resolve(__dirname, '../../..', envFile), 'utf8');
    expect(env).toMatch(/VITE_APP_MONITOR_ADMIN\s*=\s*''/);
    expect(env).toMatch(/VITE_APP_SNAILJOB_ADMIN\s*=\s*''/);
  });
});

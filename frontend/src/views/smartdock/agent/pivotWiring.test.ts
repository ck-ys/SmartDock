import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import type { ModuleKey, ModuleVo } from '@/api/smartdock/module';
import { AGENT_PATH, BACKEND_HOME_PATH, hasBackendMenus, landingPath } from '@/utils/workspaceNav';
import { extraBadges } from './modules/moduleActions';

/**
 * 平台转向两处「传错了对象」的接线守卫（2026-12-14，vue-tsc 抓到；当时 vite build 与 vitest 全绿）
 *
 *   1. 「进入企业后台」取的是权限 store 的 `defaultRoutes`——那一份是「前端常量路由 + 后端菜单」
 *      拼起来的，首页 / 个人中心永远在里面，于是「一个后台菜单都没有的人看不到这个按钮」形同虚设。
 *      应取 `getTopbarRoutes()`（后端按权限下发的菜单树）。
 *   2. 模块目录页把目录对象（`catalog`，里面没有 `modules`）传给了 `extraBadges`——
 *      判断「对方开没开」时拿不到列表，全按关处理，开着的模块只要有可选集成就被标「降级」。
 *
 * 两处都写在 .vue 的 script 里，纯函数单测够不着，这里直接读源码钉住「传的是什么」；
 * 再各配一条行为断言，说明传错了会是什么后果。
 */

const HERE = path.dirname(fileURLToPath(import.meta.url));
const AGENT_INDEX = path.join(HERE, 'index.vue');
const MODULES_INDEX = path.join(HERE, 'modules', 'index.vue');
const ERROR_403 = path.join(HERE, '..', '..', 'error', '403.vue');

type CatalogArg = Parameters<typeof extraBadges>[1];

function moduleOf(moduleKey: ModuleKey, over: Partial<ModuleVo> = {}): ModuleVo {
  return {
    moduleKey,
    label: moduleKey,
    enabled: false,
    dependsOn: [],
    optionalIntegrations: [],
    breakers: [],
    ...over
  } as ModuleVo;
}

describe('「进入企业后台」入口的数据来源', () => {
  it('工作台壳取的是 topbar 路由，不是拼了常量路由的 defaultRoutes', () => {
    const source = fs.readFileSync(AGENT_INDEX, 'utf8');
    expect(source).toContain('hasBackendMenus(usePermissionStore().getTopbarRoutes())');
    expect(source).not.toContain('hasBackendMenus(usePermissionStore().defaultRoutes)');
  });

  it('传错了的后果：常量路由里有非隐藏项，拿 defaultRoutes 判就人人可见', () => {
    // 常量路由（首页 / 个人中心这些前端写死的）即使一条后台菜单都没有也在，而且不隐藏
    expect(hasBackendMenus([{ hidden: true }, { hidden: false }])).toBe(true);
    // 只看后端菜单：空的就是没有入口；全隐藏的也没有
    expect(hasBackendMenus([])).toBe(false);
    expect(hasBackendMenus([{ hidden: true }, { hidden: true }])).toBe(false);
  });
});

describe('模块目录页「降级 / 部署级熔断」徽标的数据来源', () => {
  it('传给 extraBadges 的是带 modules 的对象，不是目录对象 catalog', () => {
    const source = fs.readFileSync(MODULES_INDEX, 'utf8');
    expect(source).toContain('extraBadges(module, { modules: modules.value })');
    expect(source).not.toContain('extraBadges(module, catalog.value)');
  });

  it('传错了的后果：目录对象里没有 modules，画像开着也会把风控标成「降级」', () => {
    const profileOpen = moduleOf('profile', { enabled: true });
    const risk = moduleOf('risk', { enabled: true, optionalIntegrations: ['profile'] });

    const right = extraBadges(risk, { modules: [profileOpen, risk] });
    expect(right).toEqual([]);

    // 目录对象长这样：有 canEdit / editHint，就是没有 modules
    const wrong = extraBadges(risk, { canEdit: true, editHint: '' } as unknown as CatalogArg);
    expect(wrong.map((b) => b.text)).toEqual(['降级']);
  });
});

describe('403 页「返回首页」去哪', () => {
  it('走 landingPath（与路由守卫同一条落地规则），不写死旧后台首页', () => {
    const source = fs.readFileSync(ERROR_403, 'utf8');
    expect(source).toContain('router.push(landingPath(userStore.permissions))');
    expect(source).not.toContain("router.push('/index')");
  });

  it('写死了的后果：能用智能体的人「首页」是工作台，写死 /index 会把他送回旧后台', () => {
    const perms = ['agentws:workspace:use'];
    expect(landingPath(perms)).toBe(AGENT_PATH);
    expect(landingPath(perms)).not.toBe(BACKEND_HOME_PATH);
    // 进不了智能体的人照旧回旧后台首页
    expect(landingPath(['smartdock:task:list'])).toBe(BACKEND_HOME_PATH);
  });
});

describe('根路径 = 默认首页：路由表与旧后台里的「回首页」要配合', () => {
  const SRC = path.join(HERE, '..', '..', '..');
  const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

  it('根路由记录不写 redirect：路由器的改道发生在守卫之前，写了「根路径落地」规则就不生效', () => {
    const source = read('router/index.ts').replace(/^\s*\/\/.*$/gm, ''); // 注释里会提到 redirect，先去掉
    const rootRecord = /path: '',\s*component: Layout,[\s\S]{0,400}?path: '\/index',/.exec(source);
    expect(rootRecord, '没找到根路由记录（path: "" + Layout + 子路由 /index）').toBeDefined();
    expect(rootRecord![0]).not.toMatch(/\bredirect\b/);
  });

  // 这三处以前靠「根路径自动改道到 /index」回本后台首页；根路径现在按人落地，必须写明去 /index
  it.each([
    ['切换单位后', 'composables/useTenantSwitch.ts'],
    ['页签全部关掉后', 'layout/components/TagsView/index.vue'],
    ['关闭当前页签后没有可回的页签', 'plugins/tab.ts']
  ])('%s：去本后台首页 /index，不走根路径', (_scene, rel) => {
    const source = read(rel);
    expect(source).toContain('router.push(BACKEND_HOME_PATH)');
    expect(source).not.toMatch(/router\.push\((['"])\/\1\)/);
  });
});

/**
 * 读图审查回修（2026-12-14 第二轮）：三处「成员看到的比该看的多 / 主操作被顶到屏幕外」。
 * 都是模板里的 v-if 与窄屏样式，纯函数够不着，读源码钉住；真机截图在 .workshop/evidence 里。
 */
describe('读图审查回修：只读视角与窄屏', () => {
  const SRC = path.join(HERE, '..', '..', '..');
  const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');
  const stripComments = (s: string) => s.replace(/<!--[\s\S]*?-->/g, '');

  it('模块页（成员）：「复制申请话术」只给没开启的模块，状态格不再重复一遍徽章', () => {
    const tpl = stripComments(read('views/smartdock/agent/modules/index.vue')).split('<style')[0];
    // 状态格 = 「开关（能改的人）/ 只读分支」二选一的那一格；只读分支从它自己的 <template v-else> 起
    const memberCell = /<div class="mod-cell mod-state-cell"[\s\S]*?<template v-else>([\s\S]*?)<\/template>/.exec(tpl);
    expect(memberCell, '没找到成员视角的状态格').toBeDefined();
    expect(memberCell![1]).toMatch(/<button v-if="!m\.enabled" class="mod-btn small"[^>]*>复制申请话术<\/button>/);
    expect(memberCell![1]).not.toMatch(/mod-badge/);
  });

  it('模块页：「关闭全部业务」只有能开关的人才看得到（成员留着一行灰按钮没有意义）', () => {
    const tpl = stripComments(read('views/smartdock/agent/modules/index.vue')).split('<style')[0];
    const bulk = /<button[^>]*@click="onCloseAll"[^>]*>/.exec(tpl);
    expect(bulk, '没找到「关闭全部业务」按钮').toBeDefined();
    expect(bulk![0]).toMatch(/v-if="canEdit"/);
    // 顶部提示条里「想一次关完，点『关闭全部业务』」是操作提示：按钮都不给看，提示也不该出现
    const tip = /<template v-if="canEdit">([^<]*关闭全部业务[^<]*)<\/template>/.exec(tpl);
    expect(tip, '提示条里没有包在 v-if="canEdit" 里的「关闭全部业务」那句').toBeDefined();
  });

  it('部署形态页（成员）：「降级检查」面板只给能改形态的人看——检查项里有租户数这类数字', () => {
    const tpl = stripComments(read('views/smartdock/agent/deployment/index.vue')).split('<style')[0];
    const section = /<section[^>]*class="dep-check"[^>]*>/.exec(tpl);
    expect(section, '没找到降级检查面板').toBeDefined();
    expect(section![0]).toMatch(/v-if="canChange"/);
    expect(tpl).toMatch(/<p v-else class="dep-ro-note">/);
  });

  it('首启向导窄屏：当前形态那张卡排最前（它的按钮就是主操作「保持不变，继续」）', () => {
    const style = read('components/SetupWizard/index.vue').split('<style')[1];
    const narrow = style.slice(style.indexOf('@media (max-width: 900px)'));
    expect(narrow, '没找到窄屏样式块').not.toBe('');
    const rule = /\.setup-opt\.is-current\s*\{[^}]*\}/.exec(narrow);
    expect(rule, '窄屏块里没有 .setup-opt.is-current 规则').toBeDefined();
    expect(rule![0]).toMatch(/order:\s*-1/);
  });

  it('关闭弹窗写明「关了会发生什么」，并提示原因已预填（预填的那句是真实值，不是占位符）', () => {
    const tpl = stripComments(read('views/smartdock/agent/modules/ReasonDialog.vue')).split('<style')[0];
    const impact = /<p v-if="!open" class="mod-reason-impact">([\s\S]*?)<\/p>/.exec(tpl);
    expect(impact, '没找到关闭后果说明').toBeDefined();
    expect(impact![1]).toMatch(/数据不删/);
    expect(impact![1]).toMatch(/重新打开/);
    expect(tpl).toMatch(/已替你填了一句原因/);
  });
});

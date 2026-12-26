import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 平台转向 Q4 修订（2026-12-14）：色板只属于智能体工作台——接线守卫。
 *
 * 现象（用户实测）：一进管理后台，画布 / 侧栏 / 主按钮全成了旧色板色。
 * 根因：色板挂在整站根节点 html[data-palette]，默认预设又是暖纸，Q4 施工把它做成了全站生效。
 * 口径：配色只优化智能体工作台，其它页面不动。
 *
 * 五个接点，断的都是「谁在什么时候调它」，纯函数单测够不着，这里读源码钉住：
 *   1. 首帧前（main.ts）：按当前地址判一次——冷启动直达后台页 / 登录页不会先按旧色板画一帧；
 *   2. 每次导航后（permission.ts afterEach）：发起同步；
 *   3. 新页面进场前（App.vue before-enter）：跨产品那一次在这里落地；
 *   4. 换色板（settings store）：仍走 applyPalette——人不在工作台时只记偏好不落页面；
 *   5. 色板选择器只在智能体设置页；旧后台「外观」抽屉恢复转向前原样（没有色板节）。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

const mainTs = read('main.ts');
const appVue = read('App.vue');
const permissionTs = read('permission.ts');
const settingsStore = read('store/modules/settings.ts');
const userStore = read('store/modules/user.ts');
const drawer = read('components/AppearanceDrawer/index.vue');
const providerLogo = read('components/ProviderLogo.vue');
const layoutSettings = read('layout/components/Settings/index.vue');
const agentSettings = read('views/smartdock/agent/settings.vue');
const paletteScss = read('assets/styles/theme-palettes.scss');

describe('首帧前：main.ts 按当前地址判一次', () => {
  it('挂载前同步一次，地址取自地址栏并去掉部署前缀，同时带上工作台主题', () => {
    const syncAt = mainTs.indexOf(
      'syncRoutePalette(pathWithinBase(window.location.pathname, router.options.history.base), readStoredPalette(), readStoredWorkbenchTheme())'
    );
    const mountAt = mainTs.indexOf("app.mount('#app')");
    expect(syncAt).toBeGreaterThan(-1);
    expect(mountAt).toBeGreaterThan(syncAt);
  });

  it('不再有「不看地址、直接按本机色板挂上」的旧写法（它会让冷启动的后台页先暖一帧）', () => {
    expect(mainTs).not.toContain('applyInitialPalette');
    expect(read('utils/theme.ts')).not.toContain('applyInitialPalette');
  });
});

describe('每次导航后：permission.ts 的 afterEach 发起同步', () => {
  const hookAt = permissionTs.indexOf('router.afterEach(');
  const hook = permissionTs.slice(hookAt);

  it('按「去的是不是工作台地址」+ 当前色板偏好 + 当前工作台主题发起', () => {
    expect(hookAt).toBeGreaterThan(-1);
    expect(hook).toMatch(/requestRoutePalette\(to\.path,\s*useSettingsStore\(\)\.palette,\s*useSettingsStore\(\)\.workbenchTheme\)/);
  });

  it('导航没走完（被取消 / 重复 / 被改道）不动——改道后的那次导航自己会同步', () => {
    expect(hook).toMatch(/if \(!failure\)\s*\{\s*requestRoutePalette\(/);
  });
});

describe('新页面进场前：App.vue 的过渡钩子把跨产品那一次落地', () => {
  it('顶层过渡挂了 before-enter，处理函数把当前色板偏好与工作台主题交给 flushRoutePalette', () => {
    expect(appVue).toMatch(/<transition name="shell-fade" mode="out-in" @before-enter="flushPalette">/);
    expect(appVue).toMatch(/function flushPalette\(\)\s*\{\s*flushRoutePalette\(settingsStore\.palette,\s*settingsStore\.workbenchTheme\);/);
  });
});

/**
 * 不变量守卫（审查 P2-4 第 1-3 条）：下面三组断言在 88e5de1f 之前就已成立，不是这次修复的检出器。
 * 它们防的是后人删掉共享接线、改坏服务端偏好优先级、或新增第二个写 data-palette 的地方——
 * 改坏必红，但对「这次改漏了」零检出；别把它们当成修复证据。
 */
describe('换色板：store 仍走 applyPalette，偏好照旧存服务端', () => {
  it('setPalette 里 applyPalette(value) 还在（人不在工作台时它只记偏好、不写属性）', () => {
    const setAt = settingsStore.indexOf('const setPalette = ');
    expect(settingsStore.slice(setAt, setAt + 600)).toContain('applyPalette(value)');
  });

  it('登录后按服务端偏好定色板的那段没动（用户选择 → 租户默认 → 包默认）', () => {
    expect(settingsStore).toContain('resolvePalettePreference(userPalette, tenantDefault)');
    expect(settingsStore).toContain('setPalette(resolved.palette)');
    expect(userStore).toContain('useSettingsStore().applyServerPalette(data.themePalette, data.themePaletteDefault)');
  });
});

describe('工作台主题：settings store 的读写与多标签页同步接线', () => {
  it('store 暴露 workbenchTheme 与 setWorkbenchTheme，切换走 applyWorkbenchTheme', () => {
    expect(settingsStore).toMatch(/const workbenchTheme = ref<WorkbenchTheme>\(\s*readStoredWorkbenchTheme\(\)\s*\);/);
    const setAt = settingsStore.indexOf('const setWorkbenchTheme = ');
    expect(setAt).toBeGreaterThan(-1);
    expect(settingsStore.slice(setAt, setAt + 400)).toContain('applyWorkbenchTheme(next)');
    const ret = settingsStore.slice(settingsStore.indexOf('\n  return {'));
    expect(ret).toMatch(/\bworkbenchTheme\b/);
    expect(ret).toMatch(/\bsetWorkbenchTheme\b/);
  });

  it('storage 事件监听 app-ws-theme 并同步（多标签页一致）', () => {
    expect(settingsStore).toContain('e.key === WORKBENCH_THEME_STORAGE_KEY');
    expect(settingsStore).toContain('syncWorkbenchThemeFromStorage');
  });

  it('旧 themeMode / dark / setThemeMode / setDark 语义未动', () => {
    expect(settingsStore).toContain('const themeMode = ref<ThemeMode>(readStoredThemeMode())');
    expect(settingsStore).toContain('const setThemeMode = (value: ThemeMode) =>');
    expect(settingsStore).toContain('const setDark = (value: boolean) =>');
  });
});

describe('写 data-palette 的地方只有一处', () => {
  it('全前端源码里 setAttribute(\'data-palette\') 只出现在 utils/theme.ts——别处不许自己往根节点挂', () => {
    const hits: string[] = [];
    const walk = (dir: string) => {
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        const full = path.join(dir, entry.name);
        if (entry.isDirectory()) {
          walk(full);
        } else if (/\.(ts|vue|js|mjs)$/.test(entry.name) && !/\.test\.(ts|js|mjs)$/.test(entry.name)) {
          if (fs.readFileSync(full, 'utf8').includes("setAttribute('data-palette'")) hits.push(path.relative(SRC, full).replace(/\\/g, '/'));
        }
      }
    };
    walk(SRC);
    expect(hits).toEqual(['utils/theme.ts']);
  });
});

describe('写 data-ws-theme 的地方只有一处', () => {
  // src 之外的唯一例外是 index.html 的首帧内联脚本（它跑在 bundle 之前，只能自己写），由 firstPaintTheme.test.ts 钉住
  it('src 下 setAttribute(\'data-ws-theme\') 只出现在 utils/theme.ts——路由作用域统一走 theme.ts', () => {
    const hits: string[] = [];
    const walk = (dir: string) => {
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        const full = path.join(dir, entry.name);
        if (entry.isDirectory()) {
          walk(full);
        } else if (/\.(ts|vue|js|mjs)$/.test(entry.name) && !/\.test\.(ts|js|mjs)$/.test(entry.name)) {
          if (fs.readFileSync(full, 'utf8').includes("setAttribute('data-ws-theme'")) hits.push(path.relative(SRC, full).replace(/\\/g, '/'));
        }
      }
    };
    walk(SRC);
    expect(hits).toEqual(['utils/theme.ts']);
  });
});

describe('恢复默认外观不漏工作台主题', () => {
  it('旧后台「重置配置」清 app-ws-theme；外观抽屉「恢复默认外观」走 store 的 resetWorkbenchTheme（存储与内存一起回默认）', () => {
    expect(layoutSettings).toContain('WORKBENCH_THEME_STORAGE_KEY');
    expect(layoutSettings).toContain('localStorage.removeItem(WORKBENCH_THEME_STORAGE_KEY)');
    // 抽屉不能只清存储：route 同步读的是 store 内存里的主题，不刷新直接回 /agent 会继续按旧主题渲染
    expect(drawer).not.toContain('localStorage.removeItem(WORKBENCH_THEME_STORAGE_KEY)');
    expect(drawer).toContain('settingsStore.resetWorkbenchTheme()');
    // store 里这个动作真的清键 + 同步内存（行为见 settings.workbenchTheme.test.ts）
    expect(settingsStore).toContain('localStorage.removeItem(WORKBENCH_THEME_STORAGE_KEY)');
    expect(settingsStore).toMatch(/const resetWorkbenchTheme = \(\) => \{[\s\S]*?workbenchTheme\.value = readStoredWorkbenchTheme\(\);/);
  });

  it('从存储同步主题的路径不写回存储（paintWorkbenchTheme），否则刚清掉的键又会被写回去', () => {
    const start = settingsStore.indexOf('const syncWorkbenchThemeFromStorage = () => {');
    const end = settingsStore.indexOf('\n  };', start);
    expect(start).toBeGreaterThan(-1);
    expect(settingsStore.slice(start, end)).toContain('paintWorkbenchTheme(next)');
    expect(settingsStore.slice(start, end)).not.toContain('applyWorkbenchTheme(');
  });
});

describe('ProviderLogo 按路由有效明暗选图标', () => {
  it('/agent 内跟工作台主题，不再只看全局 settingsStore.dark', () => {
    expect(providerLogo).toContain("import { isDarkForPath } from '@/utils/theme'");
    expect(providerLogo).toContain("import { useRoute } from 'vue-router'");
    expect(providerLogo).toContain('isDarkForPath(route?.path');
    expect(providerLogo).not.toContain('settingsStore.dark ?');
  });
});

describe('色板选择器只在智能体设置页', () => {
  it('旧后台「外观」抽屉：没有色板节，也不再往账号写色板（与转向前同一份内容）', () => {
    expect(drawer).not.toContain('dcs-appearance-palette');
    expect(drawer).not.toContain('色板');
    expect(drawer).not.toContain('updateThemePalette');
    expect(drawer).not.toContain('setPalette(');
    // 转向前那两句原文还在
    expect(drawer).toContain('浅色看表省力，深色夜间护眼；只换明暗，不动皮肤。');
    expect(drawer).toContain('选择会保存在本机浏览器，下次打开自动生效。');
  });

  it('智能体设置页：左栏有「外观」行，主区是工作台 5 套主题卡', () => {
    expect(agentSettings).toMatch(/\{ key: 'appearance', label: '外观', icon: '[a-z-]+', ready: true \}/);
    expect(agentSettings).toContain(`v-else-if="section === 'appearance'"`);
    expect(agentSettings).toContain('aria-label="外观"');
    expect(agentSettings).toContain("from './appearancePresets'");
    expect(agentSettings).toContain('WORKBENCH_THEME_OPTIONS');
    expect(agentSettings).not.toContain('THEME_MODE_OPTIONS');
    expect(agentSettings).not.toContain('themeModeOptionOf');
    expect(agentSettings).not.toContain('setThemeMode');
    expect(agentSettings).toContain('workbenchTheme');
    expect(agentSettings).toContain('setWorkbenchTheme');
    expect(agentSettings).toContain('data-ws-theme-option');
    expect(agentSettings).toContain('aria-label="工作台主题"');
    expect(agentSettings).not.toContain('PRESET_OPTIONS');
    expect(agentSettings).not.toContain('followTenantPalette');
    expect(agentSettings).not.toContain('updateThemePalette');
    expect(agentSettings).toContain("appearance: '外观'");
    expect(agentSettings).toContain("type SectionKey = 'general' | 'model' | 'appearance' | 'memory' | 'security' | 'tenant'");
  });

  it('设置页写明 5 套主题只作用于工作台与本机，且不再有暖纸 / 冷灰预设与跟随单位行', () => {
    expect(agentSettings).toContain('工作台提供 5 套外观主题，切换后立即生效；只影响智能体工作台，企业后台与登录页不跟随。');
    expect(agentSettings).toContain('主题选择只保存在本机浏览器，不写入账号。');
    const noComments = agentSettings.replace(/\/\*[\s\S]*?\*\//g, '').replace(/<!--[\s\S]*?-->/g, '');
    expect(noComments).not.toContain('暖纸');
    expect(noComments).not.toContain('冷灰');
    expect(noComments).not.toContain('跟随单位默认');
    expect(noComments).not.toContain('工作台固定 ZCode 配色');
    expect(noComments).not.toContain('主题可选跟随系统、浅色或深色');
  });

  it('设置页有「账号与安全」分节：默认密码提醒开关与修改密码入口', () => {
    expect(agentSettings).toContain("key: 'security', label: '账号与安全'");
    expect(agentSettings).toContain('data-set-row="default-pwd-reminder"');
    expect(agentSettings).toContain('restoreDefaultPwdPrompt');
    expect(agentSettings).toContain('dismissDefaultPwdPromptForever');
  });
});

/**
 * 不变量守卫（审查 P2-4 第 4 条）：只扫 theme-palettes.scss 的顶层规则。
 * 护栏只有三种合法起头，其余一律算「可能染到工作台以外」：
 *   - html[data-palette='zcode']…：ZCode 令牌与工作台专属修补（旧后台没有这个属性）；
 *   - body .agent-ws …：与选哪套色板无关、但只在工作台根节点里生效的修补（旧后台没有 .agent-ws）。
 * 改前改后都绿——它防的是后人新增无护栏的顶层规则，不是本次修复的检出器；
 * 把规则挪出本文件或写 @media 包一层它都抓不到（已知边界）。
 */
describe('样式表：顶层规则要么挂在色板属性下、要么只作用在工作台根节点', () => {
  it('没有无护栏的顶层选择器——工作台以外的页面既没有 data-palette、也没有 .agent-ws，一条都不生效', () => {
    const selectorLines = paletteScss.split(/\r?\n/).filter((ln) => /^[^\s/*][^{]*\{\s*$/.test(ln));
    expect(selectorLines.length).toBeGreaterThan(8);
    const guarded = (ln: string) =>
      ln.startsWith("html[data-palette='zcode']") ||
      ln.startsWith('body .agent-ws ');
    const stray = selectorLines.filter((ln) => !guarded(ln));
    expect(stray).toEqual([]);
  });
});

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  applyPalette,
  applyThemeMode,
  applyWorkbenchTheme,
  DEFAULT_WORKBENCH_THEME,
  flushRoutePalette,
  isDarkForPath,
  isWorkbenchDark,
  normalizePalette,
  normalizeWorkbenchTheme,
  PALETTE_STORAGE_KEY,
  paintWorkbenchTheme,
  paletteAttrFor,
  readStoredThemeMode,
  readStoredWorkbenchTheme,
  requestRoutePalette,
  resolveDarkForMode,
  ROUTE_PALETTE_FALLBACK_MS,
  syncRoutePalette,
  WORKBENCH_THEME_STORAGE_KEY,
  WORKBENCH_THEME_VALUES,
  writeStoredWorkbenchTheme
} from './theme';

/**
 * 2026-12-15 ZCode 配色 Q3-1：工作台固定 ZCode 色板；全局明暗三选一（跟随系统 / 浅色 / 深色）只服务旧后台与登录页。
 * 色板只属于智能体工作台——/agent 及其子路由挂 data-palette='zcode'，其余页面不挂。
 * 2026-12-26：工作台另有 5 套外观主题（WorkbenchTheme），见下方「工作台 5 套主题」用例。
 */
describe('paletteAttrFor：哪些页面挂色板', () => {
  it('智能体工作台的页面：挂 zcode', () => {
    expect(paletteAttrFor('/agent', 'zcode')).toBe('zcode');
    expect(paletteAttrFor('/agent/settings', 'zcode')).toBe('zcode');
    expect(paletteAttrFor('/agent/automation', 'zcode')).toBe('zcode');
    expect(paletteAttrFor('/agent/caps', 'zcode')).toBe('zcode');
  });

  it('旧企业后台的页面：不挂——保持原样', () => {
    for (const p of ['/index', '/tenant/ai-config', '/system/user', '/403', '/user/profile', '/ai/assistant']) {
      expect(paletteAttrFor(p, 'zcode'), p).toBeNull();
    }
  });

  it('登录页与其它整屏页：不挂', () => {
    for (const p of ['/login', '/register', '/bootstrap', '/agreement/user', '/401', '/404', '/', '']) {
      expect(paletteAttrFor(p, 'zcode'), p).toBeNull();
    }
  });

  it('旧值 warm / cool 与非法值一律归一化成 zcode', () => {
    expect(normalizePalette(undefined)).toBe('zcode');
    expect(normalizePalette(null)).toBe('zcode');
    expect(normalizePalette('warm')).toBe('zcode');
    expect(normalizePalette('cool')).toBe('zcode');
    expect(normalizePalette('navy')).toBe('zcode');
  });
});

describe('全局明暗三选一纯函数（旧后台 / 登录页用）', () => {
  const mem = new Map<string, string>();
  const storage = {
    getItem: (k: string) => mem.get(k) ?? null,
    setItem: (k: string, v: string) => void mem.set(k, String(v)),
    removeItem: (k: string) => void mem.delete(k),
    clear: () => mem.clear()
  };
  beforeEach(() => {
    mem.clear();
    vi.stubGlobal('localStorage', storage);
  });
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('默认浅色；旧 useDarkKey=dark 迁移为深色', () => {
    localStorage.clear();
    expect(readStoredThemeMode()).toBe('light');
    localStorage.setItem('useDarkKey', 'dark');
    expect(readStoredThemeMode()).toBe('dark');
  });

  it('app-theme-mode 优先于旧键', () => {
    localStorage.setItem('useDarkKey', 'dark');
    localStorage.setItem('app-theme-mode', 'system');
    expect(readStoredThemeMode()).toBe('system');
  });

  it('resolveDarkForMode：深色恒暗、浅色恒亮、跟随系统看系统偏好', () => {
    vi.stubGlobal('window', { matchMedia: () => ({ matches: true }) });
    expect(resolveDarkForMode('light')).toBe(false);
    expect(resolveDarkForMode('dark')).toBe(true);
    expect(resolveDarkForMode('system')).toBe(true);
    vi.stubGlobal('window', { matchMedia: () => ({ matches: false }) });
    expect(resolveDarkForMode('system')).toBe(false);
  });
});

/**
 * 2026-12-26 工作台 5 套主题（超级计划 C1）：枚举、默认值、旧偏好迁移与持久化。
 */
describe('工作台 5 套主题：枚举、默认值、迁移与持久化', () => {
  const mem = new Map<string, string>();
  const storage = {
    getItem: (k: string) => mem.get(k) ?? null,
    setItem: (k: string, v: string) => void mem.set(k, String(v)),
    removeItem: (k: string) => void mem.delete(k),
    clear: () => mem.clear()
  };
  beforeEach(() => {
    mem.clear();
    vi.stubGlobal('localStorage', storage);
  });
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('存储键、默认值与 5 个合法值顺序固定', () => {
    expect(WORKBENCH_THEME_STORAGE_KEY).toBe('app-ws-theme');
    expect(DEFAULT_WORKBENCH_THEME).toBe('orig-light');
    expect([...WORKBENCH_THEME_VALUES]).toEqual(['orig-light', 'orig-dark', 'scheme-1', 'scheme-2', 'scheme-3']);
  });

  it('normalizeWorkbenchTheme：合法值原样返回，非法 / 缺失一律 orig-light', () => {
    for (const v of WORKBENCH_THEME_VALUES) expect(normalizeWorkbenchTheme(v)).toBe(v);
    for (const v of [undefined, null, '', 'dark', 'light', 'system', 'warm', 'zcode', 1, {}]) {
      expect(normalizeWorkbenchTheme(v), String(v)).toBe('orig-light');
    }
  });

  it('isWorkbenchDark：只有 orig-dark 是深色', () => {
    expect(isWorkbenchDark('orig-dark')).toBe(true);
    for (const v of ['orig-light', 'scheme-1', 'scheme-2', 'scheme-3'] as const) {
      expect(isWorkbenchDark(v), v).toBe(false);
    }
  });

  it('isDarkForPath：/agent 看工作台主题，其它页看全局明暗（ProviderLogo 用）', () => {
    // 工作台深色 + 全局浅色：图标要按深色选
    expect(isDarkForPath('/agent', 'orig-dark', false)).toBe(true);
    expect(isDarkForPath('/agent/settings', 'orig-dark', false)).toBe(true);
    // 工作台浅色 + 全局深色：图标仍按浅色选
    expect(isDarkForPath('/agent', 'scheme-1', true)).toBe(false);
    expect(isDarkForPath('/agent', 'orig-light', true)).toBe(false);
    // 非工作台页面不受工作台主题影响
    expect(isDarkForPath('/index', 'orig-dark', false)).toBe(false);
    expect(isDarkForPath('/index', 'orig-light', true)).toBe(true);
    expect(isDarkForPath('/login', 'scheme-3', true)).toBe(true);
  });

  it('新键有值：按新键读回 5 个值', () => {
    for (const v of WORKBENCH_THEME_VALUES) {
      localStorage.setItem(WORKBENCH_THEME_STORAGE_KEY, v);
      expect(readStoredWorkbenchTheme()).toBe(v);
    }
  });

  it('新键缺失：旧 app-theme-mode=dark 迁到 orig-dark，其它旧值迁到 orig-light', () => {
    expect(readStoredWorkbenchTheme()).toBe('orig-light');
    localStorage.setItem('app-theme-mode', 'light');
    expect(readStoredWorkbenchTheme()).toBe('orig-light');
    localStorage.setItem('app-theme-mode', 'system');
    expect(readStoredWorkbenchTheme()).toBe('orig-light');
    localStorage.setItem('app-theme-mode', 'dark');
    expect(readStoredWorkbenchTheme()).toBe('orig-dark');
  });

  it('新键缺失：只存过旧 useDarkKey=dark 的老用户也迁到 orig-dark', () => {
    localStorage.setItem('useDarkKey', 'dark');
    expect(readStoredWorkbenchTheme()).toBe('orig-dark');
    localStorage.setItem('useDarkKey', 'light');
    expect(readStoredWorkbenchTheme()).toBe('orig-light');
  });

  it('新键优先于旧键：新键有值时不再看旧偏好', () => {
    localStorage.setItem('app-theme-mode', 'dark');
    localStorage.setItem(WORKBENCH_THEME_STORAGE_KEY, 'scheme-2');
    expect(readStoredWorkbenchTheme()).toBe('scheme-2');
  });

  it('新键是非法值：不迁移旧偏好，一律回 orig-light', () => {
    localStorage.setItem('app-theme-mode', 'dark');
    localStorage.setItem('useDarkKey', 'dark');
    localStorage.setItem(WORKBENCH_THEME_STORAGE_KEY, 'warm-paper');
    expect(readStoredWorkbenchTheme()).toBe('orig-light');
  });

  it('writeStoredWorkbenchTheme：写新键，非法值归一化后写入', () => {
    writeStoredWorkbenchTheme('scheme-3');
    expect(localStorage.getItem(WORKBENCH_THEME_STORAGE_KEY)).toBe('scheme-3');
    writeStoredWorkbenchTheme('bogus' as never);
    expect(localStorage.getItem(WORKBENCH_THEME_STORAGE_KEY)).toBe('orig-light');
  });

  it('localStorage 不可用时读回默认、写入不抛错', () => {
    vi.stubGlobal('localStorage', {
      getItem: () => {
        throw new Error('denied');
      },
      setItem: () => {
        throw new Error('denied');
      },
      removeItem: () => {
        throw new Error('denied');
      },
      clear: () => {}
    });
    expect(readStoredWorkbenchTheme()).toBe('orig-light');
    expect(() => writeStoredWorkbenchTheme('orig-dark')).not.toThrow();
  });
});

/** 假页面根节点：属性表 + classList + style，node 环境下足以承接路由同步 */
function installFakeDocument() {
  const attrs = new Map<string, string>();
  const classes = new Set<string>();
  const doc = {
    documentElement: {
      setAttribute: (k: string, v: unknown) => void attrs.set(k, String(v)),
      removeAttribute: (k: string) => void attrs.delete(k),
      getAttribute: (k: string) => attrs.get(k) ?? null,
      classList: {
        toggle: (name: string, force?: boolean) => {
          const on = force === undefined ? !classes.has(name) : !!force;
          if (on) classes.add(name);
          else classes.delete(name);
          return on;
        },
        add: (name: string) => void classes.add(name),
        remove: (name: string) => void classes.delete(name),
        contains: (name: string) => classes.has(name)
      },
      style: { removeProperty: (_name: string) => {} }
    }
  };
  return { attrs, classes, doc };
}

/** 往 html 上写属性的那几个函数：node 环境没有 document，给一个只记属性的假根节点 */
describe('syncRoutePalette / requestRoutePalette / applyPalette：真往 html 上写的那一步', () => {
  let attrs: Map<string, string> = new Map();
  let classes: Set<string> = new Set();
  beforeEach(() => {
    const fake = installFakeDocument();
    attrs = fake.attrs;
    classes = fake.classes;
    vi.stubGlobal('document', fake.doc);
  });
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  const startOnAgent = () => {
    vi.useFakeTimers();
    syncRoutePalette('/agent', 'zcode');
    expect(attrs.get('data-palette')).toBe('zcode');
  };
  const startOffAgent = () => {
    vi.useFakeTimers();
    syncRoutePalette('/tenant/ai-config', 'zcode');
    expect(attrs.has('data-palette')).toBe(false);
  };

  it('冷启动直达后台页 / 登录页：首帧前同步之后，html 上没有 data-palette', () => {
    startOffAgent();
    syncRoutePalette('/login', 'zcode');
    expect(attrs.has('data-palette')).toBe(false);
  });

  it('冷启动直达智能体：首帧前就挂上 zcode', () => {
    startOffAgent();
    syncRoutePalette('/agent', 'zcode');
    expect(attrs.get('data-palette')).toBe('zcode');
  });

  it('人在后台 / 登录页时换色板：只记下偏好，页面上不挂属性', () => {
    startOffAgent();
    applyPalette('zcode');
    expect(attrs.has('data-palette')).toBe(false);
  });

  it('人在智能体里换色板：属性保持 zcode', () => {
    startOnAgent();
    applyPalette('zcode');
    expect(attrs.get('data-palette')).toBe('zcode');
  });

  it('同一个产品里换页：立刻同步', () => {
    startOnAgent();
    requestRoutePalette('/agent/settings', 'zcode');
    expect(attrs.get('data-palette')).toBe('zcode');

    startOffAgent();
    requestRoutePalette('/system/user', 'zcode');
    expect(attrs.has('data-palette')).toBe(false);
  });

  it('从智能体进后台：先不动（旧页面还要淡出），新页面进场前才摘掉', () => {
    startOnAgent();
    requestRoutePalette('/tenant/ai-config', 'zcode');
    expect(attrs.get('data-palette')).toBe('zcode');
    flushRoutePalette('zcode');
    expect(attrs.has('data-palette')).toBe(false);
    applyPalette('zcode');
    expect(attrs.has('data-palette')).toBe(false);
  });

  it('从后台回智能体：同样等新页面进场前才挂', () => {
    startOffAgent();
    requestRoutePalette('/agent', 'zcode');
    expect(attrs.has('data-palette')).toBe(false);
    flushRoutePalette('zcode');
    expect(attrs.get('data-palette')).toBe('zcode');
  });

  it('没有压着的同步时，进场钩子什么都不做', () => {
    startOnAgent();
    flushRoutePalette('zcode');
    expect(attrs.get('data-palette')).toBe('zcode');
  });

  it('进场钩子迟迟不来：过兜底时长自己落地，保证最终一定对', () => {
    startOnAgent();
    requestRoutePalette('/tenant/ai-config', 'zcode');
    vi.advanceTimersByTime(ROUTE_PALETTE_FALLBACK_MS - 1);
    expect(attrs.get('data-palette')).toBe('zcode');
    vi.advanceTimersByTime(1);
    expect(attrs.has('data-palette')).toBe(false);
  });

  it('旧兜底定时器不提前落地后一次跨产品请求', () => {
    startOnAgent();
    requestRoutePalette('/tenant/ai-config', 'zcode');
    vi.advanceTimersByTime(100);
    flushRoutePalette('zcode');
    requestRoutePalette('/agent', 'zcode');
    vi.advanceTimersByTime(ROUTE_PALETTE_FALLBACK_MS - 101);
    expect(attrs.has('data-palette')).toBe(false);
    vi.advanceTimersByTime(1);
    expect(attrs.has('data-palette')).toBe(false);
    vi.advanceTimersByTime(100);
    expect(attrs.get('data-palette')).toBe('zcode');
  });

  it('压着的同步已经落地后，兜底定时器再响也不会把状态改回去', () => {
    startOnAgent();
    requestRoutePalette('/tenant/ai-config', 'zcode');
    flushRoutePalette('zcode');
    syncRoutePalette('/agent', 'zcode');
    vi.advanceTimersByTime(ROUTE_PALETTE_FALLBACK_MS * 2);
    expect(attrs.get('data-palette')).toBe('zcode');
  });

  it('跨产品导航又马上折回：后一次是同一个产品，立刻同步，前一次压着的作废', () => {
    startOnAgent();
    requestRoutePalette('/tenant/ai-config', 'zcode');
    requestRoutePalette('/agent/settings', 'zcode');
    expect(attrs.get('data-palette')).toBe('zcode');
    flushRoutePalette('zcode');
    vi.advanceTimersByTime(ROUTE_PALETTE_FALLBACK_MS * 2);
    expect(attrs.get('data-palette')).toBe('zcode');
  });

  it('存储键名没变：老用户本机存的 app-palette 照样认', () => {
    expect(PALETTE_STORAGE_KEY).toBe('app-palette');
  });

  it('没有页面文档的环境（node 下拿真路由跑真守卫）：路由钩子里的同步不报错，人在哪一边照记', () => {
    vi.useFakeTimers();
    vi.unstubAllGlobals();
    vi.stubGlobal('document', undefined);
    expect(() => syncRoutePalette('/tenant/ai-config', 'zcode')).not.toThrow();
    expect(() => requestRoutePalette('/system/user', 'zcode')).not.toThrow();
    expect(() => requestRoutePalette('/agent', 'zcode')).not.toThrow();
    vi.advanceTimersByTime(ROUTE_PALETTE_FALLBACK_MS);
    const fake = installFakeDocument();
    vi.stubGlobal('document', fake.doc);
    fake.attrs.set('data-palette', 'stale');
    requestRoutePalette('/agent/settings', 'zcode');
    expect(fake.attrs.get('data-palette')).toBe('zcode');
    requestRoutePalette('/system/user', 'zcode');
    flushRoutePalette('zcode');
    expect(fake.attrs.has('data-palette')).toBe(false);
  });
});

/**
 * 2026-12-26 工作台 5 套主题（超级计划 C2）：data-ws-theme 与 html.dark 只属于 /agent 路由作用域，
 * 离开工作台后摘属性并恢复全局明暗（settingsStore.dark 对应的值，由 applyThemeMode 记录）。
 */
describe('工作台主题路由作用域：data-ws-theme 与 html.dark 只在 /agent 内生效', () => {
  let attrs: Map<string, string> = new Map();
  let classes: Set<string> = new Set();
  const mem = new Map<string, string>();
  const storage = {
    getItem: (k: string) => mem.get(k) ?? null,
    setItem: (k: string, v: string) => void mem.set(k, String(v)),
    removeItem: (k: string) => void mem.delete(k),
    clear: () => mem.clear()
  };
  beforeEach(() => {
    const fake = installFakeDocument();
    attrs = fake.attrs;
    classes = fake.classes;
    mem.clear();
    vi.stubGlobal('document', fake.doc);
    vi.stubGlobal('localStorage', storage);
  });
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('/agent 子路由同时挂 data-palette 与 data-ws-theme；非工作台路由摘掉 data-ws-theme', () => {
    syncRoutePalette('/agent', 'zcode', 'orig-light');
    expect(attrs.get('data-palette')).toBe('zcode');
    expect(attrs.get('data-ws-theme')).toBe('orig-light');
    syncRoutePalette('/agent/settings', 'zcode', 'scheme-2');
    expect(attrs.get('data-palette')).toBe('zcode');
    expect(attrs.get('data-ws-theme')).toBe('scheme-2');
    for (const p of ['/index', '/login', '/system/user', '/ai/assistant', '/']) {
      syncRoutePalette('/agent/settings', 'zcode', 'scheme-2');
      syncRoutePalette(p, 'zcode', 'scheme-2');
      expect(attrs.has('data-palette'), p).toBe(false);
      expect(attrs.has('data-ws-theme'), p).toBe(false);
    }
  });

  it('/agent 内 html.dark 由工作台主题决定：只有 orig-dark 为 dark', () => {
    for (const theme of ['orig-light', 'scheme-1', 'scheme-2', 'scheme-3'] as const) {
      syncRoutePalette('/agent', 'zcode', theme);
      expect(classes.has('dark'), theme).toBe(false);
    }
    syncRoutePalette('/agent', 'zcode', 'orig-dark');
    expect(classes.has('dark')).toBe(true);
  });

  it('全局深色 + 工作台浅色主题：/agent 内 html.dark=false，离开 /agent 后恢复全局深色', () => {
    mem.set('app-theme-mode', 'dark');
    applyThemeMode(true);
    syncRoutePalette('/agent', 'zcode', 'orig-light');
    expect(classes.has('dark')).toBe(false);
    syncRoutePalette('/index', 'zcode', 'orig-light');
    expect(classes.has('dark')).toBe(true);
    expect(attrs.has('data-ws-theme')).toBe(false);
    // 全局浅色 + 工作台深色：/agent 内深色，离开后恢复浅色
    applyThemeMode(false);
    syncRoutePalette('/agent', 'zcode', 'orig-dark');
    expect(classes.has('dark')).toBe(true);
    syncRoutePalette('/index', 'zcode', 'orig-dark');
    expect(classes.has('dark')).toBe(false);
  });

  it('applyThemeMode 记录全局明暗但在 /agent 上不覆盖工作台有效明暗，且仍写旧 useDarkKey 与清内联主色', () => {
    syncRoutePalette('/agent', 'zcode', 'orig-light');
    applyThemeMode(true);
    expect(mem.get('useDarkKey')).toBe('dark');
    expect(classes.has('dark')).toBe(false);
    syncRoutePalette('/index', 'zcode', 'orig-light');
    expect(classes.has('dark')).toBe(true);
    expect(mem.get('useDarkKey')).toBe('dark');
  });

  it('未传 wsTheme 时默认读本机工作台主题（同步 / 请求 / 进场三条路径一致）', () => {
    mem.set(WORKBENCH_THEME_STORAGE_KEY, 'scheme-3');
    syncRoutePalette('/agent', 'zcode');
    expect(attrs.get('data-ws-theme')).toBe('scheme-3');
    syncRoutePalette('/index', 'zcode');
    expect(attrs.has('data-ws-theme')).toBe(false);
    requestRoutePalette('/agent', 'zcode');
    expect(attrs.has('data-ws-theme')).toBe(false);
    flushRoutePalette('zcode');
    expect(attrs.get('data-ws-theme')).toBe('scheme-3');
  });

  it('跨产品导航压着的 wsTheme 一并保存：兜底定时器落地时也是新主题', () => {
    vi.useFakeTimers();
    syncRoutePalette('/agent', 'zcode', 'orig-light');
    requestRoutePalette('/index', 'zcode', 'scheme-2');
    expect(attrs.get('data-ws-theme')).toBe('orig-light');
    vi.advanceTimersByTime(ROUTE_PALETTE_FALLBACK_MS);
    expect(attrs.has('data-ws-theme')).toBe(false);
    requestRoutePalette('/agent', 'zcode', 'scheme-3');
    expect(attrs.has('data-ws-theme')).toBe(false);
    vi.advanceTimersByTime(ROUTE_PALETTE_FALLBACK_MS);
    expect(attrs.get('data-ws-theme')).toBe('scheme-3');
  });

  it('applyWorkbenchTheme：在 /agent 立即切属性与 html.dark 并持久化；不在 /agent 只记偏好不碰页面', () => {
    syncRoutePalette('/agent', 'zcode', 'orig-light');
    applyWorkbenchTheme('orig-dark');
    expect(mem.get(WORKBENCH_THEME_STORAGE_KEY)).toBe('orig-dark');
    expect(attrs.get('data-ws-theme')).toBe('orig-dark');
    expect(classes.has('dark')).toBe(true);
    applyWorkbenchTheme('scheme-1');
    expect(attrs.get('data-ws-theme')).toBe('scheme-1');
    expect(classes.has('dark')).toBe(false);

    applyThemeMode(true);
    syncRoutePalette('/index', 'zcode', 'scheme-1');
    expect(attrs.has('data-ws-theme')).toBe(false);
    expect(classes.has('dark')).toBe(true);
    applyWorkbenchTheme('scheme-2');
    expect(mem.get(WORKBENCH_THEME_STORAGE_KEY)).toBe('scheme-2');
    expect(attrs.has('data-ws-theme')).toBe(false);
    expect(classes.has('dark')).toBe(true);
  });

  it('旧全局明暗未初始化时：离开 /agent 按旧主题偏好兜底', async () => {
    vi.resetModules();
    const fresh = await import('./theme');
    mem.set('app-theme-mode', 'dark');
    fresh.syncRoutePalette('/agent', 'zcode', 'orig-light');
    expect(classes.has('dark')).toBe(false);
    fresh.syncRoutePalette('/login', 'zcode', 'orig-light');
    expect(classes.has('dark')).toBe(true);
  });
});

/**
 * 2026-12-26 第二轮审查回修：
 * - paintWorkbenchTheme：只落页面、不写存储（「从存储同步到内存」的路径用，免得把刚清掉的键又写回去）；
 * - 根路径 `/` 冷启动的首帧猜测：首帧脚本按「有令牌 + 选过主题」先按工作台画，启动那次同步不撤它。
 */
describe('工作台主题：只落页面不写存储 + 根路径冷启动的首帧猜测', () => {
  let attrs: Map<string, string> = new Map();
  let classes: Set<string> = new Set();
  const mem = new Map<string, string>();
  const storage = {
    getItem: (k: string) => mem.get(k) ?? null,
    setItem: (k: string, v: string) => void mem.set(k, String(v)),
    removeItem: (k: string) => void mem.delete(k),
    clear: () => mem.clear()
  };
  beforeEach(() => {
    const fake = installFakeDocument();
    attrs = fake.attrs;
    classes = fake.classes;
    mem.clear();
    vi.stubGlobal('document', fake.doc);
    vi.stubGlobal('localStorage', storage);
  });
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('paintWorkbenchTheme：在 /agent 立即换属性与 html.dark，但不写本机存储；不在 /agent 时什么都不动', () => {
    syncRoutePalette('/agent', 'zcode', 'orig-light');
    paintWorkbenchTheme('orig-dark');
    expect(attrs.get('data-ws-theme')).toBe('orig-dark');
    expect(classes.has('dark')).toBe(true);
    paintWorkbenchTheme('scheme-3');
    expect(attrs.get('data-ws-theme')).toBe('scheme-3');
    expect(classes.has('dark')).toBe(false);
    expect(mem.has(WORKBENCH_THEME_STORAGE_KEY)).toBe(false);

    // 不在 /agent：属性与明暗都不动（明暗是多少取决于全局，这里只断言「没被它改过」）
    syncRoutePalette('/index', 'zcode', 'scheme-3');
    const darkBefore = classes.has('dark');
    paintWorkbenchTheme('orig-dark');
    expect(attrs.has('data-ws-theme')).toBe(false);
    expect(classes.has('dark')).toBe(darkBefore);
    expect(mem.has(WORKBENCH_THEME_STORAGE_KEY)).toBe(false);
  });

  it('根路径冷启动：首帧脚本已按工作台画过（html 上挂着 data-ws-theme）时，启动那次同步不撤掉它', async () => {
    vi.resetModules();
    const fresh = await import('./theme');
    // 首帧脚本的猜测结果：有令牌 + 选过 orig-dark，全局是浅色 → 根路径上已经先挂好工作台属性
    attrs.set('data-ws-theme', 'orig-dark');
    attrs.set('data-palette', 'zcode');
    classes.add('dark');
    mem.set(WORKBENCH_THEME_STORAGE_KEY, 'orig-dark');
    mem.set('app-theme-mode', 'light');
    fresh.syncRoutePalette('/', 'zcode', 'orig-dark');
    expect(attrs.get('data-ws-theme')).toBe('orig-dark');
    expect(classes.has('dark')).toBe(true);
    // 色板属性也要一起留住：只留主题、按路径摘掉 data-palette，页面会有几帧落回旧后台令牌
    // （2026-12-26 修后逐帧探针抓到：约 8–10 帧 pal=null）
    expect(attrs.get('data-palette')).toBe('zcode');
    // 路由真正落地：落在工作台照常；落在后台首页 → 那次同步把属性摘掉、明暗回全局浅色
    fresh.syncRoutePalette('/agent', 'zcode', 'orig-dark');
    expect(attrs.get('data-ws-theme')).toBe('orig-dark');
    expect(classes.has('dark')).toBe(true);
    fresh.syncRoutePalette('/index', 'zcode', 'orig-dark');
    expect(attrs.has('data-ws-theme')).toBe(false);
    expect(classes.has('dark')).toBe(false);
  });

  it('根路径冷启动：首帧脚本没猜（没令牌 / 没选过主题）时，启动那次同步照常按非工作台处理', async () => {
    vi.resetModules();
    const fresh = await import('./theme');
    mem.set('app-theme-mode', 'dark');
    mem.set(WORKBENCH_THEME_STORAGE_KEY, 'scheme-1');
    fresh.syncRoutePalette('/', 'zcode', 'scheme-1');
    expect(attrs.has('data-ws-theme')).toBe(false);
    expect(attrs.has('data-palette')).toBe(false);
    expect(classes.has('dark')).toBe(true);
  });

  it('根路径的猜测只认启动那一次：之后人在工作台里再同步到根路径，不会把工作台属性留在页面上', async () => {
    vi.resetModules();
    const fresh = await import('./theme');
    mem.set(WORKBENCH_THEME_STORAGE_KEY, 'scheme-2');
    fresh.syncRoutePalette('/agent', 'zcode', 'scheme-2');
    expect(attrs.get('data-ws-theme')).toBe('scheme-2');
    fresh.syncRoutePalette('/', 'zcode', 'scheme-2');
    expect(attrs.has('data-ws-theme')).toBe(false);
  });
});

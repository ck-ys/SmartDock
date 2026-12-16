import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  applyPalette,
  flushRoutePalette,
  normalizePalette,
  PALETTE_STORAGE_KEY,
  paletteAttrFor,
  readStoredThemeMode,
  requestRoutePalette,
  resolveDarkForMode,
  ROUTE_PALETTE_FALLBACK_MS,
  syncRoutePalette
} from './theme';

/**
 * 2026-12-15 ZCode 配色 Q3-1：工作台固定 ZCode 色板，主题三选一（跟随系统 / 浅色 / 深色）。
 * 色板只属于智能体工作台——/agent 及其子路由挂 data-palette='zcode'，其余页面不挂。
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

describe('主题三选一纯函数', () => {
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

/** 往 html 上写属性的那几个函数：node 环境没有 document，给一个只记属性的假根节点 */
describe('syncRoutePalette / requestRoutePalette / applyPalette：真往 html 上写的那一步', () => {
  const attrs = new Map<string, string>();
  beforeEach(() => {
    attrs.clear();
    vi.stubGlobal('document', {
      documentElement: {
        setAttribute: (k: string, v: unknown) => void attrs.set(k, String(v)),
        removeAttribute: (k: string) => void attrs.delete(k)
      }
    });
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
    vi.stubGlobal('document', {
      documentElement: {
        setAttribute: (k: string, v: unknown) => void attrs.set(k, String(v)),
        removeAttribute: (k: string) => void attrs.delete(k)
      }
    });
    attrs.set('data-palette', 'stale');
    requestRoutePalette('/agent/settings', 'zcode');
    expect(attrs.get('data-palette')).toBe('zcode');
    requestRoutePalette('/system/user', 'zcode');
    flushRoutePalette('zcode');
    expect(attrs.has('data-palette')).toBe(false);
  });
});

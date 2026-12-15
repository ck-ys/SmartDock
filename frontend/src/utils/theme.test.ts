import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  applyPalette,
  flushRoutePalette,
  normalizePalette,
  PALETTE_STORAGE_KEY,
  paletteAttrFor,
  requestRoutePalette,
  ROUTE_PALETTE_FALLBACK_MS,
  syncRoutePalette
} from './theme';

/**
 * 平台转向 Q4 修订（2026-12-14）：色板只属于智能体工作台。
 * 用户口径：「配色只优化智能体工作台的，其他的暂时不要动」「管理后台不变，只是切换位置」。
 * 暖纸令牌挂在 html[data-palette] 上——只有 /agent 及其子路由才挂这个属性，
 * 旧企业后台、登录页等其余页面不挂，样式表回到升级前那一套原样令牌。
 */
describe('paletteAttrFor：哪些页面挂色板', () => {
  it('智能体工作台的页面：按色板偏好挂', () => {
    expect(paletteAttrFor('/agent', 'warm')).toBe('warm');
    expect(paletteAttrFor('/agent/settings', 'cool')).toBe('cool');
    expect(paletteAttrFor('/agent/automation', 'warm')).toBe('warm');
    expect(paletteAttrFor('/agent/caps', 'warm')).toBe('warm');
  });

  it('旧企业后台的页面：不挂（暖纸、冷灰都不挂）——保持升级前原样', () => {
    for (const p of ['/index', '/tenant/ai-config', '/system/user', '/403', '/user/profile', '/ai/assistant']) {
      expect(paletteAttrFor(p, 'warm'), p).toBeNull();
      expect(paletteAttrFor(p, 'cool'), p).toBeNull();
    }
  });

  it('登录页与其它整屏页：不挂——「其他的暂时不要动」', () => {
    for (const p of ['/login', '/register', '/bootstrap', '/agreement/user', '/401', '/404', '/', '']) {
      expect(paletteAttrFor(p, 'warm'), p).toBeNull();
    }
  });

  it('缺失或非法的色板一律回暖纸（默认预设）', () => {
    expect(normalizePalette(undefined)).toBe('warm');
    expect(normalizePalette(null)).toBe('warm');
    expect(normalizePalette('warm')).toBe('warm');
    expect(normalizePalette('cool')).toBe('cool');
    expect(normalizePalette('navy')).toBe('warm');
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

  /** 每条用例先把状态摆到「人在智能体工作台里、暖纸」，再往下演 */
  const startOnAgent = () => {
    vi.useFakeTimers();
    syncRoutePalette('/agent', 'warm');
    expect(attrs.get('data-palette')).toBe('warm');
  };
  const startOffAgent = () => {
    vi.useFakeTimers();
    syncRoutePalette('/tenant/ai-config', 'warm');
    expect(attrs.has('data-palette')).toBe(false);
  };

  it('冷启动直达后台页 / 登录页：首帧前同步之后，html 上没有 data-palette', () => {
    startOffAgent();
    syncRoutePalette('/login', 'warm');
    expect(attrs.has('data-palette')).toBe(false);
  });

  it('冷启动直达智能体：首帧前就按色板挂上', () => {
    startOffAgent();
    syncRoutePalette('/agent', 'warm');
    expect(attrs.get('data-palette')).toBe('warm');
  });

  it('人在后台 / 登录页时换色板：只记下偏好，页面上不挂属性', () => {
    startOffAgent();
    applyPalette('cool');
    expect(attrs.has('data-palette')).toBe(false);
    applyPalette('warm');
    expect(attrs.has('data-palette')).toBe(false);
  });

  it('人在智能体里换色板：属性立刻换', () => {
    startOnAgent();
    applyPalette('cool');
    expect(attrs.get('data-palette')).toBe('cool');
  });

  it('同一个产品里换页：立刻同步（配色不变）', () => {
    startOnAgent();
    requestRoutePalette('/agent/settings', 'cool');
    expect(attrs.get('data-palette')).toBe('cool');

    startOffAgent();
    requestRoutePalette('/system/user', 'warm');
    expect(attrs.has('data-palette')).toBe(false);
  });

  it('从智能体进后台：先不动（旧页面还要带着暖纸淡出），新页面进场前才摘掉', () => {
    startOnAgent();
    requestRoutePalette('/tenant/ai-config', 'warm');
    // 导航刚发生：属性还在
    expect(attrs.get('data-palette')).toBe('warm');
    // 新页面进场前
    flushRoutePalette('warm');
    expect(attrs.has('data-palette')).toBe(false);
    // 之后人在后台里换色板：只记偏好
    applyPalette('cool');
    expect(attrs.has('data-palette')).toBe(false);
  });

  it('从后台回智能体：同样等新页面进场前才挂，挂的是当时的偏好', () => {
    startOffAgent();
    requestRoutePalette('/agent', 'warm');
    expect(attrs.has('data-palette')).toBe(false);
    flushRoutePalette('cool');
    expect(attrs.get('data-palette')).toBe('cool');
  });

  it('没有压着的同步时，进场钩子什么都不做', () => {
    startOnAgent();
    flushRoutePalette('cool');
    expect(attrs.get('data-palette')).toBe('warm');
  });

  it('进场钩子迟迟不来：过兜底时长自己落地，保证最终一定对', () => {
    startOnAgent();
    requestRoutePalette('/tenant/ai-config', 'warm');
    vi.advanceTimersByTime(ROUTE_PALETTE_FALLBACK_MS - 1);
    expect(attrs.get('data-palette')).toBe('warm');
    vi.advanceTimersByTime(1);
    expect(attrs.has('data-palette')).toBe(false);
  });

  it('压着的同步已经落地后，兜底定时器再响也不会把状态改回去', () => {
    startOnAgent();
    requestRoutePalette('/tenant/ai-config', 'warm');
    flushRoutePalette('warm');
    // 落地之后用户又回了智能体
    syncRoutePalette('/agent', 'warm');
    vi.advanceTimersByTime(ROUTE_PALETTE_FALLBACK_MS * 2);
    expect(attrs.get('data-palette')).toBe('warm');
  });

  it('跨产品导航又马上折回：后一次是同一个产品，立刻同步，前一次压着的作废', () => {
    startOnAgent();
    requestRoutePalette('/tenant/ai-config', 'warm'); // 压着
    requestRoutePalette('/agent/settings', 'warm'); // 折回：立刻同步
    expect(attrs.get('data-palette')).toBe('warm');
    flushRoutePalette('warm');
    vi.advanceTimersByTime(ROUTE_PALETTE_FALLBACK_MS * 2);
    expect(attrs.get('data-palette')).toBe('warm');
  });

  it('存储键名没变：老用户本机存的 app-palette 照样认', () => {
    expect(PALETTE_STORAGE_KEY).toBe('app-palette');
  });

  it('没有页面文档的环境（node 下拿真路由跑真守卫）：路由钩子里的同步不报错，人在哪一边照记', () => {
    // permission.ts 的 afterEach 每次导航都会调 requestRoutePalette；
    // permission.landing.test.ts 那种不起浏览器的用例里没有 document，不能因此把导航打断
    vi.useFakeTimers();
    vi.unstubAllGlobals();
    vi.stubGlobal('document', undefined);
    // 先把状态摆到「人在后台」：写属性那一步静默跳过，不报错
    expect(() => syncRoutePalette('/tenant/ai-config', 'warm')).not.toThrow();
    expect(() => requestRoutePalette('/system/user', 'warm')).not.toThrow();
    // 跨产品：压着的同步由兜底定时器落地，同样不报错
    expect(() => requestRoutePalette('/agent', 'warm')).not.toThrow();
    vi.advanceTimersByTime(ROUTE_PALETTE_FALLBACK_MS);
    // 回到有页面的环境：状态是「人在智能体」，之后换页照常落地
    vi.stubGlobal('document', {
      documentElement: {
        setAttribute: (k: string, v: unknown) => void attrs.set(k, String(v)),
        removeAttribute: (k: string) => void attrs.delete(k)
      }
    });
    attrs.set('data-palette', 'stale');
    requestRoutePalette('/agent/settings', 'warm');
    expect(attrs.get('data-palette')).toBe('warm');
    requestRoutePalette('/system/user', 'warm');
    flushRoutePalette('warm');
    expect(attrs.has('data-palette')).toBe(false);
  });
});

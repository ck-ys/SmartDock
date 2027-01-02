/**
 * @vitest-environment jsdom
 *
 * Q7 方案 1：首页近 7 天使用次数趋势图限制高度并按真实容器宽度重排坐标
 * - 只改单列（成员版 / 视口 ≤1100px 折叠后）：桌面高 192–224，手机约 160
 * - 单列坐标按实测容器宽度重排，保留 7 个点、4 个日期、刻度、末值与注释
 * - 管理员双列（>1100px 带「引擎与任务」右栏）保持基线 560×170 等比画布、旧留白与行内不设高
 * - 全零仍走原有空态，不画假平线
 */
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';
import { createPinia, setActivePinia } from 'pinia';

const api = vi.hoisted(() => ({
  getModuleCatalog: vi.fn(),
  listProfileSources: vi.fn(),
  getOverview: vi.fn(),
  getAnalyticsOverview: vi.fn(),
  getAnalyticsTrend: vi.fn(),
  statsOverview: vi.fn(),
  myNotices: vi.fn(),
  getAssistantStatus: vi.fn(),
  listChangelog: vi.fn(),
  listHomeChangelog: vi.fn(),
  resolve: vi.fn(),
  push: vi.fn()
}));

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return { ...actual, useRouter: () => ({ push: api.push, resolve: api.resolve }) };
});

vi.mock('@/router', () => ({ NOT_FOUND_ROUTE_PATH: '/:pathMatch(.*)*' }));

vi.mock('@/api/smartdock/module', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/module')>();
  return { ...actual, getModuleCatalog: (...a: unknown[]) => api.getModuleCatalog(...a) };
});

vi.mock('@/api/smartdock/core/profile', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/core/profile')>();
  return {
    ...actual,
    listProfileSources: (...a: unknown[]) => api.listProfileSources(...a),
    getOverview: (...a: unknown[]) => api.getOverview(...a)
  };
});

vi.mock('@/api/smartdock/core/analytics', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/core/analytics')>();
  return {
    ...actual,
    getAnalyticsOverview: (...a: unknown[]) => api.getAnalyticsOverview(...a),
    getAnalyticsTrend: (...a: unknown[]) => api.getAnalyticsTrend(...a)
  };
});

vi.mock('@/api/smartdock/core/task', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/core/task')>();
  return { ...actual, statsOverview: (...a: unknown[]) => api.statsOverview(...a) };
});

vi.mock('@/api/smartdock/core/notice', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/core/notice')>();
  return { ...actual, myNotices: (...a: unknown[]) => api.myNotices(...a) };
});

vi.mock('@/api/smartdock/assistant', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant')>();
  return { ...actual, getAssistantStatus: (...a: unknown[]) => api.getAssistantStatus(...a) };
});

vi.mock('@/api/smartdock/changelog', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/changelog')>();
  return {
    ...actual,
    listChangelog: (...a: unknown[]) => api.listChangelog(...a),
    listHomeChangelog: (...a: unknown[]) => api.listHomeChangelog(...a)
  };
});

import { useUserStore } from '@/store/modules/user';
import IndexPage from './index.vue';

interface TrendRow {
  statDate: string;
  events: number;
  pv?: number;
  uv?: number;
  visits?: number;
}

let app: App | null = null;
let host: HTMLElement | null = null;
let roWidth = 1180;
const roCallbacks = new Set<(entries: Array<{ contentRect: { width: number } }>) => void>();

class FakeResizeObserver {
  private readonly cb: (entries: Array<{ contentRect: { width: number } }>) => void;
  constructor(cb: (entries: Array<{ contentRect: { width: number } }>) => void) {
    this.cb = cb;
    roCallbacks.add(cb);
  }
  observe(): void {
    this.cb([{ contentRect: { width: roWidth } }]);
  }
  disconnect(): void {
    roCallbacks.delete(this.cb);
  }
  unobserve(): void {}
}

function emitWidth(width: number): void {
  roWidth = width;
  for (const cb of [...roCallbacks]) cb([{ contentRect: { width } }]);
}

function setWindowWidth(width: number): void {
  Object.defineProperty(window, 'innerWidth', { value: width, configurable: true, writable: true });
  window.dispatchEvent(new Event('resize'));
}

async function flush(times = 12): Promise<void> {
  for (let i = 0; i < times; i += 1) {
    await Promise.resolve();
    await nextTick();
  }
}

function moduleCatalog() {
  const mod = (moduleKey: string, enabled: boolean) => ({
    moduleKey,
    label: moduleKey,
    description: '',
    enabled,
    dependsOn: [],
    dependents: [],
    entryPath: '',
    canDisable: false,
    disableBlockedBy: []
  });
  return {
    data: {
      modules: [mod('profile', true), mod('billing', false), mod('risk', false), mod('mission', true), mod('file_security', false)],
      canEdit: false,
      hasEditPermission: false,
      deploymentMode: 'org',
      editHint: '',
      restorePoint: null
    }
  };
}

function trend(events: number[]): TrendRow[] {
  return events.map((n, i) => {
    const day = new Date(Date.UTC(2026, 11, 26 + i));
    return {
      statDate: `${day.getUTCFullYear()}-${String(day.getUTCMonth() + 1).padStart(2, '0')}-${String(day.getUTCDate()).padStart(2, '0')}`,
      events: n,
      pv: n,
      uv: n ? 1 : 0,
      visits: n ? 1 : 0
    };
  });
}

function resetApi(events: number[]): void {
  api.getModuleCatalog.mockResolvedValue(moduleCatalog());
  api.listProfileSources.mockResolvedValue({
    subjectSources: [{ source: 'dcs', subjects: 3, display_name: '业务事件' }],
    eventSources: [{ source: 'dcs', events: events.reduce((a, b) => a + b, 0), display_name: '业务事件' }]
  });
  api.getOverview.mockResolvedValue({
    subjectCount: 3,
    highRisk: 0,
    avgScore: 75,
    lastCalcTime: '',
    pendingReviewCount: 0
  });
  api.getAnalyticsOverview.mockResolvedValue({
    current: { events: events.reduce((a, b) => a + b, 0), visits: 3, bounceRate: 33.3, avgDuration: 42 }
  });
  api.getAnalyticsTrend.mockResolvedValue(trend(events));
  api.statsOverview.mockResolvedValue({ member: { todo: 1, pendingAudit: 0, unreadNotices: 0 } });
  api.myNotices.mockResolvedValue({ total: 0 });
  api.getAssistantStatus.mockResolvedValue({ data: { enabled: true, modelConfigured: true } });
  api.listChangelog.mockResolvedValue({ rows: [] });
  api.listHomeChangelog.mockResolvedValue({ rows: [] });
  api.resolve.mockReturnValue({ matched: [{ path: '/:pathMatch(.*)*' }], name: 'NotFound' });
  api.push.mockReset();
}

type HomeActor = 'admin' | 'member';

async function mount(actor: HomeActor = 'admin'): Promise<HTMLElement> {
  const store = useUserStore();
  if (actor === 'admin') {
    store.permissions = ['*:*:*'];
    store.roles = ['superadmin'];
  } else {
    // 成员 + 分析/画像查看权限：第一块 .ov-grid 无右栏，实际按单列渲染（Q7-1 适用）
    store.permissions = ['analytics:center:query', 'profile:score:query'];
    store.roles = ['member'];
  }
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(IndexPage) });
  app.mount(host);
  await flush();
  await new Promise((resolve) => setTimeout(resolve, 360));
  await flush();
  return host;
}

function chartSvg(root: ParentNode): SVGSVGElement | null {
  const section = Array.from(root.querySelectorAll<HTMLElement>('.ov-panel')).find((el) =>
    (el.querySelector('h2')?.textContent ?? '').includes('近 7 天使用次数')
  );
  return section?.querySelector<SVGSVGElement>('.ov-chart svg') ?? null;
}

function viewBox(svg: SVGSVGElement): number[] {
  return (svg.getAttribute('viewBox') ?? '').split(/\s+/).map(Number);
}

function points(svg: SVGSVGElement): string[] {
  return (svg.querySelector('polyline.line')?.getAttribute('points') ?? '').trim().split(/\s+/).filter(Boolean);
}

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
  vi.clearAllMocks();
  vi.unstubAllGlobals();
});

beforeEach(() => {
  setActivePinia(createPinia());
  roWidth = 1180;
  roCallbacks.clear();
  vi.stubGlobal('ResizeObserver', FakeResizeObserver as unknown as typeof ResizeObserver);
  setWindowWidth(1440);
});

describe('Q7 方案 1：七天趋势图限高并重排坐标（仅单列）', () => {
  it('单列桌面：图表高度落在 192–224，宽度采用容器实测值，保留 7 点 / 日期 / 末值', async () => {
    resetApi([0, 0, 0, 0, 0, 0, 1]);
    const root = await mount('member');
    const svg = chartSvg(root);
    expect(svg).not.toBeNull();
    const [x0, y0, w, h] = viewBox(svg!);
    expect([x0, y0]).toEqual([0, 0]);
    expect(w).toBe(1180);
    expect(h).toBeGreaterThanOrEqual(192);
    expect(h).toBeLessThanOrEqual(224);
    expect(points(svg!)).toHaveLength(7);
    const dateLabels = Array.from(svg!.querySelectorAll('text')).filter((t) => /^\d{2}-\d{2}$/.test((t.textContent ?? '').trim()));
    expect(dateLabels).toHaveLength(4);
    expect(svg!.querySelector('text.end')?.textContent).toBe('1');
    const tickTexts = Array.from(svg!.querySelectorAll('g.tick text')).map((t) => (t.textContent ?? '').trim());
    expect(tickTexts).toContain('1');
  });

  it('手机档高度约 160，同样按容器宽度重排（管理员在 390 宽实际也折成单列）', async () => {
    setWindowWidth(390);
    roWidth = 318;
    resetApi([0, 0, 0, 0, 0, 0, 1]);
    const root = await mount('admin');
    const svg = chartSvg(root);
    expect(svg).not.toBeNull();
    const [, , w, h] = viewBox(svg!);
    expect(w).toBe(318);
    expect(h).toBe(160);
    expect(points(svg!)).toHaveLength(7);
  });

  it('展开/收起侧栏导致容器变宽时坐标重排，高度仍保持在 192–224', async () => {
    resetApi([1, 2, 3, 4, 5, 6, 7]);
    const root = await mount('member');
    const svg = chartSvg(root)!;
    const before = viewBox(svg);
    expect(before[2]).toBe(1180);
    emitWidth(1640);
    await flush();
    const after = viewBox(svg);
    expect(after[2]).toBe(1640);
    expect(after[3]).toBeGreaterThanOrEqual(192);
    expect(after[3]).toBeLessThanOrEqual(224);
    // 最后一个点仍贴右侧留白，而不是留在旧宽度的位置
    const pts = points(svg);
    const lastX = Number(pts[pts.length - 1].split(',')[0]);
    expect(lastX).toBeGreaterThan(1180 - 80);
  });

  it('单列三档高度保持不变：1440 收起/展开 211/192、1920 收起 224、390 手机 160', async () => {
    setWindowWidth(1440);
    roWidth = 1318;
    resetApi([0, 0, 0, 0, 0, 0, 1]);
    const root = await mount('member');
    const svg = chartSvg(root)!;
    expect(viewBox(svg)).toEqual([0, 0, 1318, 211]);
    expect(svg.style.height).toBe('211px');
    emitWidth(1110);
    await flush();
    expect(viewBox(svg)).toEqual([0, 0, 1110, 192]);
    expect(svg.style.height).toBe('192px');
    emitWidth(1686);
    await flush();
    expect(viewBox(svg)).toEqual([0, 0, 1686, 224]);
    expect(svg.style.height).toBe('224px');
    setWindowWidth(390);
    emitWidth(316);
    await flush();
    expect(viewBox(svg)).toEqual([0, 0, 316, 160]);
    expect(svg.style.height).toBe('160px');
  });

  it('多峰大值不裁切：刻度覆盖最大值，末值完整显示', async () => {
    resetApi([0, 99999, 5, 123456, 7, 88888, 100000]);
    const root = await mount('member');
    const svg = chartSvg(root)!;
    const ticks = Array.from(svg.querySelectorAll('g.tick text'))
      .map((t) => Number((t.textContent ?? '').trim()))
      .filter((n) => Number.isFinite(n));
    expect(Math.max(...ticks)).toBeGreaterThanOrEqual(123456);
    expect(svg.querySelector('text.end')?.textContent).toBe('100000');
    expect(points(svg)).toHaveLength(7);
  });

  it('七天全零保持原有空态，不画假平线', async () => {
    resetApi([0, 0, 0, 0, 0, 0, 0]);
    const root = await mount();
    expect(chartSvg(root)).toBeNull();
    expect(root.textContent ?? '').toContain('近 7 天还没有汇总数据，事件入库后这里会出现趋势。');
  });

  it('分析中心入口点击跳转保持不变', async () => {
    resetApi([0, 0, 0, 0, 0, 0, 1]);
    const root = await mount();
    const entry = Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find((b) => (b.textContent ?? '').includes('分析中心'));
    expect(entry).not.toBeNull();
    entry!.click();
    expect(api.push).toHaveBeenCalledWith('/insight/profile-analytics');
  });
});

describe('Q7-1 只改首页单列趋势：管理员双列保持基线几何与显示', () => {
  it('管理员 1440 双列：viewBox 仍为 560×170，不设行内高度，留白沿用基线 7.2 字宽公式', async () => {
    setWindowWidth(1440);
    roWidth = 1180;
    resetApi([0, 99999, 5, 123456, 7, 88888, 100000]);
    const root = await mount('admin');
    const svg = chartSvg(root);
    expect(svg).not.toBeNull();
    expect(viewBox(svg!)).toEqual([0, 0, 560, 170]);
    expect(svg!.style.height).toBe('');
    const pts = points(svg!);
    expect(pts).toHaveLength(7);
    // 基线留白（7.2 单位/位）：6 位刻度 padL=ceil(43.2)+10=54，6 位末值 padR=ceil(43.2)+14=58
    expect(pts[0].split(',')[0]).toBe('54.0');
    expect(pts[pts.length - 1].split(',')[0]).toBe('502.0');
    expect(pts[pts.length - 1].split(',')[1]).toBe('40.7');
    const dateLabels = Array.from(svg!.querySelectorAll('text')).filter((t) => /^\d{2}-\d{2}$/.test((t.textContent ?? '').trim()));
    expect(dateLabels.map((t) => (t.textContent ?? '').trim())).toEqual(['12-26', '12-28', '12-30', '01-01']);
    expect(svg!.querySelector('text.end')?.textContent).toBe('100000');
  });

  it('管理员 1920 双列同样不随容器重排；缩到 1100px 折成单列后才走 Q7-1', async () => {
    setWindowWidth(1920);
    roWidth = 1640;
    resetApi([0, 99999, 5, 123456, 7, 88888, 100000]);
    const root = await mount('admin');
    const svg = chartSvg(root)!;
    expect(viewBox(svg)).toEqual([0, 0, 560, 170]);
    expect(svg.style.height).toBe('');
    emitWidth(1640);
    await flush();
    expect(viewBox(svg)).toEqual([0, 0, 560, 170]);
    expect(svg.style.height).toBe('');
    // 跨过 1100px 断点（样式 .ov-grid 折成单列）后才按容器实测宽度重排并限高
    setWindowWidth(1100);
    await flush();
    expect(viewBox(svg)).toEqual([0, 0, 1640, 224]);
    expect(svg.style.height).toBe('224px');
  });

  it('单列/双列判定断点与样式 .ov-grid 的 1100px 折叠断点一致', () => {
    const here = path.dirname(fileURLToPath(import.meta.url));
    const src = readFileSync(path.join(here, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');
    expect(src).toContain('@media (max-width: 1100px)');
  });
});

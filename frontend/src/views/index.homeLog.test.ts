/**
 * @vitest-environment jsdom
 *
 * Q2 方案 1：企业后台首页「最近更新」按真实列表权限与目标页可达性收放
 * - 无权 / 目标页不可达：整块不渲染、不发日志请求、不留空卡和链接
 * - 有权仍可读；网络失败保留重试提示，刷新后恢复
 * - 业务 403 只收起本块，不显示「取不到」重试文案
 * - 进入后资格变化立即收起；重新具备资格后重新读取
 */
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
  return {
    ...actual,
    useRouter: () => ({ push: api.push, resolve: api.resolve })
  };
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

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 12): Promise<void> {
  for (let i = 0; i < times; i += 1) {
    await Promise.resolve();
    await nextTick();
  }
}

function moduleCatalog(missionEnabled = true) {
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
      modules: [mod('profile', true), mod('billing', false), mod('risk', false), mod('mission', missionEnabled), mod('file_security', false)],
      canEdit: false,
      hasEditPermission: false,
      deploymentMode: 'org',
      editHint: '',
      restorePoint: null
    }
  };
}

function resetApi(): void {
  api.getModuleCatalog.mockResolvedValue(moduleCatalog());
  api.listProfileSources.mockResolvedValue({ subjectSources: [], eventSources: [] });
  api.getOverview.mockResolvedValue({
    subjectCount: 4,
    highRisk: 0,
    avgScore: 75,
    lastCalcTime: '',
    pendingReviewCount: 0
  });
  api.getAnalyticsOverview.mockResolvedValue({ current: { events: 0, visits: 0, bounceRate: 0, avgDuration: 0 } });
  api.getAnalyticsTrend.mockResolvedValue([]);
  api.statsOverview.mockResolvedValue({ member: { todo: 2, pendingAudit: 0, unreadNotices: 0 } });
  api.myNotices.mockResolvedValue({ total: 0 });
  api.getAssistantStatus.mockResolvedValue({ data: { enabled: true, modelConfigured: true } });
  api.listChangelog.mockResolvedValue({ rows: [] });
  api.listHomeChangelog.mockResolvedValue({ rows: [] });
  api.resolve.mockReturnValue({ matched: [{ path: '/:pathMatch(.*)*' }], name: 'NotFound' });
  api.push.mockReset();
}

function setRouteReachable(reachable: boolean): void {
  api.resolve.mockImplementation((path: string) =>
    path === '/system/changelog' && reachable
      ? { matched: [{ path: '/system/changelog' }], name: 'Changelog' }
      : { matched: [{ path: '/:pathMatch(.*)*' }], name: 'NotFound' }
  );
}

async function mount(permissions: string[], roles: string[]): Promise<HTMLElement> {
  const store = useUserStore();
  store.permissions = permissions;
  store.roles = roles;
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(IndexPage) });
  app.mount(host);
  await flush();
  await new Promise((resolve) => setTimeout(resolve, 360));
  await flush();
  return host;
}

function logsSection(root: ParentNode): HTMLElement | null {
  return (
    Array.from(root.querySelectorAll<HTMLElement>('.ov-panel')).find((el) => (el.querySelector('h2')?.textContent ?? '').includes('最近更新')) ?? null
  );
}

function allLogsLink(root: ParentNode): HTMLButtonElement | null {
  return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find((b) => (b.textContent ?? '').includes('全部日志')) ?? null;
}

const MEMBER_PERMS = [
  'agentws:workspace:use',
  'smartdock:submission:submit',
  'smartdock:usage:view',
  'smartdock:notice:list',
  'smartdock:assistant:use'
];

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
  vi.clearAllMocks();
});

beforeEach(() => {
  setActivePinia(createPinia());
  resetApi();
});

describe('Q2 方案 1：首页最近更新按资格收放', () => {
  it('无权成员不渲染最近更新卡和全部日志链接，也不发日志读取请求', async () => {
    setRouteReachable(false);
    const root = await mount(MEMBER_PERMS, ['member']);
    expect(logsSection(root)).toBeNull();
    expect(allLogsLink(root)).toBeNull();
    expect(root.textContent ?? '').not.toContain('最近更新');
    expect(root.textContent ?? '').toContain('从这里开始');
    expect(api.listChangelog).not.toHaveBeenCalled();
    expect(api.listHomeChangelog).not.toHaveBeenCalled();
  });

  it('有列表权限但目标页不可达时同样收起，不请求列表', async () => {
    setRouteReachable(false);
    const root = await mount([...MEMBER_PERMS, 'smartdock:changelog:list'], ['member']);
    expect(logsSection(root)).toBeNull();
    expect(allLogsLink(root)).toBeNull();
    expect(api.listChangelog).not.toHaveBeenCalled();
    expect(api.listHomeChangelog).not.toHaveBeenCalled();
  });

  it('列表权限与页面可达同时满足时正常读取并显示条目', async () => {
    setRouteReachable(true);
    api.listHomeChangelog.mockResolvedValue({
      rows: [{ logId: 1, version: 'v9.9.9', title: '测试版本', itemList: [{ type: 'fix', text: '测试条目' }] }]
    });
    const root = await mount([...MEMBER_PERMS, 'smartdock:changelog:list'], ['member']);
    const section = logsSection(root);
    expect(section).not.toBeNull();
    expect(section!.textContent).toContain('v9.9.9');
    expect(allLogsLink(root)).not.toBeNull();
  });

  it('有资格时网络失败仍保留整块与重试提示，点刷新后恢复', async () => {
    setRouteReachable(true);
    api.listHomeChangelog.mockRejectedValueOnce(new Error('timeout')).mockResolvedValueOnce({
      rows: [{ logId: 2, version: 'v1.2.3', title: '恢复版本', itemList: [{ type: 'fix', text: '恢复了' }] }]
    });
    const root = await mount([...MEMBER_PERMS, 'smartdock:changelog:list'], ['member']);
    expect(logsSection(root)).not.toBeNull();
    expect(root.textContent ?? '').toContain('更新日志暂时取不到，点右上角刷新重试。');
    expect(allLogsLink(root)).not.toBeNull();

    const refresh = root.querySelector<HTMLButtonElement>('button[aria-label="刷新数据"]');
    expect(refresh).not.toBeNull();
    refresh!.click();
    await flush();
    await new Promise((resolve) => setTimeout(resolve, 420));
    await flush();
    expect(root.textContent ?? '').toContain('v1.2.3');
    expect(root.textContent ?? '').not.toContain('更新日志暂时取不到');
  });

  it('读到业务 403 时只收起本块，不显示「取不到」重试文案与死链接', async () => {
    setRouteReachable(true);
    const { BusinessError } = await import('@/utils/businessError');
    api.listHomeChangelog.mockRejectedValue(new BusinessError(403, '没有访问权限'));
    const root = await mount([...MEMBER_PERMS, 'smartdock:changelog:list'], ['member']);
    expect(logsSection(root)).toBeNull();
    expect(allLogsLink(root)).toBeNull();
    expect(root.textContent ?? '').not.toContain('更新日志暂时取不到');
    // 其他区块不受影响
    expect(root.textContent ?? '').toContain('从这里开始');
    expect(root.textContent ?? '').toContain('我的概览');
  });

  it('进入后失去查看资格立即收起；重新获得资格后重新读取', async () => {
    setRouteReachable(true);
    api.listHomeChangelog.mockResolvedValue({
      rows: [{ logId: 3, version: 'v3.0.0', title: '回归版本', itemList: [{ type: 'fix', text: '回归条目' }] }]
    });
    const root = await mount([...MEMBER_PERMS, 'smartdock:changelog:list'], ['member']);
    expect(logsSection(root)).not.toBeNull();

    const store = useUserStore();
    store.permissions = [...MEMBER_PERMS];
    await flush();
    expect(logsSection(root)).toBeNull();
    expect(allLogsLink(root)).toBeNull();

    store.permissions = [...MEMBER_PERMS, 'smartdock:changelog:list'];
    await flush();
    expect(logsSection(root)).not.toBeNull();
    expect(root.textContent ?? '').toContain('v3.0.0');
  });

  it('不能只按「成员」隐藏：有真实列表权限且页面可达的成员仍能看到日志', async () => {
    setRouteReachable(true);
    api.listHomeChangelog.mockResolvedValue({
      rows: [{ logId: 4, version: 'v4.0.0', title: '成员可见', itemList: [{ type: 'new', text: '成员能看' }] }]
    });
    const root = await mount([...MEMBER_PERMS, 'smartdock:changelog:list'], ['member']);
    const section = logsSection(root);
    expect(section).not.toBeNull();
    expect(section!.textContent).toContain('成员可见');
  });
});

/**
 * @vitest-environment jsdom
 *
 * Q2 方案 1（MB-01 / MB-02 / MB-03）：企业后台首页成员视角
 * - 成员第一块是「从这里开始」成员卡（问 AI 助手 / 看我的待办 / 查我的用量），按钮直接去对应真实页面
 * - 成员不渲染「开始使用」四步与「去部署形态」；不出现没权限的「用户画像 →」入口；不渲染「引擎与任务」
 * - 保留「问 AI 助手」输入框与右下「我的概览」
 * - 管理员视角仍看到「开始使用」四步（无权限步骤文案为「找管理员」，不再是「找管理员 / 联系 owner」）与「用户画像 →」
 * - Q6-1（D23/D24）：去掉固定数字，卡片按数量排布，用量卡只介绍今日用量和本月估算成本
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
  push: vi.fn()
}));

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return {
    ...actual,
    useRouter: () => ({
      push: api.push,
      resolve: (path: string) =>
        path === '/system/changelog'
          ? { matched: [{ path: '/system/changelog' }], name: 'Changelog' }
          : { matched: [{ path: '/:pathMatch(.*)*' }], name: 'NotFound' }
    })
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
    listHomeChangelog: (...a: unknown[]) => api.listChangelog(...a)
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
  // loadAll 末尾有 320ms 最短转圈：等它落地再断言
  await new Promise((resolve) => setTimeout(resolve, 360));
  await flush();
  return host;
}

function buttonByText(root: ParentNode, text: string): HTMLButtonElement | null {
  const list = Array.from(root.querySelectorAll<HTMLButtonElement>('button'));
  return list.find((b) => (b.textContent ?? '').replace(/\s+/g, '').trim() === text.replace(/\s+/g, '').trim()) ?? null;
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

describe('Q2 方案 1：成员首页', () => {
  it('第一块是「从这里开始」成员卡，三张卡都能打开对应页面', async () => {
    const root = await mount(MEMBER_PERMS, ['member']);
    const text = root.textContent ?? '';
    expect(text).toContain('从这里开始');
    expect(text).toContain('现在就能做');
    expect(text).not.toContain('三件事');
    expect(text).toContain('问 AI 助手');
    expect(text).toContain('看我的待办');
    expect(text).toContain('查我的用量');
    expect(text).toContain('查资料、写草稿、整理表格，直接开口。偏好和记忆都跟着你的账号走。');
    expect(text).toContain('今天该做什么、哪件逾期了，一眼看清。');
    expect(text).toContain('查今天的用量和本月估算成本，只看自己的。');
    expect(text).not.toContain('本月用了多少积分、花了多少钱，只看自己的。');

    const start = root.querySelector('.ov-member-start') as HTMLElement | null;
    expect(start).not.toBeNull();
    expect(start!.querySelector('.ov-member-start__grid')?.className).toContain('is-3');
    buttonByText(start!, '打开工作台')!.click();
    buttonByText(start!, '去看待办')!.click();
    buttonByText(start!, '去看用量')!.click();
    expect(api.push).toHaveBeenNthCalledWith(1, '/agent');
    expect(api.push).toHaveBeenNthCalledWith(2, '/smartdock/todo');
    expect(api.push).toHaveBeenNthCalledWith(3, '/tenant/ai-usage');
  });

  it('Q6-1 D24：任务模块关闭时只渲染两张卡并按数量排布，标题不写死三件事', async () => {
    api.getModuleCatalog.mockResolvedValue(moduleCatalog(false));
    const root = await mount(MEMBER_PERMS, ['member']);
    const text = root.textContent ?? '';
    expect(text).toContain('从这里开始');
    expect(text).toContain('现在就能做');
    expect(text).not.toContain('三件事');
    const start = root.querySelector('.ov-member-start') as HTMLElement | null;
    expect(start).not.toBeNull();
    const cards = start!.querySelectorAll('article');
    expect(cards).toHaveLength(2);
    expect(cards[0].querySelector('b')?.textContent).toBe('问 AI 助手');
    expect(cards[1].querySelector('b')?.textContent).toBe('查我的用量');
    expect(start!.querySelector('.ov-member-start__grid')?.className).toContain('is-2');
    expect(start!.textContent).toContain('查今天的用量和本月估算成本，只看自己的。');
    expect(buttonByText(start!, '去看用量')).not.toBeNull();
  });

  it('成员不渲染「开始使用」四步、部署形态入口、用户画像入口与引擎面板；保留问 AI 助手与「我的概览」', async () => {
    const root = await mount(MEMBER_PERMS, ['member']);
    const text = root.textContent ?? '';
    expect(text).not.toContain('开始使用');
    expect(text).not.toContain('四步把系统跑起来');
    expect(text).not.toContain('去部署形态');
    expect(text).not.toContain('用户画像');
    expect(text).not.toContain('联系 owner');
    expect(text).not.toContain('引擎与任务');
    expect(text).not.toContain('任务采集');
    expect(text).toContain('我的概览');
    expect(root.querySelector('input[placeholder*="帮我圈出近 30 天没动静的人"]')).not.toBeNull();
    expect(buttonByText(root, '问助手')).not.toBeNull();
  });

  it('成员少了某项权限时对应卡片不渲染（不是只藏样式）', async () => {
    const root = await mount(['agentws:workspace:use', 'smartdock:usage:view'], ['member']);
    const text = root.textContent ?? '';
    expect(text).toContain('问 AI 助手');
    expect(text).toContain('查我的用量');
    expect(text).not.toContain('看我的待办');
    expect(root.querySelector('.ov-member-start__grid')?.className).toContain('is-2');
  });

  it('成员没权限的「问 AI 助手」卡片也不渲染；三张都没有时不显示空区块', async () => {
    const root = await mount([], ['member']);
    const text = root.textContent ?? '';
    expect(text).not.toContain('问 AI 助手');
    expect(text).not.toContain('看我的待办');
    expect(root.querySelector('.ov-member-start')).toBeNull();
  });
});

describe('Q2 方案 1：管理员首页未受影响', () => {
  it('管理员仍看到开始使用四步、去部署形态、用户画像入口与任务采集；不出现成员三件事区块', async () => {
    const root = await mount(['*:*:*'], ['superadmin']);
    const text = root.textContent ?? '';
    expect(text).toContain('开始使用');
    expect(text).toContain('四步把系统跑起来');
    expect(text).toContain('去部署形态');
    expect(text).toContain('用户画像 →');
    expect(text).toContain('任务采集');
    expect(root.querySelector('.ov-member-start')).toBeNull();
    expect(text).not.toContain('联系 owner');
  });

  it('管理员缺某项权限：该步文案是「找管理员」；无画像权限时不显示用户画像入口', async () => {
    const root = await mount(['smartdock:ai:list', 'system:user:list', 'agentws:workspace:use'], ['admin']);
    const text = root.textContent ?? '';
    expect(text).toContain('开始使用');
    expect(text).toContain('找管理员');
    expect(text).not.toContain('联系 owner');
    expect(text).not.toContain('用户画像 →');
  });
});

describe('Q8B 管理员首页「开始使用」可收起 / 展开', () => {
  it('默认展示 4 步；点「收起」隐藏步骤并保留「展开」入口，再点恢复且链接不变', async () => {
    const root = await mount(['*:*:*'], ['superadmin']);
    const start = root.querySelector('.ov-start') as HTMLElement | null;
    expect(start).not.toBeNull();
    expect(start!.querySelectorAll('.ov-start__list li')).toHaveLength(4);

    const collapse = buttonByText(start!, '收起');
    expect(collapse).not.toBeNull();
    collapse!.click();
    await flush();
    expect(root.querySelector('.ov-start')).not.toBeNull();
    expect(root.querySelector('.ov-start__list')).toBeNull();

    const expanded = root.querySelector('.ov-start') as HTMLElement;
    const expand = buttonByText(expanded, '展开');
    expect(expand).not.toBeNull();
    expand!.click();
    await flush();
    const list = root.querySelector('.ov-start__list') as HTMLElement | null;
    expect(list).not.toBeNull();
    expect(list!.querySelectorAll('li')).toHaveLength(4);

    expect(buttonByText(list!, '去业务模块')).not.toBeNull();
    expect(buttonByText(list!, '去 AI 模型与钥匙')).not.toBeNull();
    expect(buttonByText(list!, '去用户管理')).not.toBeNull();
    expect(buttonByText(list!, '去部署形态')).not.toBeNull();
    buttonByText(list!, '去业务模块')!.click();
    expect(api.push).toHaveBeenCalledWith('/tenant/business-modules');
  });

  it('成员视角不出现「收起」入口（三件事卡不动）', async () => {
    const root = await mount(MEMBER_PERMS, ['member']);
    expect(buttonByText(root, '收起')).toBeNull();
    expect(root.querySelector('.ov-start')).toBeNull();
    expect(root.querySelector('.ov-member-start')).not.toBeNull();
  });
});

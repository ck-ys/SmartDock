/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import type { ExpertVo } from '@/api/smartdock/assistant/expert';

const { listExpertsMock, getExpertMock, pushMock, replaceMock, routeMock } = vi.hoisted(() => ({
  listExpertsMock: vi.fn(),
  getExpertMock: vi.fn(),
  pushMock: vi.fn(() => Promise.resolve()),
  replaceMock: vi.fn(() => Promise.resolve()),
  routeMock: { query: {} as Record<string, string>, path: '/agent/experts' }
}));

vi.mock('@/api/smartdock/assistant/expert', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expert')>();
  return {
    ...actual,
    listExperts: (...args: unknown[]) => listExpertsMock(...args),
    getExpert: (...args: unknown[]) => getExpertMock(...args)
  };
});

vi.mock('@/api/smartdock/assistant/subagent', () => ({
  getSubagentOptions: vi.fn(() => Promise.resolve({ models: [], tools: [] }))
}));

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return {
    ...actual,
    useRouter: () => ({ push: pushMock, replace: replaceMock }),
    useRoute: () => routeMock
  };
});

import { useUserStore } from '@/store/modules/user';
import { useSettingsStore } from '@/store/modules/settings';
import { resetExpertBridge, takePendingExpert } from '@/views/smartdock/agent/bridge';
import ExpertsPage from './index.vue';

/**
 * 工单 C：专家页 /agent/experts（列表 + 召唤）。
 * 真实挂载页面（jsdom），接口走 mock，不碰网络。
 */

const E_CONTRACT: ExpertVo = {
  id: 1,
  slug: 'contract',
  name: '合同审阅',
  color: '#e5484d',
  category: '法务合规',
  tags: ['条款', '风险'],
  quickPrompts: [],
  description: '逐条审合同条款，标出风险点',
  publishStatus: 'shared',
  sourceKind: 'builtin',
  builtin: true,
  enabled: true,
  canEdit: false
};
const E_BID: ExpertVo = {
  id: 2,
  slug: 'bid',
  name: '投标检查',
  color: '#3b82f6',
  category: '法务合规',
  tags: ['招标'],
  quickPrompts: [],
  description: '检查招标文件',
  publishStatus: 'shared',
  sourceKind: 'manual',
  builtin: false,
  enabled: true,
  canEdit: true
};
const E_WEEK: ExpertVo = {
  id: 3,
  slug: 'weekly',
  name: '周报助手',
  color: '#22c55e',
  category: '办公效率',
  tags: ['周报'],
  quickPrompts: [],
  description: '汇总周进展',
  publishStatus: 'shared',
  sourceKind: 'builtin',
  builtin: true,
  enabled: true,
  canEdit: false
};
const E_OFF: ExpertVo = {
  id: 4,
  slug: 'off',
  name: '停用专家',
  color: null,
  category: '法务合规',
  tags: [],
  quickPrompts: [],
  description: '已停用',
  publishStatus: 'disabled',
  sourceKind: 'manual',
  builtin: false,
  enabled: false,
  canEdit: true
};
const ITEMS: ExpertVo[] = [E_CONTRACT, E_BID, E_WEEK, E_OFF];

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

function setPerms(perms: string[]): void {
  useUserStore().permissions = perms;
}

type WsTheme = 'orig-light' | 'orig-dark' | 'scheme-1' | 'scheme-2' | 'scheme-3';

/** 工作台主题（C1/C2/C7）：A 席在 settings store 里暴露 workbenchTheme，这里直接赋值切换 */
function setTheme(theme: WsTheme): void {
  useSettingsStore().workbenchTheme = theme;
}

async function mount(): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(ExpertsPage) });
  app.mount(host);
  await flush();
  return host;
}

function cards(root: HTMLElement): HTMLElement[] {
  return Array.from(root.querySelectorAll<HTMLElement>('.ex-card'));
}

beforeEach(() => {
  setActivePinia(createPinia());
  resetExpertBridge();
  vi.clearAllMocks();
  routeMock.query = {};
  setPerms(['*:*:*']);
  // 默认主题按 C1 口径 = 原版 · 浅色（显示分类封面）
  setTheme('orig-light');
  listExpertsMock.mockResolvedValue({ code: 200, msg: 'ok', data: { items: ITEMS } });
  getExpertMock.mockImplementation((id: number) => Promise.resolve({ ...(ITEMS.find((e) => e.id === id) ?? E_CONTRACT), lockVersion: 1 }));
});

afterEach(() => {
  vi.useRealTimers();
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
  resetExpertBridge();
});

describe('专家页 · 加载骨架 → 列表', () => {
  it('加载中（原版）：6 个封面骨架 + 15 个卡片骨架；完成后渲染分类封面、卡片与筛选选项', async () => {
    let resolveList: (v: unknown) => void = () => {};
    listExpertsMock.mockReturnValueOnce(new Promise((resolve) => (resolveList = resolve)));
    const root = await mount();
    expect(root.querySelectorAll('.ex-skeleton-cover').length).toBe(6);
    expect(root.querySelectorAll('.ex-skeleton-card').length).toBe(15);

    resolveList({ code: 200, msg: 'ok', data: { items: ITEMS } });
    await flush();

    expect(root.querySelector('.ex-skeleton-card')).toBeNull();
    expect(root.textContent ?? '').toContain('专家');
    expect(root.textContent ?? '').toContain('点卡片看详情，卡片页脚可直接召唤');
    // 页签：专家中心 + 我的专家（管理员带数量徽标）+ 专家团（第三页签）；不出现 专家/技能/连接器 那种顶部页签
    const tabs = Array.from(root.querySelectorAll('[role="tab"]')).map((t) => (t.textContent ?? '').trim());
    expect(tabs.length).toBe(3);
    expect(tabs[0]).toBe('专家中心');
    expect(tabs[1]).toContain('我的专家');
    expect(tabs[2]).toContain('专家团');
    // 卡片
    expect(cards(root).length).toBe(4);
    const c = root.querySelector('.ex-card[data-expert-id="1"]') as HTMLElement;
    expect(c.querySelector('.ex-name')?.textContent?.trim()).toBe('合同审阅');
    expect(c.querySelector('.ex-meta')?.textContent ?? '').toContain('法务合规');
    expect(c.querySelector('.ex-meta')?.textContent ?? '').toContain('预置专家');
    expect(c.querySelector('.ex-desc')?.textContent ?? '').toContain('逐条审合同条款');
    expect(c.querySelectorAll('.ex-tag').length).toBe(2);
    expect(c.querySelector('.ex-status')?.textContent ?? '').toContain('已启用 · 同租户可用');
    // 不显示 使用量 / 排名 / 版本号 / 专家 ID / 付费标签
    const cardText = c.textContent ?? '';
    for (const forbidden of ['使用量', '排名', 'v1', '付费', 'slug', 'contract']) {
      expect(cardText).not.toContain(forbidden);
    }
    // 停用卡：状态「已停用」且不出「召唤」
    const off = root.querySelector('.ex-card[data-expert-id="4"]') as HTMLElement;
    expect(off.querySelector('.ex-status')?.textContent ?? '').toContain('已停用');
    expect(off.querySelector('.ex-call')).toBeNull();
    // 原版（默认）显示分类封面：法务合规（3 位）、办公效率（1 位）
    const coverEls = Array.from(root.querySelectorAll<HTMLButtonElement>('.ex-cover'));
    expect(coverEls.map((el) => el.getAttribute('data-category'))).toEqual(['法务合规', '办公效率']);
    expect(coverEls[0].querySelector('.ex-cover-exp')?.textContent?.trim()).toBe('合同审阅');
    expect(coverEls[0].querySelectorAll('.ex-cover-exp').length).toBe(3);
    expect(coverEls[0].querySelector('.ex-cover-more')).toBeNull();
    expect(root.querySelectorAll('.ex-cover[aria-pressed="true"]').length).toBe(0);
    // 三列卡片墙（非方案三列表）
    expect(root.querySelector('.ex-grid')?.classList.contains('is-list')).toBe(false);
    expect(root.querySelector('.ex-card')?.classList.contains('is-list')).toBe(false);
    // 分类下拉选项来自数据去重
    const opts = Array.from(root.querySelectorAll<HTMLOptionElement>('.ex-filter select[aria-label="按分类筛选"] option')).map((o) =>
      o.textContent?.trim()
    );
    expect(opts).toEqual(['全部分类', '法务合规', '办公效率']);
    // 管理员：数量行 + 来源 / 状态筛选
    expect(root.querySelector('.ex-count')?.textContent ?? '').toContain('4 位 · 已启用 3');
    expect(root.querySelector('select[aria-label="按来源筛选"]')).not.toBeNull();
    expect(root.querySelector('select[aria-label="按状态筛选"]')).not.toBeNull();
  });

  it('无任何专家：空态「还没有可用的专家」', async () => {
    listExpertsMock.mockResolvedValueOnce({ code: 200, msg: 'ok', data: { items: [] } });
    const root = await mount();
    expect(root.textContent ?? '').toContain('还没有可用的专家');
    expect(cards(root).length).toBe(0);
  });

  it('失败：显示后端 msg + 重试；点重试后成功出列表', async () => {
    listExpertsMock.mockRejectedValueOnce({ msg: '后端忙，请稍后再试' });
    const root = await mount();
    expect(root.textContent ?? '').toContain('后端忙，请稍后再试');
    const retry = root.querySelector<HTMLButtonElement>('.ex-retry');
    expect(retry).not.toBeNull();
    expect(retry?.textContent ?? '').toContain('重试');
    listExpertsMock.mockResolvedValueOnce({ code: 200, msg: 'ok', data: { items: ITEMS } });
    retry?.click();
    await flush();
    expect(cards(root).length).toBe(4);
  });

  it('失败且无 msg：兜底文案「专家列表加载失败」', async () => {
    listExpertsMock.mockRejectedValueOnce({});
    const root = await mount();
    expect(root.textContent ?? '').toContain('专家列表加载失败');
  });
});

describe('专家页 · 主题变体（2026-12-26 C7）', () => {
  it('封面最多列 3 位专家名，多出来的用 +N 标出（不改分类筛选结果）', async () => {
    const many: ExpertVo[] = [
      ...ITEMS,
      { ...E_CONTRACT, id: 5, slug: 'extra', name: '额外专家', category: '法务合规' }
    ];
    listExpertsMock.mockResolvedValueOnce({ code: 200, msg: 'ok', data: { items: many } });
    const root = await mount();
    const legal = root.querySelector<HTMLButtonElement>('.ex-cover[data-category="法务合规"]') as HTMLButtonElement;
    expect(legal.querySelectorAll('.ex-cover-exp').length).toBe(3);
    expect(legal.querySelector('.ex-cover-more')?.textContent?.trim()).toBe('+1');
    legal.click();
    await flush();
    expect(cards(root).length).toBe(4);
  });

  it('原版浅色（orig-light）：显示分类封面；点击封面按分类筛选，再点同一个取消；分类下拉同步', async () => {
    const root = await mount();
    // 主题属性只挂 html 根节点（utils/theme.ts），页面根节点不再重复挂 data-ws-theme
    expect(root.querySelector('.ex-page')?.getAttribute('data-ws-theme')).toBeNull();
    expect(root.querySelectorAll('.ex-cover').length).toBe(2);

    const legal = root.querySelector<HTMLButtonElement>('.ex-cover[data-category="法务合规"]') as HTMLButtonElement;
    legal.click();
    await flush();
    expect(cards(root).map((c) => c.getAttribute('data-expert-id'))).toEqual(['1', '2', '4']);
    expect(legal.getAttribute('aria-pressed')).toBe('true');
    expect(legal.classList.contains('on')).toBe(true);
    expect((root.querySelector('select[aria-label="按分类筛选"]') as HTMLSelectElement).value).toBe('法务合规');

    legal.click();
    await flush();
    expect(cards(root).length).toBe(4);
    expect(legal.getAttribute('aria-pressed')).toBe('false');

    const office = root.querySelector<HTMLButtonElement>('.ex-cover[data-category="办公效率"]') as HTMLButtonElement;
    office.click();
    await flush();
    expect(cards(root).map((c) => c.getAttribute('data-expert-id'))).toEqual(['3']);
  });

  it.each(['orig-dark', 'scheme-1'] as const)('%s：同样显示分类封面（方案一降饱和色走样式，不改结构）', async (theme) => {
    setTheme(theme);
    const root = await mount();
    expect(root.querySelector('.ex-page')?.getAttribute('data-ws-theme')).toBeNull();
    expect(Array.from(root.querySelectorAll('.ex-cover')).map((el) => el.getAttribute('data-category'))).toEqual([
      '法务合规',
      '办公效率'
    ]);
    // 封面色不是方案三列表
    expect(root.querySelector('.ex-grid')?.classList.contains('is-list')).toBe(false);
  });

  it('方案一（scheme-1）加载中也有 6 个封面骨架', async () => {
    setTheme('scheme-1');
    listExpertsMock.mockReturnValueOnce(new Promise(() => {}));
    const root = await mount();
    expect(root.querySelectorAll('.ex-skeleton-cover').length).toBe(6);
  });

  it('方案二（scheme-2）：无封面（加载中无封面骨架）、卡片三列非列表，保持 master 现状', async () => {
    setTheme('scheme-2');
    listExpertsMock.mockReturnValueOnce(new Promise(() => {}));
    const loadingRoot = await mount();
    expect(loadingRoot.querySelectorAll('.ex-skeleton-cover').length).toBe(0);
    app?.unmount();
    app = null;
    host?.remove();
    host = null;

    listExpertsMock.mockResolvedValueOnce({ code: 200, msg: 'ok', data: { items: ITEMS } });
    const root = await mount();
    expect(root.querySelector('.ex-page')?.getAttribute('data-ws-theme')).toBeNull();
    expect(root.querySelectorAll('.ex-cover').length).toBe(0);
    expect(root.querySelector('.ex-grid')?.classList.contains('is-list')).toBe(false);
    expect(cards(root).length).toBe(4);
    expect(cards(root).every((c) => !c.classList.contains('is-list'))).toBe(true);
  });

  it('方案三（scheme-3）：无封面、专家中心改单列列表（.ex-grid.is-list + 卡片 is-list），召唤 / 批量勾选仍可用', async () => {
    setTheme('scheme-3');
    const root = await mount();
    expect(root.querySelector('.ex-page')?.getAttribute('data-ws-theme')).toBeNull();
    expect(root.querySelectorAll('.ex-cover').length).toBe(0);
    const grid = root.querySelector('.ex-grid') as HTMLElement;
    expect(grid.classList.contains('is-list')).toBe(true);
    expect(cards(root).length).toBe(4);
    expect(cards(root).every((c) => c.classList.contains('is-list'))).toBe(true);

    // 列表视图仍能召唤（成员文案 / 管理员文案与页脚常驻不回退）
    const call = root.querySelector<HTMLButtonElement>('.ex-card[data-expert-id="1"] .ex-call') as HTMLButtonElement;
    expect(call.textContent ?? '').toContain('召唤');
    call.click();
    await flush();
    expect(pushMock).toHaveBeenCalledWith('/agent');
    expect(takePendingExpert()?.id).toBe(1);

    // 批量模式：卡片带 has-check 且不出召唤
    (root.querySelector('.ex-bulk-trigger') as HTMLButtonElement).click();
    await flush();
    const item = Array.from(root.querySelectorAll<HTMLButtonElement>('.ex-bulk-item')).find(
      (b) => (b.textContent ?? '').trim() === '批量停用'
    );
    item?.click();
    await flush();
    expect(root.querySelectorAll('.ex-card.is-list.has-check').length).toBeGreaterThan(0);
    expect(root.querySelectorAll('.ex-card .ex-call').length).toBe(0);
  });

  it('方案三（scheme-3）加载中：无封面骨架，骨架网格也走单列列表容器', async () => {
    setTheme('scheme-3');
    listExpertsMock.mockReturnValueOnce(new Promise(() => {}));
    const root = await mount();
    expect(root.querySelectorAll('.ex-skeleton-cover').length).toBe(0);
    expect(root.querySelectorAll('.ex-skeleton-card').length).toBe(15);
    expect(root.querySelector('.ex-grid')?.classList.contains('is-list')).toBe(true);
  });

  it('方案三（scheme-3）搜索 / 分类筛选照常工作', async () => {
    setTheme('scheme-3');
    const root = await mount();
    const catSel = root.querySelector<HTMLSelectElement>('select[aria-label="按分类筛选"]') as HTMLSelectElement;
    catSel.value = '办公效率';
    catSel.dispatchEvent(new Event('change', { bubbles: true }));
    await flush();
    expect(cards(root).map((c) => c.getAttribute('data-expert-id'))).toEqual(['3']);
    expect(root.querySelector('.ex-grid')?.classList.contains('is-list')).toBe(true);
  });
});

describe('专家页 · 搜索 / 筛选 / 空态 / 分类下拉', () => {
  it('搜索 300ms 防抖：无结果文案带关键词 + 清除筛选恢复；分类下拉 = 选中该分类', async () => {
    vi.useFakeTimers();
    const root = await mount();
    expect(cards(root).length).toBe(4);

    const input = root.querySelector<HTMLInputElement>('.ex-search-input') as HTMLInputElement;
    input.value = '找不到';
    input.dispatchEvent(new Event('input', { bubbles: true }));
    await flush();
    // 防抖未到：仍显示原列表
    expect(cards(root).length).toBe(4);
    vi.advanceTimersByTime(300);
    await flush();
    expect(root.textContent ?? '').toContain('没有找到「找不到」相关的专家');
    const clear = root.querySelector<HTMLButtonElement>('.ex-clear');
    expect(clear).not.toBeNull();
    clear?.click();
    await flush();
    expect(cards(root).length).toBe(4);

    // 分类下拉 → 分类筛选
    const catSel = root.querySelector<HTMLSelectElement>('select[aria-label="按分类筛选"]') as HTMLSelectElement;
    catSel.value = '办公效率';
    catSel.dispatchEvent(new Event('change', { bubbles: true }));
    await flush();
    expect(cards(root).map((c) => c.getAttribute('data-expert-id'))).toEqual(['3']);
    // 清空下拉恢复全部
    catSel.value = '';
    catSel.dispatchEvent(new Event('change', { bubbles: true }));
    await flush();
    expect(cards(root).length).toBe(4);
  });

  it('点卡片主体打开详情弹窗（工单 D）', async () => {
    const root = await mount();
    const c = root.querySelector('.ex-card') as HTMLElement;
    c.click();
    await flush();
    expect(root.querySelector('.exd-dialog')).not.toBeNull();
    expect(getExpertMock).toHaveBeenCalledWith(1);
  });

  it('管理员筛选：来源 / 状态', async () => {
    const root = await mount();
    const statusSel = root.querySelector<HTMLSelectElement>('select[aria-label="按状态筛选"]') as HTMLSelectElement;
    statusSel.value = 'disabled';
    statusSel.dispatchEvent(new Event('change', { bubbles: true }));
    await flush();
    expect(cards(root).map((c) => c.getAttribute('data-expert-id'))).toEqual(['4']);

    statusSel.value = '';
    statusSel.dispatchEvent(new Event('change', { bubbles: true }));
    const sourceSel = root.querySelector<HTMLSelectElement>('select[aria-label="按来源筛选"]') as HTMLSelectElement;
    sourceSel.value = 'builtin';
    sourceSel.dispatchEvent(new Event('change', { bubbles: true }));
    await flush();
    expect(cards(root).map((c) => c.getAttribute('data-expert-id'))).toEqual(['1', '3']);
  });

  it('?tab=mine 直接进「我的专家」页签', async () => {
    routeMock.query = { tab: 'mine' };
    const root = await mount();
    const active = root.querySelector('[role="tab"][aria-selected="true"]');
    expect(active?.textContent ?? '').toContain('我的专家');
    expect(root.textContent ?? '').toContain('还没有自建专家');
  });
});

describe('专家页 · 召唤与权限', () => {
  it('管理员：页脚按钮文案「召唤 ↗」，点击后回到 /agent 并写入待选专家（预填通道）', async () => {
    const root = await mount();
    const call = root.querySelector<HTMLButtonElement>('.ex-card[data-expert-id="1"] .ex-call') as HTMLButtonElement;
    expect(call).not.toBeNull();
    expect(call.textContent ?? '').toContain('召唤');
    call.click();
    await flush();
    expect(pushMock).toHaveBeenCalledWith('/agent');
    const pending = takePendingExpert();
    expect(pending?.id).toBe(1);
    expect(pending?.name).toBe('合同审阅');
  });

  it('成员（只有 assistant:use）：按钮文案「使用」，无管理入口、无状态筛选、页头带成员标签', async () => {
    setPerms(['smartdock:assistant:use']);
    // 接口对成员本该只回 shared（后端 AssistantExpertVisibilityTest 守）；这里故意把一条已停用也塞进回包，
    // 验前端这一层自己也会滤掉它——不然下面「成员看不到已停用」是空集上的断言（2026-12-22 R3-P2-08）
    listExpertsMock.mockResolvedValueOnce({ code: 200, msg: 'ok', data: { items: [E_CONTRACT, E_BID, E_WEEK, E_OFF] } });
    const root = await mount();
    const call = root.querySelector<HTMLButtonElement>('.ex-card[data-expert-id="1"] .ex-call') as HTMLButtonElement;
    expect(call.textContent ?? '').toContain('使用');
    expect(call.textContent ?? '').not.toContain('召唤');
    const buttons = Array.from(root.querySelectorAll('button')).map((b) => b.textContent ?? '');
    expect(buttons.some((t) => /新建专家|管理专家|编辑/.test(t))).toBe(false);
    expect(root.querySelector('[data-expert-manage]')).toBeNull();
    expect(root.textContent ?? '').toContain('成员视角 · 只读使用');
    expect(root.textContent ?? '').toContain('点卡片看详情，卡片页脚可直接使用');
    expect(root.querySelector('select[aria-label="按状态筛选"]')).toBeNull();
    expect(root.querySelector('.ex-bulk-trigger')).toBeNull();
    const tabs = Array.from(root.querySelectorAll('[role="tab"]')).map((t) => (t.textContent ?? '').trim());
    expect(tabs).toEqual(['专家中心', '专家团']);
    // 成员看不到已停用（回包里带了 E_OFF，卡片不出、数量行仍是 3 位）
    expect(root.querySelectorAll('.ex-card').length).toBe(3);
    expect(root.querySelector('.ex-card[data-expert-id="4"]')).toBeNull();
    expect(root.querySelector('.ex-count')?.textContent ?? '').toContain('3 位 · 同租户共享');
  });

  it('无 smartdock:assistant:use（且非超管）：页面不渲染内容并跳 /403', async () => {
    setPerms(['agentws:workspace:use']);
    const root = await mount();
    expect(root.textContent?.trim() ?? '').toBe('');
    expect(root.querySelector('.ex-grid')).toBeNull();
    expect(pushMock).not.toHaveBeenCalled();
    expect(replaceMock).toHaveBeenCalledWith('/403');
  });
});

describe('专家页 · 数字不骗人 / 批量模式（2026-12-22 真机矩阵读图）', () => {
  it('加载中：数量行写「正在加载专家…」，「我的专家」不带 0 徽标（示意图 hy-loading 的口径）', async () => {
    listExpertsMock.mockReturnValueOnce(new Promise(() => {}));
    const root = await mount();
    expect(root.querySelector('.ex-count')?.textContent ?? '').toBe('正在加载专家…');
    expect(root.querySelector('.ex-tab-badge')).toBeNull();
  });

  it('加载中（原版）：15 张卡片骨架每张都有头像块（.ex-sk-av 共 15 个），封面骨架 6 个，页签都不出数字徽标', async () => {
    listExpertsMock.mockReturnValueOnce(new Promise(() => {}));
    const root = await mount();
    expect(root.querySelectorAll('.ex-skeleton-cover').length).toBe(6);
    const cards = Array.from(root.querySelectorAll('.ex-skeleton-card'));
    expect(cards.length).toBe(15);
    expect(root.querySelectorAll('.ex-sk-av').length).toBe(15);
    expect(cards.every((c) => c.querySelectorAll('.ex-sk-av').length === 1)).toBe(true);
    const tabs = Array.from(root.querySelectorAll('[role="tab"]')).map((t) => (t.textContent ?? '').trim());
    expect(tabs).toEqual(['专家中心', '我的专家', '专家团']);
    expect(root.querySelectorAll('.ex-tab-badge').length).toBe(0);
  });

  it('读取失败：不出数量行和数量徽标；重试成功后「我的专家」徽标恢复为本人自建真数', async () => {
    useUserStore().userId = 7;
    const owned: ExpertVo[] = [
      { ...E_BID, id: 21, ownerId: 7, ownerName: '我' },
      { ...E_OFF, id: 22, ownerId: 7, ownerName: '我' },
      E_CONTRACT
    ];
    listExpertsMock.mockRejectedValueOnce({ msg: '后端忙' });
    const root = await mount();
    expect(root.textContent ?? '').toContain('后端忙');
    expect(root.querySelector('.ex-count')).toBeNull();
    expect(root.querySelector('.ex-tab-badge')).toBeNull();
    listExpertsMock.mockResolvedValueOnce({ code: 200, msg: 'ok', data: { items: owned } });
    (root.querySelector('.ex-retry') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.ex-tab-badge')?.textContent?.trim()).toBe('2');
  });

  it('加载失败：不出「0 位」这种假数字；重试成功后才出真数字', async () => {
    listExpertsMock.mockRejectedValueOnce({ msg: '后端忙' });
    const root = await mount();
    expect(root.textContent ?? '').toContain('后端忙');
    expect(root.querySelector('.ex-count')).toBeNull();
    expect(root.querySelector('.ex-tab-badge')).toBeNull();
    listExpertsMock.mockResolvedValueOnce({ code: 200, msg: 'ok', data: { items: ITEMS } });
    (root.querySelector<HTMLButtonElement>('.ex-retry') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.ex-count')?.textContent ?? '').toContain('4 位 · 已启用 3');
    expect(root.querySelector('.ex-tab-badge')).not.toBeNull();
  });

  it('批量模式：卡片不出「召唤」按钮（勾选框把名字往右挤，按钮会盖住名字）；退出后恢复', async () => {
    const root = await mount();
    expect(root.querySelectorAll('.ex-card .ex-call').length).toBe(3);
    (root.querySelector('.ex-bulk-trigger') as HTMLButtonElement).click();
    await flush();
    const item = Array.from(root.querySelectorAll<HTMLButtonElement>('.ex-bulk-item')).find(
      (b) => (b.textContent ?? '').trim() === '批量停用'
    );
    item?.click();
    await flush();
    expect(root.querySelectorAll('.ex-card.has-check').length).toBeGreaterThan(0);
    expect(root.querySelectorAll('.ex-card .ex-call').length).toBe(0);
    (root.querySelector('.ex-bulk-cancel') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelectorAll('.ex-card .ex-call').length).toBe(3);
  });
});

const HERE = path.dirname(fileURLToPath(import.meta.url));
const PAGE_SRC = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');
const CARD_SRC = fs.readFileSync(path.resolve(HERE, 'ExpertCard.vue'), 'utf8');

/** 取出某条选择器规则的花括号内部文本（先去掉注释，免得注释里的字样把守卫骗过去）。 */
function ruleBody(src: string, selector: string): string {
  const css = src.replace(/\/\*[\s\S]*?\*\//g, '');
  const at = css.indexOf(selector);
  if (at < 0) throw new Error(`找不到规则：${selector}`);
  const open = css.indexOf('{', at);
  const close = css.indexOf('}', open);
  return css.slice(open + 1, close);
}

/** 取出同名 @media 查询的全部块（同名媒体头在文件里可能有好几个，按花括号配对逐个截到块尾）。 */
function mediaBlocks(src: string, query: string): string[] {
  const css = src.replace(/\/\*[\s\S]*?\*\//g, '');
  const head = `@media (${query}) {`;
  const out: string[] = [];
  for (let at = css.indexOf(head); at >= 0; at = css.indexOf(head, at + head.length)) {
    let depth = 0;
    for (let i = css.indexOf('{', at); i < css.length; i++) {
      if (css[i] === '{') depth++;
      else if (css[i] === '}' && --depth === 0) {
        out.push(css.slice(at, i + 1));
        break;
      }
    }
  }
  return out;
}

describe('专家页 · 源码守卫', () => {
  it('「批量操作」那一组靠自己贴到工具条右边（.ex-actions 带 margin-left: auto）：数量行不在时它原来会跳到左边（2026-12-22 真机）', () => {
    expect(ruleBody(PAGE_SRC, '.ex-actions {')).toMatch(/margin-left:\s*auto/);
  });

  it('搜索框铺满外框高度（手机档外框 44px，V1 复核实测输入框只有 20px 高）：外框内任意一点都能点进去输入', () => {
    expect(ruleBody(PAGE_SRC, '.ex-search-input {')).toMatch(/align-self:\s*stretch/);
  });

  it('方案三列表：.ex-grid.is-list 单列（覆盖 768 三列）；外层容器有细线框，不改其它主题的网格', () => {
    expect(ruleBody(PAGE_SRC, '.ex-grid.is-list {')).toMatch(/grid-template-columns:\s*minmax\(0,\s*1fr\)/);
    // 基础网格仍保留 2 列 / 768 三列（方案一 / 方案二口径）
    expect(ruleBody(PAGE_SRC, '.ex-grid {')).toMatch(/grid-template-columns:\s*repeat\(2,/);
  });

  it('方案三列表容器：卡片焦点框内缩，不被列表容器的 overflow: hidden 裁掉（第三轮审查 P2-3）', () => {
    expect(ruleBody(PAGE_SRC, '.ex-grid.is-list {')).toMatch(/overflow:\s*hidden\s*;/);
    // 容器带圆角要裁剪；卡片原本的 outline 2px + offset 2px 外扩 4px 会被裁掉（左右与首末行上下）→
    // 列表卡片改画内缩描边（offset -2px），四边都落在容器可见区域内
    expect(ruleBody(PAGE_SRC, '.ex-grid.is-list .ex-card:focus-visible {')).toMatch(/outline-offset:\s*-2px\s*;/);
  });

  it('原版 · 浅色 / 深色恢复改版前断点：768–959 两列、≥960 三列、≥1280 五列', () => {
    // 2026-12-26 第二轮审查：原先按 indexOf 找媒体头、再往后切一大段，先命中的是 .ex-covers 的同名媒体块，
    // 把 .ex-grid 的断点值改坏也不会红。这里钉的是「这个媒体查询的块里，原版两套的 .ex-grid 是几列」。
    const origGrid = (cols: number) =>
      new RegExp(
        `html\\[data-ws-theme='orig-light'\\] \\.ex-grid,\\s*html\\[data-ws-theme='orig-dark'\\] \\.ex-grid \\{\\s*grid-template-columns:\\s*repeat\\(${cols},`
      );
    const blocksWithOrigGrid = (query: string) =>
      mediaBlocks(PAGE_SRC, query).filter((b) => /html\[data-ws-theme='orig-(light|dark)'\] \.ex-grid/.test(b));
    for (const [query, cols] of [
      ['min-width: 768px) and (max-width: 959px', 2],
      ['min-width: 960px', 3],
      ['min-width: 1280px', 5]
    ] as Array<[string, number]>) {
      const blocks = blocksWithOrigGrid(query);
      expect(blocks, `${query} 里应有且只有一块带原版 .ex-grid 断点`).toHaveLength(1);
      expect(blocks[0]).toMatch(origGrid(cols));
    }
    // 基础网格（方案一 / 方案二）只认 ≥768 三列；≥960 / ≥1280 两档里不许再出现不带主题前缀的 .ex-grid
    const baseGrid = (query: string) => mediaBlocks(PAGE_SRC, query).filter((b) => /\n\s*\.ex-grid \{/.test(b));
    expect(baseGrid('min-width: 768px')).toHaveLength(1);
    expect(baseGrid('min-width: 768px')[0]).toMatch(/\n\s*\.ex-grid \{\s*grid-template-columns:\s*repeat\(3,/);
    expect(baseGrid('min-width: 960px')).toHaveLength(0);
    expect(baseGrid('min-width: 1280px')).toHaveLength(0);
  });

  it('方案一封面用降饱和柔和色（color-mix + 全局令牌），原版封面保留原分类配色', () => {
    const scheme1 = PAGE_SRC.slice(PAGE_SRC.indexOf("html[data-ws-theme='scheme-1'] .ex-cover {"));
    expect(scheme1).toContain('color-mix(');
    expect(scheme1).toContain('var(--el-color-primary-light-9)');
    expect(PAGE_SRC).toContain('var(--el-color-success-light-9)');
    expect(PAGE_SRC).toContain('var(--color-ask-surface)');
  });

  it('手机档隐藏分类封面（原版规则：390 不让封面占首屏），分类筛选仍在下拉里', () => {
    const media = PAGE_SRC.slice(PAGE_SRC.indexOf('@media (max-width: 640px)'));
    expect(media).toMatch(/\.ex-covers\s*\{\s*display:\s*none;/);
  });

  it('主题接线：展示封面三主题（原版浅/原版深/方案一）与列表单主题（方案三）常量', () => {
    expect(PAGE_SRC).toContain("['orig-light', 'orig-dark', 'scheme-1']");
    expect(PAGE_SRC).toContain("wsTheme.value === 'scheme-3'");
    expect(PAGE_SRC).toContain(':list="isList"');
    // 主题先归一化再分支（与首页同口径），且不再在页面根节点重复挂 data-ws-theme
    expect(PAGE_SRC).toContain('normalizeWorkbenchTheme(settingsStore.workbenchTheme)');
    expect(PAGE_SRC).not.toContain(':data-ws-theme="wsTheme"');
  });

  it('专家页与卡片样式不写字面色值（hex / rgb / hsl 字面量）', () => {
    for (const src of [PAGE_SRC, CARD_SRC]) {
      const css = src.replace(/\/\*[\s\S]*?\*\//g, '');
      expect(css.match(/#[0-9a-fA-F]{3,8}\b/g) ?? []).toEqual([]);
      expect(css.match(/(?:color|background|background-color|border-color)\s*:\s*(?:rgba?|hsla?)\(/g) ?? []).toEqual([]);
    }
  });
});

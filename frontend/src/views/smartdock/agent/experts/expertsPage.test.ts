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
  it('加载中：6 个封面骨架 + 15 个卡片骨架；完成后渲染卡片、分类封面与筛选选项', async () => {
    let resolveList: (v: unknown) => void = () => {};
    listExpertsMock.mockReturnValueOnce(new Promise((resolve) => (resolveList = resolve)));
    const root = await mount();
    expect(root.querySelectorAll('.ex-skeleton-cover').length).toBe(6);
    expect(root.querySelectorAll('.ex-skeleton-card').length).toBe(15);

    resolveList({ code: 200, msg: 'ok', data: { items: ITEMS } });
    await flush();

    expect(root.querySelector('.ex-skeleton-card')).toBeNull();
    expect(root.textContent ?? '').toContain('专家');
    expect(root.textContent ?? '').toContain('点卡片看详情，悬停卡片可直接召唤');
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
    // 分类封面（按已有分类动态生成：法务合规 / 办公效率）
    const covers = Array.from(root.querySelectorAll<HTMLElement>('.ex-cover')).map((el) => el.getAttribute('data-category'));
    expect(covers).toEqual(['法务合规', '办公效率']);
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

describe('专家页 · 搜索 / 筛选 / 空态 / 封面', () => {
  it('搜索 300ms 防抖：无结果文案带关键词 + 清除筛选恢复；分类封面点击 = 选中该分类', async () => {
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

    // 封面点击 → 分类筛选
    const coverOffice = root.querySelector<HTMLButtonElement>('.ex-cover[data-category="办公效率"]') as HTMLButtonElement;
    coverOffice.click();
    await flush();
    expect(cards(root).map((c) => c.getAttribute('data-expert-id'))).toEqual(['3']);
    // 再点一次取消筛选
    coverOffice.click();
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
  it('管理员：悬停按钮文案「召唤 ↗」，点击后回到 /agent 并写入待选专家（预填通道）', async () => {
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
    expect(root.textContent ?? '').toContain('点卡片看详情，悬停卡片可直接使用');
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

  it('加载中：15 张卡片骨架每张都有头像块（.ex-sk-av 共 15 个），封面骨架 6 个，两个页签都不出数字徽标', async () => {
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

/** 取出某条选择器规则的花括号内部文本（先去掉注释，免得注释里的字样把守卫骗过去）。 */
function ruleBody(src: string, selector: string): string {
  const css = src.replace(/\/\*[\s\S]*?\*\//g, '');
  const at = css.indexOf(selector);
  if (at < 0) throw new Error(`找不到规则：${selector}`);
  const open = css.indexOf('{', at);
  const close = css.indexOf('}', open);
  return css.slice(open + 1, close);
}

describe('专家页 · 源码守卫', () => {
  it('「批量操作」那一组靠自己贴到工具条右边（.ex-actions 带 margin-left: auto）：数量行不在时它原来会跳到左边（2026-12-22 真机）', () => {
    expect(ruleBody(PAGE_SRC, '.ex-actions {')).toMatch(/margin-left:\s*auto/);
  });

  it('搜索框铺满外框高度（手机档外框 44px，V1 复核实测输入框只有 20px 高）：外框内任意一点都能点进去输入', () => {
    expect(ruleBody(PAGE_SRC, '.ex-search-input {')).toMatch(/align-self:\s*stretch/);
  });
});

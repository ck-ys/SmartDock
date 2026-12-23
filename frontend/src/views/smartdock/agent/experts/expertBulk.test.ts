/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import type { ExpertVo } from '@/api/smartdock/assistant/expert';

const api = vi.hoisted(() => ({
  listExperts: vi.fn(),
  batchToggleExperts: vi.fn()
}));
const routerMock = vi.hoisted(() => ({
  push: vi.fn(() => Promise.resolve()),
  replace: vi.fn(() => Promise.resolve())
}));
const routeMock = vi.hoisted(() => ({ query: {} as Record<string, string>, path: '/agent/experts' }));
const ep = vi.hoisted(() => ({
  confirmMock: vi.fn()
}));

vi.mock('@/api/smartdock/assistant/expert', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expert')>();
  return { ...actual, ...api };
});
vi.mock('@/api/smartdock/assistant/subagent', () => ({
  getSubagentOptions: vi.fn(() => Promise.resolve({ models: [], tools: [] }))
}));
vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return {
    ...actual,
    useRouter: () => ({ push: routerMock.push, replace: routerMock.replace }),
    useRoute: () => routeMock
  };
});
vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return {
    ...actual,
    ElMessageBox: { ...actual.ElMessageBox, confirm: (...args: unknown[]) => ep.confirmMock(...args) }
  };
});

import { useUserStore } from '@/store/modules/user';
import ExpertsPage from './index.vue';

/** 工单 D：专家中心批量启停（勾选规则 / 确认框 / 部分失败提示）。 */

function expert(id: number, name: string, publishStatus: ExpertVo['publishStatus'], enabled: boolean): ExpertVo {
  return {
    id,
    slug: `s-${id}`,
    name,
    color: '#2f5fd0',
    category: '法务合规',
    tags: [],
    quickPrompts: [],
    description: `${name}简介`,
    publishStatus,
    sourceKind: 'manual',
    builtin: false,
    enabled,
    canEdit: true,
    ownerId: 7,
    ownerName: '我'
  };
}

const ITEMS = [
  expert(1, '甲', 'shared', true),
  expert(2, '乙', 'shared', true),
  expert(3, '丙', 'disabled', false)
];

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(ExpertsPage) });
  app.mount(host);
  await flush();
  return host;
}

async function enterBulk(root: HTMLElement, label: '批量停用' | '批量启用'): Promise<void> {
  (root.querySelector('.ex-bulk-trigger') as HTMLButtonElement).click();
  await flush();
  const item = Array.from(root.querySelectorAll<HTMLButtonElement>('.ex-bulk-item')).find((b) => (b.textContent ?? '').trim() === label);
  item?.click();
  await flush();
}

function checkbox(root: HTMLElement, id: number): HTMLInputElement {
  return root.querySelector(`.ex-card[data-expert-id="${id}"] .ex-check input`) as HTMLInputElement;
}

beforeEach(() => {
  setActivePinia(createPinia());
  vi.clearAllMocks();
  routeMock.query = {};
  useUserStore().permissions = ['*:*:*'];
  useUserStore().userId = 7;
  api.listExperts.mockResolvedValue({ code: 200, msg: 'ok', data: { items: ITEMS } });
  api.batchToggleExperts.mockResolvedValue({ ok: ['1'], failed: [{ id: 2, reason: '专家不存在' }] });
  ep.confirmMock.mockResolvedValue(undefined);
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('专家中心 · 批量模式', () => {
  it('批量停用：只允许勾选启用的；全选只选可停用项；确认后调用接口并展示成功 / 失败明细', async () => {
    const root = await mount();
    await enterBulk(root, '批量停用');
    await flush();

    const bar = root.querySelector('.ex-bulkbar') as HTMLElement;
    expect(bar).not.toBeNull();
    expect(bar.textContent ?? '').toContain('已选 0 个');
    // 停用的丙不可勾选
    expect(checkbox(root, 1).disabled).toBe(false);
    expect(checkbox(root, 3).disabled).toBe(true);

    checkbox(root, 1).click();
    await flush();
    expect(root.querySelector('.ex-bulkbar')?.textContent ?? '').toContain('已选 1 个');

    (root.querySelector('.ex-bulk-all') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.ex-bulkbar')?.textContent ?? '').toContain('已选 2 个');
    expect(checkbox(root, 3).checked).toBe(false);

    (root.querySelector('.ex-bulk-run') as HTMLButtonElement).click();
    await flush();
    expect(ep.confirmMock).toHaveBeenCalledTimes(1);
    expect(String(ep.confirmMock.mock.calls[0][0])).toContain('批量停用');
    expect(api.batchToggleExperts).toHaveBeenCalledWith([1, 2], false);
    expect(root.querySelector('.ex-bulk-result')?.textContent ?? '').toContain('成功 1 个，失败 1 个');
    expect(root.querySelector('.ex-bulk-fail')?.textContent ?? '').toContain('专家不存在');
  });

  it('批量启用：只允许勾选已停用的专家；确认后 enabled=true', async () => {
    api.batchToggleExperts.mockResolvedValueOnce({ ok: ['3'], failed: [] });
    const root = await mount();
    await enterBulk(root, '批量启用');
    await flush();
    expect(checkbox(root, 1).disabled).toBe(true);
    expect(checkbox(root, 3).disabled).toBe(false);
    checkbox(root, 3).click();
    await flush();
    (root.querySelector('.ex-bulk-run') as HTMLButtonElement).click();
    await flush();
    expect(api.batchToggleExperts).toHaveBeenCalledWith([3], true);
    expect(root.querySelector('.ex-bulk-result')?.textContent ?? '').toContain('成功 1 个，失败 0 个');
  });

  it('确认框取消：不调用批量接口', async () => {
    ep.confirmMock.mockRejectedValueOnce(new Error('cancel'));
    const root = await mount();
    await enterBulk(root, '批量停用');
    await flush();
    checkbox(root, 1).click();
    await flush();
    (root.querySelector('.ex-bulk-run') as HTMLButtonElement).click();
    await flush();
    expect(ep.confirmMock).toHaveBeenCalledTimes(1);
    expect(api.batchToggleExperts).not.toHaveBeenCalled();
  });

  it('取消批量模式：勾选框消失', async () => {
    const root = await mount();
    await enterBulk(root, '批量停用');
    await flush();
    expect(root.querySelector('.ex-check')).not.toBeNull();
    (root.querySelector('.ex-bulk-cancel') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.ex-check')).toBeNull();
    expect(root.querySelector('.ex-bulkbar')).toBeNull();
  });

  it('批量操作菜单：点在菜单外面收起，不进批量模式（2026-12-22 宿主自审：原先只能再点一下按钮才收）', async () => {
    const root = await mount();
    const trigger = root.querySelector('.ex-bulk-trigger') as HTMLButtonElement;
    trigger.click();
    await flush();
    expect(root.querySelector('.ex-bulk-pop')).not.toBeNull();
    document.body.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    await flush();
    expect(root.querySelector('.ex-bulk-pop')).toBeNull();
    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(root.querySelector('.ex-bulkbar')).toBeNull();
  });

  it('批量操作菜单：按 Esc 收起；点在菜单里面不收（收了选项就点不到了）；收起后还能重新打开', async () => {
    const root = await mount();
    const trigger = root.querySelector('.ex-bulk-trigger') as HTMLButtonElement;
    trigger.click();
    await flush();
    expect(root.querySelector('.ex-bulk-pop')).not.toBeNull();

    (root.querySelector('.ex-bulk-pop') as HTMLElement).dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    await flush();
    expect(root.querySelector('.ex-bulk-pop')).not.toBeNull();

    document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await flush();
    expect(root.querySelector('.ex-bulk-pop')).toBeNull();

    trigger.click();
    await flush();
    expect(root.querySelector('.ex-bulk-pop')).not.toBeNull();
    // 真选一项（菜单已开着，直接点选项）：菜单收起、进批量模式
    const item = Array.from(root.querySelectorAll<HTMLButtonElement>('.ex-bulk-item')).find((b) => (b.textContent ?? '').trim() === '批量停用');
    item?.click();
    await flush();
    expect(root.querySelector('.ex-bulk-pop')).toBeNull();
    expect(root.querySelector('.ex-bulkbar')).not.toBeNull();
  });

  it('成员：没有「批量操作」与「+ 新建专家」', async () => {
    useUserStore().permissions = ['smartdock:assistant:use'];
    api.listExperts.mockResolvedValueOnce({ code: 200, msg: 'ok', data: { items: [ITEMS[0]] } });
    const root = await mount();
    expect(root.querySelector('.ex-bulk-trigger')).toBeNull();
    expect(root.querySelector('.ex-new')).toBeNull();
  });
});

/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, ref } from 'vue';
import type { App } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import type { ExpertVo } from '@/api/smartdock/assistant/expert';

const api = vi.hoisted(() => ({
  getExpert: vi.fn(),
  submitExpert: vi.fn(),
  withdrawExpert: vi.fn(),
  deleteExpert: vi.fn()
}));
const subagentApi = vi.hoisted(() => ({
  getSubagentOptions: vi.fn(() => Promise.resolve({ models: [], tools: [] }))
}));
const ep = vi.hoisted(() => ({
  confirmMock: vi.fn()
}));

vi.mock('@/api/smartdock/assistant/expert', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expert')>();
  return { ...actual, ...api };
});
vi.mock('@/api/smartdock/assistant/subagent', () => subagentApi);
vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return {
    ...actual,
    ElMessageBox: { ...actual.ElMessageBox, confirm: (...args: unknown[]) => ep.confirmMock(...args) }
  };
});

import { useUserStore } from '@/store/modules/user';
import MyExperts from './MyExperts.vue';

/** 工单 D：我的专家（我创建的 / 待审核子页签、状态操作、空态、权限显隐）。 */

function expert(partial: Partial<ExpertVo> & Pick<ExpertVo, 'id' | 'name' | 'publishStatus'>): ExpertVo {
  return {
    slug: `s-${partial.id}`,
    color: '#2f5fd0',
    category: '法务合规',
    tags: [],
    quickPrompts: [],
    description: '简介',
    sourceKind: 'manual',
    builtin: false,
    enabled: true,
    canEdit: true,
    ownerId: 7,
    ownerName: '我',
    ...partial
  };
}

const DRAFT = expert({ id: 11, name: '草稿专家', publishStatus: 'draft' });
const REJECTED = expert({ id: 12, name: '驳回专家', publishStatus: 'rejected' });
const PENDING = expert({ id: 13, name: '待审专家', publishStatus: 'pending' });
const SHARED = expert({ id: 14, name: '共享专家', publishStatus: 'shared' });
const DISABLED = expert({ id: 15, name: '停用专家', publishStatus: 'disabled', enabled: false });
const BUILTIN = expert({
  id: 16,
  name: '预置专家',
  publishStatus: 'shared',
  builtin: true,
  sourceKind: 'builtin',
  ownerId: null,
  ownerName: null,
  canEdit: false
});
const OTHERS = expert({ id: 17, name: '别人的专家', publishStatus: 'shared', ownerId: 8, ownerName: '别人' });
const ALL = [DRAFT, REJECTED, PENDING, SHARED, DISABLED, BUILTIN, OTHERS];

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

function setPerms(perms: string[]): void {
  const store = useUserStore();
  store.permissions = perms;
  store.userId = 7;
}

async function mount(props: Record<string, unknown> = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(MyExperts, { items: ALL, ...props }) });
  app.mount(host);
  await flush();
  return host;
}

function rowIds(root: HTMLElement): string[] {
  return Array.from(root.querySelectorAll<HTMLElement>('.me-row')).map((el) => el.getAttribute('data-expert-id') ?? '');
}

function actionsOf(root: HTMLElement, id: number): string[] {
  const row = root.querySelector(`.me-row[data-expert-id="${id}"]`);
  return Array.from(row?.querySelectorAll('.me-actions button') ?? []).map((b) => (b.textContent ?? '').trim());
}

beforeEach(() => {
  setActivePinia(createPinia());
  vi.clearAllMocks();
  setPerms(['*:*:*']);
  ep.confirmMock.mockResolvedValue(undefined);
  api.getExpert.mockImplementation((id: number) => Promise.resolve({ ...(ALL.find((e) => e.id === id) ?? DRAFT), lastRejectReason: '内容不完整' }));
  api.submitExpert.mockResolvedValue({ ...DRAFT, publishStatus: 'pending' });
  api.withdrawExpert.mockResolvedValue({ ...PENDING, publishStatus: 'draft' });
  api.deleteExpert.mockResolvedValue(undefined);
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('我的专家 · 我创建的列表', () => {
  it('只列当前用户的自建专家：预置专家与别人的专家不出现', async () => {
    const root = await mount();
    expect(rowIds(root)).toEqual(['11', '12', '13', '14', '15']);
    expect(root.textContent ?? '').not.toContain('预置专家');
    expect(root.textContent ?? '').not.toContain('别人的专家');
  });

  it('行头像显示专家图标：lucide / emoji 显示图标，无图标回落首字', async () => {
    const root = await mount({
      items: [
        expert({ id: 11, name: '草稿专家', publishStatus: 'draft', icon: 'lucide:file-text' }),
        expert({ id: 12, name: '驳回专家', publishStatus: 'rejected', icon: '📄' }),
        expert({ id: 13, name: '待审专家', publishStatus: 'pending', icon: null })
      ]
    });
    const r11 = root.querySelector('.me-row[data-expert-id="11"]') as HTMLElement;
    expect(r11.querySelector('.me-av .pico.is-lucide')).not.toBeNull();
    expect(r11.querySelector('.me-av')?.textContent?.trim() ?? '').not.toContain('草');
    const r12 = root.querySelector('.me-row[data-expert-id="12"]') as HTMLElement;
    expect(r12.querySelector('.me-av .pico.is-emoji')?.textContent).toBe('📄');
    const r13 = root.querySelector('.me-row[data-expert-id="13"]') as HTMLElement;
    expect(r13.querySelector('.me-av .pico')).toBeNull();
    expect(r13.querySelector('.me-av')?.textContent?.trim()).toBe('待');
  });

  it('按状态渲染操作按钮逐项', async () => {
    const root = await mount();
    expect(actionsOf(root, 11)).toEqual(['提交审核', '编辑', '删除']);
    expect(actionsOf(root, 12)).toEqual(['编辑并提交', '查看', '删除']);
    expect(actionsOf(root, 13)).toEqual(['撤回', '查看']);
    expect(actionsOf(root, 14)).toEqual(['编辑', '查看']);
    expect(actionsOf(root, 15)).toEqual(['编辑', '查看']);
  });

  it('已驳回行显示最近一次驳回原因（按需取详情）', async () => {
    const root = await mount();
    expect(api.getExpert).toHaveBeenCalledWith(12);
    const row = root.querySelector('.me-row[data-expert-id="12"]');
    expect(row?.textContent ?? '').toContain('内容不完整');
    // 非驳回行不取详情
    expect(api.getExpert).not.toHaveBeenCalledWith(11);
  });

  it('空态：还没有自建专家 + 新建专家按钮', async () => {
    const root = await mount({ items: [BUILTIN, OTHERS] });
    expect(root.textContent ?? '').toContain('还没有自建专家');
    expect(root.querySelector('.me-new')?.textContent ?? '').toContain('新建专家');
    expect(rowIds(root)).toEqual([]);
  });

  it('右上固定说明文案', async () => {
    const root = await mount();
    expect(root.textContent ?? '').toContain('草稿 / 待审核 / 已驳回不进专家中心；审核通过后才向租户共享。');
  });
});

describe('我的专家 · 待审核子页签权限与数量', () => {
  it('无 expert:review 权限：不渲染「待审核」子页签', async () => {
    setPerms(['smartdock:assistant:subagent:edit']);
    const root = await mount();
    const tabs = Array.from(root.querySelectorAll('.me-subtab')).map((b) => (b.textContent ?? '').trim());
    expect(tabs).toEqual(['我创建的']);
    expect(root.textContent ?? '').not.toContain('待审核 1');
  });

  it('有 expert:review 权限：渲染「待审核 N」，N 来自列表 pending 条数', async () => {
    setPerms(['smartdock:assistant:expert:review']);
    const root = await mount();
    const tabs = Array.from(root.querySelectorAll('.me-subtab')).map((b) => (b.textContent ?? '').trim());
    expect(tabs).toEqual(['我创建的', '待审核 1']);
  });
});

describe('我的专家 · 行内操作', () => {
  it('提交审核：调用 submitExpert 并通知刷新', async () => {
    const onRefresh = vi.fn();
    host = document.createElement('div');
    document.body.appendChild(host);
    app = createApp({ render: () => h(MyExperts, { items: ALL, onRefresh }) });
    app.mount(host);
    await flush();
    const btn = Array.from(host.querySelectorAll<HTMLButtonElement>('.me-row[data-expert-id="11"] .me-actions button')).find(
      (b) => (b.textContent ?? '').trim() === '提交审核'
    );
    btn?.click();
    await flush();
    expect(api.submitExpert).toHaveBeenCalledWith(11);
    expect(onRefresh).toHaveBeenCalled();
  });

  it('撤回：调用 withdrawExpert 并通知刷新', async () => {
    const onRefresh = vi.fn();
    host = document.createElement('div');
    document.body.appendChild(host);
    app = createApp({ render: () => h(MyExperts, { items: ALL, onRefresh }) });
    app.mount(host);
    await flush();
    const btn = Array.from(host.querySelectorAll<HTMLButtonElement>('.me-row[data-expert-id="13"] .me-actions button')).find(
      (b) => (b.textContent ?? '').trim() === '撤回'
    );
    btn?.click();
    await flush();
    expect(api.withdrawExpert).toHaveBeenCalledWith(13);
    expect(onRefresh).toHaveBeenCalled();
  });

  it('删除：先确认；取消不删，确认后调用 deleteExpert 并刷新', async () => {
    const onRefresh = vi.fn();
    host = document.createElement('div');
    document.body.appendChild(host);
    app = createApp({ render: () => h(MyExperts, { items: ALL, onRefresh }) });
    app.mount(host);
    await flush();
    const btn = Array.from(host.querySelectorAll<HTMLButtonElement>('.me-row[data-expert-id="11"] .me-actions button')).find(
      (b) => (b.textContent ?? '').trim() === '删除'
    );
    ep.confirmMock.mockRejectedValueOnce(new Error('cancel'));
    btn?.click();
    await flush();
    expect(ep.confirmMock).toHaveBeenCalledTimes(1);
    expect(api.deleteExpert).not.toHaveBeenCalled();

    ep.confirmMock.mockResolvedValueOnce('confirm');
    btn?.click();
    await flush();
    expect(api.deleteExpert).toHaveBeenCalledWith(11);
    expect(onRefresh).toHaveBeenCalled();
  });

  it('查看：emit open-detail，不直接发写请求', async () => {
    const onOpen = vi.fn();
    host = document.createElement('div');
    document.body.appendChild(host);
    app = createApp({ render: () => h(MyExperts, { items: ALL, onOpenDetail: onOpen }) });
    app.mount(host);
    await flush();
    const btn = Array.from(host.querySelectorAll<HTMLButtonElement>('.me-row[data-expert-id="14"] .me-actions button')).find(
      (b) => (b.textContent ?? '').trim() === '查看'
    );
    btn?.click();
    await flush();
    expect(onOpen).toHaveBeenCalledWith(expect.objectContaining({ id: 14 }));
  });

  it('编辑：先取详情再打开页内表单', async () => {
    const root = await mount();
    const btn = Array.from(root.querySelectorAll<HTMLButtonElement>('.me-row[data-expert-id="14"] .me-actions button')).find(
      (b) => (b.textContent ?? '').trim() === '编辑'
    );
    btn?.click();
    await flush();
    expect(api.getExpert).toHaveBeenCalledWith(14);
    expect(root.querySelector('.ef-form')).not.toBeNull();
  });
});

describe('我的专家 · 驳回原因缓存（2026-12-22 宿主自审回修）', () => {
  it('改完再提交、第二次又被驳回：显示这一次的原因，不是上一次的旧原因', async () => {
    const state = ref<ExpertVo[]>(ALL);
    host = document.createElement('div');
    document.body.appendChild(host);
    app = createApp({ render: () => h(MyExperts, { items: state.value }) });
    app.mount(host);
    await flush();
    const rowText = () => host!.querySelector('.me-row[data-expert-id="12"]')?.textContent ?? '';
    expect(rowText()).toContain('内容不完整');

    // 改完提交：变成待审核，旧原因不再显示
    state.value = ALL.map((e) => (e.id === 12 ? { ...e, publishStatus: 'pending' as const } : e));
    await flush();
    expect(rowText()).not.toContain('驳回原因');

    // 第二次被驳回，这次原因不一样
    api.getExpert.mockImplementation(() => Promise.resolve({ ...REJECTED, lastRejectReason: '人设太短，请补边界说明' }));
    state.value = ALL.map((e) => (e.id === 12 ? { ...e, publishStatus: 'rejected' as const } : e));
    await flush();
    expect(api.getExpert.mock.calls.filter((c) => c[0] === 12).length).toBe(2);
    expect(rowText()).toContain('人设太短，请补边界说明');
    expect(rowText()).not.toContain('内容不完整');
  });

  it('同一条没离开「已驳回」、只在列表刷新里换了原因（如提交回包前审核人已驳回）：也要重取，不显示旧原因', async () => {
    const state = ref<ExpertVo[]>(ALL);
    host = document.createElement('div');
    document.body.appendChild(host);
    app = createApp({ render: () => h(MyExperts, { items: state.value }) });
    app.mount(host);
    await flush();
    const rowText = () => host!.querySelector('.me-row[data-expert-id="12"]')?.textContent ?? '';
    expect(rowText()).toContain('内容不完整');
    expect(api.getExpert.mock.calls.filter((c) => c[0] === 12).length).toBe(1);

    api.getExpert.mockImplementation(() => Promise.resolve({ ...REJECTED, lastRejectReason: '人设太短，请补边界说明' }));
    // 状态从 rejected 到 rejected（中间没渲染过 pending），只是列表刷新出新对象（描述改了）
    state.value = ALL.map((e) =>
      e.id === 12 ? { ...e, publishStatus: 'rejected' as const, description: '改过了' } : e
    );
    await flush();
    expect(api.getExpert.mock.calls.filter((c) => c[0] === 12).length).toBe(2);
    expect(rowText()).toContain('人设太短，请补边界说明');
    expect(rowText()).not.toContain('内容不完整');
  });
});

describe('我的专家 · 专家包来源标签（2026-12-24 视觉审查回修）', () => {
  it('sourceKind=package 的行显示「专家包」来源标签；自建行不显示', async () => {
    const root = await mount({
      items: [
        expert({ id: 21, name: '包内专家', publishStatus: 'shared', sourceKind: 'package' }),
        DRAFT
      ]
    });
    const pkgRow = root.querySelector('.me-row[data-expert-id="21"]') as HTMLElement;
    const tag = pkgRow.querySelector('.me-tag-pkg') as HTMLElement | null;
    expect(tag).not.toBeNull();
    expect(tag?.textContent?.trim()).toBe('专家包');
    expect(tag?.getAttribute('title')).toBe('来自专家包');
    const draftRow = root.querySelector('.me-row[data-expert-id="11"]') as HTMLElement;
    expect(draftRow.querySelector('.me-tag-pkg')).toBeNull();
  });
});

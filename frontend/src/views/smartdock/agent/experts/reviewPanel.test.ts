/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import type { ExpertVo } from '@/api/smartdock/assistant/expert';

const api = vi.hoisted(() => ({
  getExpert: vi.fn(),
  reviewExpert: vi.fn(),
  getExpertReviews: vi.fn()
}));

vi.mock('@/api/smartdock/assistant/expert', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expert')>();
  return { ...actual, ...api };
});

import ReviewPanel from './ReviewPanel.vue';

/** 工单 D：待审核子页签 ReviewPanel（驳回原因必填 / 先取详情拿 lockVersion / 审核记录 / 空态）。 */

function pending(id: number, name: string): ExpertVo {
  return {
    id,
    slug: `s-${id}`,
    name,
    color: '#2f5fd0',
    category: '法务合规',
    tags: [],
    quickPrompts: [],
    description: `${name}简介`,
    publishStatus: 'pending',
    sourceKind: 'manual',
    builtin: false,
    enabled: true,
    canEdit: true,
    ownerId: 7,
    ownerName: '张三'
  };
}

const ROWS = [pending(31, '待审甲'), pending(32, '待审乙')];

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(props: Record<string, unknown> = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(ReviewPanel, { items: ROWS, ...props }) });
  app.mount(host);
  await flush();
  return host;
}

function setValue(el: HTMLInputElement | HTMLTextAreaElement, value: string): void {
  el.value = value;
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.dispatchEvent(new Event('change', { bubbles: true }));
}

function rowBtn(root: HTMLElement, id: number, selector: string): HTMLButtonElement {
  return root.querySelector(`.rv-row[data-expert-id="${id}"] ${selector}`) as HTMLButtonElement;
}

beforeEach(() => {
  vi.clearAllMocks();
  api.getExpert.mockImplementation((id: number) => Promise.resolve({ ...(ROWS.find((r) => r.id === id) ?? ROWS[0]), lockVersion: 7 }));
  api.reviewExpert.mockResolvedValue({ ...ROWS[0], publishStatus: 'shared' });
  api.getExpertReviews.mockResolvedValue([
    { action: 'reject', reason: '描述不完整', operatorName: '李四', createTime: '2026-12-21 10:00:00' }
  ]);
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('ReviewPanel · 列表与空态', () => {
  it('空态：没有待审核的专家', async () => {
    const root = await mount({ items: [] });
    expect(root.textContent ?? '').toContain('没有待审核的专家');
    expect(root.querySelectorAll('.rv-row').length).toBe(0);
  });

  it('列表显示提交人、名称、分类、简介与三个操作', async () => {
    const root = await mount();
    const row = root.querySelector('.rv-row[data-expert-id="31"]') as HTMLElement;
    expect(row.textContent ?? '').toContain('张三');
    expect(row.textContent ?? '').toContain('待审甲');
    expect(row.textContent ?? '').toContain('法务合规');
    expect(row.textContent ?? '').toContain('待审甲简介');
    expect(rowBtn(root, 31, '.rv-view')?.textContent ?? '').toContain('查看');
    expect(rowBtn(root, 31, '.rv-approve')?.textContent ?? '').toContain('通过');
    expect(rowBtn(root, 31, '.rv-reject')?.textContent ?? '').toContain('驳回');
  });

  it('行头像显示专家图标：lucide / emoji 显示图标，无图标回落首字', async () => {
    const root = await mount({
      items: [
        { ...pending(31, '待审甲'), icon: 'lucide:file-text' },
        { ...pending(32, '待审乙'), icon: '📄' },
        { ...pending(33, '待审丙'), icon: null }
      ]
    });
    const r1 = root.querySelector('.rv-row[data-expert-id="31"]') as HTMLElement;
    expect(r1.querySelector('.rv-av .pico.is-lucide')).not.toBeNull();
    expect(r1.querySelector('.rv-av')?.textContent?.trim() ?? '').not.toContain('待');
    const r2 = root.querySelector('.rv-row[data-expert-id="32"]') as HTMLElement;
    expect(r2.querySelector('.rv-av .pico.is-emoji')?.textContent).toBe('📄');
    const r3 = root.querySelector('.rv-row[data-expert-id="33"]') as HTMLElement;
    expect(r3.querySelector('.rv-av .pico')).toBeNull();
    expect(r3.querySelector('.rv-av')?.textContent?.trim()).toBe('待');
  });
});

describe('ReviewPanel · 通过 / 驳回', () => {
  it('通过：先取详情拿 lockVersion 再调 review', async () => {
    const onRefresh = vi.fn();
    const root = await mount({ onRefresh });
    rowBtn(root, 31, '.rv-approve').click();
    await flush();
    expect(api.getExpert).toHaveBeenCalledWith(31);
    expect(api.reviewExpert).toHaveBeenCalledWith(31, { decision: 'approve', reason: '', lockVersion: 7 });
    expect(api.getExpert.mock.invocationCallOrder[0]).toBeLessThan(api.reviewExpert.mock.invocationCallOrder[0]);
    expect(onRefresh).toHaveBeenCalled();
  });

  it('驳回：弹输入框，原因为空不可提交，不发任何请求', async () => {
    const root = await mount();
    rowBtn(root, 31, '.rv-reject').click();
    await flush();
    expect(root.querySelector('.rv-reject-modal')).not.toBeNull();
    (root.querySelector('.rv-reject-submit') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.rv-reject-error')?.textContent ?? '').toContain('请填写驳回原因');
    expect(api.getExpert).not.toHaveBeenCalled();
    expect(api.reviewExpert).not.toHaveBeenCalled();
  });

  it('驳回：原因超过 500 字不可提交', async () => {
    const root = await mount();
    rowBtn(root, 31, '.rv-reject').click();
    await flush();
    const ta = root.querySelector('.rv-reject-reason') as HTMLTextAreaElement;
    expect(ta.getAttribute('maxlength')).toBe('500');
    setValue(ta, '原'.repeat(501));
    (root.querySelector('.rv-reject-submit') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.rv-reject-error')?.textContent ?? '').toContain('驳回原因最多 500 个字');
    expect(api.reviewExpert).not.toHaveBeenCalled();
  });

  it('驳回：只填空白原因同样不可提交', async () => {
    const root = await mount();
    rowBtn(root, 31, '.rv-reject').click();
    await flush();
    setValue(root.querySelector('.rv-reject-reason') as HTMLTextAreaElement, '   ');
    (root.querySelector('.rv-reject-submit') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.rv-reject-error')?.textContent ?? '').toContain('请填写驳回原因');
    expect(api.getExpert).not.toHaveBeenCalled();
    expect(api.reviewExpert).not.toHaveBeenCalled();
  });

  it('驳回：填原因后先取详情再调 review，成功通知刷新', async () => {
    const onRefresh = vi.fn();
    const root = await mount({ onRefresh });
    rowBtn(root, 31, '.rv-reject').click();
    await flush();
    setValue(root.querySelector('.rv-reject-reason') as HTMLTextAreaElement, '描述不完整');
    (root.querySelector('.rv-reject-submit') as HTMLButtonElement).click();
    await flush();
    expect(api.getExpert).toHaveBeenCalledWith(31);
    expect(api.reviewExpert).toHaveBeenCalledWith(31, { decision: 'reject', reason: '描述不完整', lockVersion: 7 });
    expect(api.getExpert.mock.invocationCallOrder[0]).toBeLessThan(api.reviewExpert.mock.invocationCallOrder[0]);
    expect(onRefresh).toHaveBeenCalled();
  });

  it('审核失败：提示后端 msg', async () => {
    api.reviewExpert.mockRejectedValueOnce({ msg: '无权审核' });
    const root = await mount();
    rowBtn(root, 31, '.rv-approve').click();
    await flush();
    expect(root.textContent ?? '').toContain('无权审核');
  });

  it('驳回弹窗：打开后焦点落在原因输入框；按 Esc 关闭并把焦点还回「驳回」按钮（2026-12-22 宿主自审）', async () => {
    const root = await mount();
    const btn = rowBtn(root, 31, '.rv-reject');
    btn.focus();
    btn.click();
    await flush();
    const ta = root.querySelector('.rv-reject-reason') as HTMLTextAreaElement;
    expect(ta).not.toBeNull();
    expect(document.activeElement).toBe(ta);
    ta.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await flush();
    expect(root.querySelector('.rv-reject-modal')).toBeNull();
    expect(api.getExpert).not.toHaveBeenCalled();
    expect(api.reviewExpert).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(btn);
  });

  it('驳回弹窗：提交进行中按 Esc 不关（这一下正在写库，不能把界面收走）', async () => {
    let release: (v: unknown) => void = () => {};
    api.getExpert.mockImplementationOnce(() => new Promise((resolve) => { release = resolve; }));
    const root = await mount();
    rowBtn(root, 31, '.rv-reject').click();
    await flush();
    const ta = root.querySelector('.rv-reject-reason') as HTMLTextAreaElement;
    setValue(ta, '描述不完整');
    (root.querySelector('.rv-reject-submit') as HTMLButtonElement).click();
    await flush();
    expect(api.getExpert).toHaveBeenCalledWith(31);
    ta.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await flush();
    expect(root.querySelector('.rv-reject-modal')).not.toBeNull();
    release({ ...ROWS[0], lockVersion: 7 });
    await flush();
    expect(api.reviewExpert).toHaveBeenCalledWith(31, { decision: 'reject', reason: '描述不完整', lockVersion: 7 });
  });
});

describe('ReviewPanel · 审核记录与查看', () => {
  it('展开审核记录：按需拉取并显示动作 / 原因 / 操作人 / 时间', async () => {
    const root = await mount();
    rowBtn(root, 31, '.rv-reviews-btn').click();
    await flush();
    expect(api.getExpertReviews).toHaveBeenCalledWith(31);
    const records = root.querySelector('.rv-records')?.textContent ?? '';
    expect(records).toContain('驳回');
    expect(records).toContain('描述不完整');
    expect(records).toContain('李四');
    expect(records).toContain('2026-12-21 10:00:00');
  });

  it('查看：emit open-detail', async () => {
    const onOpen = vi.fn();
    const root = await mount({ onOpenDetail: onOpen });
    rowBtn(root, 31, '.rv-view').click();
    await flush();
    expect(onOpen).toHaveBeenCalledWith(expect.objectContaining({ id: 31 }));
  });
});

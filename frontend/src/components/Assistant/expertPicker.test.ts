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

const { listExpertsMock, toggleExpertMock, pushMock, confirmMock } = vi.hoisted(() => ({
  listExpertsMock: vi.fn(),
  toggleExpertMock: vi.fn(),
  pushMock: vi.fn(() => Promise.resolve()),
  confirmMock: vi.fn((..._args: unknown[]) => Promise.resolve())
}));

vi.mock('@/api/smartdock/assistant/expert', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expert')>();
  return {
    ...actual,
    listExperts: (...args: unknown[]) => listExpertsMock(...args),
    toggleExpert: (...args: unknown[]) => toggleExpertMock(...args)
  };
});

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return { ...actual, useRouter: () => ({ push: pushMock }) };
});

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return {
    ...actual,
    ElMessageBox: { ...actual.ElMessageBox, confirm: (...args: unknown[]) => confirmMock(...args) }
  };
});

import { useUserStore } from '@/store/modules/user';
import {
  expertInConversation,
  registerNewTaskRunner,
  resetExpertBridge,
  selectExpert,
  selectedExpert,
  setExpertInConversation
} from '@/views/smartdock/agent/bridge';
import ExpertPicker from './ExpertPicker.vue';

/**
 * 工单 C：输入框「专家 ▾」选择器（列表 + 搜索 + 分组 + 键盘 + 停用项管理员入口）。
 * 真实组件挂载（jsdom），接口走 mock，不碰网络。
 */

const E_CONTRACT: ExpertVo = {
  id: 1,
  slug: 'contract',
  name: '合同审阅',
  color: '#e5484d',
  category: '法务合规',
  tags: ['条款', '风险'],
  quickPrompts: [],
  description: '逐条审合同条款',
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
const EXPERTS: ExpertVo[] = [E_CONTRACT, E_BID, E_WEEK, E_OFF];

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

async function mount(props: Record<string, unknown> = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(ExpertPicker, props) });
  app.mount(host);
  await flush();
  return host;
}

function trigger(root: HTMLElement): HTMLButtonElement {
  return root.querySelector<HTMLButtonElement>('.ex-pick-btn') as HTMLButtonElement;
}

async function open(root: HTMLElement): Promise<void> {
  trigger(root).click();
  await flush();
}

function rows(root: HTMLElement): HTMLButtonElement[] {
  return Array.from(root.querySelectorAll<HTMLButtonElement>('.expert-row'));
}

function rowById(root: HTMLElement, id: number): HTMLButtonElement | null {
  return root.querySelector<HTMLButtonElement>(`.expert-row[data-expert-id="${id}"]`);
}

function keydown(el: Element, key: string): void {
  el.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }));
}

beforeEach(() => {
  setActivePinia(createPinia());
  resetExpertBridge();
  vi.clearAllMocks();
  listExpertsMock.mockResolvedValue({ code: 200, msg: 'ok', data: { items: EXPERTS } });
  toggleExpertMock.mockResolvedValue({ ...E_OFF, publishStatus: 'shared', enabled: true });
  confirmMock.mockResolvedValue(undefined);
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
  resetExpertBridge();
});

describe('ExpertPicker · 弹层内容与分组', () => {
  it('成员打开：按分类分组（分类名小标题），行 = 头像 + 名称；停用专家不出现；弹层可访问属性齐全', async () => {
    setPerms(['smartdock:assistant:use']);
    const root = await mount();
    // 未选专家时按钮显示「专家」
    expect(trigger(root).textContent).toContain('专家');
    await open(root);

    expect(listExpertsMock).toHaveBeenCalledTimes(1);
    const pop = root.querySelector('[role="dialog"]') as HTMLElement;
    expect(pop).not.toBeNull();
    expect(pop.getAttribute('aria-label')).toBe('选择专家');
    const groups = Array.from(pop.querySelectorAll('.expert-grp-name')).map((n) => (n.textContent ?? '').trim());
    expect(groups).toEqual(['法务合规', '办公效率']);
    expect(rows(root).map((r) => r.getAttribute('data-expert-id'))).toEqual(['1', '2', '3']);
    expect(rowById(root, 4)).toBeNull();
    // 每行 24px 头像 + 名称
    const first = rowById(root, 1) as HTMLElement;
    expect(first.querySelector('.expert-av')?.textContent?.trim()).toBe('合');
    expect(first.querySelector('.expert-row-name')?.textContent?.trim()).toBe('合同审阅');
    // 不渲染「专家团」页签
    expect(pop.textContent ?? '').not.toContain('专家团');
  });

  it('行头像显示专家图标：lucide / emoji 显示图标，无图标回落名字首字', async () => {
    setPerms(['*:*:*']);
    listExpertsMock.mockResolvedValueOnce({
      code: 200,
      msg: 'ok',
      data: {
        items: [
          { ...E_CONTRACT, icon: 'lucide:file-text' },
          { ...E_BID, icon: '📄' },
          { ...E_WEEK, icon: null }
        ]
      }
    });
    const root = await mount();
    await open(root);

    const r1 = rowById(root, 1) as HTMLElement;
    expect(r1.querySelector('.expert-av .pico.is-lucide')).not.toBeNull();
    expect(r1.querySelector('.expert-av')?.textContent?.trim() ?? '').not.toContain('合');

    const r2 = rowById(root, 2) as HTMLElement;
    expect(r2.querySelector('.expert-av .pico.is-emoji')?.textContent).toBe('📄');

    const r3 = rowById(root, 3) as HTMLElement;
    expect(r3.querySelector('.expert-av .pico')).toBeNull();
    expect(r3.querySelector('.expert-av')?.textContent?.trim()).toBe('周');
  });

  it('顶部搜索框：按名称 / 标签过滤，无结果显示空提示', async () => {
    setPerms(['*:*:*']);
    const root = await mount();
    await open(root);
    const input = root.querySelector<HTMLInputElement>('.expert-search-input') as HTMLInputElement;
    expect(input).not.toBeNull();
    expect(root.querySelector<HTMLInputElement>('.expert-search-input')?.getAttribute('placeholder')).toContain('搜索');

    input.value = '周报';
    input.dispatchEvent(new Event('input', { bubbles: true }));
    await flush();
    expect(rows(root).map((r) => r.getAttribute('data-expert-id'))).toEqual(['3']);

    input.value = '招标';
    input.dispatchEvent(new Event('input', { bubbles: true }));
    await flush();
    expect(rows(root).map((r) => r.getAttribute('data-expert-id'))).toEqual(['2']);

    input.value = '不存在的词';
    input.dispatchEvent(new Event('input', { bubbles: true }));
    await flush();
    expect(rows(root).length).toBe(0);
    expect(root.querySelector('.expert-pick-empty')?.textContent ?? '').toContain('没有匹配的专家');
  });

  it('当前已选专家：按钮文字显示专家名；列表当前行高亮并带 ✓', async () => {
    setPerms(['*:*:*']);
    selectExpert({ id: 1, name: '合同审阅', color: '#e5484d' });
    const root = await mount();
    expect(trigger(root).textContent).toContain('合同审阅');
    await open(root);
    const on = rowById(root, 1) as HTMLElement;
    expect(on.classList.contains('on')).toBe(true);
    expect(on.getAttribute('aria-selected')).toBe('true');
    expect(on.querySelector('.expert-check')).not.toBeNull();
    const other = rowById(root, 2) as HTMLElement;
    expect(other.classList.contains('on')).toBe(false);
    expect(other.querySelector('.expert-check')).toBeNull();
  });
});

describe('ExpertPicker · 选择 / 键盘 / 关闭', () => {
  it('点一行：设为当前选中、弹层关闭', async () => {
    setPerms(['*:*:*']);
    const root = await mount();
    await open(root);
    (rowById(root, 3) as HTMLButtonElement).click();
    await flush();
    expect(selectedExpert.value?.id).toBe(3);
    expect(selectedExpert.value?.name).toBe('周报助手');
    expect(root.querySelector('[role="dialog"]')).toBeNull();
    expect(trigger(root).getAttribute('aria-expanded')).toBe('false');
  });

  it('键盘：↑↓ 移动、Enter 选中、Esc 关闭并回焦按钮', async () => {
    setPerms(['*:*:*']);
    const root = await mount();
    await open(root);
    const input = root.querySelector<HTMLInputElement>('.expert-search-input') as HTMLInputElement;
    // 打开即聚焦搜索框
    expect(document.activeElement).toBe(input);
    keydown(input, 'ArrowDown');
    await flush();
    keydown(input, 'Enter');
    await flush();
    expect(selectedExpert.value?.id).toBe(2);
    expect(root.querySelector('[role="dialog"]')).toBeNull();

    await open(root);
    const input2 = root.querySelector<HTMLInputElement>('.expert-search-input') as HTMLInputElement;
    keydown(input2, 'ArrowUp');
    await flush();
    keydown(input2, 'Escape');
    await flush();
    expect(root.querySelector('[role="dialog"]')).toBeNull();
    expect(document.activeElement).toBe(trigger(root));
  });

  it('点外部关闭弹层', async () => {
    setPerms(['*:*:*']);
    const root = await mount();
    await open(root);
    expect(root.querySelector('[role="dialog"]')).not.toBeNull();
    document.body.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    await flush();
    expect(root.querySelector('[role="dialog"]')).toBeNull();
  });

  it('已有会话里换专家：先弹「换专家会新开一个会话」，确认后开新任务并选中；取消则不变', async () => {
    setPerms(['*:*:*']);
    selectExpert({ id: 1, name: '合同审阅', color: '#e5484d' });
    setExpertInConversation(true);
    const runner = vi.fn(async () => {
      selectExpert(null);
      setExpertInConversation(false);
      return true;
    });
    const off = registerNewTaskRunner(runner);
    const root = await mount();
    await open(root);
    (rowById(root, 3) as HTMLButtonElement).click();
    await flush();
    expect(confirmMock).toHaveBeenCalledTimes(1);
    expect(String(confirmMock.mock.calls[0][0])).toBe('换专家会新开一个会话');
    expect(runner).toHaveBeenCalledTimes(1);
    expect(selectedExpert.value?.id).toBe(3);
    expect(expertInConversation.value).toBe(false);

    // 取消：不变
    selectExpert({ id: 1, name: '合同审阅', color: '#e5484d' });
    setExpertInConversation(true);
    runner.mockClear();
    confirmMock.mockRejectedValueOnce(new Error('cancel'));
    await open(root);
    (rowById(root, 3) as HTMLButtonElement).click();
    await flush();
    expect(runner).not.toHaveBeenCalled();
    expect(selectedExpert.value?.id).toBe(1);
    off();
  });
});

describe('ExpertPicker · 停用项仅管理员可见，启用并选择（工单 D）', () => {
  it('管理员点「启用并选择」：先调 toggle 启用，成功后按普通选中流程选中并关闭弹层', async () => {
    setPerms(['*:*:*']);
    const onEnable = vi.fn();
    const root = await mount({ onEnableAndSelect: onEnable });
    await open(root);
    const off = rowById(root, 4) as HTMLElement;
    expect(off).not.toBeNull();
    expect(off.textContent ?? '').toContain('启用并选择');
    off.click();
    await flush();
    expect(toggleExpertMock).toHaveBeenCalledWith(4, true);
    expect(onEnable).toHaveBeenCalledWith(4);
    expect(selectedExpert.value?.id).toBe(4);
    expect(root.querySelector('[role="dialog"]')).toBeNull();
  });

  it('启用失败：弹层保持打开并显示后端 msg，不改选中', async () => {
    setPerms(['*:*:*']);
    toggleExpertMock.mockRejectedValueOnce({ msg: '专家已被删除' });
    const root = await mount();
    await open(root);
    (rowById(root, 4) as HTMLElement).click();
    await flush();
    expect(toggleExpertMock).toHaveBeenCalledWith(4, true);
    expect(selectedExpert.value).toBeNull();
    expect(root.querySelector('[role="dialog"]')).not.toBeNull();
    expect(root.querySelector('.expert-pick-error')?.textContent ?? '').toContain('专家已被删除');
  });

  it('成员：停用专家整行不出现', async () => {
    setPerms(['smartdock:assistant:use']);
    const root = await mount();
    await open(root);
    expect(rowById(root, 4)).toBeNull();
  });
});

describe('ExpertPicker · 可见范围（只列同租户可用，停用仅管理员）', () => {
  const withStatus = (id: number, status: ExpertVo['publishStatus']): ExpertVo => ({
    ...E_CONTRACT,
    id,
    slug: `s-${id}`,
    name: `专家${id}`,
    publishStatus: status,
    enabled: status !== 'disabled'
  });
  const ALL_STATUS: ExpertVo[] = [
    withStatus(1, 'shared'),
    withStatus(2, 'draft'),
    withStatus(3, 'pending'),
    withStatus(4, 'rejected'),
    withStatus(5, 'disabled')
  ];

  it('成员：只出现 shared；草稿 / 待审核 / 已驳回 / 已停用都不出现', async () => {
    setPerms(['smartdock:assistant:use']);
    listExpertsMock.mockResolvedValueOnce({ code: 200, msg: 'ok', data: { items: ALL_STATUS } });
    const root = await mount();
    await open(root);
    expect(rows(root).map((r) => r.getAttribute('data-expert-id'))).toEqual(['1']);
    expect(root.textContent ?? '').not.toContain('启用并选择');
  });

  it('管理员：出现 shared 与 disabled（带「启用并选择」）；草稿 / 待审核 / 已驳回仍不出现', async () => {
    setPerms(['*:*:*']);
    listExpertsMock.mockResolvedValueOnce({ code: 200, msg: 'ok', data: { items: ALL_STATUS } });
    const root = await mount();
    await open(root);
    expect(rows(root).map((r) => r.getAttribute('data-expert-id'))).toEqual(['1', '5']);
    expect(rowById(root, 5)?.textContent ?? '').toContain('启用并选择');
  });
});

describe('ExpertPicker · 回车落在弹层里的按钮上（2026-12-22 宿主自审回修）', () => {
  it('焦点在第 3 行、鼠标悬停让高亮跑到第 1 行时按回车：选焦点所在的第 3 行，不是高亮行', async () => {
    setPerms(['*:*:*']);
    const root = await mount();
    await open(root);
    const third = rowById(root, 3) as HTMLButtonElement;
    third.focus();
    expect(document.activeElement).toBe(third);
    // 只悬停不点：高亮跟到第 1 行（activeIdx=0），焦点还在第 3 行
    rowById(root, 1)!.dispatchEvent(new MouseEvent('mouseenter'));
    await flush();
    expect(root.querySelector('.expert-row.active')?.getAttribute('data-expert-id')).toBe('1');
    expect(document.activeElement).toBe(third);
    const ev = new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true });
    third.dispatchEvent(ev);
    await flush();
    expect(selectedExpert.value?.id).toBe(3);
    // 拦下来是为了不让浏览器再补一次 click（否则选两遍）
    expect(ev.defaultPrevented).toBe(true);
  });

  it('焦点在「管理专家名册」上按回车：交给按钮自己的点击（不拦截），不拿去选专家', async () => {
    setPerms(['*:*:*']);
    const root = await mount();
    await open(root);
    const manage = root.querySelector<HTMLButtonElement>('.expert-manage') as HTMLButtonElement;
    manage.focus();
    const ev = new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true });
    manage.dispatchEvent(ev);
    await flush();
    expect(ev.defaultPrevented).toBe(false);
    expect(selectedExpert.value).toBeNull();
    // jsdom 不会像浏览器那样补 click，所以这里只验「弹层还开着、没选中人」；真机点验见矩阵脚本
    expect(root.querySelector('[role="dialog"]')).not.toBeNull();
  });

  it('焦点在搜索框按回车：选高亮的那一行（原有行为不倒退）', async () => {
    setPerms(['*:*:*']);
    const root = await mount();
    await open(root);
    const input = root.querySelector<HTMLInputElement>('.expert-search-input') as HTMLInputElement;
    keydown(input, 'ArrowDown');
    await flush();
    keydown(input, 'Enter');
    await flush();
    expect(selectedExpert.value?.id).toBe(2);
  });
});

describe('ExpertPicker · 分类交错时高亮与回车选中的是同一行（2026-12-22 G 席 P1 回修）', () => {
  // 展示顺序：法务合规 [1,2,4]、办公效率 [3]（flatRows = [1,2,4,3]）。
  // 旧实现按 visibleExperts 原始顺序给 row.index（1→0, 2→1, 3→2, 4→3），与 flatRows 下标错位：
  // 高亮用 row.index、↑↓ 与回车用 flatRows 下标，两边指的不是同一行。
  it('打开即以当前选中的专家为高亮行（选的是 id=3 周报助手，不是按原始顺序编号的另一行）', async () => {
    setPerms(['*:*:*']);
    selectExpert({ id: 3, name: '周报助手', color: '#22c55e' });
    const root = await mount();
    await open(root);
    expect(rows(root).map((r) => r.getAttribute('data-expert-id'))).toEqual(['1', '2', '4', '3']);
    expect(root.querySelector('.expert-row.active')?.getAttribute('data-expert-id')).toBe('3');
  });

  it('管理员视图：↑↓ 两次后高亮行与回车选中行一致（不再高亮一行、回车选另一行）', async () => {
    setPerms(['*:*:*']);
    const root = await mount();
    await open(root);
    const input = root.querySelector<HTMLInputElement>('.expert-search-input') as HTMLInputElement;
    keydown(input, 'ArrowDown');
    await flush();
    keydown(input, 'ArrowDown');
    await flush();
    // 第 3 个展示位置（下标 2）是 id=4（法务合规组里排在办公效率组前面的停用项）；旧代码高亮落在 id=3
    expect(root.querySelector('.expert-row.active')?.getAttribute('data-expert-id')).toBe('4');
    keydown(input, 'Enter');
    await flush();
    expect(selectedExpert.value?.id).toBe(4);
    expect(toggleExpertMock).toHaveBeenCalledWith(4, true);
  });

  it('焦点移进某一台（Tab）：高亮跟到那一台（@focus 同步 activeIdx）', async () => {
    setPerms(['*:*:*']);
    const root = await mount();
    await open(root);
    const third = rowById(root, 3) as HTMLButtonElement;
    third.focus();
    await flush();
    expect(root.querySelector('.expert-row.active')?.getAttribute('data-expert-id')).toBe('3');
    expect(rowById(root, 1)?.classList.contains('active')).toBe(false);
  });
});

describe('ExpertPicker · 手机档点按区（源码守卫）', () => {
  const SRC = fs.readFileSync(path.resolve(path.dirname(fileURLToPath(import.meta.url)), 'ExpertPicker.vue'), 'utf8');
  const mobile = (() => {
    const head = '@media (max-width: 640px)';
    const at = SRC.indexOf(head);
    if (at < 0) throw new Error('找不到手机档媒体查询');
    const open = SRC.indexOf('{', at);
    let depth = 0;
    for (let i = open; i < SRC.length; i++) {
      if (SRC[i] === '{') depth++;
      else if (SRC[i] === '}') {
        depth--;
        if (depth === 0) return SRC.slice(open + 1, i);
      }
    }
    throw new Error('手机档媒体查询括号不配对');
  })();

  it('「专家 ▾」按钮 28px 高：手机档用 ::after 把点按区上下各撑 8px（合计 44）', () => {
    const at = mobile.indexOf('.ex-pick-btn::after');
    expect(at).toBeGreaterThanOrEqual(0);
    const body = mobile.slice(at, mobile.indexOf('}', at));
    expect(body).toContain("content: ''");
    expect(body).toContain('top: -8px');
    expect(body).toContain('bottom: -8px');
  });

  it('搜索框铺满 44px 高的外框（外框内任意一点都能点进去输入）', () => {
    const at = SRC.indexOf('.expert-search-input {');
    const body = SRC.slice(at, SRC.indexOf('}', at));
    expect(body).toContain('align-self: stretch');
  });
});

describe('ExpertPicker · 管理入口按权限显示', () => {
  it('成员（无 subagent:edit 且非超管）：不显示「管理专家名册」', async () => {
    setPerms(['smartdock:assistant:use']);
    const root = await mount();
    await open(root);
    expect(root.querySelector('.expert-manage')).toBeNull();
  });

  it('管理员（subagent:edit）：显示「管理专家名册 ›」，点击跳 /agent/experts', async () => {
    setPerms(['smartdock:assistant:subagent:edit']);
    const root = await mount();
    await open(root);
    const manage = root.querySelector<HTMLButtonElement>('.expert-manage');
    expect(manage).not.toBeNull();
    expect(manage?.textContent ?? '').toContain('管理专家名册');
    manage?.click();
    await flush();
    expect(pushMock).toHaveBeenCalledWith('/agent/experts');
  });
});

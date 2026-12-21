/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createApp, h, nextTick, ref } from 'vue';
import type { App } from 'vue';
import ProjectIconPicker from './ProjectIconPicker.vue';
import { BusinessError } from '@/utils/businessError';

/**
 * 项目图标弹框（Q7-1 / 契约 §5.3）：结构 / 选中 / 应用（成功 / 失败）/ 清空 / 恢复默认 /
 * 取消 / Esc / 点遮罩不改 / 焦点陷阱 / 方向键 / 关闭后焦点回触发点 / 窄屏样式守卫。
 */

interface MountedPicker {
  applyIcon: ReturnType<typeof vi.fn>;
  applied: Array<string | null>;
  visible: ReturnType<typeof ref<boolean>>;
  modal: () => HTMLElement | null;
  scrim: () => HTMLElement | null;
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

function mountPicker(
  opts: {
    folderIcon?: string | null;
    applyIcon?: (folderId: string | number, icon: string | null) => Promise<unknown>;
    trigger?: HTMLElement;
  } = {}
): MountedPicker {
  const applyIcon = vi.fn(opts.applyIcon ?? (() => Promise.resolve({})));
  const applied: Array<string | null> = [];
  const visible = ref(true);
  const folder = {
    id: 123,
    name: '周会材料',
    icon: opts.folderIcon === undefined ? 'lucide:hammer' : opts.folderIcon
  };
  if (opts.trigger) {
    opts.trigger.focus();
  }
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    setup() {
      return () =>
        h(ProjectIconPicker, {
          visible: visible.value,
          folder,
          applyIcon,
          'onUpdate:visible': (value: boolean) => {
            visible.value = value;
          },
          onApplied: (icon: string | null) => {
            applied.push(icon);
          }
        });
    }
  });
  app.mount(host);
  return {
    applyIcon,
    applied,
    visible,
    modal: () => document.querySelector('.pip-modal') as HTMLElement | null,
    scrim: () => document.querySelector('.pip-scrim') as HTMLElement | null
  };
}

function buttonByText(text: string): HTMLButtonElement {
  const modal = document.querySelector('.pip-modal') as HTMLElement;
  const found = Array.from(modal.querySelectorAll('button')).find((b) => (b.textContent ?? '').trim() === text);
  if (!found) {
    throw new Error(`找不到按钮：${text}`);
  }
  return found as HTMLButtonElement;
}

function tabByText(text: string): HTMLButtonElement {
  const modal = document.querySelector('.pip-modal') as HTMLElement;
  const found = Array.from(modal.querySelectorAll('.pip-tab')).find((b) => (b.textContent ?? '').trim() === text);
  if (!found) {
    throw new Error(`找不到页签：${text}`);
  }
  return found as HTMLButtonElement;
}

function cells(): HTMLButtonElement[] {
  return Array.from(document.querySelectorAll('.pip-cell')) as HTMLButtonElement[];
}

function cellByIcon(icon: string): HTMLButtonElement {
  const found = cells().find((c) => c.getAttribute('data-icon') === icon);
  if (!found) {
    throw new Error(`找不到图标格：${icon}`);
  }
  return found;
}

async function typeSearch(value: string): Promise<void> {
  const input = document.querySelector('.pip-search-in') as HTMLInputElement;
  input.value = value;
  input.dispatchEvent(new Event('input', { bubbles: true }));
  await flush();
}

async function click(el: HTMLElement): Promise<void> {
  el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
  await flush();
}

beforeEach(() => {
  document.body.innerHTML = '';
});

afterEach(() => {
  if (app) {
    app.unmount();
    app = null;
  }
  host = null;
  document.body.innerHTML = '';
});

describe('项目图标弹框：结构', () => {
  it('标题 / 页签 / 搜索框占位 / 清空 / 三按钮 / dialog 语义 / 初始选中当前图标', async () => {
    const ctx = mountPicker({ folderIcon: 'lucide:hammer' });
    await flush();

    const modal = ctx.modal()!;
    expect(modal).not.toBeNull();
    expect(modal.getAttribute('role')).toBe('dialog');
    expect(modal.getAttribute('aria-modal')).toBe('true');
    expect(modal.getAttribute('aria-label')).toBe('项目图标 · 周会材料');
    expect(modal.querySelector('.pip-title')?.textContent).toContain('项目图标 · 周会材料');
    expect(tabByText('表情').getAttribute('aria-selected')).toBe('false');
    expect(tabByText('图标').getAttribute('aria-selected')).toBe('true');

    const input = modal.querySelector('.pip-search-in') as HTMLInputElement;
    expect(input.getAttribute('placeholder')).toBe('搜索图标...');
    expect(buttonByText('清空')).toBeTruthy();
    expect(buttonByText('恢复默认')).toBeTruthy();
    expect(buttonByText('取消')).toBeTruthy();
    expect(buttonByText('应用图标')).toBeTruthy();

    // 当前值是 lucide:hammer → 自动落在「图标」页签，锤子格选中
    const hammer = cellByIcon('lucide:hammer');
    expect(hammer.getAttribute('aria-pressed')).toBe('true');
    // 选中态只做高亮：Q7-1 模拟图与 ZCode 参考图都没有勾选标记，板上没列的可见元素不加
    expect(hammer.querySelector('.pip-check')).toBeNull();
    expect(cells().length).toBe(73);
  });

  it('空图标时落在「表情」页签，有分组且默认无选中', async () => {
    const ctx = mountPicker({ folderIcon: null });
    await flush();
    expect(tabByText('表情').getAttribute('aria-selected')).toBe('true');
    expect(document.querySelectorAll('.pip-group-label').length).toBeGreaterThan(0);
    expect(cells().some((c) => c.getAttribute('aria-pressed') === 'true')).toBe(false);
  });
});

describe('项目图标弹框：搜索 / 选中 / 应用', () => {
  it('「图标」页签支持中文关键词与英文 key 搜索，选中后应用成功 → 关闭并 emit applied', async () => {
    const ctx = mountPicker({ folderIcon: null });
    await flush();

    await click(tabByText('图标'));
    await typeSearch('锤子');
    expect(cells().some((c) => c.getAttribute('data-icon') === 'lucide:hammer')).toBe(true);

    await typeSearch('HAMMER');
    expect(cells().some((c) => c.getAttribute('data-icon') === 'lucide:hammer')).toBe(true);

    const hammer = cellByIcon('lucide:hammer');
    await click(hammer);
    expect(hammer.getAttribute('aria-pressed')).toBe('true');

    await click(buttonByText('应用图标'));
    expect(ctx.applyIcon).toHaveBeenCalledTimes(1);
    expect(ctx.applyIcon).toHaveBeenCalledWith(123, 'lucide:hammer');
    expect(ctx.applied).toEqual(['lucide:hammer']);
    expect(ctx.visible.value).toBe(false);
    await flush();
    expect(ctx.modal()).toBeNull();
  });

  it('「表情」页签支持中文关键词搜索，无结果时显示空态', async () => {
    mountPicker({ folderIcon: null });
    await flush();

    await typeSearch('火箭');
    expect(cellByIcon('🚀')).toBeTruthy();
    expect(cells().every((c) => c.getAttribute('data-icon') === '🚀')).toBe(true);

    await typeSearch('zzz-no-such');
    expect(cells().length).toBe(0);
    expect(document.querySelector('.pip-empty')?.textContent).toContain('没有找到匹配的图标');
  });

  it('切换页签时清空搜索词；已选值保留（点「清空」才清）', async () => {
    mountPicker({ folderIcon: null });
    await flush();
    await typeSearch('火箭');
    expect(cells().length).toBe(1);
    await click(cellByIcon('🚀'));
    expect(cellByIcon('🚀').getAttribute('aria-pressed')).toBe('true');

    await click(tabByText('图标'));
    const input = document.querySelector('.pip-search-in') as HTMLInputElement;
    expect(input.value).toBe('');
    expect(cells().length).toBe(73);

    await click(tabByText('表情'));
    expect(cellByIcon('🚀').getAttribute('aria-pressed')).toBe('true');
  });

  it('「清空」只清当前选择、不关弹框；之后应用提交 null', async () => {
    const ctx = mountPicker({ folderIcon: 'lucide:hammer' });
    await flush();
    expect(cellByIcon('lucide:hammer').getAttribute('aria-pressed')).toBe('true');

    await click(buttonByText('清空'));
    expect(ctx.modal()).not.toBeNull();
    expect(ctx.visible.value).toBe(true);
    expect(ctx.applyIcon).not.toHaveBeenCalled();
    expect(cells().some((c) => c.getAttribute('aria-pressed') === 'true')).toBe(false);

    await click(buttonByText('应用图标'));
    expect(ctx.applyIcon).toHaveBeenCalledWith(123, null);
    expect(ctx.applied).toEqual([null]);
    expect(ctx.visible.value).toBe(false);
  });

  it('应用失败：显示后端人话原因、弹框不关、保留当前选择，可重试成功', async () => {
    const ctx = mountPicker({
      folderIcon: null,
      applyIcon: () => Promise.reject(new BusinessError(400, '图标值太长：最多 64 个字符'))
    });
    await flush();

    await click(cellByIcon('🚀'));
    await click(buttonByText('应用图标'));

    expect(ctx.visible.value).toBe(true);
    expect(ctx.modal()).not.toBeNull();
    expect(ctx.applied).toEqual([]);
    expect(document.querySelector('.pip-error')?.textContent).toContain('图标值太长：最多 64 个字符');
    expect(cellByIcon('🚀').getAttribute('aria-pressed')).toBe('true');

    // 后端 HTTP 错误形态（response.data.msg）也取人话原因
    ctx.applyIcon.mockRejectedValueOnce({ response: { data: { msg: '项目不存在或无权访问' } } });
    await click(buttonByText('应用图标'));
    expect(document.querySelector('.pip-error')?.textContent).toContain('项目不存在或无权访问');
    expect(ctx.visible.value).toBe(true);

    // 重试成功
    ctx.applyIcon.mockResolvedValueOnce({});
    await click(buttonByText('应用图标'));
    expect(ctx.applyIcon).toHaveBeenLastCalledWith(123, '🚀');
    expect(ctx.applied).toEqual(['🚀']);
    expect(ctx.visible.value).toBe(false);
  });

  it('「恢复默认」把选择清成 null 并直接走同一应用流程', async () => {
    const ctx = mountPicker({ folderIcon: 'lucide:hammer' });
    await flush();

    await click(buttonByText('恢复默认'));
    expect(ctx.applyIcon).toHaveBeenCalledTimes(1);
    expect(ctx.applyIcon).toHaveBeenCalledWith(123, null);
    expect(ctx.applied).toEqual([null]);
    expect(ctx.visible.value).toBe(false);
  });

  it('「恢复默认」失败时弹框不关并显示原因', async () => {
    const ctx = mountPicker({
      folderIcon: 'lucide:hammer',
      applyIcon: () => Promise.reject(new BusinessError(404, '项目不存在或无权访问'))
    });
    await flush();

    await click(buttonByText('恢复默认'));
    expect(ctx.visible.value).toBe(true);
    expect(ctx.applied).toEqual([]);
    expect(document.querySelector('.pip-error')?.textContent).toContain('项目不存在或无权访问');
  });
});

describe('项目图标弹框：取消 / Esc / 点遮罩不改', () => {
  it('「取消」不发请求、关闭弹框；重新打开回到已保存图标', async () => {
    const ctx = mountPicker({ folderIcon: 'lucide:hammer' });
    await flush();
    await click(cellByIcon('lucide:rocket'));
    await click(buttonByText('取消'));

    expect(ctx.applyIcon).not.toHaveBeenCalled();
    expect(ctx.applied).toEqual([]);
    expect(ctx.visible.value).toBe(false);
    await flush();
    expect(ctx.modal()).toBeNull();

    ctx.visible.value = true;
    await flush();
    expect(tabByText('图标').getAttribute('aria-selected')).toBe('true');
    expect(cellByIcon('lucide:hammer').getAttribute('aria-pressed')).toBe('true');
  });

  it('Esc 关闭且不改；点遮罩关闭且不改', async () => {
    const ctx = mountPicker({ folderIcon: null });
    await flush();
    await click(cellByIcon('🚀'));
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await flush();
    expect(ctx.applyIcon).not.toHaveBeenCalled();
    expect(ctx.visible.value).toBe(false);

    ctx.visible.value = true;
    await flush();
    const scrim = ctx.scrim()!;
    scrim.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
    await flush();
    expect(ctx.applyIcon).not.toHaveBeenCalled();
    expect(ctx.visible.value).toBe(false);
  });
});

describe('项目图标弹框：键盘与焦点', () => {
  it('打开后焦点进搜索框；Tab 在弹框内循环；关闭后焦点回到触发点', async () => {
    const trigger = document.createElement('button');
    trigger.textContent = '更改项目图标';
    document.body.appendChild(trigger);
    trigger.focus();
    expect(document.activeElement).toBe(trigger);

    const ctx = mountPicker({ folderIcon: 'lucide:hammer', trigger });
    await flush();
    const input = document.querySelector('.pip-search-in') as HTMLInputElement;
    expect(document.activeElement).toBe(input);

    const first = tabByText('表情');
    const applyBtn = buttonByText('应用图标');
    applyBtn.focus();
    applyBtn.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true }));
    expect(document.activeElement).toBe(first);

    first.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab', shiftKey: true, bubbles: true, cancelable: true }));
    expect(document.activeElement).toBe(applyBtn);

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await flush();
    expect(ctx.visible.value).toBe(false);
    expect(document.activeElement).toBe(trigger);
  });

  it('方向键在网格内移动焦点（左右一格、上下按列数跳）', async () => {
    mountPicker({ folderIcon: null });
    await flush();
    await click(tabByText('图标'));
    const list = cells();
    expect(list.length).toBe(73);
    list[0].focus();
    list[0].dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true, cancelable: true }));
    expect(document.activeElement).toBe(list[1]);
    list[1].dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true, cancelable: true }));
    expect(document.activeElement).toBe(list[8]);
    list[8].dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft', bubbles: true, cancelable: true }));
    expect(document.activeElement).toBe(list[7]);
    list[7].dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowUp', bubbles: true, cancelable: true }));
    expect(document.activeElement).toBe(list[0]);
  });

  it('表情页方向键能跨分组：组尾按 → 落到下一组第一格，下一组第一格按 ← 回到上一组最后一格；末组组尾按 → 原地不动', async () => {
    mountPicker({ folderIcon: null });
    await flush();
    const grids = Array.from(document.querySelectorAll('.pip-grid'));
    expect(grids.length).toBeGreaterThan(1);
    const first = Array.from(grids[0].querySelectorAll<HTMLButtonElement>('.pip-cell'));
    const second = Array.from(grids[1].querySelectorAll<HTMLButtonElement>('.pip-cell'));
    expect(first.length).toBeGreaterThan(0);
    expect(second.length).toBeGreaterThan(0);

    const lastOfFirst = first[first.length - 1];
    lastOfFirst.focus();
    lastOfFirst.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true, cancelable: true }));
    expect(document.activeElement).toBe(second[0]);

    second[0].dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft', bubbles: true, cancelable: true }));
    expect(document.activeElement).toBe(lastOfFirst);

    const all = cells();
    const veryLast = all[all.length - 1];
    veryLast.focus();
    veryLast.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true, cancelable: true }));
    expect(document.activeElement).toBe(veryLast);
  });
});

describe('项目图标弹框：窄屏样式守卫', () => {
  it('390 档退成贴底全宽面板，网格可滚、底部按钮 ≥44px', () => {
    const here = path.dirname(fileURLToPath(import.meta.url));
    const source = fs.readFileSync(path.join(here, 'ProjectIconPicker.vue'), 'utf8');
    expect(source).toContain('@media (max-width: 640px)');
    expect(source).toContain('min-height: 44px');
    expect(source).toContain('overflow-y: auto');
    expect(source).toContain('grid-template-columns: repeat(7, minmax(0, 1fr))');
  });
});

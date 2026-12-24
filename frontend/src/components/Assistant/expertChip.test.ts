/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';

const { confirmMock } = vi.hoisted(() => ({
  confirmMock: vi.fn((..._args: unknown[]) => Promise.resolve())
}));

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return {
    ...actual,
    ElMessageBox: { ...actual.ElMessageBox, confirm: (...args: unknown[]) => confirmMock(...args) }
  };
});

import {
  expertInConversation,
  registerNewTaskRunner,
  resetExpertBridge,
  selectExpert,
  selectedExpert,
  setExpertInConversation,
  toExpertPick
} from '@/views/smartdock/agent/bridge';
import ExpertChip from './ExpertChip.vue';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'ExpertChip.vue'), 'utf8');

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mountInBox(): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () => h('div', { class: 'box' }, [h(ExpertChip), h('textarea')])
  });
  app.mount(host);
  await flush();
  return host;
}

async function mount(): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(ExpertChip) });
  app.mount(host);
  await flush();
  return host;
}

function removeBtn(root: HTMLElement): HTMLButtonElement {
  return root.querySelector<HTMLButtonElement>('.ec-x') as HTMLButtonElement;
}

beforeEach(() => {
  resetExpertBridge();
  vi.clearAllMocks();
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

describe('ExpertChip · 头像标签', () => {
  it('未选专家不渲染；选中后渲染头像（专家色 + 首字）与名称，× 按钮 aria-label 带专家名', async () => {
    const empty = await mount();
    expect(empty.querySelector('.expert-chip')).toBeNull();
    app?.unmount();
    host?.remove();
    host = null;

    selectExpert({ id: 1, name: '合同审阅', color: '#e5484d' });
    const root = await mount();
    const chip = root.querySelector('.expert-chip') as HTMLElement;
    expect(chip).not.toBeNull();
    expect(chip.textContent ?? '').toContain('合同审阅');
    expect(root.querySelector('.ec-name')?.textContent?.trim()).toBe('合同审阅');
    expect(root.querySelector('.ec-av')?.textContent ?? '').toContain('合');
    expect(removeBtn(root).getAttribute('aria-label')).toBe('移除专家 合同审阅');
  });

  it('选中专家带图标：头像显示图标而不是首字（toExpertPick 把 icon 带进 ExpertPick）', async () => {
    selectExpert(toExpertPick({ id: 2, name: '周报助手', color: '#1f8a5b', icon: 'lucide:file-text' }));
    const root = await mount();
    expect(root.querySelector('.ec-av .pico.is-lucide')).not.toBeNull();
    expect(root.querySelector('.ec-av')?.textContent ?? '').not.toContain('周');
    app?.unmount();
    app = null;
    host?.remove();
    host = null;

    selectExpert(toExpertPick({ id: 3, name: '文档助手', color: '#2f5fd0', icon: '📄' }));
    const root2 = await mount();
    expect(root2.querySelector('.ec-av .pico.is-emoji')?.textContent).toBe('📄');
  });

  it('点 × 清除已选专家（新会话，不弹确认）', async () => {
    selectExpert({ id: 1, name: '合同审阅', color: '#e5484d' });
    const root = await mount();
    removeBtn(root).click();
    await flush();
    expect(selectedExpert.value).toBeNull();
    expect(root.querySelector('.expert-chip')).toBeNull();
    expect(confirmMock).not.toHaveBeenCalled();
  });

  it('已有会话点 ×：弹「换专家会新开一个会话」，确认后开新任务并清除；取消则不变', async () => {
    selectExpert({ id: 1, name: '合同审阅', color: '#e5484d' });
    setExpertInConversation(true);
    const runner = vi.fn(async () => {
      selectExpert(null);
      setExpertInConversation(false);
      return true;
    });
    const off = registerNewTaskRunner(runner);
    const root = await mount();

    confirmMock.mockRejectedValueOnce(new Error('cancel'));
    removeBtn(root).click();
    await flush();
    expect(confirmMock).toHaveBeenCalledTimes(1);
    expect(String(confirmMock.mock.calls[0][0])).toBe('换专家会新开一个会话');
    expect(runner).not.toHaveBeenCalled();
    expect(selectedExpert.value?.id).toBe(1);

    confirmMock.mockResolvedValueOnce(undefined);
    removeBtn(root).click();
    await flush();
    expect(runner).toHaveBeenCalledTimes(1);
    expect(selectedExpert.value).toBeNull();
    off();
  });

  it('光标在标签后（输入框开头）按 Backspace 也清除专家；光标在文字末尾不动', async () => {
    selectExpert({ id: 1, name: '合同审阅', color: '#e5484d' });
    const root = await mountInBox();
    const ta = root.querySelector('textarea') as HTMLTextAreaElement;
    ta.value = 'abc';
    ta.setSelectionRange(3, 3);
    ta.dispatchEvent(new KeyboardEvent('keydown', { key: 'Backspace', bubbles: true, cancelable: true }));
    await flush();
    expect(selectedExpert.value?.id).toBe(1);

    ta.value = '';
    ta.setSelectionRange(0, 0);
    ta.dispatchEvent(new KeyboardEvent('keydown', { key: 'Backspace', bubbles: true, cancelable: true }));
    await flush();
    expect(selectedExpert.value).toBeNull();
  });
});

describe('ExpertChip · 样式口径（源码守卫，jsdom 无渲染样式）', () => {
  it('静息无底色、主色文字、行高 24px、名称最大 240px；悬停/聚焦换浅蓝底并把头像换成 ×', () => {
    expect(SRC).toContain('line-height: 24px');
    expect(SRC).toMatch(/max-width:\s*240px/);
    expect(SRC).toMatch(/\.expert-chip:hover/);
    expect(SRC).toMatch(/\.expert-chip:focus-within/);
    expect(SRC).toContain('var(--el-color-primary-light-9)');
    expect(SRC).toMatch(/\.ec-x\s*\{[^}]*display:\s*none/s);
    expect(SRC).toMatch(/\.expert-chip:hover[^{]*\.ec-x[^{]*\{[^}]*display:\s*(inline-)?flex/s);
    expect(SRC).toContain('移除专家');
    expect(SRC).toContain('var(--color-ask-foreground');
  });

  it('手机档：名称最大 180px；头像 16px 圆形由 ExpertAvatar 按 size 出宽高（父级只留定位，不再两套尺寸打架）', () => {
    expect(SRC).toMatch(/@media\s*\(max-width:\s*640px\)/);
    expect(SRC).toMatch(/max-width:\s*180px/);
    expect(SRC).toContain(':size="16"');
    expect(SRC).toMatch(/<ExpertAvatar[^>]*\bround\b/);
    expect(SRC).not.toMatch(/\.ec-av\s*\{[^}]*width:/s);
    const media = SRC.slice(SRC.indexOf('@media (max-width: 640px)'));
    expect(media).not.toMatch(/\.ec-av\s*\{/);
  });
});

/** 按花括号配对取块（SCSS 里没有字符串花括号）。 */
function braceBlock(src: string, head: string): string {
  const at = src.indexOf(head);
  if (at < 0) throw new Error(`找不到块：${head}`);
  const open = src.indexOf('{', at);
  let depth = 0;
  for (let i = open; i < src.length; i++) {
    if (src[i] === '{') depth++;
    else if (src[i] === '}') {
      depth--;
      if (depth === 0) return src.slice(open + 1, i);
    }
  }
  throw new Error(`括号不配对：${head}`);
}

describe('ExpertChip · 手机档 × 点按区与图标按钮字号（源码守卫，2026-12-22 V1-03 / V1-04）', () => {
  const MOBILE_HEAD = '@media (max-width: 640px)';
  const base = SRC.slice(0, SRC.indexOf(MOBILE_HEAD));

  it('手机档 .ec-x 用透明 ::after 扩展层把点按区撑到 ≥24×24（16 + 4×2 = 24）', () => {
    const mobile = braceBlock(SRC, MOBILE_HEAD);
    const ecX = braceBlock(mobile, '.ec-x {');
    expect(ecX).toMatch(/width:\s*16px/);
    expect(ecX).toMatch(/height:\s*16px/);
    expect(ecX).toMatch(/&?::after\s*\{/);
    const after = braceBlock(ecX, '::after');
    expect(after).toMatch(/content:\s*''/);
    expect(after).toMatch(/position:\s*absolute/);
    const insetMatch = after.match(/inset:\s*(-?\d+(?:\.\d+)?)px/);
    expect(insetMatch, '::after 需带负的 inset 扩展命中区').not.toBeNull();
    const inset = Number(insetMatch![1]);
    expect(inset).toBeLessThan(0);
    const width = Number((ecX.match(/width:\s*(\d+(?:\.\d+)?)px/) as RegExpMatchArray)[1]);
    expect(width + Math.abs(inset) * 2).toBeGreaterThanOrEqual(24);
  });

  it('.ec-x 基础规则带 font-size: inherit（UA 默认 13.3333px 落在六档字号外）', () => {
    expect(braceBlock(base, '.ec-x {')).toMatch(/font-size:\s*inherit/);
  });
});

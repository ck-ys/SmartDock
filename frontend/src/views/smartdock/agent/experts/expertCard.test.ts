/**
 * @vitest-environment jsdom
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import type { ExpertVo } from '@/api/smartdock/assistant/expert';
import ExpertCard from './ExpertCard.vue';

/** 工单 D：专家卡片（召唤按钮显隐 / 批量模式勾选框 / 停用态 / 文案 / 悬停渐隐源码守卫）。 */

const SHARED: ExpertVo = {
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

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 6): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

function unmount(): void {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
}

async function mount(props: Record<string, unknown> = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(ExpertCard, { expert: SHARED, ...props }) });
  app.mount(host);
  await flush();
  return host;
}

afterEach(() => {
  unmount();
  document.body.innerHTML = '';
});

describe('专家卡片 · 召唤按钮显隐与文案', () => {
  it('共享且启用（管理员）：有「召唤」按钮，点击只 emit summon 不打开详情', async () => {
    const onSummon = vi.fn();
    const onOpen = vi.fn();
    const root = await mount({ canManage: true, onSummon, onOpen });
    const card = root.querySelector('.ex-card') as HTMLElement;
    expect(card.classList.contains('is-off')).toBe(false);
    expect(card.classList.contains('has-check')).toBe(false);
    const btn = card.querySelector('.ex-call') as HTMLButtonElement;
    expect(btn).not.toBeNull();
    expect(btn.textContent?.trim() ?? '').toContain('召唤');
    expect(btn.getAttribute('aria-label')).toBe('召唤专家 合同审阅');
    btn.click();
    await flush();
    expect(onSummon).toHaveBeenCalledTimes(1);
    expect(onSummon).toHaveBeenCalledWith(SHARED);
    expect(onOpen).not.toHaveBeenCalled();
  });

  it('共享且启用（成员）：按钮文案「使用」不带「召唤」；点卡片主体 emit open', async () => {
    const onSummon = vi.fn();
    const onOpen = vi.fn();
    const root = await mount({ canManage: false, onSummon, onOpen });
    const btn = root.querySelector('.ex-call') as HTMLButtonElement;
    expect(btn).not.toBeNull();
    expect(btn.textContent?.trim() ?? '').toContain('使用');
    expect(btn.textContent ?? '').not.toContain('召唤');
    (root.querySelector('.ex-card') as HTMLElement).click();
    await flush();
    expect(onOpen).toHaveBeenCalledTimes(1);
    expect(onOpen).toHaveBeenCalledWith(SHARED);
    expect(onSummon).not.toHaveBeenCalled();
  });

  it('停用专家：不出召唤按钮、卡片带 is-off、状态文案「已停用」', async () => {
    const root = await mount({ expert: { ...SHARED, publishStatus: 'disabled', enabled: false }, canManage: true });
    const card = root.querySelector('.ex-card') as HTMLElement;
    expect(card.classList.contains('is-off')).toBe(true);
    expect(card.querySelector('.ex-call')).toBeNull();
    expect(card.querySelector('.ex-status')?.textContent?.trim() ?? '').toBe('已停用');
  });

  it('草稿 / 待审核 / 已驳回：共享前一律不出召唤按钮', async () => {
    for (const publishStatus of ['draft', 'pending', 'rejected'] as const) {
      const root = await mount({ expert: { ...SHARED, publishStatus }, canManage: true });
      expect(root.querySelector('.ex-call'), publishStatus).toBeNull();
      unmount();
    }
  });
});

describe('专家卡片 · 批量模式', () => {
  it('selectable=true：不出召唤按钮、卡片带 has-check；勾选框按 selected 勾上并 emit toggle-select', async () => {
    const onToggleSelect = vi.fn();
    const root = await mount({ canManage: true, selectable: true, selected: true, onToggleSelect });
    const card = root.querySelector('.ex-card') as HTMLElement;
    expect(card.classList.contains('has-check')).toBe(true);
    expect(card.querySelector('.ex-call')).toBeNull();
    const input = card.querySelector('.ex-check input') as HTMLInputElement;
    expect(input).not.toBeNull();
    expect(input.checked).toBe(true);
    expect(input.disabled).toBe(false);
    expect(input.getAttribute('aria-label')).toBe('选择 合同审阅');
    input.dispatchEvent(new Event('change', { bubbles: true }));
    await flush();
    expect(onToggleSelect).toHaveBeenCalledWith(SHARED);
  });

  it('批量模式下不适用项（selectDisabled=true）：勾选框禁用且默认未勾选', async () => {
    const root = await mount({ canManage: true, selectable: true, selected: false, selectDisabled: true });
    const input = root.querySelector('.ex-check input') as HTMLInputElement;
    expect(input.checked).toBe(false);
    expect(input.disabled).toBe(true);
    expect(root.querySelector('.ex-card')?.classList.contains('has-check')).toBe(true);
    expect(root.querySelector('.ex-call')).toBeNull();
  });
});

describe('专家卡片 · 键盘回车（2026-12-22 宿主自审回修）', () => {
  it('焦点在「召唤」按钮上按回车：卡片不拦截，交给按钮自己的点击；不打开详情', async () => {
    const onSummon = vi.fn();
    const onOpen = vi.fn();
    const root = await mount({ canManage: true, onSummon, onOpen });
    const btn = root.querySelector('.ex-call') as HTMLButtonElement;
    const ev = new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true });
    btn.dispatchEvent(ev);
    await flush();
    // 浏览器只在没被 preventDefault 时才补一次按钮的 click；这里拦了就等于把「召唤」按成了「打开详情」
    expect(ev.defaultPrevented).toBe(false);
    expect(onOpen).not.toHaveBeenCalled();
  });

  it('焦点在卡片本身按回车：打开详情（原有行为不倒退）', async () => {
    const onOpen = vi.fn();
    const root = await mount({ canManage: true, onOpen });
    const card = root.querySelector('.ex-card') as HTMLElement;
    const ev = new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true });
    card.dispatchEvent(ev);
    await flush();
    expect(onOpen).toHaveBeenCalledTimes(1);
    expect(onOpen).toHaveBeenCalledWith(SHARED);
  });

  it('批量模式：焦点在勾选框上按回车，卡片不打开详情（勾选交给原生）', async () => {
    const onOpen = vi.fn();
    const root = await mount({ canManage: true, selectable: true, onOpen });
    const input = root.querySelector('.ex-check input') as HTMLInputElement;
    const ev = new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true });
    input.dispatchEvent(ev);
    await flush();
    expect(ev.defaultPrevented).toBe(false);
    expect(onOpen).not.toHaveBeenCalled();
  });
});

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'ExpertCard.vue'), 'utf8');

/** 按花括号配对取出 @media 块的内部文本（CSS 里无字符串花括号）。 */
function mediaBlock(src: string, head: string): string {
  const at = src.indexOf(head);
  if (at < 0) throw new Error(`找不到媒体查询：${head}`);
  const open = src.indexOf('{', at);
  let depth = 0;
  for (let i = open; i < src.length; i++) {
    if (src[i] === '{') depth++;
    else if (src[i] === '}') {
      depth--;
      if (depth === 0) return src.slice(open + 1, i);
    }
  }
  throw new Error(`媒体查询括号不配对：${head}`);
}

describe('专家卡片 · 源码守卫', () => {
  it('右缘渐隐规则（mask-image）只写在 @media (hover: hover) and (min-width: 641px) 里面', () => {
    const head = '@media (hover: hover) and (min-width: 641px)';
    const block = mediaBlock(SRC, head);
    expect([...SRC.matchAll(/mask-image\s*:/g)].length).toBe(2);
    expect(block).toContain('-webkit-mask-image: linear-gradient(to right, currentColor calc(100% - 72px), transparent)');
    expect(block).toContain('mask-image: linear-gradient(to right, currentColor calc(100% - 72px), transparent)');
    const outside = SRC.replace(block, '');
    expect(outside).not.toContain('mask-image');
  });

  it('渐隐只给有「召唤」按钮的卡片：批量模式（has-check）没有按钮，悬停时名称不许无故变淡', () => {
    const head = '@media (hover: hover) and (min-width: 641px)';
    const block = mediaBlock(SRC, head);
    // 取出这条规则的选择器部分（第一个 { 之前）
    const selectors = block.slice(0, block.indexOf('{'));
    expect(selectors).toContain('.ex-card:not(.is-off):not(.has-check):hover .ex-head-tx');
    expect(selectors).toContain('.ex-card:not(.is-off):not(.has-check):focus-within .ex-head-tx');
    expect(selectors).not.toMatch(/\.ex-card:not\(\.is-off\):(hover|focus-within)/);
  });
});

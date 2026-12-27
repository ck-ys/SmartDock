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

/** 工单 D：专家卡片（召唤按钮页脚常驻 / 批量模式勾选框 / 停用态 / 文案 / 源码守卫）。 */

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

describe('专家卡片 · 头像图标（2026-12-22 专家二期 Q3-1）', () => {
  it('合法 lucide / emoji 显示图标而不是首字；无图标回落首字', async () => {
    const lucideRoot = await mount({ expert: { ...SHARED, icon: 'lucide:file-text' } });
    expect(lucideRoot.querySelector('.ex-av .pico.is-lucide')).not.toBeNull();
    expect(lucideRoot.querySelector('.ex-av')?.textContent?.trim() ?? '').not.toContain('合');

    unmount();
    const emojiRoot = await mount({ expert: { ...SHARED, icon: '📄' } });
    expect(emojiRoot.querySelector('.ex-av .pico.is-emoji')?.textContent).toBe('📄');

    unmount();
    const plainRoot = await mount({ expert: { ...SHARED, icon: null } });
    expect(plainRoot.querySelector('.ex-av .pico')).toBeNull();
    expect(plainRoot.querySelector('.ex-av')?.textContent?.trim()).toBe('合');
  });
});

describe('专家卡片 · 专家包标签与来源小字（2026-12-23 工单 C §8）', () => {
  const PKG: ExpertVo = {
    ...SHARED,
    publishStatus: 'shared',
    sourceKind: 'package',
    builtin: false,
    tags: [],
    packageId: 'software-engineering',
    packageVersion: '1.1.0',
    packageDisplayName: '软件工程专家包'
  };

  it('package 专家有包显示名：小字行「包名 v版本」，标签「专家包」+ 绿色「已审核」', async () => {
    const root = await mount({ expert: PKG });
    const meta = root.querySelector('.ex-meta');
    expect(meta?.textContent?.trim() ?? '').toBe('软件工程专家包 v1.1.0');
    const pkgTag = root.querySelector('.ex-tag-pkg');
    expect(pkgTag?.textContent?.trim() ?? '').toBe('专家包');
    const okTag = root.querySelector('.ex-tag-ok');
    expect(okTag?.textContent?.trim() ?? '').toBe('已审核');
    expect(root.querySelector('.ex-tag-warn')).toBeNull();
  });

  it('package 专家无包显示名：不显示名字下小字行，标签仍有「专家包」', async () => {
    const root = await mount({ expert: { ...PKG, packageDisplayName: null } });
    expect(root.querySelector('.ex-meta')).toBeNull();
    expect(root.querySelector('.ex-tag-pkg')?.textContent?.trim() ?? '').toBe('专家包');
  });

  it('package 草稿 / 待审核 / 已驳回：状态标签文字「草稿」（琥珀类）', async () => {
    for (const publishStatus of ['draft', 'pending', 'rejected'] as const) {
      const root = await mount({ expert: { ...PKG, publishStatus } });
      expect(root.querySelector('.ex-tag-ok'), publishStatus).toBeNull();
      expect(root.querySelector('.ex-tag-warn')?.textContent?.trim() ?? '', publishStatus).toBe('草稿');
      unmount();
    }
  });

  it('预置 / 手工专家现有标签不变：无「专家包」标签，小字仍为 分类 · 来源（手工 = 自建）', async () => {
    const builtinRoot = await mount({ expert: SHARED });
    expect(builtinRoot.querySelector('.ex-tag-pkg')).toBeNull();
    expect(builtinRoot.querySelector('.ex-tag-ok')).toBeNull();
    expect(builtinRoot.querySelector('.ex-tag-warn')).toBeNull();
    expect(builtinRoot.querySelector('.ex-meta')?.textContent?.trim() ?? '').toBe('法务合规 · 预置专家');
    unmount();

    const manualRoot = await mount({
      expert: { ...SHARED, sourceKind: 'manual', builtin: false, publishStatus: 'draft' }
    });
    expect(manualRoot.querySelector('.ex-tag-pkg')).toBeNull();
    // 2026-12-27 工作包 B（Q3-4）：来源小字去作用域词
    expect(manualRoot.querySelector('.ex-meta')?.textContent?.trim() ?? '').toBe('法务合规 · 自建');
  });
});

describe('专家卡片 · 方案三列表视图（2026-12-26 C7）', () => {
  it('list=true：卡片带 is-list（横向列表行），内容字段与召唤按钮照常', async () => {
    const onSummon = vi.fn();
    const onOpen = vi.fn();
    const root = await mount({ canManage: true, list: true, onSummon, onOpen });
    const card = root.querySelector('.ex-card') as HTMLElement;
    expect(card.classList.contains('is-list')).toBe(true);
    expect(card.querySelector('.ex-av')).not.toBeNull();
    expect(card.querySelector('.ex-name')?.textContent?.trim()).toBe('合同审阅');
    expect(card.querySelector('.ex-meta')?.textContent?.trim()).toBe('法务合规 · 预置专家');
    expect(card.querySelector('.ex-desc')?.textContent ?? '').toContain('逐条审合同条款');
    expect(card.querySelectorAll('.ex-tag').length).toBe(2);
    // 2026-12-27 工作包 B（Q3-4）：页脚只留「已启用」
    expect(card.querySelector('.ex-status')?.textContent ?? '').toBe('已启用');
    const btn = card.querySelector('.ex-call') as HTMLButtonElement;
    expect(btn).not.toBeNull();
    btn.click();
    await flush();
    expect(onSummon).toHaveBeenCalledWith(SHARED);
    expect(onOpen).not.toHaveBeenCalled();
  });

  it('list=true + 停用：仍带 is-off 且不出召唤', async () => {
    const root = await mount({ expert: { ...SHARED, publishStatus: 'disabled', enabled: false }, canManage: true, list: true });
    const card = root.querySelector('.ex-card') as HTMLElement;
    expect(card.classList.contains('is-list')).toBe(true);
    expect(card.classList.contains('is-off')).toBe(true);
    expect(card.querySelector('.ex-call')).toBeNull();
  });

  it('list=true + 批量模式：勾选框照常可用、不出召唤，卡片带 has-check', async () => {
    const onToggleSelect = vi.fn();
    const root = await mount({ canManage: true, list: true, selectable: true, selected: false, onToggleSelect });
    const card = root.querySelector('.ex-card') as HTMLElement;
    expect(card.classList.contains('is-list')).toBe(true);
    expect(card.classList.contains('has-check')).toBe(true);
    expect(card.querySelector('.ex-call')).toBeNull();
    const input = card.querySelector('.ex-check input') as HTMLInputElement;
    input.dispatchEvent(new Event('change', { bubbles: true }));
    await flush();
    expect(onToggleSelect).toHaveBeenCalledWith(SHARED);
  });

  it('list 缺省（原版 / 方案一 / 方案二）：不带 is-list', async () => {
    const root = await mount({ canManage: true });
    expect((root.querySelector('.ex-card') as HTMLElement).classList.contains('is-list')).toBe(false);
  });
});

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'ExpertCard.vue'), 'utf8');

describe('专家卡片 · 源码守卫', () => {
  it('纸墨中性卡：召唤按钮在卡片页脚常驻，不再用顶部绝对定位和右缘渐隐', () => {
    expect(SRC).not.toContain('mask-image');
    expect(SRC).not.toMatch(/\.ex-call\s*\{[^}]*position:\s*absolute/);
    expect(SRC).toMatch(/\.ex-call\s*\{[^}]*background:\s*var\(--app-text\)/);
    expect(SRC).toMatch(/\.ex-foot\s*\{[^}]*justify-content:\s*space-between/);
    expect(SRC).toContain('tone="paper"');
  });

  it('方案三列表卡：横向网格排布（头像 / 简介 / 标签 / 页脚），窄屏切纵向不溢出', () => {
    const block = SRC.slice(SRC.indexOf('.ex-card.is-list {'));
    expect(block).toContain("grid-template-areas: 'head desc tags foot'");
    expect(block).toContain('@media (max-width: 960px)');
    expect(block).toContain('@media (max-width: 640px)');
    expect(block).toMatch(/'head'\s*\n\s*'desc'\s*\n\s*'tags'\s*\n\s*'foot'/);
    // 圆角 0 字面量会被 tokens.test 拦；用 unset 去掉卡片圆角
    expect(block).not.toMatch(/border-radius:\s*0\s*;/);
    expect(block).toContain('border-radius: unset;');
  });

  it('方案三列表卡：页脚列不收缩不换行（状态 + 召唤完整横排，不被前三列挤成窄条）', () => {
    const cardRule = SRC.slice(SRC.indexOf('.ex-card.is-list {'), SRC.indexOf('}', SRC.indexOf('box-shadow: none;', SRC.indexOf('.ex-card.is-list {'))));
    // 第 4 列（页脚）按内容最小宽度保底，不再是无保底的 auto
    expect(cardRule).toMatch(/grid-template-columns:[^;]*minmax\(max-content,\s*auto\)\s*;/);
    const footRule = SRC.match(/\.ex-card\.is-list \.ex-foot\s*\{([^}]*)\}/);
    expect(footRule, '找不到 .ex-card.is-list .ex-foot 规则块').not.toBeNull();
    expect(footRule![1]).toMatch(/white-space:\s*nowrap\s*;/);
    expect(footRule![1]).toMatch(/flex-shrink:\s*0\s*;/);
    expect(footRule![1]).toMatch(/min-width:\s*max-content\s*;/);
  });

  it('方案三列表卡：堆叠断点的批量勾选框贴标题行对齐，不再按整卡垂直居中（2026-12-26 OCR 线索回修）', () => {
    const block = SRC.slice(SRC.indexOf('.ex-card.is-list {'));
    const media960 = block.slice(block.indexOf('@media (max-width: 960px)'));
    const media640 = media960.slice(media960.indexOf('@media (max-width: 640px)'));
    // 单行列表（1440）仍是整行垂直居中
    const baseCheck = block.match(/\.ex-card\.is-list \.ex-check\s*\{([^}]*)\}/);
    expect(baseCheck, '找不到 .ex-card.is-list .ex-check 基础规则').not.toBeNull();
    expect(baseCheck![1]).toMatch(/top:\s*50%\s*;/);
    expect(baseCheck![1]).toMatch(/transform:\s*translateY\(-50%\)\s*;/);
    // ≤960 堆叠：取消垂直居中、贴标题行（24px 框中心 31px → top 19px）
    const b960 = media960.match(/\.ex-card\.is-list \.ex-check\s*\{([^}]*)\}/);
    expect(b960, '≤960 媒体块里找不到 .ex-card.is-list .ex-check').not.toBeNull();
    expect(b960![1]).toMatch(/top:\s*19px\s*;/);
    expect(b960![1]).toMatch(/transform:\s*none\s*;/);
    // ≤640 手机档：44px 触控热区同样居中对齐标题行 → top 9px
    const b640 = media640.match(/\.ex-card\.is-list \.ex-check\s*\{([^}]*)\}/);
    expect(b640, '≤640 媒体块里找不到 .ex-card.is-list .ex-check').not.toBeNull();
    expect(b640![1]).toMatch(/top:\s*9px\s*;/);
  });

  it('方案三列表卡：触屏（hover: none）宽于 640px 的 44px 勾选框几何也按 44px 重算（第三轮审查 P2-2）', () => {
    const block = SRC.slice(SRC.indexOf('.ex-card.is-list {'));
    // 触屏设备（hover: none）宽于 640px 时，通用媒体块（hover: none / max-width: 640px）已把勾选框放大到 44×44；
    // 列表几何不能还按 24px 框算（left 4 + 24 = 28 落在 padding-left 38 内、堆叠 top 19 对应 24px 框），否则
    // 641–960 档比标题行低 10px、>640 档 44px 框右缘 48 压住文字列 10px。两种差异在本块里按 44px 重算：
    const touch = block.slice(block.indexOf('@media (hover: none) {'));
    expect(touch, '找不到 @media (hover: none) 块').not.toBe('');
    const check = touch.match(/\.ex-card\.is-list \.ex-check\s*\{([^}]*)\}/);
    expect(check, 'hover: none 块里找不到 .ex-card.is-list .ex-check 规则').not.toBeNull();
    expect(check![1]).toMatch(/left:\s*0\s*;/);
    const pad = touch.match(/\.ex-card\.is-list\.has-check\s*\{([^}]*)\}/);
    expect(pad, 'hover: none 块里找不到 .ex-card.is-list.has-check 规则').not.toBeNull();
    expect(pad![1]).toMatch(/padding-left:\s*50px\s*;/);
    // 堆叠（≤960）触屏：44px 框中心对齐标题行中心 31px → top = 31 - 22 = 9px（同 ≤640 手机档）
    const stacked = block.slice(block.indexOf('@media (hover: none) and (max-width: 960px)'));
    expect(stacked, '找不到 @media (hover: none) and (max-width: 960px) 块').not.toBe('');
    const topRule = stacked.match(/\.ex-card\.is-list \.ex-check\s*\{([^}]*)\}/);
    expect(topRule, 'hover: none + ≤960 块里找不到 .ex-card.is-list .ex-check 规则').not.toBeNull();
    expect(topRule![1]).toMatch(/top:\s*9px\s*;/);
    expect(topRule![1]).toMatch(/transform:\s*none\s*;/);
  });
});

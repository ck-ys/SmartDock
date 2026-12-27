/**
 * @vitest-environment jsdom
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import AdminNav from './components/AdminNav.vue';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const NAV_SRC = fs.readFileSync(path.resolve(path.dirname(fileURLToPath(import.meta.url)), 'components/AdminNav.vue'), 'utf8');

interface NavItem {
  key: string;
  label: string;
  badge?: number;
}

/**
 * 管理页顶部页签（二期 Q4-1）：可选数字角标只在 badge 为有限正数时渲染；
 * 0 / null / undefined 不渲染角标，也不占位。
 */

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 4): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(items: NavItem[], modelValue = 'overview', onSelect?: (key: string) => void): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(AdminNav, { items, modelValue, onSelect }) });
  app.mount(host);
  await flush();
  return host;
}

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('AdminNav · 可选数字角标', () => {
  it('badge 为正数时渲染角标与 title；0 / null / undefined 不渲染', async () => {
    const root = await mount([
      { key: 'overview', label: '总览' },
      { key: 'caps', label: '能力与权限', badge: 0 },
      { key: 'rules', label: '规则与预算', badge: null as unknown as number },
      { key: 'runtime', label: '运行与存储', badge: undefined },
      { key: 'ops', label: '运营与审计', badge: 3 },
      { key: 'agents', label: '智能体与专家', badge: 2 }
    ]);

    const items = Array.from(root.querySelectorAll<HTMLButtonElement>('.sadm-nav-item'));
    expect(items.map((b) => b.querySelector('b')?.textContent)).toEqual([
      '总览',
      '能力与权限',
      '规则与预算',
      '运行与存储',
      '运营与审计',
      '智能体与专家'
    ]);

    const badges = Array.from(root.querySelectorAll<HTMLElement>('.sadm-nav-badge'));
    expect(badges.map((b) => b.textContent?.trim())).toEqual(['3', '2']);
    expect(badges.map((b) => b.getAttribute('title'))).toEqual(['3 条待审核', '2 条待审核']);

    expect(items[0].querySelector('.sadm-nav-badge')).toBeNull();
    expect(items[1].querySelector('.sadm-nav-badge')).toBeNull();
    expect(items[2].querySelector('.sadm-nav-badge')).toBeNull();
    expect(items[3].querySelector('.sadm-nav-badge')).toBeNull();
    expect(items[4].querySelector('.sadm-nav-badge')).not.toBeNull();
    expect(items[5].querySelector('.sadm-nav-badge')).not.toBeNull();
  });

  it('当前页签高亮 on + aria-current="page"；点击页签 emit select(key)', async () => {
    const onSelect = vi.fn();
    const root = await mount(
      [
        { key: 'overview', label: '总览' },
        { key: 'agents', label: '智能体与专家', badge: 1 }
      ],
      'agents',
      onSelect
    );
    const items = Array.from(root.querySelectorAll<HTMLButtonElement>('.sadm-nav-item'));
    expect(items[0].classList.contains('on')).toBe(false);
    expect(items[0].getAttribute('aria-current')).toBeNull();
    expect(items[1].classList.contains('on')).toBe(true);
    expect(items[1].getAttribute('aria-current')).toBe('page');

    items[0].click();
    await flush();
    expect(onSelect).toHaveBeenCalledTimes(1);
    expect(onSelect).toHaveBeenCalledWith('overview');
  });
});

describe('AdminNav · 手机页签左右箭头（工单5 M390-04）', () => {
  const six: NavItem[] = [
    { key: 'overview', label: '总览' },
    { key: 'caps', label: '能力与权限' },
    { key: 'rules', label: '规则与预算' },
    { key: 'runtime', label: '运行与存储' },
    { key: 'ops', label: '运营与审计' },
    { key: 'agents', label: '智能体与专家' }
  ];

  function setScroll(nav: HTMLElement, m: { scrollLeft: number; scrollWidth: number; clientWidth: number }): void {
    Object.defineProperty(nav, 'scrollWidth', { configurable: true, value: m.scrollWidth });
    Object.defineProperty(nav, 'clientWidth', { configurable: true, value: m.clientWidth });
    Object.defineProperty(nav, 'scrollLeft', { configurable: true, writable: true, value: m.scrollLeft });
  }

  it('左右箭头有无障碍名字；不溢出时隐藏且禁用，溢出时按位置启用', async () => {
    const root = await mount(six);
    const left = root.querySelector<HTMLButtonElement>('button[aria-label="向左滚动页签"]');
    const right = root.querySelector<HTMLButtonElement>('button[aria-label="向右滚动页签"]');
    expect(left).not.toBeNull();
    expect(right).not.toBeNull();
    expect(left!.getAttribute('title')).toBe('向左滚动页签');
    expect(right!.getAttribute('title')).toBe('向右滚动页签');
    expect(left!.disabled).toBe(true);
    expect(right!.disabled).toBe(true);
    const wrap = root.querySelector<HTMLElement>('.sadm-nav-wrap')!;
    expect(wrap).not.toBeNull();
    expect(wrap.classList.contains('is-overflow')).toBe(false);

    const nav = root.querySelector<HTMLElement>('.sadm-nav')!;
    setScroll(nav, { scrollLeft: 0, scrollWidth: 640, clientWidth: 320 });
    nav.dispatchEvent(new Event('scroll'));
    await flush();
    expect(wrap.classList.contains('is-overflow')).toBe(true);
    expect(left!.disabled).toBe(true);
    expect(right!.disabled).toBe(false);

    setScroll(nav, { scrollLeft: 160, scrollWidth: 640, clientWidth: 320 });
    nav.dispatchEvent(new Event('scroll'));
    await flush();
    expect(left!.disabled).toBe(false);
    expect(right!.disabled).toBe(false);

    setScroll(nav, { scrollLeft: 320, scrollWidth: 640, clientWidth: 320 });
    nav.dispatchEvent(new Event('scroll'));
    await flush();
    expect(left!.disabled).toBe(false);
    expect(right!.disabled).toBe(true);
  });

  it('点箭头横向滚动一屏的 80%（至少 120px），左右都能点到', async () => {
    const root = await mount(six);
    const nav = root.querySelector<HTMLElement>('.sadm-nav')!;
    const scrollBy = vi.fn();
    Object.defineProperty(nav, 'scrollBy', { configurable: true, value: scrollBy });
    setScroll(nav, { scrollLeft: 0, scrollWidth: 640, clientWidth: 320 });
    nav.dispatchEvent(new Event('scroll'));
    await flush();

    const right = root.querySelector<HTMLButtonElement>('button[aria-label="向右滚动页签"]')!;
    const left = root.querySelector<HTMLButtonElement>('button[aria-label="向左滚动页签"]')!;
    right.click();
    await flush();
    expect(scrollBy).toHaveBeenCalledWith({ left: 256, behavior: 'smooth' });

    setScroll(nav, { scrollLeft: 320, scrollWidth: 640, clientWidth: 320 });
    nav.dispatchEvent(new Event('scroll'));
    await flush();
    left.click();
    await flush();
    expect(scrollBy).toHaveBeenLastCalledWith({ left: -256, behavior: 'smooth' });
  });

  it('箭头默认隐藏（1440 不溢出时观感不变），只有 is-overflow 才显示', () => {
    expect(NAV_SRC).toMatch(/\.sadm-nav-arrow\s*\{[^}]*display:\s*none;/);
    expect(NAV_SRC).toMatch(/\.sadm-nav-wrap\.is-overflow .sadm-nav-arrow\s*\{[^}]*display:\s*inline-flex;/);
  });
});

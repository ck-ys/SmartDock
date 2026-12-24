/**
 * @vitest-environment jsdom
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import AdminNav from './components/AdminNav.vue';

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

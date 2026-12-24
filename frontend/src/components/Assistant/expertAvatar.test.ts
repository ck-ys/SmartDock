/**
 * @vitest-environment jsdom
 */
import { afterEach, describe, expect, it } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import ExpertAvatar from './ExpertAvatar.vue';

/**
 * 专家头像（2026-12-22 专家二期 Q1-1 / Q2-1 / Q3-1）：
 * 有合法 icon 显示图标（lucide 走 ProjectIcon 组件、emoji 走文本节点）；无 / 非法回落色块 + 名字首字。
 * 所有尺寸都显示图标，不按尺寸藏；aria-hidden 默认保留。
 */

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

interface AvatarProps {
  name: string;
  color?: string | null;
  icon?: string | null;
  size?: number;
  round?: boolean;
}

async function mount(props: AvatarProps): Promise<HTMLElement> {
  unmount();
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(ExpertAvatar, props) });
  app.mount(host);
  await flush();
  return host;
}

afterEach(() => {
  unmount();
  document.body.innerHTML = '';
});

describe('ExpertAvatar · 图标与回退', () => {
  it('无 icon：回落名字首字（白字），不渲染 ProjectIcon；默认 36px 方块 + 专家底色渐变', async () => {
    const root = await mount({ name: '合同审阅', color: '#2f5fd0' });
    const ea = root.querySelector('.ea') as HTMLElement;
    expect(ea).not.toBeNull();
    expect(ea.getAttribute('aria-hidden')).toBe('true');
    expect(ea.textContent?.trim()).toBe('合');
    expect(root.querySelector('.pico')).toBeNull();
    expect(ea.style.width).toBe('36px');
    expect(ea.style.height).toBe('36px');
    expect(ea.style.background).toContain('linear-gradient');
    expect(ea.classList.contains('is-round')).toBe(false);
  });

  it('空名称回落「专」', async () => {
    const root = await mount({ name: '   ' });
    expect(root.querySelector('.ea')?.textContent?.trim()).toBe('专');
  });

  it('合法 lucide 图标：走 ProjectIcon 渲染，不显示首字；图标边长 = ceil(0.55 × size)', async () => {
    const root = await mount({ name: '合同审阅', icon: 'lucide:file-text', size: 36 });
    const pico = root.querySelector('.pico.is-lucide') as HTMLElement;
    expect(pico).not.toBeNull();
    expect(root.querySelector('.ea')?.textContent?.trim() ?? '').not.toContain('合');
    expect(pico.querySelector('svg')).not.toBeNull();
    expect(pico.style.width).toBe('20px');
    expect(pico.style.height).toBe('20px');
  });

  it('合法 emoji 图标：走文本节点，不显示首字；字号按头像比例', async () => {
    const root = await mount({ name: '周报助手', icon: '📄', size: 44 });
    const pico = root.querySelector('.pico.is-emoji') as HTMLElement;
    expect(pico).not.toBeNull();
    expect(pico.textContent).toBe('📄');
    expect(root.querySelector('.ea')?.textContent?.trim() ?? '').not.toContain('周');
    expect(pico.style.fontSize).toBe('25px');
  });

  it('非法 icon（未知 lucide / 任意串 / 带空白包裹）：回落首字', async () => {
    for (const icon of ['lucide:not-real', '<svg></svg>', 'abc', ' lucide:file-text ']) {
      const root = await mount({ name: '合同审阅', icon });
      expect(root.querySelector('.pico'), icon).toBeNull();
      expect(root.querySelector('.ea')?.textContent?.trim(), icon).toBe('合');
    }
  });

  it('round 加 is-round；尺寸驱动宽高与图标边长，各档位都渲染图标（16 / 24 / 28 / 36 / 44）', async () => {
    const cases: Array<[number, number]> = [
      [16, 9],
      [24, 14],
      [28, 16],
      [36, 20],
      [44, 25]
    ];
    for (const [size, iconSize] of cases) {
      const root = await mount({ name: '甲', icon: 'lucide:file-text', size, round: true });
      const ea = root.querySelector('.ea') as HTMLElement;
      expect(ea.classList.contains('is-round')).toBe(true);
      expect(ea.style.width).toBe(`${size}px`);
      expect(ea.style.height).toBe(`${size}px`);
      const pico = root.querySelector('.pico') as HTMLElement;
      expect(pico, `size=${size}`).not.toBeNull();
      expect(pico.style.width, `size=${size}`).toBe(`${iconSize}px`);
      expect(pico.style.height, `size=${size}`).toBe(`${iconSize}px`);
    }
  });

  it('无 color 也回落专家默认蓝渐变（与 expertAvatarBg 一致）', async () => {
    const root = await mount({ name: '甲', color: null });
    const ea = root.querySelector('.ea') as HTMLElement;
    // jsdom 把内联样式里的 hex 规整成 rgb(47, 95, 208)（即 #2f5fd0）
    expect(ea.style.background).toContain('linear-gradient(135deg');
    expect(ea.style.background).toContain('rgb(47, 95, 208)');
  });

  it('classifyProjectIcon 判非法的值一律回落首字，不渲染任何 ProjectIcon（含 lucide:scale / 空串 / 超长 / 随机串）', async () => {
    const cases: Array<string | null | undefined> = [
      null,
      '',
      'lucide:scale',
      'lucide:',
      'lucide:' + 'a'.repeat(70),
      'random-string-!@#',
      ' 📄 ',
      '😀'.repeat(17),
      'lucide:Hammer'
    ];
    for (const icon of cases) {
      const root = await mount({ name: '合同审阅', icon });
      expect(root.querySelector('.pico'), `icon=${String(icon)}`).toBeNull();
      expect(root.querySelector('.ea')?.textContent?.trim(), `icon=${String(icon)}`).toBe('合');
    }
  });

  it('合法组合表情（ZWJ / 肤色 / 国旗 / keycap）原样渲染为 emoji，不拆不改写', async () => {
    for (const emoji of ['👨‍👩‍👧‍👦', '👍🏽', '🇨🇳', '1️⃣']) {
      const root = await mount({ name: '合同审阅', icon: emoji, size: 36 });
      const pico = root.querySelector('.pico.is-emoji') as HTMLElement;
      expect(pico, emoji).not.toBeNull();
      expect(pico.textContent, emoji).toBe(emoji);
      expect(root.querySelector('.ea')?.textContent?.trim(), emoji).not.toContain('合');
    }
  });

  it('空串 / 纯空白 / 换行名称都回落「专」', async () => {
    for (const name of ['', '   ', '\n\t']) {
      const root = await mount({ name });
      expect(root.querySelector('.ea')?.textContent?.trim(), JSON.stringify(name)).toBe('专');
    }
  });

  it('脏 color 不拼进内联样式，回落默认蓝渐变', async () => {
    const root = await mount({ name: '甲', color: 'red; } body { background: red' });
    const ea = root.querySelector('.ea') as HTMLElement;
    expect(ea.style.background).toContain('rgb(47, 95, 208)');
    expect(ea.getAttribute('style') ?? '').not.toContain('body');
  });
});

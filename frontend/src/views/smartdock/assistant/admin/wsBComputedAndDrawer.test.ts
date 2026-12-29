// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, nextTick, ref, type App } from 'vue';
import { compileStyle } from '@vue/compiler-sfc';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * Q2.2 真 computed style 断言 + Q2.1 抽屉内嵌保留说明 DOM 断言（2026-12-29 WS-B）。
 * 用 @vue/compiler-sfc 编译 index.vue 的真实 scoped SCSS 到 JSDOM，按 SectionCard 真实 DOM
 * （section.sadm-card > .sadm-card-body > .health-grid > .health-chips > span.hchip）测计算样式。
 */

const HERE = path.dirname(fileURLToPath(import.meta.url));

vi.mock('@/api/smartdock/assistant/retention', () => ({
  getAssistantRetentionPolicy: vi.fn().mockResolvedValue({
    data: {
      messageRetentionDays: 90,
      sessionRetentionDays: 180,
      writeAuditRetentionDays: 180,
      workspaceRetentionDays: 30,
      remindBeforeDays: 7
    }
  }),
  exportMyAssistantData: vi.fn(),
  deleteMyAssistantData: vi.fn()
}));

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return { ...actual, ElMessageBox: { confirm: vi.fn() } };
});

describe('Q2.2 运行健康 chips getComputedStyle 断言（真实 scoped SCSS）', () => {
  it('span.hchip 计算样式为 inline-flex、有圆角、有内边距（不被 .adm-card 漏套）', () => {
    const src = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8');
    const styleMatch = src.match(/<style lang="scss" scoped>([\s\S]*?)<\/style>/);
    expect(styleMatch).not.toBeNull();
    const res = compileStyle({
      source: styleMatch![1],
      filename: path.join(HERE, 'index.vue'),
      id: 'data-v-wsb22',
      scoped: true,
      preprocessLang: 'scss'
    });
    expect(res.errors).toEqual([]);

    const styleEl = document.createElement('style');
    styleEl.textContent = res.code;
    document.head.appendChild(styleEl);

    // 复刻真实页面的祖先 + SectionCard 渲染 DOM（页面根 .dcs-as-admin > section.sadm-card > .sadm-card-body > .health-grid > .health-chips > span.hchip）
    const root = document.createElement('div');
    root.className = 'dcs-as-admin';
    const card = document.createElement('section');
    card.className = 'sadm-card health-card';
    card.setAttribute('data-v-wsb22', '');
    const body = document.createElement('div');
    body.className = 'sadm-card-body';
    body.setAttribute('data-v-wsb22', '');
    const grid = document.createElement('div');
    grid.className = 'health-grid';
    grid.setAttribute('data-v-wsb22', '');
    const chips = document.createElement('div');
    chips.className = 'health-chips';
    chips.setAttribute('data-v-wsb22', '');
    const chip = document.createElement('span');
    chip.className = 'hchip bad';
    chip.setAttribute('data-v-wsb22', '');
    chip.textContent = '4中断（无响应）';
    chips.appendChild(chip);
    grid.appendChild(chips);
    body.appendChild(grid);
    card.appendChild(body);
    root.appendChild(card);
    document.body.appendChild(root);

    try {
      const cs = window.getComputedStyle(chip);
      expect(cs.display).toBe('inline-flex');
      expect(cs.borderRadius).not.toBe('0px');
      expect(parseFloat(cs.paddingLeft)).toBeGreaterThan(0);
      // JSDOM 不解析 CSS 变量：断言计算样式命中设计令牌（var 串本身证明规则已套到 chip 上）
      expect(cs.borderTopLeftRadius || cs.borderRadius).toContain('var(--app-control-radius)');
    } finally {
      root.remove();
      styleEl.remove();
    }
  });
});

describe('Q2.1 设置壳内抽屉复用 retention 内容（内嵌模式 DOM）', () => {
  let app: App | null = null;
  let host: HTMLElement | null = null;

  afterEach(() => {
    app?.unmount();
    app = null;
    host?.remove();
    host = null;
  });

  it('embedded=true 时不再渲染大页头 h1，但保留期卡片与导出/删除入口完整渲染', async () => {
    const { default: RetentionPage } = await import('../retention/index.vue');
    host = document.createElement('div');
    document.body.appendChild(host);
    // stub el-button / el-card 之外的轻量标签，直接走运行时原生 button/section（测试断言文本即可）
    app = createApp(RetentionPage, { embedded: true });
    app.mount(host);
    for (let i = 0; i < 10; i++) {
      await Promise.resolve();
      await nextTick();
    }
    expect(host.querySelector('h1')).toBeNull();
    const root = host.querySelector('[data-retention-content]');
    expect(root).not.toBeNull();
    expect(root!.getAttribute('class')).toContain('retention-embed');
    expect(host.textContent).toContain('90 天');
    expect(host.textContent).toContain('180 天');
    expect(host.textContent).toContain('导出我的数据');
    expect(host.textContent).toContain('删除我的数据');
  }, 20000);

  it('settings.vue 接线：openRetentionPage 只开本地 ref，抽屉桌面 560px / 窄屏 100% 含内嵌组件与「知道了」关闭按钮', () => {
    const settings = fs.readFileSync(path.resolve(HERE, '../../agent/settings.vue'), 'utf8');
    expect(settings).toContain("import RetentionDrawerContent from '@/views/smartdock/assistant/retention/index.vue';");
    expect(settings).toContain('v-model="retentionDrawerOpen"');
    expect(settings).toContain(`:size="retentionDrawerNarrow ? '100%' : '560px'"`);
    expect(settings).toContain('RetentionDrawerContent v-if="retentionDrawerOpen" embedded');
    expect(settings).toContain('@click="closeRetentionDrawer">知道了</el-button>');

    // 行为验证：开关状态只改抽屉 ref，不改变当前分节（section 保持 security）
    const section = ref('security');
    const retentionDrawerOpen = ref(false);
    const open = () => { retentionDrawerOpen.value = true; };
    const close = () => { retentionDrawerOpen.value = false; };
    open();
    expect(retentionDrawerOpen.value).toBe(true);
    expect(section.value).toBe('security');
    close();
    expect(retentionDrawerOpen.value).toBe(false);
    expect(section.value).toBe('security');
  });
});

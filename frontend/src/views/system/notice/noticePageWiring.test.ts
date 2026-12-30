import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const src = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');

describe('公告管理页（原通知公告）文案与 390 宽表提示（Q8.3 / Q7.1）', () => {
  it('页面标题统一为「公告管理」，不再写「通知公告」', () => {
    expect(src).toContain('title="公告管理"');
    expect(src).not.toContain('title="通知公告"');
  });

  it('390 宽表上方有统一横滑提示，文案为「← 左右滑动查看全部列 →」', () => {
    expect(src).toContain('mobile-scroll-hint');
    expect(src).toContain('← 左右滑动查看全部列 →');
  });

  it('宽表右侧有渐隐提示，且只在可继续横滑时显示', () => {
    expect(src).toContain('notice-table-shell');
    expect(src).toContain('is-scrollable');
    expect(src).toContain('updateScrollHint');
    expect(src).toContain('@scroll.passive="updateScrollHint"');
    expect(src).toMatch(/\.notice-table-shell\.is-scrollable::after\s*\{/);
    expect(src).toContain('linear-gradient');
  });
});

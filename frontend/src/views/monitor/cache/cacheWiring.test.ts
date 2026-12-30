/**
 * Q7.1 缓存监控 390 横滑提示接线守卫。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q7.1 缓存监控 390 横滑提示', () => {
  it('基本信息表上方有统一横滑提示与右侧渐隐', () => {
    expect(page).toContain('mobile-scroll-hint');
    expect(page).toContain('← 左右滑动查看全部列 →');
    expect(page).toContain('mobile-table-fade');
  });
});

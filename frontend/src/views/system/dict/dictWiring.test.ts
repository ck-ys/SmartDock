/**
 * Q7.3 字典管理：创建时间带年份 YYYY-MM-DD HH:mm，长文本列给最小宽。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q7.3 字典管理创建时间', () => {
  it('两处创建时间都补年份，列宽能放下 YYYY-MM-DD HH:mm', () => {
    expect(page).not.toContain("'{m}-{d} {h}:{i}'");
    expect(page.match(/\{y\}-\{m\}-\{d\} \{h\}:\{i\}/g)?.length ?? 0).toBeGreaterThanOrEqual(2);
    expect(page).not.toContain('width="115"');
    const timeCols = [...page.matchAll(/<el-table-column[^>]*label="创建时间"[^>]*>/g)].map((m) => m[0]);
    expect(timeCols.length).toBeGreaterThanOrEqual(2);
    for (const col of timeCols) {
      const width = Number(col.match(/width="(\d+)"/)?.[1] ?? 0);
      expect(width, `创建时间列宽不足：${col}`).toBeGreaterThanOrEqual(140);
    }
  });
});

describe('Q7.3 字典长文本列最小宽', () => {
  it('字典名称 / 字典标签不再用 90 / 80 固定宽挤压，备注列最小宽不小于 100', () => {
    expect(page).not.toContain('label="字典名称" align="center" prop="dictName" width="90"');
    const nameCol = page.match(/<el-table-column[^>]*label="字典名称"[^>]*>/)?.[0] ?? '';
    expect(Number(nameCol.match(/min-width="(\d+)"/)?.[1] ?? 0)).toBeGreaterThanOrEqual(100);
    const labelCol = page.match(/<el-table-column[^>]*label="字典标签"[^>]*>/)?.[0] ?? '';
    expect(Number(labelCol.match(/min-width="(\d+)"/)?.[1] ?? 0)).toBeGreaterThanOrEqual(100);
    const remarkCols = [...page.matchAll(/<el-table-column[^>]*label="备注"[^>]*>/g)].map((m) => m[0]);
    expect(remarkCols.length).toBeGreaterThanOrEqual(2);
    for (const col of remarkCols) {
      expect(Number(col.match(/min-width="(\d+)"/)?.[1] ?? 0), `备注列缺最小宽：${col}`).toBeGreaterThanOrEqual(100);
    }
  });
});

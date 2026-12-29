/**
 * Q5.5 任务中心看板「待我审核」改「已提交待审」，与首页口径一致。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q5.5 任务中心看板指标叫法', () => {
  it('「待我审核」改「已提交待审」', () => {
    expect(page).toContain('已提交待审');
    expect(page).not.toContain('待我审核');
  });
});

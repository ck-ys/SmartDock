/**
 * Q4.24 积分定价页去掉开发备注 + Q8.7 「余额兜底」改名（与服务规则页「余额兜底策略」区分）。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q4.24 积分定价页开发备注清零', () => {
  it('不再出现本批只展示 / 分母是 0 / 基准模型是免费档', () => {
    expect(page).not.toContain('本批只展示');
    expect(page).not.toContain('不改扣费');
    expect(page).not.toContain('分母是 0');
    expect(page).not.toContain('基准模型是免费档');
  });
});

describe('Q8.7 积分页余额兜底改名', () => {
  it('积分页不再使用「余额兜底」，改称「自动扣余额」', () => {
    expect(page).not.toContain('余额兜底');
    expect(page).toContain('自动扣余额');
  });
});

/**
 * Q5.6 审核队列：轨迹审核人优先显示姓名，后端未下发时回退数字 ID。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(HERE, '../../..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8').replace(/\r\n/g, '\n');

describe('Q5.6 审核轨迹审核人姓名', () => {
  it('类型含可选 auditorName，页面优先显示姓名、无值回退 ID', () => {
    const api = read('api/smartdock/core/submission.ts');
    expect(api).toMatch(/auditorName\?: string/);
    const page = read('views/smartdock/audit/index.vue');
    expect(page).toContain('t.auditorName || t.auditorUserId');
    expect(page).not.toContain('审核人 {{ t.auditorUserId }}');
  });
});

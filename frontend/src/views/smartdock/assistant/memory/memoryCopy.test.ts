/**
 * Q23 记忆页文案守卫：不得出现「团队共享会话/团队共享记忆/团队共享文件」假承诺；
 * 必须写清「团队·公司（公司共享层）」只共享能力与配置，记忆与会话等仅本人可见。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');

describe('记忆页：Q23 公司共享层文案', () => {
  it('不出现团队共享会话/记忆/文件的假承诺', () => {
    expect(page).not.toContain('团队共享会话');
    expect(page).not.toContain('团队共享记忆');
    expect(page).not.toContain('团队共享文件');
  });

  it('写清团队·公司（公司共享层）共享能力与配置、记忆与会话文件仅本人', () => {
    expect(page).toContain('团队·公司（公司共享层）');
    expect(page).toContain('仅本人');
    expect(page).toContain('不共享会话');
  });
});

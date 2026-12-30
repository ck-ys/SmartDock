import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const src = readFileSync(resolve(__dirname, '401.vue'), 'utf8');

describe('/401 页文案与 390 不溢出（Q8.10）', () => {
  it('文案改人话，不再写「请不要进行非法操作」', () => {
    expect(src).toContain('您没有权限访问此页面');
    expect(src).toContain('返回首页');
    expect(src).toContain('联系管理员');
    expect(src).not.toContain('非法操作');
    expect(src).not.toContain('对不起');
  });

  it('图片与容器在 390 下不溢出：图片限宽、窄屏堆叠', () => {
    expect(src).toMatch(/max-width:\s*100%/);
    expect(src).toMatch(/height:\s*auto/);
    expect(src).toMatch(/@media\s*\(max-width:\s*640px\)/);
    expect(src).toContain('min-width: 0');
    expect(src).not.toMatch(/\bwidth:\s*800px\b/);
  });
});

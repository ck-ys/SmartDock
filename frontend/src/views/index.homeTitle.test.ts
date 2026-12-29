import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const src = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');

describe('首页标题与菜单统一叫法（Q8.2）', () => {
  it('首页 H1 写「首页」，不再写「总览」', () => {
    expect(src).toContain('<h1>首页</h1>');
    expect(src).not.toContain('<h1>总览</h1>');
  });
});

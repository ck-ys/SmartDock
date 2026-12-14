import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { FILE_REVIEW_PAGE_PATH } from './reviewInboxActions';

/**
 * F-6 接线守卫（读源码断言；node 环境没有 DOM，.vue 里的接线测不了行为）。
 * 钉一件事：「去完整页面」指向的真实路由只有一处写法——
 * 本页常量与 workspaceNav.ts 的 MODULE_PATH_PREFIXES 必须同为 /risk/file-review，不许各写各的。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
// 本文件在 src/views/smartdock/agent/reviewInbox/ 下，到 src/ 要往上四级
const SRC = path.join(HERE, '..', '..', '..', '..');

describe('F-6 去完整页面接线', () => {
  it('workspaceNav 的模块路径清单与本页常量都指向 /risk/file-review', () => {
    const navSource = fs.readFileSync(path.join(SRC, 'utils/workspaceNav.ts'), 'utf8');
    expect(navSource).toContain("'/risk/file-review'");
    const declared = /'file_security',\s*\['([^']+)'\]/.exec(navSource)?.[1];
    expect(declared).toBe(FILE_REVIEW_PAGE_PATH);
    expect(FILE_REVIEW_PAGE_PATH).toBe('/risk/file-review');
  });

  it('index.vue 的完整页可达判断也用同一常量，不再硬编码旧路径', () => {
    const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8');
    expect(page).toContain('record.path === FILE_REVIEW_PAGE_PATH');
    expect(page).not.toContain("'/fileReview'");
  });
});

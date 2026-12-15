import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { FILE_REVIEW_PAGE_PATH } from './reviewInboxActions';
import { INBOX_PATH } from '../agentNav';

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

describe('F4 收件箱路由接线', () => {
  it('/agent 的子路由里有 review-inbox，且指向收件箱页组件', () => {
    const routerSource = fs.readFileSync(path.join(SRC, 'router/index.ts'), 'utf8');
    expect(routerSource).toContain("path: 'review-inbox'");
    expect(routerSource).toContain('@/views/smartdock/agent/reviewInbox/index.vue');
  });

  it('左栏入口常量与路由地址一致：/agent/review-inbox', () => {
    expect(INBOX_PATH).toBe('/agent/review-inbox');
    const routePath = INBOX_PATH.replace('/agent/', '');
    expect(routePath).toBe('review-inbox');
  });
});

import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const REPO = path.resolve(HERE, '../../..');

/** 2026-12-26 SH-09：菜单名是页面名的唯一真源，H1 不得再写另一套名字。 */
const CASES = [
  { menuId: 9085, sql: 'backend/script/sql/baseline/02_reference.sql', vue: 'frontend/src/views/smartdock/risk/events.vue' },
  { menuId: 9082, sql: 'backend/script/sql/baseline/02_reference.sql', vue: 'frontend/src/views/smartdock/risk/rules.vue' },
  { menuId: 9086, sql: 'backend/script/sql/baseline/02_reference.sql', vue: 'frontend/src/views/smartdock/risk/whitelist.vue' },
  { menuId: 11986, sql: 'backend/script/sql/baseline/07_analytics.sql', vue: 'frontend/src/views/smartdock/profile/analytics.vue' },
  { menuId: 11980, sql: 'backend/script/sql/baseline/02_reference.sql', vue: 'frontend/src/views/smartdock/profile/rfm.vue' },
  { menuId: 11981, sql: 'backend/script/sql/baseline/02_reference.sql', vue: 'frontend/src/views/smartdock/profile/segments.vue' },
  { menuId: 107, sql: 'backend/script/sql/baseline/02_reference.sql', vue: 'frontend/src/views/system/notice/index.vue' },
  { menuId: 117, sql: 'backend/script/sql/baseline/02_reference.sql', vue: 'frontend/src/views/monitor/admin/index.vue' },
  { menuId: 120, sql: 'backend/script/sql/baseline/02_reference.sql', vue: 'frontend/src/views/monitor/snailjob/index.vue' }
];

function menuName(sqlText: string, menuId: number): string {
  // 匹配单行 INSERT ... VALUES (9085, '事件流水', ...)
  const escaped = String(menuId).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const match = new RegExp(`VALUES\\s*\\(${escaped},\\s*'((?:[^']|'')*)'`).exec(sqlText);
  expect(match, `找不到菜单 ${menuId} 的 INSERT 行`).not.toBeNull();
  return match![1].replace(/''/g, "'");
}

function pageTitle(vueText: string): string {
  // 统一页头两种写法：标准页用 OperationsPageHeader，内嵌监控帧的两个页面用 SupportPageHead
  const match = /<(OperationsPageHeader|support-page-head)\b[\s\S]*?\btitle="([^"]*)"/.exec(vueText);
  expect(match, '页面未使用 OperationsPageHeader / SupportPageHead 的 title').not.toBeNull();
  return match![2];
}

describe('菜单名 / H1 单一真源（SH-09）', () => {
  for (const { menuId, sql, vue } of CASES) {
    it(`${vue} 的 H1 与菜单 ${menuId} 同名`, () => {
      const sqlText = fs.readFileSync(path.join(REPO, sql), 'utf8');
      const vueText = fs.readFileSync(path.join(REPO, vue), 'utf8').replace(/\r\n/g, '\n');
      expect(pageTitle(vueText)).toBe(menuName(sqlText, menuId));
    });
  }
});

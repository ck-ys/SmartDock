import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const src = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');

describe('公告页发布 / 管理入口（Q8.3）', () => {
  it('公告页头保留「发布 / 管理」按钮与 system:notice:list 权限', () => {
    expect(src).toContain(`v-hasPermi="['system:notice:list']"`);
    expect(src).toContain('发布 / 管理');
  });

  it('按钮改走现行公告管理路由，不再直接写死旧路由 /system/notice', () => {
    expect(src).toContain("const NOTICE_MANAGE_ROUTE = '/system/announcement-manage'");
    expect(src).toContain('hasMenuRoutePath');
    expect(src).toContain('permissionStore.getSidebarRoutes()');
    expect(src).not.toContain("router.push('/system/notice')");
  });
});

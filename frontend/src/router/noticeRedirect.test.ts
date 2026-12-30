import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';

describe('Q8.3 公告管理旧地址重定向', () => {
  it('静态路由把 /system/notice 重定向到 /system/announcement-manage（菜单 107 改 path 后旧书签不 404）', () => {
    const src = fs.readFileSync(path.resolve(__dirname, 'index.ts'), 'utf8');
    expect(src).toMatch(/\{\s*path:\s*'\/system\/notice',\s*redirect:\s*'\/system\/announcement-manage',\s*hidden:\s*true\s*\}/);
  });
});

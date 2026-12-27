import { describe, expect, it } from 'vitest';
import { isKnownAppPath, normalizeUnmatchedPath, unmatchedDestination, KNOWN_APP_NAMESPACES } from './unmatchedPath';

describe('未命中路由的 404 / 403 判定（工单5 N-05）', () => {
  it('normalizeUnmatchedPath：去掉查询串/哈希/尾部斜杠，补前导斜杠', () => {
    expect(normalizeUnmatchedPath('/system/user/?a=1#x')).toBe('/system/user');
    expect(normalizeUnmatchedPath('/foo/')).toBe('/foo');
    expect(normalizeUnmatchedPath('foo')).toBe('/foo');
    expect(normalizeUnmatchedPath('/')).toBe('/');
    expect(normalizeUnmatchedPath('')).toBe('/');
  });

  it('应用已知命名空间（后台菜单/静态路由前缀）→ 算应用里的地址 → 403', () => {
    for (const ns of KNOWN_APP_NAMESPACES) {
      expect(isKnownAppPath(`${ns}/not-in-my-table`), ns).toBe(true);
    }
    expect(unmatchedDestination('/system/not-in-my-table')).toBe('/403');
    expect(unmatchedDestination('/smartdock/whatever')).toBe('/403');
    expect(unmatchedDestination('/ai/assistant-admin')).toBe('/403');
    expect(unmatchedDestination('/ai/assistant-admin/extra')).toBe('/403');
    expect(unmatchedDestination('/tenant/secret-page?tab=1')).toBe('/403');
    expect(unmatchedDestination('/agent/nope')).toBe('/403');
    expect(unmatchedDestination('/review-task/nope')).toBe('/403');
    expect(unmatchedDestination('/workbench')).toBe('/403');
  });

  it('旧地址前缀（静态 redirect 覆盖过的一级路径）同样算已知 → 403', () => {
    expect(unmatchedDestination('/profile-studio/extra')).toBe('/403');
    expect(unmatchedDestination('/profile-detail/foo/bar')).toBe('/403');
    expect(unmatchedDestination('/notice/123')).toBe('/403');
    expect(unmatchedDestination('/audit/abc')).toBe('/403');
  });

  it('不在应用任何已知命名空间里的地址 → 真不存在 → 404', () => {
    expect(isKnownAppPath('/foo')).toBe(false);
    expect(isKnownAppPath('/foo/bar/baz')).toBe(false);
    expect(isKnownAppPath('/smartdok/todo')).toBe(false); // 近似拼错不能误判成已知
    expect(isKnownAppPath('/systemx/user')).toBe(false);
    expect(unmatchedDestination('/definitely-not-a-page')).toBe('/404');
    expect(unmatchedDestination('/foo?x=1')).toBe('/404');
    expect(unmatchedDestination('/')).toBe('/403'); // 根路径由守卫先落地，不会走到兜底
  });
});

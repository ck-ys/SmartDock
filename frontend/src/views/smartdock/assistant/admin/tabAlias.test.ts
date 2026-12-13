import { describe, expect, it } from 'vitest';
import { resolveAdminTab } from './tabAlias';

/** 管理页地址参数归一（板 B4，2026-12-12）：旧 files 链接转运行与存储并定位到存储节。 */
describe('resolveAdminTab', () => {
  it('五个现行页签原样返回', () => {
    for (const k of ['overview', 'caps', 'rules', 'runtime', 'ops']) {
      expect(resolveAdminTab(k)).toEqual({ tab: k });
    }
  });

  it('旧 ?tab=files → runtime + section=storage', () => {
    expect(resolveAdminTab('files')).toEqual({ tab: 'runtime', section: 'storage' });
  });

  it('未知值 / 空值 / undefined → 总览', () => {
    expect(resolveAdminTab('nope')).toEqual({ tab: 'overview' });
    expect(resolveAdminTab('')).toEqual({ tab: 'overview' });
    expect(resolveAdminTab(null)).toEqual({ tab: 'overview' });
    expect(resolveAdminTab(undefined)).toEqual({ tab: 'overview' });
  });

  it('前后空白不影响判定', () => {
    expect(resolveAdminTab(' files ')).toEqual({ tab: 'runtime', section: 'storage' });
    expect(resolveAdminTab(' caps ')).toEqual({ tab: 'caps' });
  });
});

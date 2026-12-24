import { describe, expect, it } from 'vitest';
import { ADMIN_TABS, resolveAdminTab } from './tabAlias';

/** 管理页地址参数归一（板 B4，2026-12-12；二期 Q4-1 新增 agents 第 6 页签）。 */
describe('resolveAdminTab', () => {
  it('六个现行页签原样返回（含二期新增 agents）', () => {
    expect([...ADMIN_TABS]).toEqual(['overview', 'caps', 'rules', 'runtime', 'ops', 'agents']);
    for (const k of ADMIN_TABS) {
      expect(resolveAdminTab(k)).toEqual({ tab: k });
    }
    expect(resolveAdminTab('agents')).toEqual({ tab: 'agents' });
    expect(resolveAdminTab(' agents ')).toEqual({ tab: 'agents' });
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

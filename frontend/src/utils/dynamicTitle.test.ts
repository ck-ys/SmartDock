import { describe, expect, it, vi } from 'vitest';

const mocks = vi.hoisted(() => ({ title: '旧页面标题' }));

vi.mock('@/store/modules/settings', () => ({
  useSettingsStore: () => mocks
}));

import { formatPageTitle, useDynamicTitle } from './dynamicTitle';

describe('标签页标题（工单5 N-07）', () => {
  it('formatPageTitle：<页面标题> - SmartDock；空/与站点同名回退 SmartDock', () => {
    expect(formatPageTitle('用户管理', 'SmartDock')).toBe('用户管理 - SmartDock');
    expect(formatPageTitle('  用户管理  ', 'SmartDock')).toBe('用户管理 - SmartDock');
    expect(formatPageTitle('', 'SmartDock')).toBe('SmartDock');
    expect(formatPageTitle('   ', 'SmartDock')).toBe('SmartDock');
    expect(formatPageTitle(null, 'SmartDock')).toBe('SmartDock');
    expect(formatPageTitle(undefined, 'SmartDock')).toBe('SmartDock');
    expect(formatPageTitle('SmartDock', 'SmartDock')).toBe('SmartDock');
    expect(formatPageTitle('首页', '')).toBe('首页 - SmartDock');
    expect(formatPageTitle('首页', '  ')).toBe('首页 - SmartDock');
  });

  it('useDynamicTitle：显式页面名优先生效；不传用 store 当前页面名；空串回退站点名', () => {
    const fakeDoc = { title: '' };
    vi.stubGlobal('document', fakeDoc);
    try {
      useDynamicTitle('我的消息');
      expect(fakeDoc.title).toBe('我的消息 - SmartDock');
      useDynamicTitle();
      expect(fakeDoc.title).toBe('旧页面标题 - SmartDock');
      useDynamicTitle('');
      expect(fakeDoc.title).toBe('SmartDock');
    } finally {
      vi.stubGlobal('document', undefined);
    }
  });

  it('没有 document 的环境（单测 node）调用不抛错', () => {
    expect(() => useDynamicTitle('页面')).not.toThrow();
  });
});

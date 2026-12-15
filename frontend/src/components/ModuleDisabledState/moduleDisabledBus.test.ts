import { afterEach, describe, expect, it, vi } from 'vitest';
import { emitModuleDisabled, onModuleDisabled, type ModuleDisabledEvent } from './moduleDisabledBus';

describe('moduleDisabledBus', () => {
  afterEach(() => {
    vi.useRealTimers();
  });

  it('同一个 moduleKey 2 秒内只发一次，2 秒后可以再发', () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-14T10:00:00'));
    const seen: ModuleDisabledEvent[] = [];
    const off = onModuleDisabled((e) => seen.push(e));
    try {
      emitModuleDisabled({ moduleKey: 'risk', path: '/biz/risk' });
      emitModuleDisabled({ moduleKey: 'risk', path: '/biz/risk/detail' });
      expect(seen).toHaveLength(1);
      expect(seen[0]).toEqual({ moduleKey: 'risk', path: '/biz/risk' });

      vi.advanceTimersByTime(2000);
      emitModuleDisabled({ moduleKey: 'risk', path: '/biz/risk' });
      expect(seen).toHaveLength(2);
    } finally {
      off();
    }
  });

  it('同一个模块换了页面：新页面的失败不被上一页的去重吞掉', () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-14T10:00:00'));
    const seen: Array<{ moduleKey: string; page: string | undefined }> = [];
    const off = onModuleDisabled((e) => seen.push({ moduleKey: e.moduleKey, page: e.page }));
    try {
      // 一页里两个接口一起失败 → 一条；紧接着换到同模块的另一页、也失败 → 还得有一条
      emitModuleDisabled({ moduleKey: 'risk', path: '/risk/api/events', page: '/risk/events' });
      emitModuleDisabled({ moduleKey: 'risk', path: '/risk/api/rules', page: '/risk/events' });
      emitModuleDisabled({ moduleKey: 'risk', path: '/risk/api/detail', page: '/risk/detail' });
      expect(seen).toEqual([
        { moduleKey: 'risk', page: '/risk/events' },
        { moduleKey: 'risk', page: '/risk/detail' }
      ]);
    } finally {
      off();
    }
  });

  it('不同 moduleKey 互不节流', () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-14T10:00:00'));
    const seen: string[] = [];
    const off = onModuleDisabled((e) => seen.push(e.moduleKey));
    try {
      emitModuleDisabled({ moduleKey: 'billing', path: '/biz/billing' });
      emitModuleDisabled({ moduleKey: 'mission', path: '/biz/mission' });
      expect(seen).toEqual(['billing', 'mission']);
    } finally {
      off();
    }
  });

  it('取消登记后不再收到事件', () => {
    const seen: string[] = [];
    const off = onModuleDisabled((e) => seen.push(e.moduleKey));
    off();
    emitModuleDisabled({ moduleKey: 'profile', path: '/biz/profile' });
    expect(seen).toEqual([]);
  });

  it('一个监听器抛错不影响其它监听器', () => {
    const seen: string[] = [];
    const off1 = onModuleDisabled(() => {
      throw new Error('bad listener');
    });
    const off2 = onModuleDisabled((e) => seen.push(e.moduleKey));
    try {
      emitModuleDisabled({ moduleKey: 'file_security', path: '/biz/file' });
      expect(seen).toEqual(['file_security']);
    } finally {
      off1();
      off2();
    }
  });
});

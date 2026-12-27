import { describe, expect, it, vi } from 'vitest';

vi.mock('@/api/smartdock/core/profile', () => ({ listProfileSources: vi.fn() }));

import { SOURCE_LABELS, invalidateSources, useSourceOptions } from './useProfileSources';

/**
 * Q7 LEG-01 数据源显示名：只改显示名，不改数据值（value 仍是 dcs）。
 */
describe('useProfileSources 数据源显示名', () => {
  it('dcs 显示名为「业务事件」，不再出现旧代号「dcs 数据采集」', () => {
    expect(SOURCE_LABELS.dcs).toBe('业务事件');
    expect(JSON.stringify(SOURCE_LABELS)).not.toContain('dcs 数据采集');
  });

  it('画像系 / 分析系兜底清单都显示「业务事件」，值仍为 dcs', () => {
    invalidateSources();
    const subject = useSourceOptions('subject');
    expect(subject.list.value.find((o) => o.value === 'dcs')?.label).toBe('业务事件');
    const event = useSourceOptions('event');
    expect(event.list.value.find((o) => o.value === 'dcs')?.label).toBe('业务事件');
  });
});

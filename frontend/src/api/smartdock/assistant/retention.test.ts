import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const { downloadMock } = vi.hoisted(() => ({ downloadMock: vi.fn() }));
vi.mock('@/utils/request', () => ({
  default: vi.fn(),
  download: (...args: unknown[]) => downloadMock(...args)
}));

import {
  exportAssistantMemberData,
  exportAssistantRetentionReports,
  exportMyAssistantData,
  formatRetentionDate
} from './retention';

const HERE = path.dirname(fileURLToPath(import.meta.url));

describe('数据保留导出文件名日期（GMT+8）', () => {
  beforeEach(() => {
    downloadMock.mockReset();
    vi.useFakeTimers();
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  it('按 GMT+8 的 YYYY-MM-DD 格式化：UTC 16:00 即 GMT+8 次日 00:00，不会差一天', () => {
    expect(formatRetentionDate(new Date('2026-12-16T15:59:59Z'))).toBe('2026-12-16');
    expect(formatRetentionDate(new Date('2026-12-16T16:00:00Z'))).toBe('2026-12-17');
    expect(formatRetentionDate(new Date('2026-12-17T00:00:00+08:00'))).toBe('2026-12-17');
    expect(formatRetentionDate(new Date('2026-01-01T00:00:00+08:00'))).toBe('2026-01-01');
  });

  it('三个导出文件名都复用 GMT+8 日期', () => {
    vi.setSystemTime(new Date('2026-12-16T16:30:00Z'));
    exportAssistantRetentionReports({ pageNum: 1 });
    exportMyAssistantData();
    exportAssistantMemberData(42);
    expect(downloadMock).toHaveBeenCalledTimes(3);
    expect(downloadMock.mock.calls[0][2]).toBe('助手清理报告-2026-12-17.csv');
    expect(downloadMock.mock.calls[1][2]).toBe('我的助手数据-2026-12-17.json');
    expect(downloadMock.mock.calls[2][2]).toBe('成员数据导出-42-2026-12-17.json');
  });

  it('模块不再用 UTC toISOString 取日期，三处导出都走同一日期函数', () => {
    const source = fs.readFileSync(path.join(HERE, 'retention.ts'), 'utf8');
    expect(source).not.toMatch(/\.toISOString\(\)/);
    expect(source).toContain('formatRetentionDate()');
    expect((source.match(/formatRetentionDate\(\)/g) || []).length).toBe(3);
  });
});

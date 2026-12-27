/**
 * 操作日志页 Q6-1 样板纯函数（状态文字 / 桌面列宽预算）。
 */
import { describe, expect, it } from 'vitest';
import { OPERLOG_COLUMN_WIDTHS, defaultOperlogColumnVisibility, operlogDefaultTableWidth, operlogStatusMeta } from './operlogDisplay';

describe('操作日志状态文案（文字 + 小圆点）', () => {
  it('0 成功 / 1 失败，兼容数字与字符串；未知值回退「未知」', () => {
    expect(operlogStatusMeta(0)).toEqual({ label: '成功', tone: 'success' });
    expect(operlogStatusMeta('0')).toEqual({ label: '成功', tone: 'success' });
    expect(operlogStatusMeta(1)).toEqual({ label: '失败', tone: 'danger' });
    expect(operlogStatusMeta('1')).toEqual({ label: '失败', tone: 'danger' });
    expect(operlogStatusMeta(undefined)).toEqual({ label: '未知', tone: 'muted' });
    expect(operlogStatusMeta('x')).toEqual({ label: '未知', tone: 'muted' });
  });
});

describe('操作日志列默认显隐', () => {
  it('日志编号默认收起（低价值列，列设置可开回），其余核心列默认可见', () => {
    expect(defaultOperlogColumnVisibility()).toEqual({
      logId: false,
      title: true,
      businessType: true,
      operName: true,
      deptName: true,
      operIp: true,
      status: true,
      operTime: true,
      costTime: true
    });
  });
});

describe('操作日志桌面列宽预算', () => {
  it('默认可见列宽合计不超过 1125px 桌面内容宽，且覆盖主要列', () => {
    const sum = Object.values(OPERLOG_COLUMN_WIDTHS).reduce((acc, w) => acc + w, 0);
    expect(operlogDefaultTableWidth()).toBe(sum);
    expect(operlogDefaultTableWidth()).toBeLessThanOrEqual(1120);
    expect(operlogDefaultTableWidth()).toBeGreaterThan(850);
    for (const key of ['title', 'businessType', 'operName', 'deptName', 'operIp', 'status', 'operTime', 'costTime', 'action'] as const) {
      expect(OPERLOG_COLUMN_WIDTHS[key]).toBeGreaterThan(0);
    }
  });
});

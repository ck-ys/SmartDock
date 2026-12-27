/**
 * 「用量与成本」页 Q6-1/Q7-1 展示口径纯函数（状态文案 / 明细列默认隐藏 / 列宽预算）。
 */
import { describe, expect, it } from 'vitest';
import {
  USAGE_DETAIL_DEFAULT_HIDDEN_COLUMNS,
  USAGE_DETAIL_HIDDEN_WIDTHS,
  USAGE_DETAIL_VISIBLE_WIDTHS,
  isUsageDetailColumnVisible,
  usageDetailVisibleWidth,
  usageStatusMeta
} from './usagePolicy';

describe('调用状态文案（文字 + 小圆点）', () => {
  it('success=1 成功，其余失败', () => {
    expect(usageStatusMeta('1')).toEqual({ label: '成功', tone: 'success' });
    expect(usageStatusMeta('0')).toEqual({ label: '失败', tone: 'danger' });
    expect(usageStatusMeta(undefined)).toEqual({ label: '失败', tone: 'danger' });
  });
});

describe('明细表列默认隐藏与列宽预算', () => {
  it('默认收起低价值列：配置 / 计费模式 / 缓存 / 基础成本 / 服务费', () => {
    expect([...USAGE_DETAIL_DEFAULT_HIDDEN_COLUMNS].sort()).toEqual(
      ['baseCost', 'billingMode', 'cachedPromptTokens', 'configId', 'serviceFee'].sort()
    );
  });
  it('默认隐藏列不可见，其余列默认可见；无隐藏项时全部可见', () => {
    const hidden = USAGE_DETAIL_DEFAULT_HIDDEN_COLUMNS;
    for (const key of hidden) expect(isUsageDetailColumnVisible(key, hidden)).toBe(false);
    for (const key of ['createTime', 'caller', 'scene', 'modelName', 'promptTokens', 'completionTokens', 'latencyMs', 'costAmount', 'status', 'errorMsg']) {
      expect(isUsageDetailColumnVisible(key, hidden)).toBe(true);
    }
    expect(isUsageDetailColumnVisible('configId', [])).toBe(true);
  });
  it('默认可见列最小宽度合计不超过 1120px（桌面内容宽约 1125px）', () => {
    const sum = Object.values(USAGE_DETAIL_VISIBLE_WIDTHS).reduce((acc, w) => acc + w, 0);
    expect(usageDetailVisibleWidth()).toBe(sum);
    expect(usageDetailVisibleWidth()).toBeLessThanOrEqual(1120);
    expect(usageDetailVisibleWidth()).toBeGreaterThan(900);
    for (const w of Object.values(USAGE_DETAIL_HIDDEN_WIDTHS)) expect(w).toBeGreaterThan(0);
  });
});

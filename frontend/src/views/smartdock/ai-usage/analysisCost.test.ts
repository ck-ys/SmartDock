/**
 * Q7-1（D07）：用量分析的四种金额样本——
 * 全已知 / 全未知 / 一已知一未知 / 真零价；
 * 缺价时图标题写已知消耗与未知次数，占比与排行只含已知金额；
 * 无法区分真零价与未知的旧响应必须隐藏金额图（停止条件）。
 */
import { describe, expect, it } from 'vitest';
import { analysisAmountRows, analysisChartMeta, formatCost, trendChartPoints } from './usage';

const baseSummary = (extra: Record<string, unknown>): Record<string, any> => ({
  calls: 2,
  successCalls: 2,
  successRate: 100,
  avgLatencyMs: 241,
  currency: 'CNY',
  ...extra
});

describe('用量分析金额标题（四种金额样本）', () => {
  it('全已知：保持原图标题，金额按原精度与口径显示', () => {
    const summary = baseSummary({
      totalCost: 1.2345,
      costKnown: true,
      knownCost: 1.2345,
      knownCount: 2,
      unknownCount: 0
    });
    const meta = analysisChartMeta(summary);
    expect(meta.hideAmountCharts).toBe(false);
    expect(meta.hasUnknown).toBe(false);
    expect(meta.trendTitle).toBe('每日消耗趋势（金额柱 + 次数线）');
    expect(meta.modelTitle).toBe('模型占比（按消耗）');
    expect(meta.userTitle).toBe('消耗前 10 用户（含部门）');
    expect(meta.deptTitle).toBe('部门消耗分布');
    expect(formatCost(summary.totalCost, summary.costKnown)).toBe('¥1.23');
  });

  it('一已知一未知：图标题写「已知消耗 ¥1.00 · 另有 1 次价格未知」，其余图注明仅含已知金额', () => {
    const summary = baseSummary({
      totalCost: null,
      costKnown: false,
      knownCost: 1,
      knownCount: 1,
      unknownCount: 1
    });
    const meta = analysisChartMeta(summary);
    expect(meta.hideAmountCharts).toBe(false);
    expect(meta.hasUnknown).toBe(true);
    expect(meta.unknownCount).toBe(1);
    expect(meta.trendTitle).toBe('已知消耗 ¥1.00 · 另有 1 次价格未知');
    expect(meta.modelTitle).toBe('模型占比（仅含已知金额）');
    expect(meta.userTitle).toBe('用户排行（仅含已知金额）');
    expect(meta.deptTitle).toBe('部门分布（仅含已知金额）');
    expect(formatCost(summary.totalCost, summary.costKnown)).toBe('--');
  });

  it('缺价且已知消耗很小时保留原四位精度', () => {
    const meta = analysisChartMeta(baseSummary({ totalCost: null, costKnown: false, knownCost: 0.0012, knownCount: 1, unknownCount: 1 }));
    expect(meta.trendTitle).toBe('已知消耗 ¥0.0012 · 另有 1 次价格未知');
  });

  it('全未知：总额仍为双横线，标题给出缺价次数，不把未知写成免费 ¥0.00', () => {
    const summary = baseSummary({
      totalCost: null,
      costKnown: false,
      knownCost: 0,
      knownCount: 0,
      unknownCount: 2
    });
    const meta = analysisChartMeta(summary);
    expect(formatCost(summary.totalCost, summary.costKnown)).toBe('--');
    expect(meta.hideAmountCharts).toBe(false);
    expect(meta.hasUnknown).toBe(true);
    expect(meta.trendTitle).toBe('已知消耗 ¥0.00 · 另有 2 次价格未知');
    expect(meta.modelTitle).toBe('模型占比（仅含已知金额）');
  });

  it('真零价：有已知单价且金额为零，不算缺价，不出现「价格未知」', () => {
    const summary = baseSummary({
      totalCost: 0,
      costKnown: true,
      knownCost: 0,
      knownCount: 2,
      unknownCount: 0
    });
    const meta = analysisChartMeta(summary);
    expect(formatCost(summary.totalCost, summary.costKnown)).toBe('¥0.00');
    expect(meta.hideAmountCharts).toBe(false);
    expect(meta.hasUnknown).toBe(false);
    expect(meta.trendTitle).toBe('每日消耗趋势（金额柱 + 次数线）');
    expect(meta.trendTitle).not.toContain('价格未知');
    expect(meta.modelTitle).not.toContain('仅含已知金额');
  });

  it('缺少已知金额或缺价次数时不推测为零，金额图保持隐藏', () => {
    expect(analysisChartMeta({ costKnown: false, unknownCount: 1, knownCount: 1 }).hideAmountCharts).toBe(true);
    expect(analysisChartMeta({ costKnown: false, knownCost: 1, knownCount: 1 }).hideAmountCharts).toBe(true);
  });

  it('旧响应无法区分真零价与未知（costKnown=false 且无计数）：隐藏金额图', () => {
    const meta = analysisChartMeta(baseSummary({ totalCost: null, costKnown: false }));
    expect(meta.hideAmountCharts).toBe(true);
    expect(meta.hasUnknown).toBe(true);
  });
});

describe('占比与排行只含已知金额，纯未知组不写零元', () => {
  it('一已知一未知：未知模型不进入金额占比，已知模型保留原值', () => {
    const rows = [
      { provider: 'p', model_name: '有单价', calls: 1, cost: 1, knownCount: 1, unknownCount: 0 },
      { provider: 'p', model_name: '缺单价', calls: 1, cost: null, knownCount: 0, unknownCount: 1 }
    ];
    const visible = analysisAmountRows(rows);
    expect(visible.map((r) => r.model_name)).toEqual(['有单价']);
    expect(visible[0].cost).toBe(1);
  });

  it('真零价模型是已知金额（0 元），仍进入图表；纯未知组被排除', () => {
    const rows = [
      { model_name: '免费模型', calls: 2, cost: 0, knownCount: 2, unknownCount: 0 },
      { model_name: '缺单价', calls: 1, cost: null, knownCount: 0, unknownCount: 1 }
    ];
    const visible = analysisAmountRows(rows);
    expect(visible.map((r) => r.model_name)).toEqual(['免费模型']);
  });

  it('人员与部门同理：只剩纯未知的行不画成 0 元排行', () => {
    const users = [
      { user_name: '已知用户', calls: 1, cost: 0.5, knownCount: 1, unknownCount: 0 },
      { user_name: '未知用户', calls: 1, cost: null, knownCount: 0, unknownCount: 1 }
    ];
    expect(analysisAmountRows(users).map((r) => r.user_name)).toEqual(['已知用户']);
    const depts = [
      { dept_name: '已知部门', calls: 1, cost: 0.5, knownCount: 1, unknownCount: 0 },
      { dept_name: '未知部门', calls: 1, cost: null, knownCount: 0, unknownCount: 1 }
    ];
    expect(analysisAmountRows(depts).map((r) => r.dept_name)).toEqual(['已知部门']);
  });
});

describe('趋势点：已知部分与缺价次数分开', () => {
  it('一已知一未知的日期：柱值为已知 1 元，同时带 1 次未知；纯未知日期柱值为空而非 0', () => {
    const pts = trendChartPoints([
      { day: '2026-12-31', calls: 2, cost: 1, knownCount: 1, unknownCount: 1 },
      { day: '2027-01-01', calls: 1, cost: null, knownCount: 0, unknownCount: 1 },
      { day: '2027-01-02', calls: 0, cost: 0, knownCount: 0, unknownCount: 0 },
      { day: '2027-01-03', calls: 2, cost: 0, knownCount: 2, unknownCount: 0 }
    ]);
    expect(pts[0]).toMatchObject({ day: '2026-12-31', calls: 2, cost: 1, knownCount: 1, unknownCount: 1 });
    expect(pts[1]).toMatchObject({ day: '2027-01-01', calls: 1, cost: null, knownCount: 0, unknownCount: 1 });
    expect(pts[2]).toMatchObject({ day: '2027-01-02', calls: 0, cost: 0, unknownCount: 0 });
    expect(pts[3]).toMatchObject({ day: '2027-01-03', calls: 2, cost: 0, knownCount: 2, unknownCount: 0 });
  });
});

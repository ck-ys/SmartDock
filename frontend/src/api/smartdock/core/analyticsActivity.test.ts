// @vitest-environment jsdom
/**
 * Q4-1 活跃分析纯函数：天数上限（仅活跃 90、其余 365）、响应区间文案、会话构成单位与日期。
 */
import { describe, expect, it } from 'vitest';
import { activityCompositionText, activityHeaderText, analyticsDayLimit, clampAnalyticsDays } from './analytics';

describe('Q4-1 活跃分析口径纯函数', () => {
  it('活跃页签最多 90 天，其他页签保持 365 天', () => {
    expect(analyticsDayLimit('activity')).toBe(90);
    for (const tab of ['overview', 'page', 'retention', 'sessions', 'custom', 'collect']) {
      expect(analyticsDayLimit(tab)).toBe(365);
    }
  });

  it('天数边界：7 / 30 / 90 / 365 与非法输入', () => {
    expect(clampAnalyticsDays('activity', 7)).toBe(7);
    expect(clampAnalyticsDays('activity', 30)).toBe(30);
    expect(clampAnalyticsDays('activity', 90)).toBe(90);
    expect(clampAnalyticsDays('activity', 91)).toBe(90);
    expect(clampAnalyticsDays('activity', 365)).toBe(90);
    expect(clampAnalyticsDays('activity', 0)).toBe(30);
    expect(clampAnalyticsDays('activity', 'abc')).toBe(30);
    expect(clampAnalyticsDays('activity', -5)).toBe(1);
    expect(clampAnalyticsDays('overview', 365)).toBe(365);
    expect(clampAnalyticsDays('overview', 999)).toBe(365);
    expect(clampAnalyticsDays('overview', 120)).toBe(120);
  });

  it('页头图表区间取响应 from/to，缺失时显示破折号', () => {
    expect(activityHeaderText({ from: '2026-12-25', to: '2026-12-31' })).toBe('图表区间 2026-12-25 至 2026-12-31');
    expect(activityHeaderText(null)).toBe('图表区间 —');
    expect(activityHeaderText({ from: '2026-12-25', to: '' })).toBe('图表区间 —');
  });

  it('会话构成写明日期、首次/回访与单位次', () => {
    expect(activityCompositionText({ statDate: '2026-12-31', newVisitors: 0, returningVisitors: 18 })).toBe(
      '会话构成（2026-12-31）首次会话 0 次 · 回访会话 18 次'
    );
    expect(activityCompositionText(undefined)).toBe('会话构成（—）首次会话 — 次 · 回访会话 — 次');
  });
});

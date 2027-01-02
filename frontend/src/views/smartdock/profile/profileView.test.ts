import { describe, expect, it } from 'vitest';
import {
  analyticsBreakdownLabel,
  deletionStatusLabel,
  profileFactTagLabel,
  profileModelCodeLabel,
  profileModelRemark,
  profileStatusLabel,
  profileWindowLabel,
  ruleRevisionLabel,
  ruleVersionLabel,
  runStatusLabel,
  segmentsRuleSummary,
  splitAnalyticsBreakdown,
  subjectDisplayLabel,
  subjectTypeLabel,
  summarizeAnalyticsBreakdown
} from './profileView';

describe('Q4.5 分群规则摘要与人话映射', () => {
  it('totalScore LT 60 / GTE 75 显示为总分低于 60 / 总分不低于 75', () => {
    expect(segmentsRuleSummary({ match: 'ALL', conditions: [{ field: 'totalScore', op: 'LT', value: 60 }] })).toBe('总分低于 60');
    expect(segmentsRuleSummary({ match: 'ALL', conditions: [{ field: 'totalScore', op: 'GTE', value: '75' }] })).toBe(
      '总分不低于 75'
    );
  });

  it('多个条件按 且/或 连接，字段名与操作符走中文映射', () => {
    const summary = segmentsRuleSummary({
      match: 'ANY',
      conditions: [
        { field: 'eventCount', op: 'GTE', value: 3 },
        { field: 'dimension.level', op: 'EQ', value: '高' },
        { field: 'lastEventDays', op: 'EXISTS' }
      ]
    });
    expect(summary).toBe('事件数不低于 3 或 维度：level 等于 高 或 距上次事件天数存在');
    expect(summary).not.toContain('eventCount');
    expect(summary).not.toContain('GTE');
  });

  it('空条件显示未配置条件', () => {
    expect(segmentsRuleSummary({ conditions: [] })).toBe('未配置条件');
    expect(segmentsRuleSummary(null)).toBe('未配置条件');
  });
});

describe('Q4.7 / Q4.8 主体与人话标签', () => {
  it('主体显示为 姓名（类型 ID）', () => {
    expect(subjectDisplayLabel({ displayName: '管理员', subjectType: 'user', subjectId: '1' })).toBe('管理员（用户 1）');
    expect(subjectDisplayLabel({ displayName: '张三', subjectType: 'user', subjectId: '9100000001' })).toBe(
      '张三（用户 9100000001）'
    );
    expect(subjectDisplayLabel({ displayName: '', subjectType: 'user', subjectId: '1' })).toBe('用户 1');
  });

  it('主体类型 visitor / order 也有中文，未知值保留原文', () => {
    expect(subjectTypeLabel('user')).toBe('用户');
    expect(subjectTypeLabel('visitor')).toBe('访客');
    expect(subjectTypeLabel('order')).toBe('订单');
    expect(subjectTypeLabel('custom')).toBe('custom');
    expect(subjectTypeLabel(null)).toBe('—');
  });

  it('合规删除审计状态 EXECUTED / FAILED 显示中文', () => {
    expect(deletionStatusLabel('EXECUTED')).toBe('已执行');
    expect(deletionStatusLabel('FAILED')).toBe('失败');
    expect(deletionStatusLabel('OTHER')).toBe('OTHER');
  });

  it('分群运行状态 DONE / FAILED / RUNNING / SKIPPED 显示中文', () => {
    expect(runStatusLabel('DONE')).toBe('完成');
    expect(runStatusLabel('FAILED')).toBe('失败');
    expect(runStatusLabel('RUNNING')).toBe('进行中');
    expect(runStatusLabel('SKIPPED')).toBe('超限跳过');
    expect(runStatusLabel('')).toBe('—');
  });
});

describe('Q4.6 / Q4.16 / Q4.27 画像规则与模型标识', () => {
  it('v1-builtin 显示内置模型，revision 0 显示版本 1', () => {
    expect(ruleVersionLabel('v1-builtin')).toBe('内置模型');
    expect(ruleVersionLabel('v2026.10.19')).toBe('v2026.10.19');
    expect(ruleVersionLabel('')).toBe('—');
    expect(ruleRevisionLabel(0)).toBe('版本 1');
    expect(ruleRevisionLabel(2)).toBe('版本 3');
    expect(ruleRevisionLabel(null)).toBe('—');
  });

  it('rfm-default 内置模型编码与说明改人话，其他模型原样保留', () => {
    expect(profileModelCodeLabel({ modelCode: 'rfm-default', builtin: '1' })).toBe('默认 RFM 模型');
    expect(profileModelCodeLabel({ modelCode: 'custom-model', builtin: '0' })).toBe('custom-model');
    expect(profileModelRemark('内置 RFM 演示模型, 可在工作室复制修改')).toBe('内置评分模型，可在画像工作室复制后修改');
    expect(profileModelRemark('我们自己的模型说明')).toBe('我们自己的模型说明');
    expect(profileModelRemark('')).toBe('无说明');
  });

  it('画像事实标签 key 改中文', () => {
    expect(profileFactTagLabel('完成率', 'numeratorCount', 3)).toBe('完成率 · 命中数 3');
    expect(profileFactTagLabel('完成率', 'missing', true)).toBe('完成率 · 缺失');
    expect(profileFactTagLabel('活跃度', 'operator', 'AVG')).toBe('活跃度 · 算子 平均');
    expect(profileFactTagLabel('活跃度', 'window', 'rolling-30d')).toBe('活跃度 · 时间窗 近 30 天滚动');
    expect(profileFactTagLabel('活跃度', 'window', 'all-time')).toBe('活跃度 · 时间窗 历史累计');
    expect(profileWindowLabel('all-time')).toBe('历史累计');
    expect(profileWindowLabel('rolling-30d')).toBe('近 30 天滚动');
    expect(profileWindowLabel(null)).toBe('—');
    expect(profileFactTagLabel('活跃度', 'evidence', {})).toBeNull();
    expect(profileFactTagLabel('活跃度', 'customKey', 'x')).toBe('活跃度 · customKey=x');
  });
});

describe('Q5.3 画像状态互斥逻辑', () => {
  it('未算分时状态为未评估，不再同时显示已上手', () => {
    const demo = { eventCount: 5, totalScore: null, noDimensions: false, pendingReview: false };
    expect(profileStatusLabel(demo)).toBe('未评估');
    expect(profileStatusLabel(demo)).not.toBe('已上手');
  });

  it('已算分且有操作显示已上手；待联系优先；无操作显示还没用', () => {
    expect(profileStatusLabel({ eventCount: 5, totalScore: 62.5, pendingReview: false })).toBe('已上手');
    expect(profileStatusLabel({ eventCount: 5, totalScore: 45.8, pendingReview: true })).toBe('待联系');
    expect(profileStatusLabel({ eventCount: 0, totalScore: null, pendingReview: false })).toBe('还没用');
    expect(profileStatusLabel({ eventCount: 5, totalScore: 50, noDimensions: true, pendingReview: false })).toBe('未评估');
  });
});

describe('Q4.15 / Q5.4 数据分析事件名与未知终端/浏览器', () => {
  it('事件名走共享中文映射，未知保留原文', () => {
    expect(analyticsBreakdownLabel('event', 'page_view')).toBe('页面浏览');
    expect(analyticsBreakdownLabel('event', 'search')).toBe('搜索');
    expect(analyticsBreakdownLabel('event', 'keyword')).toBe('搜索词');
    expect(analyticsBreakdownLabel('event', 'user.login')).toBe('登录系统');
    expect(analyticsBreakdownLabel('event', 'dcs.task_run')).toBe('业务采集事件');
    expect(analyticsBreakdownLabel('event', 'custom.event')).toBe('custom.event');
  });

  it('终端/浏览器未知项从分布中拆出单独展示，不再出现 (未知)', () => {
    const device = splitAnalyticsBreakdown('device', [
      { label: '(未知)', events: 2604, uv: 5, visits: 185, share: 100 },
      { label: 'desktop', events: 10, uv: 2, visits: 3, share: 5 }
    ]);
    expect(device.known.map((r) => r.label)).toEqual(['电脑']);
    expect(device.unknown.map((r) => r.label)).toEqual(['未识别设备']);
    expect(device.unknown[0].label).not.toContain('未知');
    expect(device.unknown[0].label).not.toContain('(未知)');

    const browser = splitAnalyticsBreakdown('browser', [
      { label: '(未知)', events: 2604, uv: 5, visits: 185, share: 100 }
    ]);
    expect(browser.known).toHaveLength(0);
    expect(browser.unknown.map((r) => r.label)).toEqual(['未识别浏览器']);
  });
});

describe('Q4-1 终端/浏览器分类：未识别与无数据分开', () => {
  it('纯未识别：两卡各自按原行给出次数、人数与原因，且不提供下钻', () => {
    const device = summarizeAnalyticsBreakdown('device', [{ label: '(未知)', events: 2, uv: 1, visits: 1, pv: 1, share: 100 }]);
    expect(device.state).toBe('unknown-only');
    expect(device.known).toHaveLength(0);
    expect(device.unknown).toHaveLength(1);
    expect(device.unknown[0].events).toBe(2);
    expect(device.unknown[0].uv).toBe(1);
    expect(device.reason).toBe('未识别设备类型，暂时无法按设备类型分组。');
    expect(device.canDrill).toBe(false);

    const browser = summarizeAnalyticsBreakdown('browser', [{ label: '(未知)', events: 5, uv: 2, visits: 2, pv: 2, share: 100 }]);
    expect(browser.state).toBe('unknown-only');
    expect(browser.known).toHaveLength(0);
    expect(browser.unknown).toHaveLength(1);
    expect(browser.unknown[0].events).toBe(5);
    expect(browser.unknown[0].uv).toBe(2);
    expect(browser.reason).toBe('未识别浏览器，暂时无法按浏览器分组。');
    expect(browser.canDrill).toBe(false);
  });

  it('两种未知标签重叠：各原行保留自己的次数与人数，不把人数相加', () => {
    const overlap = summarizeAnalyticsBreakdown('device', [
      { label: '(未知)', events: 6, uv: 3, visits: 3, pv: 3, share: 60 },
      { label: 'unknown', events: 4, uv: 2, visits: 2, pv: 2, share: 40 }
    ]);
    expect(overlap.state).toBe('unknown-only');
    expect(overlap.known).toHaveLength(0);
    expect(overlap.unknown.map((r) => [r.rawLabel, r.events, r.uv])).toEqual([
      ['(未知)', 6, 3],
      ['unknown', 4, 2]
    ]);
    expect(overlap.unknown.every((r) => r.label === '未识别设备')).toBe(true);
    expect(overlap.reason).toBe('未识别设备类型，暂时无法按设备类型分组。');
    expect(overlap.canDrill).toBe(false);
    expect('unknownEvents' in overlap).toBe(false);
    expect('unknownUv' in overlap).toBe(false);
  });

  it('混合分类保留已识别行与未识别原行，仍可下钻', () => {
    const mixed = summarizeAnalyticsBreakdown('device', [
      { label: 'desktop', events: 6, uv: 2, visits: 2, pv: 5, share: 60 },
      { label: '(未知)', events: 2, uv: 1, visits: 1, pv: 1, share: 40 }
    ]);
    expect(mixed.state).toBe('mixed');
    expect(mixed.known.map((r) => r.label)).toEqual(['电脑']);
    expect(mixed.unknown).toHaveLength(1);
    expect(mixed.unknown[0].events).toBe(2);
    expect(mixed.unknown[0].uv).toBe(1);
    expect(mixed.reason).toBe('未识别设备类型，暂时无法按设备类型分组。');
    expect(mixed.canDrill).toBe(true);
    expect('unknownEvents' in mixed).toBe(false);
    expect('unknownUv' in mixed).toBe(false);
  });

  it('真正零条、读取中、读取失败互不混淆', () => {
    const empty = summarizeAnalyticsBreakdown('device', []);
    expect(empty.state).toBe('empty');
    expect(empty.canDrill).toBe(false);
    expect(empty.unknown).toHaveLength(0);

    const loading = summarizeAnalyticsBreakdown('device', [], { loading: true });
    expect(loading.state).toBe('loading');

    const failed = summarizeAnalyticsBreakdown('device', [], { failed: true });
    expect(failed.state).toBe('error');

    // 刷新时旧数据仍由 loading 蒙层盖住，不因加载态把已有行判成空表
    const refreshing = summarizeAnalyticsBreakdown('device', [{ label: 'desktop', events: 6, uv: 2, visits: 2 }], { loading: true });
    expect(refreshing.state).toBe('known');
    expect(refreshing.canDrill).toBe(true);
  });
});

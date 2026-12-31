import { describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 定价优化（2026-12-31 WS2）纯函数与接线守卫：
 * D01 保存反馈 / D02 批量成本解析 / D03 离开确认 / D04 折扣文案 / D05 倍率原始串 /
 * D12 403 说明页 / D18 体检条 / Q3 发布阻断缺失清单。
 */
vi.mock('@/api/pricing/center', () => ({
  getPricingOverview: vi.fn(),
  previewPricingChange: vi.fn(),
  savePricingChange: vi.fn(),
  publishCurrentTenant: vi.fn(),
  getPricingChangeLogs: vi.fn(),
  cancelPendingChange: vi.fn(),
  savePricingPlan: vi.fn(),
  changePricingPlanStatus: vi.fn()
}));
vi.mock('@/utils/permission', () => ({ checkPermi: () => true }));
vi.mock('@/components/OperationsPageHeader/index.vue', () => ({ default: { template: '<div />' } }));

import {
  buildHealthIssues,
  buildPrecheckBlockedView,
  buildPublishBlockedView,
  buildSaveFeedback,
  collectMissingCosts,
  draftChanged,
  formatDiscount,
  formatDiscountRatio,
  hasNonCostChange,
  isForbiddenError,
  mergeRecomputeResults,
  parseBatchCostText,
  publishPreBlockedMessage,
  rawMultiplierText,
  resolvePricingErrorCode
} from '@/views/pricing/center.vue';
import type { PricingCenterOverviewVo, PricingProviderVo } from '@/api/pricing/center';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.resolve(HERE, rel), 'utf8').replace(/\r\n/g, '\n');

const providerWith = (models: PricingProviderVo['models']): PricingProviderVo => ({
  provider: 'MAGPIE',
  providerMultiplier: null,
  effectiveProviderMultiplier: 1.666667,
  models
});

const modelOf = (modelName: string, configured: boolean, cost: { input: number; cachedInput: number; output: number } | null) => ({
  provider: 'MAGPIE',
  modelName,
  displayName: modelName,
  configured,
  costSource: (cost ? 'CUSTOM' : 'MISSING') as 'CUSTOM' | 'MISSING',
  referenceCost: null,
  cost,
  modelMultiplier: null,
  effectiveMultiplier: 1.666667,
  effectiveFrom: 'DEFAULT' as const,
  creditPrice: cost ? { input: 0, cachedInput: 0, output: 0, roundCredits: 0 } : null
});

const baseOverview = (overrides: Partial<PricingCenterOverviewVo> = {}): PricingCenterOverviewVo => ({
  snapshotDate: '2026-12-31',
  referenceModelCount: 1,
  defaultMultiplier: 1.666667,
  grossMargin: 0.4,
  minEffectiveMultiplier: 1.3,
  minMultiplierFallback: false,
  currentTenantId: '000000',
  platformAdmin: true,
  providers: [providerWith([modelOf('auto/deepseek-v4.1-flash', true, null)])],
  plans: [
    {
      id: 1,
      planCode: 'LITE4',
      planName: '轻量版',
      kind: 'SUBSCRIBE',
      priceYuan: 40,
      durationWeeks: 4,
      totalCredits: 4000,
      weeklyCredits: 1000,
      windowCredits: 200,
      windowHours: 5,
      enabled: '1',
      activeSubscribers: 0,
      discount: 1,
      kpStd: 1.666667,
      referenceProfit: 0.4,
      kpMin: 1.3,
      floorProfit: 0.23,
      profitLevel: 'GREEN',
      blocking: false
    }
  ],
  pendingChanges: [],
  ...overrides
});

describe('D04 折扣文案：9.1 折（91%）', () => {
  it('0.91 → 9.1 折（91%）；0.75 → 7.5 折（75%）；整数折去掉 .0', () => {
    expect(formatDiscountRatio(0.91)).toBe('9.1 折（91%）');
    expect(formatDiscountRatio(0.75)).toBe('7.5 折（75%）');
    expect(formatDiscountRatio(0.9)).toBe('9 折（90%）');
    expect(formatDiscountRatio('0.9100')).toBe('9.1 折（91%）');
    expect(formatDiscount(200, 22000)).toBe('9.1 折（91%）');
    expect(formatDiscount(200, 26667)).toBe('7.5 折（75%）');
  });

  it('按量原价 / 加价倍率 / 无效值文案保持不变', () => {
    expect(formatDiscount(200, 20000)).toBe('按量原价');
    expect(formatDiscountRatio(1.25)).toBe('按量 1.25 倍');
    expect(formatDiscountRatio(null)).toBe('—');
    expect(formatDiscountRatio('')).toBe('—');
  });
});

describe('D02 批量粘贴成本解析（provider/model=输入,缓存读,输出 或 =free）', () => {
  it('合法多行：三项值 + free + 全角逗号 + 注释/空行跳过，行号按原始文本定位', () => {
    const rows = parseBatchCostText(
      [
        '',
        'MAGPIE/auto/deepseek-v4.1-flash=3,0.3,12',
        '# 注释行',
        'OPENROUTER/openrouter/free=free',
        'OPENCODE/deepseek-v4.1-flash=2.4，0.24，9.6',
        'MAGPIE/zero=0,0,0'
      ].join('\n')
    );
    expect(rows).toHaveLength(4);
    expect(rows[0]).toMatchObject({
      line: 2,
      provider: 'MAGPIE',
      modelName: 'auto/deepseek-v4.1-flash',
      input: 3,
      cachedInput: 0.3,
      output: 12,
      free: false,
      error: ''
    });
    expect(rows[1]).toMatchObject({
      line: 4,
      provider: 'OPENROUTER',
      modelName: 'openrouter/free',
      input: 0,
      cachedInput: 0,
      output: 0,
      free: true,
      error: ''
    });
    expect(rows[2]).toMatchObject({
      line: 5,
      provider: 'OPENCODE',
      modelName: 'deepseek-v4.1-flash',
      input: 2.4,
      cachedInput: 0.24,
      output: 9.6,
      free: false,
      error: ''
    });
    expect(rows[3]).toMatchObject({ line: 6, free: true, error: '' });
  });

  it('错行标红定位到行号：格式/厂商模型/数字个数/负数/非数字/重复', () => {
    const rows = parseBatchCostText(
      [
        'MAGPIE/m1=1,2',
        'MAGPIE/m2=1,2,3',
        'MAGPIE/m2=4,5,6',
        'BADLINE',
        'NOPROVIDER=1,2,3',
        'NEGATIVE/m=1,-2,3',
        'TEXT/m=1,x,3',
        ' /m=1,2,3',
        'P/m=1,2,'
      ].join('\n')
    );
    expect(rows.map((r) => r.line)).toEqual([1, 2, 3, 4, 5, 6, 7, 8, 9]);
    expect(rows[0].error).toContain('3 个非负数字');
    expect(rows[1].error).toBe('');
    expect(rows[2].error).toContain('第 2 行');
    expect(rows[3].error).toContain('provider/model');
    expect(rows[4].error).toContain('厂商或模型');
    expect(rows[5].error).toContain('非负数字');
    expect(rows[6].error).toContain('非负数字');
    expect(rows[7].error).toContain('厂商或模型');
    expect(rows[8].error).toContain('3 个非负数字');
  });

  it('空文本返回空数组', () => {
    expect(parseBatchCostText('')).toEqual([]);
    expect(parseBatchCostText('\n\n# 只有注释\n')).toEqual([]);
    expect(parseBatchCostText(null)).toEqual([]);
  });
});

describe('D18 体检条：可售订阅=0 / 在用模型缺成本>0 / 待处理预约', () => {
  it('三项都命中时各出一行说明与跳转按钮', () => {
    const ov = baseOverview({
      plans: [{ ...baseOverview().plans[0], enabled: '0' }],
      pendingChanges: [
        { scope: 'DEFAULT', newValue: '1.5', effectiveAt: '2027-01-01T00:00:00+08:00', reason: '预约' }
      ]
    });
    const issues = buildHealthIssues(ov);
    expect(issues.map((i) => i.key)).toEqual(['sellable-plans', 'missing-costs', 'pending-changes']);
    expect(issues[0].text).toContain('可售订阅数为 0');
    expect(issues[0].actionLabel).toBe('去套餐区');
    expect(issues[1].text).toContain('在用模型缺成本 1 个');
    expect(issues[1].actionLabel).toBe('去补成本');
    expect(issues[2].text).toContain('存在待处理预约 1 条');
    expect(issues[2].actionLabel).toBe('查看预约');
  });

  it('无问题返回空数组（页面不渲染体检条）', () => {
    const ov = baseOverview({
      providers: [providerWith([modelOf('auto/deepseek-v4.1-flash', true, { input: 2, cachedInput: 0.04, output: 8 })])]
    });
    expect(buildHealthIssues(ov)).toEqual([]);
    expect(buildHealthIssues(null)).toEqual([]);
  });

  it('缺成本只算「在用（已配置）」且成本为空；显式免费(0) 不算缺；停售/非订阅套餐不算可售', () => {
    const ov = baseOverview({
      providers: [
        providerWith([
          modelOf('free-model', true, { input: 0, cachedInput: 0, output: 0 }),
          modelOf('not-configured', false, null),
          modelOf('missing-in-use', true, null)
        ])
      ],
      plans: [
        { ...baseOverview().plans[0], planCode: 'OLD', kind: 'SUBSCRIBE', enabled: '0' },
        { ...baseOverview().plans[0], planCode: 'BOOST', kind: 'BOOST', enabled: '1' }
      ]
    });
    expect(collectMissingCosts(ov)).toEqual([{ provider: 'MAGPIE', modelName: 'missing-in-use' }]);
    const issues = buildHealthIssues(ov);
    expect(issues.map((i) => i.key)).toEqual(['sellable-plans', 'missing-costs']);
  });
});

describe('Q3 发布阻断与缺失清单展示逻辑', () => {
  it('publish 返回 blocked=true 时优先用响应里的 missingCosts 与 blockedReasons', () => {
    const view = buildPublishBlockedView(
      {
        blocked: true,
        blockedReasons: ['在用模型缺成本价，不能发布'],
        missingCosts: [
          { provider: 'MAGPIE', modelName: 'auto/deepseek-v4.1-flash' },
          { provider: 'OPENCODE', modelName: 'deepseek-v4.1-flash' }
        ]
      },
      [{ provider: 'Fallback', modelName: 'x' }]
    );
    expect(view.blocked).toBe(true);
    expect(view.reasons).toEqual(['在用模型缺成本价，不能发布']);
    expect(view.missingCosts).toEqual([
      { provider: 'MAGPIE', modelName: 'auto/deepseek-v4.1-flash' },
      { provider: 'OPENCODE', modelName: 'deepseek-v4.1-flash' }
    ]);
  });

  it('响应缺 missingCosts 时按 overview 已知缺成本清单回退；未阻断 / 旧后端无字段不阻断', () => {
    const fallback = [{ provider: 'MAGPIE', modelName: 'm' }];
    const view = buildPublishBlockedView({ blocked: true, missingCosts: [] }, fallback);
    expect(view.blocked).toBe(true);
    expect(view.missingCosts).toEqual(fallback);
    expect(buildPublishBlockedView({ blocked: false }, fallback)).toEqual({ blocked: false, reasons: [], missingCosts: [] });
    expect(buildPublishBlockedView({}, fallback).blocked).toBe(false);
    expect(buildPublishBlockedView(null, fallback).blocked).toBe(false);
  });

  it('保存前预检失败（请求异常 result=null）按 overview 缺成本清单回退阻断，预检成功未阻断不误拦', () => {
    const fallback = [{ provider: 'MAGPIE', modelName: 'm' }];
    expect(buildPrecheckBlockedView(null, fallback)).toEqual({ blocked: true, reasons: [], missingCosts: fallback });
    expect(buildPrecheckBlockedView(null, []).blocked).toBe(false);
    expect(buildPrecheckBlockedView({ blocked: false }, fallback).blocked).toBe(false);
    expect(buildPrecheckBlockedView({}, fallback).blocked).toBe(false);
    expect(buildPrecheckBlockedView({ blocked: true, blockedReasons: ['缺成本'] }, fallback).blocked).toBe(true);
  });
});

describe('D01 保存结果反馈：只有 updated>0 且 failed=0 才绿色成功', () => {
  it('updated=0（缺成本跳过）不弹绿色成功，给常驻可关警告条并列出跳过/缺成本模型', () => {
    const fb = buildSaveFeedback({
      tenants: 1,
      updated: 0,
      skipped: 5,
      failed: 0,
      warnings: ['租户 000000 模型 MAGPIE/x 缺少成本价，已跳过（保留原积分价）'],
      missingCosts: [{ provider: 'MAGPIE', modelName: 'auto/deepseek-v4.1-flash' }]
    });
    expect(fb.successMessage).toBeNull();
    expect(fb.banner).not.toBeNull();
    expect(fb.banner!.tone).toBe('warn');
    expect(fb.banner!.title).toContain('没有模型改价生效');
    expect(fb.banner!.title).toContain('更新 0 项');
    expect(fb.banner!.title).toContain('跳过 5 项');
    expect(fb.banner!.items).toContain('MAGPIE / auto/deepseek-v4.1-flash 缺少成本价');
    expect(fb.banner!.items[0]).toContain('缺少成本价，已跳过');
  });

  it('failed>0 不弹绿色成功，给危险条列出失败原因', () => {
    const fb = buildSaveFeedback({
      tenants: 2,
      updated: 1,
      skipped: 0,
      failed: 1,
      warnings: ['租户 t2 重算失败：boom']
    });
    expect(fb.successMessage).toBeNull();
    expect(fb.banner!.tone).toBe('danger');
    expect(fb.banner!.title).toContain('1 个租户重算失败');
    expect(fb.banner!.items).toContain('租户 t2 重算失败：boom');
  });

  it('updated>0 且 failed=0 才给绿色成功；有跳过时附警告条', () => {
    const full = buildSaveFeedback({ tenants: 1, updated: 5, skipped: 0, failed: 0, warnings: [] });
    expect(full.successMessage).toBe('已保存并发布：重算 1 个租户，更新 5 项');
    expect(full.banner).toBeNull();

    const partial = buildSaveFeedback({
      tenants: 1,
      updated: 2,
      skipped: 1,
      failed: 0,
      warnings: ['租户 000000 模型 X/y 缺少成本价，已跳过（保留原积分价）']
    });
    expect(partial.successMessage).toBe('已保存并发布：重算 1 个租户，更新 2 项，跳过 1 项');
    expect(partial.banner!.tone).toBe('warn');
    expect(partial.banner!.items).toContain('租户 000000 模型 X/y 缺少成本价，已跳过（保留原积分价）');
  });

  it('预约生效仍提示已预约，不进入重算成功/警告判定', () => {
    const fb = buildSaveFeedback({ scheduled: true, effectiveAt: '2027-01-01T10:00:00+08:00', updated: 0, skipped: 0, failed: 0 });
    expect(fb.successMessage).toBe('已预约生效（2027-01-01 10:00）');
    expect(fb.banner).toBeNull();
  });
});

describe('D05 倍率原始串与 D12 错误码识别', () => {
  it('原始串保留完整精度；照两位显示输入 1.67 与原始 1.666667 相比算改动', () => {
    expect(rawMultiplierText(1.666667)).toBe('1.666667');
    expect(rawMultiplierText('1.666667')).toBe('1.666667');
    expect(rawMultiplierText(null)).toBe('');
    expect(draftChanged('1.67', rawMultiplierText(1.666667))).toBe(true);
    expect(draftChanged('1.666667', rawMultiplierText('1.666667'))).toBe(false);
  });

  it('403 来源：业务码 / HTTP 状态 / 响应体 code 都能识别，其他错误不误判', () => {
    expect(resolvePricingErrorCode({ code: 403 })).toBe(403);
    expect(resolvePricingErrorCode({ code: 'ERR_BAD_REQUEST', response: { status: 403 } })).toBe(403);
    expect(resolvePricingErrorCode({ response: { data: { code: 403 } } })).toBe(403);
    expect(resolvePricingErrorCode({ code: 500 })).toBe(500);
    expect(resolvePricingErrorCode(null)).toBe(0);
    expect(isForbiddenError({ code: 403 })).toBe(true);
    expect(isForbiddenError({ response: { status: 403 } })).toBe(true);
    expect(isForbiddenError({ code: 500 })).toBe(false);
    expect(isForbiddenError(null)).toBe(false);
  });
});

describe('定价优化接线守卫（D01/D02/D03/D04/D05/D12/D18/Q3）', () => {
  const vue = read('../../views/pricing/center.vue');
  const api = read('./center.ts');

  it('D01：保存结果走 buildSaveFeedback，0 生效不再直接弹绿色成功', () => {
    expect(vue).toContain('buildSaveFeedback');
    expect(vue).toContain('saveBanner');
    expect(vue).not.toContain('已保存并发布：重算 ${summary.tenants}');
  });

  it('D02：成本弹窗含批量粘贴入口、解析纯函数与逐行标记免费按钮', () => {
    for (const text of ['批量粘贴', 'parseBatchCostText', '标记免费（成本 0）', '确认导入']) {
      expect(vue, `缺少「${text}」`).toContain(text);
    }
  });

  it('D03：路由离开 + beforeunload 双拦截，复用 hasDirtyEdits', () => {
    expect(vue).toContain('onBeforeRouteLeave');
    expect(vue).toContain('beforeunload');
    expect(vue).toMatch(/onBeforeRouteLeave\(async \(\) => \(hasDirtyEdits\.value/);
    expect(vue).toMatch(/if \(!hasDirtyEdits\.value\) return;/);
  });

  it('D04：全文件不再出现「91 折」', () => {
    expect(vue).not.toContain('91 折');
  });

  it('D05：默认倍率初始值取原始串（显示层才用 formatMultiplier）', () => {
    expect(vue).toContain('rawMultiplierText(data.defaultMultiplier)');
    expect(vue).toContain('defaultInitial.value = rawMultiplierText(data.defaultMultiplier)');
  });

  it('D12：403 走说明页，读接口静默 403 toast', () => {
    expect(api).toContain('silentCodes: [403]');
    expect(vue).toContain('仅平台管理员可使用定价中心');
    expect(vue).toContain('isForbiddenError');
    expect(vue).toContain('resolvePricingErrorCode');
  });

  it('D18：体检条由 buildHealthIssues 驱动，无问题不渲染', () => {
    expect(vue).toContain('buildHealthIssues');
    expect(vue).toContain('v-if="healthIssues.length"');
    for (const text of ['可售订阅数', '待补成本', '预约中']) {
      expect(vue, `缺少「${text}」`).toContain(text);
    }
  });

  it('Q3：publish 阻断展示缺失清单 + 去补成本按钮', () => {
    expect(vue).toContain('publishCurrentTenant');
    expect(vue).toContain('buildPublishBlockedView');
    expect(vue).toContain('去补成本');
    expect(vue).toContain('暂不能发布');
  });

  it('Q3 补强：倍率保存前先预检阻断，纯补成本可保存；多改合并取最后一次计数不虚增', () => {
    // 保存前预检：非成本改动 + 阻断 → 设置错误提示并 return（不落库）
    expect(vue).toContain('hasNonCostChange(previewDialog.items)');
    expect(vue).toContain('publishPreBlockedMessage');
    expect(vue).toContain('mergeRecomputeResults');
    expect(vue).not.toContain('acc.tenants += Number');
    // 纯函数：多改合并只取最后一次计数，失败租户/警告并集去重
    const merged = mergeRecomputeResults([
      { tenants: 3, updated: 2, skipped: 0, failed: 0, warnings: ['w1'] },
      { tenants: 3, updated: 4, skipped: 1, failed: 1, failedTenants: ['t-x'], warnings: ['w1', '租户 t-x 重算失败'] },
      null
    ]);
    expect(merged.tenants).toBe(3);
    expect(merged.updated).toBe(4);
    expect(merged.skipped).toBe(1);
    expect(merged.failed).toBe(1);
    expect(merged.failedTenants).toEqual(['t-x']);
    expect(merged.warnings).toEqual(['w1', '租户 t-x 重算失败']);
    expect(mergeRecomputeResults([])).toEqual({
      tenants: 0, updated: 0, skipped: 0, failed: 0, failedTenants: [], warnings: []
    });
    // 纯函数：非成本项识别（只有 COST 项才允许在阻断状态下保存）
    expect(hasNonCostChange([{ change: { scope: 'COST' } }])).toBe(false);
    expect(hasNonCostChange([{ change: { scope: 'COST' } }, { change: { scope: 'MODEL' } }])).toBe(true);
    expect(hasNonCostChange([{ change: { scope: 'DEFAULT' } }])).toBe(true);
    expect(hasNonCostChange([])).toBe(false);
    // 纯函数：前置阻断提示含缺失清单摘要
    const msg = publishPreBlockedMessage({
      blocked: true,
      reasons: [],
      missingCosts: [
        { provider: 'MAGPIE', modelName: 'm1' },
        { provider: 'OPENCODE', modelName: 'm2' }
      ]
    });
    expect(msg).toContain('暂不能保存');
    expect(msg).toContain('还有 2 个在用模型缺成本价');
    expect(msg).toContain('MAGPIE / m1');
    expect(msg).toContain('OPENCODE / m2');
    expect(publishPreBlockedMessage({ blocked: false, reasons: [], missingCosts: [] })).toBe('');
  });
});

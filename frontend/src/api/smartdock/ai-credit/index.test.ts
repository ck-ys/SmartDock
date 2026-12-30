import { beforeEach, describe, expect, it, vi } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

/** 定价中心批：客户页 API 契约（请求路径 + 兼容导出 + 新类型字段） */
const { request } = vi.hoisted(() => ({ request: vi.fn() }));

vi.mock('@/utils/request', () => ({
  default: (config: unknown) => request(config)
}));

import {
  boostCreditPlan,
  changeCreditPlan,
  changeCreditPlanStatus,
  getCreditPlans,
  getModelRates,
  getMyCreditSummary,
  getOverviewMetrics,
  getPriceNote,
  getWalletFallback,
  listCreditLedger,
  listLedgerUsers,
  saveCreditPlan,
  setWalletFallback,
  subscribeCreditPlan,
  updateModelMultiplier,
  updateStandardRoundCost,
  type CreditPlanSaveBO,
  type CreditPlansData,
  type PriceNoteVO
} from './index';

const apiSource = readFileSync(resolve(__dirname, 'index.ts'), 'utf8');

describe('客户页 API 契约（定价中心批）', () => {
  beforeEach(() => {
    request.mockReset();
    request.mockResolvedValue({ code: 200, data: {} });
  });

  it('getPriceNote 走 GET /ai-credit/price-note', async () => {
    await getPriceNote();
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/ai-credit/price-note',
      method: 'get'
    });
  });

  it('getCreditPlans 仍走 GET /ai-credit/plans', async () => {
    await getCreditPlans();
    expect(request.mock.calls[0][0]).toEqual({
      url: '/ai-credit/plans',
      method: 'get'
    });
  });

  it('余额购买 / 续费 / 升档 / 加油包仍走现有 POST 路径与参数', async () => {
    await subscribeCreditPlan('PRO4', false);
    await subscribeCreditPlan('PRO4', true);
    await changeCreditPlan('MAX4', false);
    await boostCreditPlan('BOOST60', false);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/ai-credit/subscribe',
      method: 'post',
      params: { planCode: 'PRO4', grant: false }
    });
    expect(request.mock.calls[1][0]).toEqual({
      url: '/ai-credit/subscribe',
      method: 'post',
      params: { planCode: 'PRO4', grant: true }
    });
    expect(request.mock.calls[2][0]).toEqual({
      url: '/ai-credit/change-plan',
      method: 'post',
      params: { planCode: 'MAX4', grant: false }
    });
    expect(request.mock.calls[3][0]).toEqual({
      url: '/ai-credit/boost',
      method: 'post',
      params: { planCode: 'BOOST60', grant: false }
    });
  });

  it('CreditPlansData 新增 walletBalance 可选字段', () => {
    expect(apiSource).toContain('walletBalance?: number;');
    const data: CreditPlansData = {
      plans: [],
      summary: {
        subscribed: false,
        planCode: null,
        planName: null,
        endTime: null,
        weeklyUsed: 0,
        weeklyCap: 0,
        windowUsed: 0,
        windowCap: 0,
        windowHours: 5,
        tankBalance: 0,
        weekStart: '',
        weekSpent: 0,
        monthSpent: 0,
        totalQuota: 0,
        termUsed: 0
      },
      activeSubscription: null,
      walletBalance: 500
    };
    expect(data.walletBalance).toBe(500);
  });

  it('PriceNoteVO 含价格说明全部字段，且不含成本 / 利润字段', () => {
    const note: PriceNoteVO = {
      defaultMultiplier: 1.666667,
      minEffectiveMultiplier: 1.3,
      maxEffectiveMultiplier: 1.666667,
      lastAdjustedAt: '2026-12-30 10:00:00',
      lastReason: '厂商降价',
      recentChanges: [{ time: '2026-12-30 10:00:00', summary: 'ZHIPU 厂商倍率 1.67 → 1.30' }],
      providerMultipliers: [{ provider: 'ZHIPU', label: '智谱', multiplier: 1.3 }],
      modelOverrides: [{ provider: 'DEEPSEEK', modelName: 'deepseek-v4-flash', multiplier: 1.5 }],
      rules: ['1 积分 = 1 分钱']
    };
    expect(note.minEffectiveMultiplier).toBe(1.3);
    for (const key of [
      'defaultMultiplier',
      'minEffectiveMultiplier',
      'maxEffectiveMultiplier',
      'lastAdjustedAt',
      'lastReason',
      'recentChanges',
      'providerMultipliers',
      'modelOverrides',
      'rules'
    ]) {
      expect(apiSource).toContain(key);
    }
    const priceNoteBlock = apiSource.match(/export interface PriceNoteVO \{[\s\S]*?\n\}/)?.[0] ?? '';
    expect(priceNoteBlock.length).toBeGreaterThan(0);
    expect(priceNoteBlock).not.toMatch(/(cost|profit|margin)/i);
  });

  it('CreditPlanSaveBO 增加 confirmLowMargin / confirmExistingSubscribers 且保留旧字段兼容', async () => {
    expect(apiSource).toContain('confirmLowMargin?: boolean;');
    expect(apiSource).toContain('confirmExistingSubscribers?: boolean;');
    const legacyBo: CreditPlanSaveBO = {
      id: 1,
      planCode: 'PRO4',
      kind: 'SUBSCRIBE',
      planName: '标准版',
      priceYuan: 200,
      weeklyCredits: 5000,
      windowCredits: 1000,
      windowHours: 5,
      durationWeeks: 4,
      description: '适合小团队',
      totalCredits: 20000
    };
    await saveCreditPlan(legacyBo);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/ai-credit/plan/save',
      method: 'post',
      data: legacyBo
    });

    const confirmBo: CreditPlanSaveBO = {
      ...legacyBo,
      confirmLowMargin: true,
      confirmExistingSubscribers: true
    };
    await saveCreditPlan(confirmBo);
    expect(request.mock.calls[1][0].data).toMatchObject({
      confirmLowMargin: true,
      confirmExistingSubscribers: true
    });
  });

  it('保留原有全部导出（旧页面 / 其他调用兼容）', async () => {
    await changeCreditPlanStatus(2, '0');
    await getModelRates();
    await updateModelMultiplier(9, 1.2);
    await updateModelMultiplier(9, null);
    await updateStandardRoundCost(0.05);
    await getWalletFallback();
    await setWalletFallback(true);
    await listCreditLedger({ pageNum: 1, pageSize: 20 });
    await listLedgerUsers();
    await getMyCreditSummary();
    await getOverviewMetrics();

    const urls = request.mock.calls.map((c) => (c[0] as { url: string }).url);
    expect(urls).toEqual(
      expect.arrayContaining([
        '/ai-credit/plan/change-status',
        '/ai-credit/model-rates',
        '/ai-credit/model-rates/multiplier',
        '/ai-credit/standard-round-cost',
        '/ai-credit/wallet-fallback',
        '/ai-credit/ledger',
        '/ai-credit/ledger/users',
        '/ai-credit/my-summary',
        '/ai-credit/overview-metrics'
      ])
    );
  });
});

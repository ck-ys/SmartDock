import { beforeEach, describe, expect, it, vi } from 'vitest';

/**
 * 定价中心 API 契约（计划 §3.2）：
 * node 环境，把 @/utils/request 换成记录参数的假函数，不发真请求。
 * 钉死 8 个接口的路径 / 方法 / 参数形状，前后端按同一份契约并行。
 */
const { request } = vi.hoisted(() => ({ request: vi.fn() }));

vi.mock('@/utils/request', () => ({
  default: (config: unknown) => request(config)
}));

import {
  cancelPendingChange,
  changePricingPlanStatus,
  getPricingChangeLogs,
  getPricingOverview,
  previewPricingChange,
  publishCurrentTenant,
  savePricingChange,
  savePricingPlan
} from './center';
import type { PricingChangeBo, PricingPendingCancelBo, PricingPlanSaveBo } from './center';

describe('定价中心 API 契约', () => {
  beforeEach(() => {
    request.mockReset();
    request.mockResolvedValue({ code: 200, data: {} });
  });

  it('getPricingOverview 走 GET /pricing-center/overview，403 静默交给说明页', async () => {
    await getPricingOverview();
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/pricing-center/overview',
      method: 'get',
      custom: { silentCodes: [403] }
    });
  });

  it('previewPricingChange 走 POST /pricing-center/preview，Body 原样带上', async () => {
    const payload: PricingChangeBo = {
      scope: 'MODEL',
      provider: 'ZHIPU',
      modelName: 'glm-5.3-flash',
      newMultiplier: 1.3,
      effectiveAt: null,
      reason: '开源版限时促销'
    };
    await previewPricingChange(payload);
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/pricing-center/preview',
      method: 'post',
      data: payload
    });
  });

  it('savePricingChange 走 POST /pricing-center/save，带 confirmLowMargin', async () => {
    const payload: PricingChangeBo = {
      scope: 'DEFAULT',
      newMultiplier: 1.666667,
      reason: '恢复默认'
    };
    await savePricingChange({ ...payload, confirmLowMargin: true });
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/pricing-center/save',
      method: 'post',
      data: { ...payload, confirmLowMargin: true }
    });
  });

  it('publishCurrentTenant 走 POST /pricing-center/publish，默认 confirm=false', async () => {
    await publishCurrentTenant();
    expect(request.mock.calls[0][0]).toEqual({
      url: '/pricing-center/publish',
      method: 'post',
      data: { confirm: false }
    });
    await publishCurrentTenant(true);
    expect(request.mock.calls[1][0]).toEqual({
      url: '/pricing-center/publish',
      method: 'post',
      data: { confirm: true }
    });
  });

  it('getPricingChangeLogs 走 GET /pricing-center/change-logs?limit=20，403 静默交给说明页', async () => {
    await getPricingChangeLogs();
    expect(request.mock.calls[0][0]).toEqual({
      url: '/pricing-center/change-logs',
      method: 'get',
      params: { limit: 20 },
      custom: { silentCodes: [403] }
    });
    await getPricingChangeLogs(5);
    expect(request.mock.calls[1][0]).toEqual({
      url: '/pricing-center/change-logs',
      method: 'get',
      params: { limit: 5 },
      custom: { silentCodes: [403] }
    });
  });

  it('cancelPendingChange 走 POST /pricing-center/pending/cancel，Body 带范围', async () => {
    const payload: PricingPendingCancelBo = { scope: 'PROVIDER', provider: 'ZHIPU' };
    await cancelPendingChange(payload);
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/pricing-center/pending/cancel',
      method: 'post',
      data: payload
    });
  });

  it('savePricingPlan 走 POST /pricing-center/plan/save，Body 原样带上', async () => {
    const payload: PricingPlanSaveBo = {
      id: 1,
      planCode: 'PRO4',
      kind: 'SUBSCRIBE',
      planName: '标准版',
      priceYuan: 200,
      durationWeeks: 4,
      totalCredits: 20000,
      confirmLowMargin: false,
      confirmExistingSubscribers: true
    };
    await savePricingPlan(payload);
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/pricing-center/plan/save',
      method: 'post',
      data: payload
    });
  });

  it('changePricingPlanStatus 走 POST /pricing-center/plan/change-status，Body 带 id/enabled(boolean)/confirmLowMargin', async () => {
    await changePricingPlanStatus({ id: 42, enabled: true, confirmLowMargin: true });
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/pricing-center/plan/change-status',
      method: 'post',
      data: { id: 42, enabled: true, confirmLowMargin: true }
    });
  });
});

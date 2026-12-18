import { beforeEach, describe, expect, it, vi } from 'vitest';

const { requestMock } = vi.hoisted(() => ({ requestMock: vi.fn() }));
vi.mock('@/utils/request', () => ({ default: requestMock }));

import { getBlockedCapabilityStats, reportBlockedCapabilityNeed } from './blockedCapability';

/**
 * 被挡说明卡「我需要这个能力」登记接口（契约 §1-C）：
 * POST /assistant/blocked-capability/need，请求体 {threadId, need}，走统一 request 封装。
 */
describe('reportBlockedCapabilityNeed', () => {
  beforeEach(() => {
    requestMock.mockReset();
  });

  it('POST /assistant/blocked-capability/need，请求体 {threadId, need}，带会话粘性头 / 静默 / 关同载荷拦截', async () => {
    requestMock.mockResolvedValue({ code: 200, msg: 'ok', data: { ok: true, recorded: true } });
    const res = await reportBlockedCapabilityNeed('t-1', '按公式重算销售表');
    expect(res).toEqual({ ok: true, recorded: true });
    expect(requestMock).toHaveBeenCalledTimes(1);
    const cfg = requestMock.mock.calls[0][0];
    expect(cfg.url).toBe('/assistant/blocked-capability/need');
    expect(cfg.method).toBe('post');
    expect(cfg.data).toEqual({ threadId: 't-1', need: '按公式重算销售表' });
    expect(cfg.headers).toMatchObject({ 'X-Thread-Id': 't-1', repeatSubmit: false });
    expect(cfg.custom).toEqual({ silent: true });
  });

  it('need 为空串照常发送；响应缺 data 时按失败返回，不冒充已登记', async () => {
    requestMock.mockResolvedValue({ code: 200, msg: 'ok' });
    expect(await reportBlockedCapabilityNeed('t-2', '')).toEqual({ ok: false, recorded: false });
    expect(requestMock.mock.calls[0][0].data).toEqual({ threadId: 't-2', need: '' });
  });
});

describe('getBlockedCapabilityStats', () => {
  beforeEach(() => {
    requestMock.mockReset();
  });

  it('GET /assistant/admin/blocked-capability/stats，默认 days=7，静默并返回 data', async () => {
    const payload = {
      todayCount: 2,
      tenantTodayCount: 1,
      total: 6,
      byDay: [{ day: '2026-12-18', count: 2 }],
      byTenant: [{ tenantId: '000000', tenantName: '默认企业', count: 6 }]
    };
    requestMock.mockResolvedValue({ code: 200, msg: 'ok', data: payload });
    await expect(getBlockedCapabilityStats()).resolves.toEqual(payload);
    const cfg = requestMock.mock.calls[0][0];
    expect(cfg.url).toBe('/assistant/admin/blocked-capability/stats');
    expect(cfg.method).toBe('get');
    expect(cfg.params).toEqual({ days: 7 });
    expect(cfg.custom).toEqual({ silent: true });
  });

  it('可传自定义天数；响应缺 data 时返回 null，不造零值冒充统计', async () => {
    requestMock.mockResolvedValue({ code: 200, msg: 'ok' });
    await expect(getBlockedCapabilityStats(14)).resolves.toBeNull();
    expect(requestMock.mock.calls[0][0].params).toEqual({ days: 14 });
  });
});

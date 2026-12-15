import { beforeEach, describe, expect, it, vi } from 'vitest';

/** 工单 F2 §7：首启建 owner 两个接口的 url / method / 参数形状与静默开关 */
const { request } = vi.hoisted(() => ({ request: vi.fn() }));

vi.mock('@/utils/request', () => ({
  default: (config: unknown) => request(config)
}));

import { createOwner, getBootstrapStatus } from './bootstrap';

describe('首启建 owner API', () => {
  beforeEach(() => {
    request.mockReset();
    request.mockResolvedValue({ code: 200, data: {} });
  });

  it('getBootstrapStatus 走 GET /auth/bootstrap/status，且是静默请求', async () => {
    await getBootstrapStatus();
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/auth/bootstrap/status',
      method: 'get',
      custom: { silent: true }
    });
  });

  it('createOwner 走 POST /auth/bootstrap，token / 账号 / 密码原样提交', async () => {
    await createOwner({ token: 'once-token', username: 'owner', password: 'pass-1234' });
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/auth/bootstrap',
      method: 'post',
      data: { token: 'once-token', username: 'owner', password: 'pass-1234' }
    });
  });
});

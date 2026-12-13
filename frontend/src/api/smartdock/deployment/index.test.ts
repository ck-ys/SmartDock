import { beforeEach, describe, expect, it, vi } from 'vitest';

/**
 * 工单 F2 §7：API 两个文件的 url / method / 参数形状。
 * node 环境，把 @/utils/request 换成记录参数的假函数，不发真请求。
 */
const { request } = vi.hoisted(() => ({ request: vi.fn() }));

vi.mock('@/utils/request', () => ({
  default: (config: unknown) => request(config)
}));

import { changeDeploymentMode, getDeployment } from './index';

describe('部署形态 API', () => {
  beforeEach(() => {
    request.mockReset();
    request.mockResolvedValue({ code: 200, data: {} });
  });

  it('getDeployment 走 GET /smartdock/deployment', async () => {
    await getDeployment();
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({ url: '/smartdock/deployment', method: 'get' });
  });

  it('changeDeploymentMode 走 PUT /smartdock/deployment/mode，body 原样带上', async () => {
    await changeDeploymentMode({ mode: 'shared', expectedVersion: 3 });
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/smartdock/deployment/mode',
      method: 'put',
      data: { mode: 'shared', expectedVersion: 3 }
    });
  });

  it('changeDeploymentMode 不传 expectedVersion 时不凭空补字段', async () => {
    await changeDeploymentMode({ mode: 'org' });
    expect(request.mock.calls[0][0].data).toEqual({ mode: 'org' });
  });
});

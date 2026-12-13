import { beforeEach, describe, expect, it, vi } from 'vitest';

/**
 * 工单 F1 §6：API 五个函数的 url / method / 参数形状。
 * node 环境，把 @/utils/request 换成记录参数的假函数，不发真请求。
 */
const { request } = vi.hoisted(() => ({ request: vi.fn() }));

vi.mock('@/utils/request', () => ({
  default: (config: unknown) => request(config)
}));

import { applyModulePreset, getModuleCatalog, listModuleAudit, restoreLastModules, switchModule } from './index';

describe('业务模块 API', () => {
  beforeEach(() => {
    request.mockReset();
    request.mockResolvedValue({ code: 200, data: {} });
  });

  it('getModuleCatalog 走 GET /smartdock/module/list', async () => {
    await getModuleCatalog();
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({ url: '/smartdock/module/list', method: 'get' });
  });

  it('switchModule 走 PUT /smartdock/module/switch，body 原样带上', async () => {
    await switchModule({ moduleKey: 'mission', status: '0', reason: '需要使用这个模块', cascade: true });
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/smartdock/module/switch',
      method: 'put',
      data: { moduleKey: 'mission', status: '0', reason: '需要使用这个模块', cascade: true }
    });
  });

  it('switchModule 不传 cascade 时不凭空补字段', async () => {
    await switchModule({ moduleKey: 'billing', status: '1', reason: '暂时不用这个模块' });
    expect(request.mock.calls[0][0].data).toEqual({ moduleKey: 'billing', status: '1', reason: '暂时不用这个模块' });
  });

  it('applyModulePreset 走 POST /smartdock/module/preset', async () => {
    await applyModulePreset({ preset: 'MINIMAL' });
    expect(request.mock.calls[0][0]).toEqual({
      url: '/smartdock/module/preset',
      method: 'post',
      data: { preset: 'MINIMAL' }
    });
  });

  it('restoreLastModules 走 POST /smartdock/module/restore-last，batchId 包在 body 里', async () => {
    await restoreLastModules('batch-001');
    expect(request.mock.calls[0][0]).toEqual({
      url: '/smartdock/module/restore-last',
      method: 'post',
      data: { batchId: 'batch-001' }
    });
  });

  it('listModuleAudit 走 GET /smartdock/module/audit，查询参数原样带上', async () => {
    await listModuleAudit({ moduleKey: 'profile', pageNum: 2, pageSize: 10 });
    expect(request.mock.calls[0][0]).toEqual({
      url: '/smartdock/module/audit',
      method: 'get',
      params: { moduleKey: 'profile', pageNum: 2, pageSize: 10 }
    });
  });

  it('listModuleAudit 不传参数时不编造 params', async () => {
    await listModuleAudit();
    expect(request.mock.calls[0][0]).toEqual({ url: '/smartdock/module/audit', method: 'get', params: undefined });
  });
});

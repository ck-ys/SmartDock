/** 首页「最近更新」读取专用：403 交给首页收起整块，不弹全局权限提示 */
import { beforeEach, describe, expect, it, vi } from 'vitest';

const request = vi.hoisted(() => vi.fn());
vi.mock('@/utils/request', () => ({ default: (...a: unknown[]) => request(...a) }));

import { listChangelog, listHomeChangelog } from './index';

beforeEach(() => {
  request.mockReset();
  request.mockResolvedValue({ rows: [] });
});

describe('changelog api 首页专用读取', () => {
  it('listHomeChangelog 使用日志列表接口并对业务 403 静默', async () => {
    await listHomeChangelog({ pageNum: 1, pageSize: 2 });
    expect(request).toHaveBeenCalledWith({
      url: '/changelog/list',
      method: 'get',
      params: { pageNum: 1, pageSize: 2 },
      custom: { silentCodes: [403] }
    });
  });

  it('既有 listChangelog 调用保持原样', async () => {
    await listChangelog({ pageNum: 1, pageSize: 2 });
    expect(request).toHaveBeenCalledWith({
      url: '/changelog/list',
      method: 'get',
      params: { pageNum: 1, pageSize: 2 }
    });
  });
});

import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { AxiosRequestConfig } from 'axios';
import { isSilentCode } from '@/utils/requestSilent';
import { addAiConfig } from './index';

const request = vi.hoisted(() => vi.fn<(config: AxiosRequestConfig) => Promise<unknown>>());
vi.mock('@/utils/request', () => ({ default: request }));

describe('批量添加模型的失败提示', () => {
  const data = { modelName: 'A-01', tenantId: 'sample' };
  beforeEach(() => vi.clearAllMocks());

  it('单个添加仍使用原来的提示', async () => {
    await addAiConfig(data);
    expect(request).toHaveBeenCalledWith({ url: '/ai-config', method: 'post', data });
  });

  it('批次自行汇总添加失败，仍保留登录失效处理', async () => {
    const error = new Error('添加失败');
    request.mockRejectedValueOnce(error);
    await expect(addAiConfig(data, 'batch')).rejects.toBe(error);
    const [config] = request.mock.calls[0];
    expect(config).toMatchObject({ url: '/ai-config', method: 'post', data });
    for (const code of [0, 400, 403, 404, 405, 409, 415, 422, 429, 500, 501, 502, 503, 504, 520, 521, 522, 601]) {
      expect(isSilentCode(config.custom, code), `错误码 ${code}`).toBe(true);
    }
    expect(isSilentCode(config.custom, 401)).toBe(false);
  });
});

import { beforeEach, describe, expect, it, vi } from 'vitest';

/**
 * 工单 F3 §5：市场 API 九个函数的 url / method / 参数形状（契约见 B6 §4）。
 * node 环境，把 @/utils/request 换成记录参数的假函数，不发真请求。
 */
const { request } = vi.hoisted(() => ({ request: vi.fn() }));

vi.mock('@/utils/request', () => ({
  default: (config: unknown) => request(config)
}));

import {
  addMarketSource,
  checkMarketUpdates,
  deleteMarketSource,
  getMarketCatalog,
  getMarketDetail,
  getMarketSources,
  installExtension,
  toggleExtension,
  uninstallExtension,
  updateExtension
} from './index';

describe('扩展市场 API', () => {
  beforeEach(() => {
    request.mockReset();
    request.mockResolvedValue({ code: 200, data: {} });
  });

  it('getMarketCatalog 走 GET /smartdock/market/catalog，q / kind 原样带上', async () => {
    await getMarketCatalog('会议', 'SKILL_PACK');
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/smartdock/market/catalog',
      method: 'get',
      params: { q: '会议', kind: 'SKILL_PACK' }
    });
  });

  it('getMarketCatalog 不传参时不编造 q / kind', async () => {
    await getMarketCatalog();
    expect(request.mock.calls[0][0]).toEqual({ url: '/smartdock/market/catalog', method: 'get', params: { q: undefined, kind: undefined } });
  });

  it('getMarketDetail 走 GET /smartdock/market/detail/{extKey}，extKey 拼进路径', async () => {
    await getMarketDetail('demo.weekly');
    expect(request.mock.calls[0][0]).toEqual({ url: '/smartdock/market/detail/demo.weekly', method: 'get' });
  });

  it('installExtension 走 POST /smartdock/market/install，body 只有 extKey', async () => {
    await installExtension('demo.weekly');
    expect(request.mock.calls[0][0]).toEqual({ url: '/smartdock/market/install', method: 'post', data: { extKey: 'demo.weekly' } });
  });

  it('toggleExtension 走 POST /smartdock/market/toggle，body 带 extKey + enabled', async () => {
    await toggleExtension('demo.weekly', false);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/smartdock/market/toggle',
      method: 'post',
      data: { extKey: 'demo.weekly', enabled: false }
    });
  });

  it('updateExtension 走 POST /smartdock/market/update', async () => {
    await updateExtension('demo.weekly');
    expect(request.mock.calls[0][0]).toEqual({ url: '/smartdock/market/update', method: 'post', data: { extKey: 'demo.weekly' } });
  });

  it('uninstallExtension 走 POST /smartdock/market/uninstall', async () => {
    await uninstallExtension('demo.weekly');
    expect(request.mock.calls[0][0]).toEqual({ url: '/smartdock/market/uninstall', method: 'post', data: { extKey: 'demo.weekly' } });
  });

  it('checkMarketUpdates 走 POST /smartdock/market/check，不带 body', async () => {
    await checkMarketUpdates();
    expect(request.mock.calls[0][0]).toEqual({ url: '/smartdock/market/check', method: 'post' });
  });

  it('getMarketSources 走 GET /smartdock/market/sources', async () => {
    await getMarketSources();
    expect(request.mock.calls[0][0]).toEqual({ url: '/smartdock/market/sources', method: 'get' });
  });

  it('addMarketSource 走 POST /smartdock/market/sources，body 带 name + manifest', async () => {
    await addMarketSource('团队自建', '{"items":[]}');
    expect(request.mock.calls[0][0]).toEqual({
      url: '/smartdock/market/sources',
      method: 'post',
      data: { name: '团队自建', manifest: '{"items":[]}' }
    });
  });

  it('deleteMarketSource 走 POST /smartdock/market/sources/{id}/delete，id 拼进路径', async () => {
    await deleteMarketSource('42');
    expect(request.mock.calls[0][0]).toEqual({ url: '/smartdock/market/sources/42/delete', method: 'post' });
  });
});

import { beforeEach, describe, expect, it, vi } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

/** Q4-1 商业化 P0：订单 add / confirm 拆分（node 环境，mock 请求封装） */
const { request } = vi.hoisted(() => ({ request: vi.fn() }));

vi.mock('@/utils/request', () => ({
  default: (config: unknown) => request(config)
}));

import {
  addWalletPaymentOrder,
  closeWalletPaymentOrder,
  confirmWalletPaymentOrder,
  listWalletPaymentOrder
} from './index';

describe('钱包充值订单 API', () => {
  beforeEach(() => {
    request.mockReset();
    request.mockResolvedValue({ code: 200, data: {} });
  });

  it('addWalletPaymentOrder 走 POST /wallet-payment-order/add，带金额/渠道/凭证号/备注', async () => {
    const payload = { walletId: '42', amount: 100, channel: 'MANUAL', voucherNo: 'TRX-1', remark: '对公' };
    await addWalletPaymentOrder(payload);
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/wallet-payment-order/add',
      method: 'post',
      data: payload
    });
  });

  it('confirmWalletPaymentOrder 走 POST /wallet-payment-order/{orderId}/confirm', async () => {
    await confirmWalletPaymentOrder(99);
    expect(request.mock.calls[0][0]).toEqual({
      url: '/wallet-payment-order/99/confirm',
      method: 'post'
    });
  });

  it('list / close 保持原路径', async () => {
    await listWalletPaymentOrder({ pageNum: 1, pageSize: 10 });
    expect(request.mock.calls[0][0]).toEqual({
      url: '/wallet-payment-order/list',
      method: 'get',
      params: { pageNum: 1, pageSize: 10 }
    });
    await closeWalletPaymentOrder(7);
    expect(request.mock.calls[1][0]).toEqual({
      url: '/wallet-payment-order/7/close',
      method: 'post'
    });
  });

  it('旧 /create 即时入账接口不再由前端封装调用', () => {
    const src = readFileSync(resolve(__dirname, 'index.ts'), 'utf8');
    expect(src).not.toContain('createWalletPaymentOrder');
    expect(src).not.toContain('${BASE}/create');
  });
});

import request from '@/utils/request';
import { AxiosPromise } from 'axios';

const BASE = '/wallet-payment-order';

export interface WalletPaymentOrderVO {
  orderId: number;
  tenantId: string;
  walletId: number;
  orderNo: string;
  channel: string;
  amount: number;
  currency: string;
  status: string;
  payTime: string;
  remark: string;
  /** Q4-1：充值申请凭证号（转账回单号 / 流水号；历史行可能为空） */
  voucherNo?: string | null;
  createTime: string;
}

/** Q4-1：提交充值申请（创建 PENDING 订单，等待 owner/平台管理员确认入账） */
export interface WalletPaymentOrderAddForm {
  /** 雪花 ID 超过 JS 安全整数（2^53），按字符串提交避免精度丢失 */
  walletId: string;
  amount: number;
  channel: string;
  voucherNo: string;
  remark?: string;
}

export const listWalletPaymentOrder = (params?: any): AxiosPromise<WalletPaymentOrderVO[]> => request({ url: `${BASE}/list`, method: 'get', params });

/** Q4-1 商业化 P0：旧 /create 即时入账不再由前端调用，改走 /add 申请 */
export const addWalletPaymentOrder = (data: WalletPaymentOrderAddForm) => request({ url: `${BASE}/add`, method: 'post', data });

/** Q4-1 商业化 P0：仅 owner / 平台管理员确认入账（页面按 smartdock:payment-order:confirm 显隐并二次确认） */
export const confirmWalletPaymentOrder = (orderId: number) => request({ url: `${BASE}/${orderId}/confirm`, method: 'post' });

export const closeWalletPaymentOrder = (orderId: number) => request({ url: `${BASE}/${orderId}/close`, method: 'post' });

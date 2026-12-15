import request from '@/utils/request';
import type { AxiosPromise } from 'axios';

/**
 * 首启建 owner（未登录时用）：needed=true 表示系统里还没有负责人；
 * configured=false 表示运维没配初始化口令（SMARTDOCK_BOOTSTRAP_TOKEN）。
 */
export interface BootstrapStatus {
  needed: boolean;
  configured: boolean;
}

export interface BootstrapPayload {
  token: string;
  username: string;
  password: string;
}

/** 首启状态：静默请求，没配口令不是错误，是页面上要展示的一种状态 */
export const getBootstrapStatus = (): AxiosPromise<BootstrapStatus> =>
  request({ url: '/auth/bootstrap/status', method: 'get', custom: { silent: true } } as any);

/** 创建第一个负责人；401 口令不对 / 409 已经有负责人 / 503 没配口令 */
export const createOwner = (data: BootstrapPayload): AxiosPromise<void> =>
  request({ url: '/auth/bootstrap', method: 'post', data });

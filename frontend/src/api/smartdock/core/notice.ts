import request from '@/utils/request';
import { AxiosPromise } from 'axios';

/**
 * 微核心通知 API（批5，契约对齐 NoticeController：/my + /{id}/read）。
 */
const BASE = '/notice';

export interface NoticeRow {
  id: string;
  noticeType: string;
  title: string;
  content?: string;
  taskId?: string;
  /** 点击跳转的前端路由（可空；N3 2026-10-23 新增） */
  refUrl?: string;
  readFlag: '0' | '1';
  createTime?: string;
}

export const myNotices = (params?: { readFlag?: string; noticeType?: string } & Record<string, unknown>): AxiosPromise<NoticeRow[]> =>
  request({ url: `${BASE}/my`, method: 'get', params });

export const markNoticeRead = (id: string | number) =>
  request({ url: `${BASE}/${id}/read`, method: 'post' });

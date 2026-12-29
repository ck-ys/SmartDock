import request from '@/utils/request';
import { AxiosPromise } from 'axios';

/**
 * 微核心提交/审核 API（批5，契约对齐 SubmissionController/AuditController）。
 */

export interface SubmissionRow {
  id: string;
  taskId: string;
  taskTitle?: string;
  /** 提交人昵称（后端回填，2026-10-30 题8） */
  submitterName?: string;
  submitterUserId: number;
  version: number;
  status: 'PENDING_AUDIT' | 'APPROVED' | 'REJECTED';
  data?: Record<string, unknown>;
  submittedAt?: string;
}

export const submitData = (taskId: string | number, data: Record<string, unknown>) =>
  request({ url: '/submission/submit', method: 'post', data: { taskId, data } });

export const mySubmissions = (params?: { taskId?: string | number } & Record<string, unknown>): AxiosPromise<SubmissionRow[]> =>
  request({ url: '/submission/my', method: 'get', params });

export interface AuditTrailRow {
  id: string;
  submissionId: string;
  auditorUserId: number;
  auditorName?: string;
  decision: 'PASS' | 'REJECT';
  comment?: string;
  createTime?: string;
}

export const pendingAudits = (params?: Record<string, unknown>): AxiosPromise<SubmissionRow[]> =>
  request({ url: '/audit/pending', method: 'get', params });

export const decideAudit = (submissionId: string | number, decision: 'PASS' | 'REJECT', comment?: string) =>
  request({ url: '/audit/decide', method: 'post', data: { submissionId, decision, comment } });

// R 信封在拦截器原样返回({code,msg,data}), 这里解包让调用方拿到轨迹数组(全审 P1)
export const auditTrail = async (submissionId: string | number): Promise<AuditTrailRow[]> => {
  const res: any = await request({ url: '/audit/trail', method: 'get', params: { submissionId } });
  return (res.data as AuditTrailRow[]) || [];
};

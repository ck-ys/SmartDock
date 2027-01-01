/**
 * 文档转换接口（Docker 转换运行时设计页第一期，2026-12-06）。
 *
 * 用户侧：文件卡轮询本人会话的任务状态；管理侧：只授超级管理员（菜单 11997）。
 * 不显示百分比——LibreOffice 没有可靠的页级进度，编一个会卡在 80% 的假进度是骗人。
 */
import request from '@/utils/request';

/** 超出 JS 安全整数范围的任务号由后端按字符串返回。 */
export type ConversionTaskId = string | number;

export interface ConversionTaskVo {
  id: ConversionTaskId;
  userId: string | number | null;
  sourcePath: string;
  sourceName: string;
  sourceBytes: number;
  targetFormat: string;
  status: 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELED';
  statusText: string;
  resultPath: string | null;
  resultBytes: number | null;
  durationMs: number | null;
  errorCode: string | null;
  errorMessage: string | null;
  attempts: number;
  maxAttempts: number;
  createTime: number | null;
  startedAt: number | null;
  finishedAt: number | null;
}

export interface ConversionWorkerVo {
  workerId: string;
  status: 'IDLE' | 'BUSY';
  currentTaskId: ConversionTaskId | null;
  memUsedMb: number | null;
  cpuPercent: number | null;
  doneToday: number;
  version: string | null;
  message: string | null;
  startedAt: number | null;
  lastHeartbeat: number | null;
  heartbeatAgeSeconds: number;
}

export interface ConversionAdminVo {
  enabled: boolean;
  paused: boolean;
  provider: string;
  queueHealthy: boolean;
  status: 'DISABLED' | 'PAUSED' | 'NO_WORKER' | 'SLOW' | 'RUNNING';
  statusText: string;
  queued: number;
  oldestQueuedSeconds: number;
  doneToday: number;
  failedToday: number;
  deadLetters: number;
  avgDurationMs: number;
  p95DurationMs: number;
  workers: ConversionWorkerVo[];
  tasks: ConversionTaskVo[];
}

/** 文件清单取最近的会话任务，单个预览以原路径定位更早的任务。 */
export function listConversionTasks(threadId: string, path?: string): Promise<ConversionTaskVo[]> {
  return request({
    url: '/assistant/conversion/tasks',
    method: 'get',
    params: { threadId, path },
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? []) as ConversionTaskVo[]);
}

/**
 * 网页端「点 PPT 预览」下单（Q9-1）：走与助手工具同一套服务（幂等：同一文件重复点只回同一张单子）。
 * 没启用转换时后端会回「当前环境未启用文档转换，可下载原文件」。
 */
export interface ConversionSubmitVo {
  task: ConversionTaskVo;
  reused: boolean;
  message: string;
}

export function submitConversion(threadId: string, path: string, target = 'pdf'): Promise<ConversionSubmitVo> {
  return request({
    url: '/assistant/conversion/tasks',
    method: 'post',
    data: { threadId, path, target },
    custom: { silent: true }
  }).then((r: any) => r?.data as ConversionSubmitVo);
}

export function cancelConversion(id: ConversionTaskId): Promise<void> {
  return request({ url: `/assistant/conversion/${id}/cancel`, method: 'post' }).then(() => undefined);
}

export function retryConversion(id: ConversionTaskId): Promise<void> {
  return request({ url: `/assistant/conversion/${id}/retry`, method: 'post' }).then(() => undefined);
}

export function getConversionOverview(): Promise<ConversionAdminVo> {
  return request({
    url: '/assistant/conversion/admin/overview',
    method: 'get',
    custom: { silent: true }
  }).then((r: any) => r?.data as ConversionAdminVo);
}

export function setConversionPaused(paused: boolean): Promise<void> {
  return request({
    url: '/assistant/conversion/admin/pause',
    method: 'post',
    data: { paused },
    custom: { silent: true }
  }).then(() => undefined);
}

export function adminRetryConversion(id: ConversionTaskId): Promise<void> {
  return request({ url: `/assistant/conversion/admin/${id}/retry`, method: 'post' }).then(() => undefined);
}

export function adminCancelConversion(id: ConversionTaskId): Promise<void> {
  return request({ url: `/assistant/conversion/admin/${id}/cancel`, method: 'post' }).then(() => undefined);
}

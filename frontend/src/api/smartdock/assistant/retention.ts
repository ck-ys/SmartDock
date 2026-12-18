/**
 * 助手数据保留 / 清理报告 / 我的数据入口 API 封装（Q20-1）。
 *
 * 契约（后端已落地：AssistantRetentionController / PersonalDataExportService / PersonalDataCleanupService）：
 * - GET  /assistant/retention/policy         保留说明（消息/会话/写操作审计/工作区天数 + 提醒口径；perm=smartdock:assistant:use）
 * - GET  /assistant/retention/reports        清理报告分页（表计数/文件数/自动化转交取消/保留截止日/操作人/时间）
 * - POST /assistant/retention/reports/export 清理报告导出（CSV；走 utils/request download）
 * - POST /assistant/retention/my-data/export 导出我的数据（文件流）
 * - POST /assistant/retention/my-data/delete 删除我的数据（二次确认在前端）
 * - POST /assistant/admin/session/purge      成员离场「清除」（既有端点，已接入统一清理服务）
 * - POST /assistant/retention/member/export  成员离场「导出」（成员清理报告与保留口径摘要）
 */
import request, { download } from '@/utils/request';
import type { AxiosPromise } from 'axios';

export interface AssistantRetentionPolicyVO {
  messageRetentionDays?: number | null;
  sessionRetentionDays?: number | null;
  writeAuditRetentionDays?: number | null;
  workspaceRetentionDays?: number | null;
  remindBeforeDays?: number | null;
  appliesToAllMembers?: boolean | null;
  pinnedSessionExempt?: boolean | null;
  remindOnce?: boolean | null;
  nonComplianceNotice?: string | null;
}

export interface AssistantRetentionReportQuery {
  pageNum?: number;
  pageSize?: number;
  beginTime?: string;
  endTime?: string;
}

export interface AssistantRetentionReportRow {
  id?: string | number | null;
  tenantId?: string | null;
  tableCounts?: Record<string, number> | string | null;
  fileCount?: number | null;
  automationTransferredCount?: number | null;
  automationCancelledCount?: number | null;
  retentionDeadline?: string | null;
  operatorName?: string | null;
  createTime?: string | null;
}

/** 保留说明（所有登录成员可读） */
export const getAssistantRetentionPolicy = (): AxiosPromise<AssistantRetentionPolicyVO> =>
  request({ url: '/assistant/retention/policy', method: 'get' });

/** 清理报告分页查询（smartdock:assistant:use 看本人；smartdock:assistant:audit:query 或平台管理员看全租户） */
export function listAssistantRetentionReports(params?: AssistantRetentionReportQuery) {
  return request<{ rows: AssistantRetentionReportRow[]; total: number }>({
    url: '/assistant/retention/reports',
    method: 'get',
    params
  });
}

/** 导出文件名日期：按 GMT+8 的 YYYY-MM-DD（与后端时区口径一致；UTC toISOString 在 00:00–08:00 会差一天） */
export function formatRetentionDate(date: Date = new Date()): string {
  const cst = new Date(date.getTime() + 8 * 60 * 60 * 1000);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${cst.getUTCFullYear()}-${pad(cst.getUTCMonth() + 1)}-${pad(cst.getUTCDate())}`;
}

/** 清理报告导出 CSV（与列表同筛选口径；POST 表单由 download() 发送） */
export function exportAssistantRetentionReports(params?: AssistantRetentionReportQuery) {
  const day = formatRetentionDate();
  const { pageNum: _pn, pageSize: _ps, ...rest } = params || {};
  return download('/assistant/retention/reports/export', rest, `助手清理报告-${day}.csv`);
}

/** 导出我的数据（全量个人数据文件流） */
export function exportMyAssistantData() {
  const day = formatRetentionDate();
  return download('/assistant/retention/my-data/export', {}, `我的助手数据-${day}.json`);
}

/** 删除我的数据（前端二次确认；后端按清理清单处理并记审计） */
export function deleteMyAssistantData() {
  return request({ url: '/assistant/retention/my-data/delete', method: 'post' });
}

/** 成员离场「清除」：复用既有会话清除端点（Q20-1 起走统一清理服务，记录清理报告并返回清除总行数） */
export function purgeAssistantMemberData(userId: string | number) {
  return request({ url: '/assistant/admin/session/purge', method: 'post', params: { userId } });
}

/** 成员离场「导出」：导出该成员清理报告与保留口径摘要 JSON（不含私聊正文；仅 owner/平台管理员，confirm=true 二次确认，记审计） */
export function exportAssistantMemberData(userId: string | number, confirm = false) {
  const day = formatRetentionDate();
  return download('/assistant/retention/member/export', { userId, confirm }, `成员数据导出-${userId}-${day}.json`);
}

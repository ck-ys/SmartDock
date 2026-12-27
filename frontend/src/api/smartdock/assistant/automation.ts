/**
 * AI 助手自动化 REST 封装（2026-11-05 自动化批·题7 乙）。
 * 全部走 utils/request.ts（鉴权/错误 toast 统一）；请求返回 R<T>，调用方取 res.data。
 */
import request, { download } from '@/utils/request';

/** 调度类型（Q5 2026-12-27 对齐 ZCode）：每天 / 每周 + 每 N 分钟 / 小时 / 天 / 周 / 月 / 年 */
export type AutomationScheduleType = 'DAILY' | 'WEEKLY' | 'MINUTE' | 'HOUR' | 'DAY' | 'WEEK' | 'MONTH' | 'YEAR';

/** 间隔单位类型（必带 scheduleInterval 1–200） */
export type AutomationIntervalType = Exclude<AutomationScheduleType, 'DAILY' | 'WEEKLY'>;

export interface AutomationRow {
  id: number | string;
  title: string;
  prompt: string;
  scheduleType: AutomationScheduleType | 'BUILTIN';
  /** Q5：「每 N」的 N（仅间隔类型有值） */
  scheduleInterval?: number | null;
  scheduleTime: string | null;
  weekdays: string | null;
  /** 只读外部服务白名单（逗号分隔 serverName）；空=不挂 */
  mcpServers?: string | null;
  /** 人话日程：每天 09:00 / 每周一、三 09:00 */
  scheduleText: string;
  /** 实际用过的业务模块（空=还没用过）——平台转向 B2 */
  usedModules?: string[];
  /** 因哪个模块关闭被系统暂停（null=没暂停；此时 enabled 仍是用户的原设置）——平台转向 B2 */
  pausedByModule?: string | null;
  /** '1'=开 '0'=停 */
  enabled: string;
  /** '1'=系统内置（只读卡片） */
  builtin: string;
  nextRunAt: string | null;
  lastRunAt: string | null;
  lastStatus: string | null;
  consecutiveFailures: number;
  runCount: number;
  successCount: number;
  /** 计费批 Q8=1：周预算 / 单次预算（积分）；null=不限 */
  budgetWeeklyCredits?: number | null;
  budgetPerRunCredits?: number | null;
  /** 计费批 Q8=1：超预算审批人（null=不审批，直接拦） */
  approverUserId?: number | string | null;
  approverName?: string | null;
  /** 计费批 Q8=1：本周已用积分（预付层 + 钱包折算；只展示） */
  weeklyUsedCredits?: number;
  /** Q4-1：计费模块是否开启；false=关闭时前端不展示已用/预算等估算数字（缺字段按开着算） */
  billingEnabled?: boolean;
  canEdit: boolean;
  canToggle: boolean;
}

export interface AutomationRunRow {
  id: number | string;
  automationId: number | string;
  automationTitle: string | null;
  /** RUNNING / SUCCESS / FAILED / MISSED / PENDING_APPROVAL / REJECTED */
  status: string;
  /** SCHEDULE / MANUAL */
  triggerType: string;
  scheduledFor: string | null;
  startedAt: string | null;
  finishedAt: string | null;
  durationMs: number | null;
  conversationId: number | string | null;
  /** 结果会话 threadId（/agent?thread= 深链） */
  threadId: string | null;
  summary: string | null;
  error: string | null;
  /** 计费批 Q8=1：审批留痕 */
  approvedBy?: number | string | null;
  approvedAt?: string | null;
  approvalNote?: string | null;
}

export interface AutomationPayload {
  title: string;
  prompt: string;
  scheduleType: AutomationScheduleType;
  scheduleTime: string;
  weekdays?: string;
  /** Q5：间隔（1–200，仅间隔类型必填） */
  scheduleInterval?: number;
  /** 只读外部服务白名单（逗号分隔，后端 AutomationBo.mcpServers 同名字段） */
  mcpServers?: string;
  /** 计费批 Q8=1：每周 / 单次积分预算（null/0=不限）与超预算审批人 */
  budgetWeeklyCredits?: number | null;
  budgetPerRunCredits?: number | null;
  approverUserId?: number | string | null;
}

/** 平台转向 Q6-1：定时任务模板行（字段与后端 AutomationTemplateVo 逐字对齐） */
export interface AutomationTemplateItem {
  key: string;
  title: string;
  desc: string;
  prompt: string;
  /** DAILY / WEEKLY */
  scheduleType: 'DAILY' | 'WEEKLY';
  scheduleTime: string;
  /** 1=周一 … 7=周日（仅 WEEKLY 用，空数组=不按周） */
  weekdays: number[];
  /** 依赖的业务模块 key（旧后端缺省，前端归一化为 []） */
  requiredModules?: string[];
  /** 依赖模块都开着=true；false=标灰并显示 disabledReason（旧后端缺省按可用） */
  available?: boolean;
  disabledReason?: string;
}

const BASE = '/assistant/automations';

/** 定时任务模板列表（含模块可用性）；旧后端没有此端点时由页面回退静态目录，不弹全局错误通知 */
export function listAutomationTemplates() {
  return request<AutomationTemplateItem[]>({
    url: `${BASE}/templates`,
    method: 'get',
    custom: { silent: true }
  });
}

export function listAutomations(filter?: string) {
  return request({ url: BASE, method: 'get', params: filter && filter !== 'ALL' ? { filter } : {} });
}

export function getAutomation(id: number | string) {
  return request({ url: `${BASE}/${id}`, method: 'get' });
}

/**
 * 未来 5 次预览（不落库）。Q5：间隔类型带 scheduleInterval；编辑页带 id——
 * 调度没改时后端沿用它原来的节奏锚点日，预览与保存后一致。
 */
export function previewSchedule(params: {
  scheduleType: string;
  scheduleTime: string;
  weekdays?: string;
  scheduleInterval?: number;
  id?: number | string;
}) {
  return request({ url: `${BASE}/preview`, method: 'get', params });
}

export function createAutomation(data: AutomationPayload) {
  return request({ url: BASE, method: 'post', data });
}

export function updateAutomation(id: number | string, data: AutomationPayload) {
  return request({ url: `${BASE}/${id}`, method: 'post', data });
}

export function toggleAutomation(id: number | string, enabled: boolean) {
  return request({ url: `${BASE}/${id}/toggle`, method: 'post', data: { enabled } });
}

export function deleteAutomation(id: number | string) {
  return request({ url: `${BASE}/${id}/delete`, method: 'post' });
}

export function runAutomation(id: number | string) {
  return request({ url: `${BASE}/${id}/run`, method: 'post' });
}

export function listAutomationRuns(id: number | string, limit = 10) {
  return request({ url: `${BASE}/${id}/runs`, method: 'get', params: { limit } });
}

/* ============ 计费运营闭环 Q1：试运行（只读预算预演，不调用模型不扣费） ============ */

export interface AutomationBudgetPreview {
  automationId: number | string;
  title: string;
  /** 估算依据：最近一次成功运行的运行 ID；null=没有历史 */
  basedOnRunId: number | string | null;
  /** 本次预估积分（有历史=上次实际消耗；无历史=0） */
  estimatedCredits: number;
  weeklyUsed: number;
  weeklyBudget: number;
  perRunBudget: number;
  overWeekly: boolean;
  overPerRun: boolean;
  /** true=按现行规则会转审批或被拦（不会直接跑） */
  wouldBlock: boolean;
  /** 超预算时：true=会转审批；false=没设审批人，会直接拦截 */
  approvalRequired: boolean;
  hasHistory: boolean;
  /** 人话结论（后端拼好，前端直接显示） */
  reasonText: string;
  /** Q4-1：计费模块是否开启；false=关闭时不估算自动化预算（缺字段按开着算） */
  billingEnabled?: boolean;
}

export function previewAutomationBudget(id: number | string) {
  return request({ url: `${BASE}/${id}/budget-preview`, method: 'get' });
}

export function listRecentAutomationRuns(limit = 5) {
  return request({ url: `${BASE}/runs/recent`, method: 'get', params: { limit } });
}

export function toggleBuiltinAutomation(enabled: boolean) {
  return request({ url: `${BASE}/builtin/toggle`, method: 'post', data: { enabled } });
}

/* ============ 计费批 Q8=1：超预算审批 ============ */

/** 待我审批（指定审批人；管理员看全部） */
export function listPendingApprovals() {
  return request({ url: `${BASE}/runs/approvals`, method: 'get' });
}

/** 审批人候选（本租户同事，最多 20 个；keyword 可为空） */
export interface AutomationApprover {
  userId: number | string;
  nickName: string;
  userName: string;
}

export function listAutomationApprovers(keyword?: string) {
  return request({ url: `${BASE}/approvers`, method: 'get', params: keyword ? { keyword } : {} });
}

export function approveAutomationRun(runId: number | string, note?: string) {
  return request({ url: `${BASE}/runs/${runId}/approve`, method: 'post', data: { note } });
}

export function rejectAutomationRun(runId: number | string, note?: string) {
  return request({ url: `${BASE}/runs/${runId}/reject`, method: 'post', data: { note } });
}

/* ============ 计费批 Q9=1：运行记录导出（最多 5,000 行，带扣费来源） ============ */

export function exportAutomationRuns(id: number | string, status?: string) {
  const day = new Date().toISOString().slice(0, 10);
  return download(`${BASE}/${id}/runs/export`, status ? { status } : {}, `自动化运行记录-${day}.csv`);
}

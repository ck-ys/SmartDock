/**
 * 子智能体 API 客户端（2026-12-19 子智能体 + 联网搜索批 WP-D）。
 *
 * 后端契约（2026-12-19 子智能体批，统一返回 R<T>，路径前缀 /assistant/subagent）：
 * - 定义：GET /assistant/subagent/defs、GET /defs/options、POST /defs、PUT /defs/{id}、
 *   POST /defs/{id}/toggle、PUT /defs/{id}/override、DELETE /defs/{id}
 * - 行为：GET/PUT /assistant/subagent/behavior
 * - 运行目录（给工作台席共用类型与请求）：GET /runs、GET /runs/{runId}/events、POST /runs/{runId}/stop
 *
 * 统一走 `@/utils/request`；全部 silent，错误人话由调用方展示。
 */
import request from '@/utils/request';

const ROOT = '/assistant/subagent';

export type SubagentThinkTier = 'fast' | 'balanced' | 'deep';
export type SubagentToolsMode = 'all' | 'custom';

/** 子智能体定义（DefVo，字段与后端逐字对齐；成员返回 systemPrompt 可空） */
export interface SubagentDefVo {
  id: number | string;
  slug: string;
  name: string;
  color: string;
  modelConfigId: number | string | null;
  modelName: string | null;
  thinkTier: SubagentThinkTier | null;
  description: string;
  toolsMode: SubagentToolsMode;
  allowedTools: string[];
  systemPrompt: string | null;
  injectConventions: boolean;
  enabled: boolean;
  builtin: boolean;
  sort: number;
  canEdit: boolean;
}

/** 子智能体定义写请求（DefBo） */
export interface SubagentDefBo {
  slug?: string;
  name: string;
  color: string;
  modelConfigId: number | string | null;
  thinkTier: SubagentThinkTier | null;
  description: string;
  toolsMode: SubagentToolsMode;
  allowedTools: string[];
  systemPrompt: string;
  injectConventions: boolean;
  enabled: boolean;
}

export interface SubagentDefListVo {
  custom: SubagentDefVo[];
  builtin: SubagentDefVo[];
}

export interface SubagentModelOptionVo {
  configId: number | string;
  modelName: string;
  provider: string;
  label: string;
}

export interface SubagentToolOptionVo {
  name: string;
  label: string;
  group: string;
}

export interface SubagentOptionsVo {
  models: SubagentModelOptionVo[];
  tools: SubagentToolOptionVo[];
  /** 专家根会话可选的工具（= tools + doc_toolbox；2026-12-22 复核：专家表单用它，不拿子体安全带清单当全部） */
  expertTools?: SubagentToolOptionVo[];
}

export interface SubagentBehaviorLimitsVo {
  perTurn: number;
  perSession: number;
  cacheMinutes: number;
  perDay: number;
}

export interface SubagentBehaviorVo {
  alwaysBackground: boolean;
  canEdit: boolean;
  limits: SubagentBehaviorLimitsVo;
}

export interface SubagentOverrideBo {
  modelConfigId: number | string | null;
  thinkTier: SubagentThinkTier | null;
}

export interface SubagentBehaviorBo {
  alwaysBackground: boolean;
}

/* ===== 运行 / 目录 / 事件（与后端 §4.4 对齐；工作台席直接复用这些类型） ===== */

export type SubagentRunStatus = 'running' | 'waiting' | 'blocked' | 'completed' | 'failed' | 'cancelled' | 'lost';

export interface SubagentTodoItem {
  content: string;
  status: string;
  priority: string;
}

export interface SubagentDiffLine {
  type: 'add' | 'del' | 'same';
  text: string;
}

export interface SubagentEditedFileVo {
  path: string;
  added: number;
  removed: number;
  version: number;
  diff: SubagentDiffLine[];
}

export interface SubagentRunVo {
  runId: string;
  defId: number | string;
  slug: string;
  name: string;
  color: string;
  parentThreadId: string;
  parentRunId: string | null;
  /** 专家团（第三期，2026-12-24 契约 §6.3）：所属开团记录 id（assistant_subagent_run.team_run_id）；无团队为 null */
  teamRunId?: string | null;
  status: SubagentRunStatus;
  taskText: string;
  latestAction: string;
  resultSummary: string | null;
  errorMessage: string | null;
  todoItems: SubagentTodoItem[];
  editedFiles: SubagentEditedFileVo[];
  startedAt: string | number | null;
  endedAt: string | number | null;
  elapsedMs: number | null;
  updatedAt: string | number | null;
}

export interface SubagentEventVo {
  seq: number;
  type: string;
  payload: Record<string, unknown>;
  createdAt: string | number;
}

export interface SubagentDirectoryVo {
  running: SubagentRunVo[];
  ended: SubagentRunVo[];
  endedTotal: number;
  hasMoreEnded: boolean;
  page: number;
  pageSize: number;
  detail: SubagentRunVo | null;
}

export interface SubagentEventsVo {
  events: SubagentEventVo[];
  nextSeq: number;
  status: SubagentRunStatus;
  done: boolean;
}

export interface SubagentStopVo {
  runId: string;
  status: SubagentRunStatus;
  message: string;
}

/** 工作台席（WP-E）使用的契约名别名 */
export type RunVo = SubagentRunVo;
export type EventVo = SubagentEventVo;
export type DirectoryVo = SubagentDirectoryVo;

export interface SubagentRunQuery {
  threadId: string;
  group?: 'running' | 'ended' | 'all';
  page?: number;
  pageSize?: number;
  runId?: string;
  /** 专家团（契约 §6.3）：只取某次开团记录下的成员子运行 */
  teamRunId?: string;
}

export interface SubagentEventQuery {
  threadId: string;
  afterSeq?: number;
  limit?: number;
}

function dataOf<T>(r: any, fallback: T): T {
  const d = r?.data;
  return (d === undefined || d === null ? fallback : d) as T;
}

/* ===== 定义 ===== */

export function getSubagentDefs(): Promise<SubagentDefListVo> {
  return request({
    url: `${ROOT}/defs`,
    method: 'get',
    custom: { silent: true }
  }).then((r: any) => dataOf<SubagentDefListVo>(r, { custom: [], builtin: [] }));
}

/** 设置页表单选项：可用模型 + 子体安全带内工具 */
export function getSubagentOptions(): Promise<SubagentOptionsVo> {
  return request({
    url: `${ROOT}/defs/options`,
    method: 'get',
    custom: { silent: true }
  }).then((r: any) => dataOf<SubagentOptionsVo>(r, { models: [], tools: [] }));
}

export function createSubagentDef(data: SubagentDefBo): Promise<SubagentDefVo> {
  return request({
    url: `${ROOT}/defs`,
    method: 'post',
    data,
    custom: { silent: true }
  }).then((r: any) => r?.data as SubagentDefVo);
}

export function updateSubagentDef(id: number | string, data: SubagentDefBo): Promise<SubagentDefVo> {
  return request({
    url: `${ROOT}/defs/${id}`,
    method: 'put',
    data,
    custom: { silent: true }
  }).then((r: any) => r?.data as SubagentDefVo);
}

export function toggleSubagentDef(id: number | string, enabled: boolean): Promise<SubagentDefVo | null> {
  return request({
    url: `${ROOT}/defs/${id}/toggle`,
    method: 'post',
    data: { enabled },
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? null) as SubagentDefVo | null);
}

export function deleteSubagentDef(id: number | string): Promise<void> {
  return request({
    url: `${ROOT}/defs/${id}`,
    method: 'delete',
    custom: { silent: true }
  }).then(() => undefined);
}

/** 列表行内模型 / 推理档覆写（两者一起提交，null 表示继承父会话） */
export function overrideSubagentDef(id: number | string, data: SubagentOverrideBo): Promise<SubagentDefVo | null> {
  return request({
    url: `${ROOT}/defs/${id}/override`,
    method: 'put',
    data,
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? null) as SubagentDefVo | null);
}

/* ===== 行为与工具 ===== */

export function getSubagentBehavior(): Promise<SubagentBehaviorVo> {
  return request({
    url: `${ROOT}/behavior`,
    method: 'get',
    custom: { silent: true }
  }).then((r: any) => r?.data as SubagentBehaviorVo);
}

export function saveSubagentBehavior(data: SubagentBehaviorBo): Promise<SubagentBehaviorVo> {
  return request({
    url: `${ROOT}/behavior`,
    method: 'put',
    data,
    custom: { silent: true }
  }).then((r: any) => r?.data as SubagentBehaviorVo);
}

/* ===== 运行目录 / 事件 / 停止 ===== */

export function getSubagentRuns(params: SubagentRunQuery): Promise<SubagentDirectoryVo> {
  return request({
    url: `${ROOT}/runs`,
    method: 'get',
    params,
    custom: { silent: true }
  }).then((r: any) =>
    dataOf<SubagentDirectoryVo>(r, {
      running: [],
      ended: [],
      endedTotal: 0,
      hasMoreEnded: false,
      page: params.page ?? 1,
      pageSize: params.pageSize ?? 20,
      detail: null
    })
  );
}

export function getSubagentRunEvents(runId: string, params: SubagentEventQuery): Promise<SubagentEventsVo> {
  return request({
    url: `${ROOT}/runs/${runId}/events`,
    method: 'get',
    params,
    custom: { silent: true }
  }).then((r: any) => dataOf<SubagentEventsVo>(r, { events: [], nextSeq: params.afterSeq ?? 0, status: 'running', done: false }));
}

export function stopSubagentRun(runId: string, threadId: string): Promise<SubagentStopVo> {
  return request({
    url: `${ROOT}/runs/${runId}/stop`,
    method: 'post',
    params: { threadId },
    headers: { repeatSubmit: false },
    custom: { silent: true }
  }).then((r: any) => r?.data as SubagentStopVo);
}

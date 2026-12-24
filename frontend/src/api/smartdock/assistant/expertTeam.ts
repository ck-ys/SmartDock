/**
 * 专家团（第三期，2026-12-24 拍板页 v1.3 全按推荐）API 契约与展示口径纯函数。
 *
 * 本文件是前后端共用契约（主代理落盘，施工席只读；要改先报主代理）：
 *   后端前缀 /assistant/expert-team（管理）与 /assistant/expert-team-run（开团），统一走 `@/utils/request`：
 *   GET    /assistant/expert-team/list?q=               团列表（use）
 *   GET    /assistant/expert-team/available-experts     可选专家（use）
 *   POST   /assistant/expert-team                       新建团（subagent:edit）
 *   PUT    /assistant/expert-team/{id}                  编辑团（subagent:edit）
 *   DELETE /assistant/expert-team/{id}                  删除团（subagent:edit，逻辑删）
 *   GET    /assistant/expert-team-run/by-thread/{tid}   本会话最近开团记录（use，仅本人）
 *   GET    /assistant/expert-team-run/{id}              开团记录详情（use，仅发起人）
 *   POST   /assistant/expert-team-run/{id}/confirm      按计划开始（use，仅发起人，幂等）
 *   POST   /assistant/expert-team-run/{id}/cancel       取消待确认计划（use，仅发起人，幂等）
 *   POST   /assistant/expert-team-run/{id}/stop         停止（use，仅发起人，幂等，级联取消成员）
 *
 * 读取与写操作全部 silent：失败由页面 / 弹层 / 卡片自己展示人话与重试。
 */
import request from '@/utils/request';

export const TEAM_PLAN_EVENT = 'team_plan';

export type ExpertTeamRunStatus =
  | 'pending_confirm'
  | 'running'
  | 'completed'
  | 'partial'
  | 'failed'
  | 'cancelled';

/** 成员子运行状态（与后端 assistant_subagent_run.status 逐字对齐） */
export type ExpertTeamMemberRunStatus =
  | 'running'
  | 'waiting'
  | 'blocked'
  | 'completed'
  | 'failed'
  | 'cancelled'
  | 'lost';

export interface ExpertTeamMemberVo {
  expertId: string;
  name: string;
  color?: string | null;
  icon?: string | null;
  category?: string | null;
  description?: string | null;
  sort?: number;
  available: boolean;
  /** '已停用' | '已删除' | '未共享' 等；available=true 时为 null */
  unavailableReason?: string | null;
  modelName?: string | null;
  toolsMode?: string | null;
  toolsCount?: number | null;
  kbName?: string | null;
}

export interface ExpertTeamVo {
  id: string;
  name: string;
  description?: string | null;
  leadExpertId: string;
  lead: ExpertTeamMemberVo;
  members: ExpertTeamMemberVo[];
  memberCount: number;
  sort: number;
  available: boolean;
  warnings: string[];
  createTime?: string | null;
  updateTime?: string | null;
}

export interface ExpertTeamListVo {
  items: ExpertTeamVo[];
  total: number;
  canEdit: boolean;
}

export interface ExpertTeamAvailableExpertVo {
  id: string;
  name: string;
  color?: string | null;
  icon?: string | null;
  category?: string | null;
  description?: string | null;
  publishStatus: string;
  enabled: boolean;
  available: boolean;
  unavailableReason?: string | null;
  version?: number | null;
  modelName?: string | null;
  toolsMode?: string | null;
  toolsCount?: number | null;
  kbName?: string | null;
}

export interface ExpertTeamAvailableExpertsVo {
  experts: ExpertTeamAvailableExpertVo[];
  canEdit: boolean;
}

/** 新建 / 编辑团请求体（members 为成员专家 id，不含主理人；1–4 位） */
export interface ExpertTeamBo {
  name: string;
  description?: string;
  leadExpertId: string;
  memberExpertIds: string[];
}

export interface ExpertTeamRunPlanStepVo {
  expertId: string;
  name: string;
  color?: string | null;
  icon?: string | null;
  task: string;
  version?: number | null;
}

export interface ExpertTeamRunUsageVo {
  inputTokens?: number | null;
  outputTokens?: number | null;
  totalTokens?: number | null;
  modelCalls?: number | null;
}

export interface ExpertTeamRunMemberVo {
  /** 子运行 runId（assistant_subagent_run.subagent_run_id） */
  runId: string;
  expertId: string;
  name: string;
  color?: string | null;
  icon?: string | null;
  task: string;
  status: ExpertTeamMemberRunStatus | string;
  resultSummary?: string | null;
  errorMessage?: string | null;
  elapsedMs?: number | null;
  usage?: ExpertTeamRunUsageVo | null;
}

export interface ExpertTeamRunVo {
  id: string;
  teamId: string;
  teamName: string;
  userId: string;
  threadId: string;
  parentRunId?: string | null;
  question?: string | null;
  status: ExpertTeamRunStatus;
  cancelReason?: string | null;
  plan: { members: ExpertTeamRunPlanStepVo[] };
  members: ExpertTeamRunMemberVo[];
  leadTokens?: number | null;
  summaryMessageId?: string | null;
  summaryError?: string | null;
  createdAt?: string | null;
  confirmedAt?: string | null;
  startedAt?: string | null;
  endedAt?: string | null;
  canConfirm: boolean;
  canCancel: boolean;
  canStop: boolean;
}

export interface ExpertTeamRunListVo {
  items: ExpertTeamRunVo[];
}

/** CUSTOM 事件 team_plan 的载荷（与后端 AssistantEventEnricher 组装的 team_plan 载荷对齐） */
export interface TeamPlanEventValue {
  teamRunId: string;
  teamId: string;
  teamName: string;
  leadName?: string;
  members: ExpertTeamRunPlanStepVo[];
  question?: string | null;
}

const TEAM_ROOT = '/assistant/expert-team';
const TEAM_RUN_ROOT = '/assistant/expert-team-run';

/* ===== 管理接口 ===== */

export function listExpertTeams(q?: string) {
  return request<ExpertTeamListVo>({
    url: `${TEAM_ROOT}/list`,
    method: 'get',
    params: q && q.trim() ? { q: q.trim() } : undefined,
    custom: { silent: true }
  });
}

export function listAvailableExpertsForTeam() {
  return request<ExpertTeamAvailableExpertsVo>({
    url: `${TEAM_ROOT}/available-experts`,
    method: 'get',
    custom: { silent: true }
  });
}

export function createExpertTeam(data: ExpertTeamBo) {
  return request({
    url: TEAM_ROOT,
    method: 'post',
    data,
    custom: { silent: true }
  });
}

export function updateExpertTeam(id: string, data: ExpertTeamBo) {
  return request({
    url: `${TEAM_ROOT}/${id}`,
    method: 'put',
    data,
    custom: { silent: true }
  });
}

export function deleteExpertTeam(id: string) {
  return request({
    url: `${TEAM_ROOT}/${id}`,
    method: 'delete',
    custom: { silent: true }
  });
}

/* ===== 开团接口 ===== */

export function listExpertTeamRunsByThread(threadId: string) {
  return request({
    url: `${TEAM_RUN_ROOT}/by-thread/${encodeURIComponent(threadId)}`,
    method: 'get',
    custom: { silent: true }
  }).then((res: unknown) => unwrapTeamRunList(res));
}

export function getExpertTeamRun(id: string) {
  return request({
    url: `${TEAM_RUN_ROOT}/${id}`,
    method: 'get',
    custom: { silent: true }
  }).then((res: unknown) => unwrapTeamRun(res));
}

export function confirmExpertTeamRun(id: string) {
  return request({
    url: `${TEAM_RUN_ROOT}/${id}/confirm`,
    method: 'post',
    custom: { silent: true }
  }).then((res: unknown) => unwrapTeamRun(res));
}

export function cancelExpertTeamRun(id: string) {
  return request({
    url: `${TEAM_RUN_ROOT}/${id}/cancel`,
    method: 'post',
    custom: { silent: true }
  }).then((res: unknown) => unwrapTeamRun(res));
}

export function stopExpertTeamRun(id: string) {
  return request({
    url: `${TEAM_RUN_ROOT}/${id}/stop`,
    method: 'post',
    custom: { silent: true }
  }).then((res: unknown) => unwrapTeamRun(res));
}

/* ===== 解包（兼容 R 包装 / AxiosResponse 套 R / 裸对象） ===== */

function pickData(res: unknown): unknown {
  if (!res || typeof res !== 'object') return null;
  const body = res as { data?: unknown };
  if (body.data && typeof body.data === 'object') {
    const inner = body.data as { data?: unknown };
    // AxiosResponse 套 R：{ data: { code, data } }
    if (inner.data !== undefined) return inner.data;
    return body.data;
  }
  return body.data ?? null;
}

export function unwrapTeamList(res: unknown): ExpertTeamListVo {
  const d = pickData(res) as Partial<ExpertTeamListVo> | null;
  const items = Array.isArray(d?.items) ? (d!.items as ExpertTeamVo[]) : [];
  return {
    items,
    total: typeof d?.total === 'number' ? d.total : items.length,
    canEdit: !!d?.canEdit
  };
}

export function unwrapAvailableExperts(res: unknown): ExpertTeamAvailableExpertsVo {
  const d = pickData(res) as Partial<ExpertTeamAvailableExpertsVo> | null;
  return {
    experts: Array.isArray(d?.experts) ? (d!.experts as ExpertTeamAvailableExpertVo[]) : [],
    canEdit: !!d?.canEdit
  };
}

export function unwrapTeam(res: unknown): ExpertTeamVo | null {
  const d = pickData(res) as ExpertTeamVo | null;
  return d && typeof d === 'object' && d.id !== undefined ? d : null;
}

export function unwrapTeamRun(res: unknown): ExpertTeamRunVo | null {
  const d = pickData(res) as ExpertTeamRunVo | null;
  return d && typeof d === 'object' && d.id !== undefined ? d : null;
}

export function unwrapTeamRunList(res: unknown): ExpertTeamRunListVo {
  const d = pickData(res) as Partial<ExpertTeamRunListVo> | null;
  return { items: Array.isArray(d?.items) ? (d!.items as ExpertTeamRunVo[]) : [] };
}

/* ===== 展示口径纯函数（W3/W4 共用，单测直接测这里） ===== */

export interface TeamGroups {
  /** 常用：按 sort 升序（同 sort 按 createTime / id）前 2 个 */
  common: ExpertTeamVo[];
  /** 其他团队：其余全部（含不可用团，由行内禁用并标原因） */
  other: ExpertTeamVo[];
}

/** 选择器分组：常用 = 排序靠前的 2 个；其余进「其他团队」 */
export function groupTeams(teams: readonly ExpertTeamVo[]): TeamGroups {
  const sorted = [...teams].sort((a, b) => {
    const sa = Number(a.sort ?? 0) - Number(b.sort ?? 0);
    if (sa !== 0) return sa;
    const ca = String(a.createTime ?? '');
    const cb = String(b.createTime ?? '');
    if (ca !== cb) return ca < cb ? -1 : 1;
    return String(a.id).localeCompare(String(b.id));
  });
  return { common: sorted.slice(0, 2), other: sorted.slice(2) };
}

/** 搜索过滤：团名 / 主理人名 / 成员名，大小写不敏感 */
export function filterTeams(teams: readonly ExpertTeamVo[], q: string | null | undefined): ExpertTeamVo[] {
  const key = (q ?? '').trim().toLowerCase();
  if (!key) return [...teams];
  return teams.filter((t) => {
    const hay = [t.name, t.lead?.name, ...(t.members ?? []).map((m) => m.name)]
      .filter(Boolean)
      .join(' ')
      .toLowerCase();
    return hay.includes(key);
  });
}

/** 团运行是否「还在进行」（前端需要继续轮询的状态） */
export function teamRunIsActive(status: string | null | undefined): boolean {
  return status === 'pending_confirm' || status === 'running';
}

/** 团运行是否「已终态但还在等汇总消息落库」 */
export function teamRunAwaitingSummary(run: Pick<ExpertTeamRunVo, 'status' | 'summaryMessageId' | 'summaryError'> | null | undefined): boolean {
  if (!run) return false;
  if (!['completed', 'partial', 'failed'].includes(run.status)) return false;
  return !run.summaryMessageId && !run.summaryError;
}

export interface TeamUsageSummary {
  /** 主理人本轮 tokens（出计划 + 汇总；后端无数据时为 null，不编造 0） */
  leadTokens: number | null;
  /** 每位成员 tokens（null = 未产生/未回传） */
  members: Array<{ runId: string; name: string; totalTokens: number | null }>;
  /** 可加项合计；全 null 时为 null */
  totalTokens: number | null;
}

/** 用量卡口径：只汇总真实回传的 tokens；null 保留 null（界面显示「—」），不把缺失当 0 */
export function summarizeUsage(run: Pick<ExpertTeamRunVo, 'leadTokens' | 'members'> | null | undefined): TeamUsageSummary {
  const lead = run?.leadTokens ?? null;
  const members = (run?.members ?? []).map((m) => ({
    runId: m.runId,
    name: m.name,
    totalTokens: typeof m.usage?.totalTokens === 'number' ? m.usage.totalTokens : null
  }));
  let total: number | null = null;
  const add = (n: number | null) => {
    if (n === null) return;
    total = (total ?? 0) + n;
  };
  add(lead);
  members.forEach((m) => add(m.totalTokens));
  return { leadTokens: lead, members, totalTokens: total };
}

/** 成员状态 → 中文状态文案（状态灯旁的字） */
export function memberStatusText(status: string | null | undefined): string {
  switch (status) {
    case 'running':
      return '执行中';
    case 'waiting':
      return '排队中';
    case 'blocked':
      return '已阻塞';
    case 'completed':
      return '已完成';
    case 'failed':
      return '失败';
    case 'cancelled':
      return '已取消';
    case 'lost':
      return '已丢失';
    default:
      return status ? String(status) : '等待中';
  }
}

/** 团状态 → 中文文案 */
export function teamRunStatusText(status: string | null | undefined): string {
  switch (status) {
    case 'pending_confirm':
      return '等待你确认';
    case 'running':
      return '执行中';
    case 'completed':
      return '已完成';
    case 'partial':
      return '部分完成';
    case 'failed':
      return '未完成';
    case 'cancelled':
      return '已取消';
    default:
      return status ? String(status) : '';
  }
}

/** 错误文案提取（与 expert.ts 的 expertErrorMessage 同口径） */
export function expertTeamErrorMessage(err: unknown, fallback: string): string {
  if (typeof err === 'string' && err.trim()) return err.trim();
  if (err && typeof err === 'object') {
    const e = err as {
      response?: { data?: { msg?: unknown } };
      msg?: unknown;
      message?: unknown;
    };
    const backendMsg = e.response?.data?.msg;
    if (typeof backendMsg === 'string' && backendMsg.trim()) return backendMsg.trim();
    if (typeof e.msg === 'string' && e.msg.trim()) return e.msg.trim();
    if (typeof e.message === 'string' && e.message.trim()) return e.message.trim();
  }
  return fallback;
}

/** 表单校验（纯函数，返回第一条错误文案；null = 通过） */
export function validateTeamForm(form: {
  name?: string | null;
  description?: string | null;
  leadExpertId?: string | null;
  memberExpertIds?: string[] | null;
}): string | null {
  const name = (form.name ?? '').trim();
  if (!name) return '请填写专家团名称';
  if ([...name].length > 40) return '专家团名称最多 40 个字';
  if ([...(form.description ?? '').trim()].length > 160) return '简介最多 160 个字';
  const lead = form.leadExpertId ? String(form.leadExpertId) : '';
  if (!lead) return '请选择主理人';
  const ids = (form.memberExpertIds ?? []).map((x) => String(x)).filter(Boolean);
  const unique = Array.from(new Set(ids));
  if (unique.length === 0) return '至少选择 1 位成员';
  if (unique.length > 4) return '成员最多 4 位';
  if (unique.includes(lead)) return '主理人不能再作为成员';
  return null;
}

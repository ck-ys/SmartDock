/**
 * 画像 / 分析页面展示层纯函数（WS-D1 缺陷修复）
 *
 * 只做「后端枚举 / 内部标识 → 界面人话」的映射与互斥状态判断，
 * 不依赖 Vue / DOM，便于 node 环境单测。共享映射优先走 `@/utils/domainLabels`，
 * 共享字典暂未覆盖的少量值（visitor / order / EXISTS / NOT_EXISTS）在此做本地回退。
 */
import {
  analyticsBrowserLabel,
  analyticsDeviceLabel,
  analyticsEventLabel,
  profileConditionOpLabel,
  profileFieldLabel,
  profileIdentityTypeLabel,
  profileOperatorLabel,
  profileWindowLabel as sharedProfileWindowLabel
} from '@/utils/domainLabels';

const SUBJECT_TYPE_FALLBACK: Record<string, string> = {
  user: '用户',
  member: '成员',
  visitor: '访客',
  anonymous: '访客',
  order: '订单'
};

export const subjectTypeLabel = (type?: string | null): string => {
  const raw = String(type ?? '').trim();
  if (!raw) return '—';
  const shared = profileIdentityTypeLabel(raw);
  if (shared !== raw) return shared;
  return SUBJECT_TYPE_FALLBACK[raw] || raw;
};

export interface SubjectLike {
  displayName?: string | null;
  subjectType?: string | null;
  subjectId?: string | number | null;
}

/** 「管理员 user · 1」→「管理员（用户 1）」 */
export const subjectDisplayLabel = (row: SubjectLike): string => {
  const id = String(row.subjectId ?? '').trim();
  const type = subjectTypeLabel(row.subjectType);
  const name = String(row.displayName ?? '').trim();
  if (name && name !== id) return id ? `${name}（${type} ${id}）` : name;
  return id ? `${type} ${id}` : name || '—';
};

export interface ProfileRuleCondition {
  field?: string | null;
  op?: string | null;
  value?: unknown;
}

export interface ProfileRuleLike {
  match?: string | null;
  conditions?: ProfileRuleCondition[] | null;
}

const conditionOpLabel = (op?: string | null): string => {
  const raw = String(op ?? '').trim().toUpperCase();
  if (raw === 'EXISTS') return '存在';
  if (raw === 'NOT_EXISTS') return '不存在';
  return profileConditionOpLabel(op);
};

/** 分群规则摘要：「totalScore LT 60」→「总分低于 60」 */
export const segmentsRuleSummary = (rule?: ProfileRuleLike | null): string => {
  const conditions = (rule?.conditions || []).filter(Boolean);
  if (!conditions.length) return '未配置条件';
  return conditions
    .map((condition) => {
      const field = profileFieldLabel(condition.field);
      const op = conditionOpLabel(condition.op);
      const hasValue =
        condition.value !== undefined &&
        condition.value !== null &&
        String(condition.value).trim() !== '';
      const value = hasValue ? ` ${String(condition.value).trim()}` : '';
      const connector = field.includes('：') ? ' ' : '';
      return `${field}${connector}${op}${value}`;
    })
    .join(rule?.match === 'ANY' ? ' 或 ' : ' 且 ');
};

const RUN_STATUS_LABEL: Record<string, string> = {
  DONE: '完成',
  FAILED: '失败',
  RUNNING: '进行中',
  PARTIAL: '部分成功',
  SKIPPED: '超限跳过'
};

export const runStatusLabel = (status?: string | null): string => {
  const raw = String(status ?? '').trim();
  if (!raw) return '—';
  return RUN_STATUS_LABEL[raw] || raw;
};

const DELETION_STATUS_LABEL: Record<string, string> = {
  EXECUTED: '已执行',
  FAILED: '失败'
};

export const deletionStatusLabel = (status?: string | null): string => {
  const raw = String(status ?? '').trim();
  if (!raw) return '—';
  return DELETION_STATUS_LABEL[raw] || raw;
};

export interface ProfileMainLike {
  eventCount?: number | string | null;
  totalScore?: number | string | null;
  noDimensions?: boolean | null;
  pendingReview?: boolean | null;
}

/** 画像列表状态互斥：未算分（无维度 / 无总分）时不再同时显示「已上手」 */
export const profileStatusLabel = (row: ProfileMainLike): string => {
  if (row.pendingReview) return '待联系';
  if (!Number(row.eventCount ?? 0)) return '还没用';
  const scoreMissing = row.totalScore === null || row.totalScore === undefined || row.totalScore === '';
  if (scoreMissing || row.noDimensions) return '未评估';
  return '已上手';
};

export const ruleVersionLabel = (version?: string | null): string => {
  const raw = String(version ?? '').trim();
  if (!raw) return '—';
  if (raw === 'v1-builtin' || /(^|-)builtin$/.test(raw)) return '内置模型';
  return raw;
};

export const ruleRevisionLabel = (revision?: number | string | null): string => {
  if (revision === null || revision === undefined || revision === '') return '—';
  const n = Number(revision);
  if (!Number.isFinite(n)) return String(revision);
  return `版本 ${n + 1}`;
};

export const profileModelCodeLabel = (
  model?: { modelCode?: string | null; builtin?: string | null } | null
): string => {
  const code = String(model?.modelCode ?? '').trim();
  if (!code) return '—';
  if (String(model?.builtin ?? '') === '1' && code === 'rfm-default') return '默认 RFM 模型';
  return code;
};

export const profileModelRemark = (remark?: string | null): string => {
  const raw = String(remark ?? '').trim();
  if (!raw) return '无说明';
  if (raw.includes('内置 RFM 演示模型')) return '内置评分模型，可在画像工作室复制后修改';
  return raw;
};

/** 共享字典的 all-time 为「全部时间」，板面验收口径要求「历史累计」；仅此值本地覆盖 */
export const profileWindowLabel = (window?: string | null): string => {
  const raw = String(window ?? '').trim();
  if (raw === 'all-time') return '历史累计';
  return sharedProfileWindowLabel(window);
};

/** 画像详情维度事实标签：numeratorCount / missing / operator / window 等 key 改中文 */
export const profileFactTagLabel = (dimName: string, key: string, value: unknown): string | null => {
  if (key === 'evidence' || value === null || value === undefined) return null;
  if (typeof value === 'object') return null;
  const text = String(value);
  if (!text) return null;
  if (key === 'window') return `${dimName} · 时间窗 ${profileWindowLabel(text)}`;
  if (key === 'operator') return `${dimName} · 算子 ${profileOperatorLabel(text)}`;
  if (key === 'missing') return `${dimName} · ${text === 'true' ? '缺失' : '未缺失'}`;
  if (key === 'numeratorCount') return `${dimName} · 命中数 ${text}`;
  if (key === 'denominatorCount') return `${dimName} · 分母数 ${text}`;
  if (key === 'lastText') return `${dimName} · 最近值 ${text}`;
  return `${dimName} · ${key}=${text}`;
};

const isUnknownAnalytics = (raw?: string | null): boolean => {
  const text = String(raw ?? '').trim().toLowerCase();
  return !text || text === '(未知)' || text === 'unknown';
};

export const analyticsBreakdownLabel = (type: string, label?: string | null): string => {
  if (type === 'event') return analyticsEventLabel(label);
  if (type === 'device') return analyticsDeviceLabel(label);
  if (type === 'browser') return analyticsBrowserLabel(label);
  const raw = String(label ?? '').trim();
  return raw || '—';
};

export interface AnalyticsBreakdownLike {
  label?: string | null;
  pv?: number;
  uv?: number;
  visits?: number;
  events?: number;
  share?: number | string;
}

/**
 * 终端 / 浏览器分布：已知项保留在表格，未识别项单独拆出，
 * 避免把「(未知) 100%」当成真实分布展示。
 */
export const splitAnalyticsBreakdown = <T extends AnalyticsBreakdownLike>(
  type: string,
  rows?: T[] | null
): { known: Array<T & { label: string; rawLabel: string }>; unknown: Array<T & { label: string; rawLabel: string }> } => {
  const list = rows || [];
  const mapped = list.map((row) => ({
    ...row,
    rawLabel: String(row.label ?? ''),
    label: analyticsBreakdownLabel(type, row.label)
  }));
  if (type !== 'device' && type !== 'browser') return { known: mapped, unknown: [] };
  const known: Array<T & { label: string; rawLabel: string }> = [];
  const unknown: Array<T & { label: string; rawLabel: string }> = [];
  list.forEach((row, index) => {
    if (isUnknownAnalytics(row.label)) unknown.push(mapped[index]);
    else known.push(mapped[index]);
  });
  return { known, unknown };
};

export type AnalyticsBreakdownState = 'loading' | 'error' | 'empty' | 'unknown-only' | 'mixed' | 'known';

export interface AnalyticsBreakdownSummary<T extends AnalyticsBreakdownLike = AnalyticsBreakdownLike> {
  state: AnalyticsBreakdownState;
  known: Array<T & { label: string; rawLabel: string }>;
  unknown: Array<T & { label: string; rawLabel: string }>;
  reason: string;
  canDrill: boolean;
}

export const analyticsBreakdownUnknownReason = (type: string): string => {
  if (type === 'device') return '未识别设备类型，暂时无法按设备类型分组。';
  if (type === 'browser') return '未识别浏览器，暂时无法按浏览器分组。';
  return '';
};

/**
 * Q4-1：终端 / 浏览器卡的展示状态判定。
 * 纯未识别（无已识别行、有未识别记录）走 unknown-only；真正零条、读取中、读取失败各有独立状态；
 * 混合分类保留已识别真行并附未识别原行。后端按原始值分组、各组自行 count(distinct visitor_id)，
 * 不同未知标签（如 (未知) 与字面 unknown）可能含同一访客，人数不可相加，展示时逐行取原次数/人数。
 */
export const summarizeAnalyticsBreakdown = <T extends AnalyticsBreakdownLike>(
  type: string,
  rows: T[] | null | undefined,
  flags: { loading?: boolean; failed?: boolean } = {}
): AnalyticsBreakdownSummary<T> => {
  const split = splitAnalyticsBreakdown(type, rows);
  const list = rows || [];
  let state: AnalyticsBreakdownState;
  if (list.length === 0 && flags.loading) state = 'loading';
  else if (list.length === 0 && flags.failed) state = 'error';
  else if (split.known.length > 0 && split.unknown.length > 0) state = 'mixed';
  else if (split.known.length > 0) state = 'known';
  else if (split.unknown.length > 0) state = 'unknown-only';
  else state = 'empty';
  return {
    state,
    ...split,
    reason: analyticsBreakdownUnknownReason(type),
    canDrill: split.known.length > 0
  };
};

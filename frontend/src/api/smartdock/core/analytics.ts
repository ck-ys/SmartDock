import request from '@/utils/request';

/**
 * 分析中心 API：流量概览/趋势/下钻、访问明细、漏斗、留存、自定义分析、
 * CSV 导入与重建汇总。
 *
 * 约定同 profile.ts：R 信封由 request 拦截器返回，`r()` 解包业务体；
 * 分页接口的 rows/total 在顶层，`table()` 原样返回。
 */
const BASE = '/analytics';

const r = async <T>(config: Record<string, any>): Promise<T> => {
  const res: any = await request(config);
  return res.data as T;
};

const table = async <T>(config: Record<string, any>): Promise<TableDataInfo<T>> => {
  return (await request(config)) as unknown as TableDataInfo<T>;
};

export interface AnalyticsOverviewNumbers {
  pv: number;
  uv: number;
  visits: number;
  events: number;
  newVisitors: number;
  returningVisitors: number;
  bounces: number;
  durationSeconds: number;
  bounceRate: number | string;
  avgDuration: number | string;
  pagesPerVisit: number | string;
  newRate: number | string;
}

export interface AnalyticsOverview {
  source: string;
  days: number;
  from: string;
  to: string;
  current: AnalyticsOverviewNumbers;
  previous: AnalyticsOverviewNumbers;
  delta: Record<string, number | string>;
}

export interface AnalyticsTrendPoint {
  statDate: string;
  pv: number;
  uv: number;
  visits: number;
  events: number;
  newVisitors: number;
  returningVisitors: number;
  bounces: number;
  durationSeconds: number;
  bounceRate: number | string;
  avgDuration: number | string;
}

export interface AnalyticsBreakdownRow {
  label: string;
  pv: number;
  uv: number;
  visits: number;
  events?: number;
  share: number | string;
}

export interface AnalyticsBreakdown {
  source: string;
  type: string;
  days: number;
  from: string;
  to: string;
  rows: AnalyticsBreakdownRow[];
}

export interface AnalyticsSession {
  sessionId: string;
  tenantId: string;
  source: string;
  sessionKey?: string;
  visitorId: string;
  subjectType?: string;
  subjectId?: string;
  anonymousId?: string;
  isNewVisitor?: string;
  startedAt: string;
  endedAt?: string;
  lastEventAt?: string;
  durationSeconds?: number;
  pageViews?: number;
  eventCount?: number;
  isBounce?: string;
  entryPage?: string;
  exitPage?: string;
  referrer?: string;
  sourceChannel?: string;
  campaign?: string;
  deviceType?: string;
  os?: string;
  browser?: string;
  country?: string;
  province?: string;
  city?: string;
  searchTerm?: string;
  /** 显示名：登录主体取昵称，匿名访客为「访客 #尾4位」（后端回填，2026-10-30 题10） */
  displayName?: string;
  /** user = 登录主体 / visitor = 匿名访客 */
  identityType?: 'user' | 'visitor';
}

export interface AnalyticsSessionQuery {
  source: string;
  days?: number;
  fromDate?: string;
  toDate?: string;
  visitorId?: string;
  subjectId?: string;
  deviceType?: string;
  browser?: string;
  country?: string;
  bounce?: string;
  keyword?: string;
  pageNum?: number;
  pageSize?: number;
}

export interface AnalyticsTimelineItem {
  eventId: string;
  eventName: string;
  occurredTime: string;
  pageUrl?: string;
  title?: string;
  referrer?: string;
  props?: Record<string, any>;
  context?: Record<string, any>;
}

export interface AnalyticsSessionDetail {
  session: AnalyticsSession;
  timeline: AnalyticsTimelineItem[];
  pages: { pageUrl: string; count: number }[];
  /** 批11: 无 profile:pii:behavior 权限时为 true, 时间线被拦 */
  behaviorBlocked?: boolean;
}

export interface AnalyticsFunnelStepDef {
  eventName: string;
  name?: string;
}

export interface AnalyticsFunnel {
  funnelId: string;
  tenantId: string;
  source: string;
  funnelCode: string;
  funnelName: string;
  /** steps 是 JSONB，接口按字符串返回 */
  steps: string | AnalyticsFunnelStepDef[];
  windowDays: number;
  enabled: string;
  builtin: string;
  remark?: string;
  createTime?: string;
}

export interface AnalyticsFunnelStepResult extends AnalyticsFunnelStepDef {
  count: number;
  rate: number | string;
  stepRate: number | string;
  avgSeconds: number | string;
}

export interface AnalyticsFunnelBreakdownGroup {
  label: string;
  visitors: number;
  steps: { eventName: string; name?: string; count: number; rate: number | string }[];
  overallRate: number | string;
}

export interface AnalyticsFunnelResult {
  funnelId?: string;
  source: string;
  days: number;
  windowDays: number;
  visitors: number;
  steps: AnalyticsFunnelStepResult[];
  overallRate: number | string;
  /** R2-3 拆解维度 channel/device/os/browser, 空=整体口径 */
  breakdown?: string;
  breakdownGroups?: AnalyticsFunnelBreakdownGroup[];
}

export interface AnalyticsFunnelSaveBo {
  funnelId?: string;
  source?: string;
  funnelCode?: string;
  funnelName?: string;
  steps?: AnalyticsFunnelStepDef[];
  windowDays?: number;
  enabled?: string;
  remark?: string;
}

export interface AnalyticsRetentionCell {
  day: number;
  visitors: number;
  rate: number | string;
}

export interface AnalyticsRetentionCohort {
  cohort: string;
  total: number;
  cells: AnalyticsRetentionCell[];
}

export interface AnalyticsRetention {
  source: string;
  days: number;
  window: number;
  /** R2-3 粒度 day/week/month(自然周=ISO 周一, 自然月) */
  granularity?: string;
  /** R2-3 口径: false=恰好第N期, true=该期或之后 */
  cumulative?: boolean;
  cohorts: AnalyticsRetentionCohort[];
}

export interface AnalyticsCustomBo {
  source: string;
  days?: number;
  dimension?: string;
  metric?: string;
  limit?: number;
}

export interface AnalyticsCustomPoint {
  label: string;
  value: number;
}

export interface AnalyticsCustomResult {
  dimension: string;
  metric: string;
  days: number;
  points: AnalyticsCustomPoint[];
}

export interface AnalyticsImportResult {
  received: number;
  written: number;
  skipped: number;
}

// ---------------------------------------------------------------- E 片上手指标

/**
 * 采用度/两步上手漏斗(单源重构 E 片): 周活/本周新同事/首周激活 + 登录→核心动作两步。
 * 周活与新同事固定看最近 7 天; loginUsers/coreUsers/events 随所选窗口 days。
 */
export interface AnalyticsAdoption {
  source: string;
  days: number;
  /** 最近 7 天有使用(去重用户键) */
  weeklyActive: number;
  /** 最近 7 天首次使用的新同事数(首见物化表口径) */
  newUsers: number;
  /** 本周新同事里, 首见后 7 天内完成过任一核心操作的人数 */
  activated: number;
  /** 首周激活率; 新同事为 0 时后端给 null 显示「—」(RuoYi 把 BigDecimal 序列化成字符串, 前端按串处理);
   * 分母只含已定性者(小修包件6) */
  activationRate: number | string | null;
  /** 首周观察期未满且还没做核心动作的人数(不进激活率分母, 前端单列提示);
   * 边界按「截至今日」计——首见+7 天正好等于今天零点的人已定性, 与后端窗口口径一致;
   * 可选: 滚动升级期旧实例不返回该字段, 前端按缺省不显示 */
  observing?: number;
  /** 所选窗口内登录过的人数 */
  loginUsers: number;
  /** 所选窗口内完成过核心操作的人数 */
  coreUsers: number;
  /** 所选窗口内使用次数(全部事件) */
  events: number;
}

export const getAnalyticsAdoption = (source: string, days = 30) =>
  r<AnalyticsAdoption>({ url: `${BASE}/adoption`, method: 'get', params: { source, days } });

export interface AnalyticsRebuildResult {
  source: string;
  days: number;
  sessions: number;
  dailyRows: number;
  from: string;
  to: string;
}

export const getAnalyticsOverview = (source: string, days = 30) =>
  r<AnalyticsOverview>({ url: `${BASE}/overview`, method: 'get', params: { source, days } });

export const getAnalyticsTrend = (source: string, days = 30) =>
  r<AnalyticsTrendPoint[]>({ url: `${BASE}/trend`, method: 'get', params: { source, days } });

export const getAnalyticsBreakdown = (source: string, days = 30, type = 'device', limit = 20) =>
  r<AnalyticsBreakdown>({ url: `${BASE}/breakdown`, method: 'get', params: { source, days, type, limit } });

export const pageAnalyticsSessions = (query: AnalyticsSessionQuery) =>
  table<AnalyticsSession>({ url: `${BASE}/sessions`, method: 'get', params: query });

export const getAnalyticsSession = (sessionId: string) => r<AnalyticsSessionDetail>({ url: `${BASE}/session/${sessionId}`, method: 'get' });

export const listAnalyticsFunnels = (source: string) => r<AnalyticsFunnel[]>({ url: `${BASE}/funnels`, method: 'get', params: { source } });

export const saveAnalyticsFunnel = (data: AnalyticsFunnelSaveBo) => r<AnalyticsFunnel>({ url: `${BASE}/funnel/save`, method: 'post', data });

export const deleteAnalyticsFunnel = (funnelId: string) => r<boolean>({ url: `${BASE}/funnel/${funnelId}/delete`, method: 'post' });

export const previewAnalyticsFunnel = (data: AnalyticsFunnelSaveBo & { funnelId?: string; days?: number; breakdown?: string }) =>
  r<AnalyticsFunnelResult>({ url: `${BASE}/funnel/preview`, method: 'post', data });

export const getAnalyticsRetention = (source: string, days = 30, window = 7, granularity = 'day', cumulative = false) =>
  r<AnalyticsRetention>({ url: `${BASE}/retention`, method: 'get', params: { source, days, window, granularity, cumulative } });

export const runAnalyticsCustom = (data: AnalyticsCustomBo) => r<AnalyticsCustomResult>({ url: `${BASE}/custom`, method: 'post', data });

// ---------------------------------------------------------------- R2-4 我的视图

export interface AnalyticsCustomReport {
  reportId: string;
  reportName: string;
  source: string;
  dimension: string;
  metric: string;
  days: number;
  limitRows: number;
  createTime?: string;
}

export const listAnalyticsReports = () =>
  r<AnalyticsCustomReport[]>({ url: `${BASE}/report/list`, method: 'get' });

export const saveAnalyticsReport = (data: Partial<AnalyticsCustomReport>) =>
  r<string>({ url: `${BASE}/report/save`, method: 'post', data });

export const removeAnalyticsReport = (reportId: string) =>
  r<void>({ url: `${BASE}/report/${reportId}/remove`, method: 'post' });

export const importAnalyticsCsv = (source: string, csv: string) =>
  r<AnalyticsImportResult>({ url: `${BASE}/import`, method: 'post', data: { source, csv } });

export const rebuildAnalytics = (source: string, days = 30) =>
  r<AnalyticsRebuildResult>({ url: `${BASE}/rebuild`, method: 'post', params: { source, days } });

// ---------------------------------------------------------------- 批8 分析深度

export interface AnalyticsPathNode {
  name: string;
  value: number;
}

export interface AnalyticsPathLink {
  source: string;
  target: string;
  value: number;
}

export interface AnalyticsPaths {
  source: string;
  days: number;
  start: string | null;
  visitors: number;
  nodes: AnalyticsPathNode[];
  links: AnalyticsPathLink[];
  entries: { page: string; visitors: number }[];
}

export interface AnalyticsFunnelLossStep {
  eventName: string;
  count: number;
  lost: number;
  next?: { label: string; count: number }[];
}

export interface AnalyticsFunnelLoss {
  funnelId?: string;
  source: string;
  days: number;
  windowDays: number;
  steps: AnalyticsFunnelLossStep[];
}

/* E 片三席回修: 渠道归因卡/类型/请求函数随访客口径一并退役删除;
   后端 /analytics/attribution 端点保留, 批末统一定夺去留 */

export interface AnalyticsActivity {
  source: string;
  days: number;
  /** 实际显示的图表区间（含端点，YYYY-MM-DD） */
  from: string;
  to: string;
  dayList: string[];
  dau: number[];
  wau: number[];
  mau: number[];
  sticky: (number | null)[];
  latest: { dau: number | null; wau: number | null; mau: number | null; sticky: number | null };
  newVsReturning: { statDate?: string; newVisitors: number; returningVisitors: number };
}

export const ANALYTICS_DAY_LIMIT = 365;
export const ANALYTICS_ACTIVITY_DAY_LIMIT = 90;

/** 各页签可选天数上限：活跃分析最多 90 天，其余报表保持 365 天 */
export const analyticsDayLimit = (tab: string): number => (tab === 'activity' ? ANALYTICS_ACTIVITY_DAY_LIMIT : ANALYTICS_DAY_LIMIT);

/** 按页签上限夹取天数；空值/非法值回落 30，与旧首页默认口径一致 */
export const clampAnalyticsDays = (tab: string, value: unknown): number => {
  const n = Number(value);
  const normalized = Number.isFinite(n) && n !== 0 ? Math.trunc(n) : 30;
  return Math.min(Math.max(normalized, 1), analyticsDayLimit(tab));
};

/** 页头图表区间取接口实际响应，避免沿用上次查询或 overview 的区间 */
export const activityHeaderText = (activity?: { from?: string; to?: string } | null): string => {
  if (!activity?.from || !activity?.to) return '图表区间 —';
  return `图表区间 ${activity.from} 至 ${activity.to}`;
};

/** 图下会话构成：数值是会话次数而不是人数，必须带对应日期与「次」 */
export const activityCompositionText = (mix?: { statDate?: string; newVisitors?: number; returningVisitors?: number } | null): string => {
  const fmt = (v?: number) => {
    if (v === undefined || v === null || Number.isNaN(Number(v))) return '—';
    return Number(v).toLocaleString('zh-CN');
  };
  return `会话构成（${mix?.statDate || '—'}）首次会话 ${fmt(mix?.newVisitors)} 次 · 回访会话 ${fmt(mix?.returningVisitors)} 次`;
};

export interface AnalyticsRealtimeMinute {
  minute: string;
  events: number;
  pv: number;
  visitors: number;
}

export interface AnalyticsRealtime {
  source: string;
  now: string;
  windowMinutes: number;
  summary: { visitors: number; pv: number; events: number; newVisitors: number };
  minutes: AnalyticsRealtimeMinute[];
}

export interface AnalyticsCrossSourceRow {
  source: string;
  events: number;
  visitors: number;
  lastAt: string;
}

export interface AnalyticsCrossSource {
  days: number;
  sources: AnalyticsCrossSourceRow[];
}

export const getAnalyticsPaths = (source: string, days = 30, start?: string) =>
  r<AnalyticsPaths>({ url: `${BASE}/paths`, method: 'get', params: { source, days, start } });

export const getAnalyticsFunnelLoss = (data: { funnelId?: string; days?: number }) =>
  r<AnalyticsFunnelLoss>({ url: `${BASE}/funnel/loss`, method: 'post', data });

export const getAnalyticsActivity = (source: string, days = 30) =>
  r<AnalyticsActivity>({ url: `${BASE}/activity`, method: 'get', params: { source, days } });

export const getAnalyticsRealtime = (source: string) =>
  r<AnalyticsRealtime>({ url: `${BASE}/realtime`, method: 'get', params: { source }, custom: { silent: true } });

export const getAnalyticsCrossSource = (days = 30) =>
  r<AnalyticsCrossSource>({ url: `${BASE}/cross-source`, method: 'get', params: { days } });

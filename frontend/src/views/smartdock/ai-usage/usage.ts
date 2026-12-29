/**
 * 「用量与成本」页的纯函数口径（Q4-1 成本看板）。
 *
 * 三条硬口径：
 * 1. 缺模型价格（金额 null 或 costKnown=false / 非数字）只能显示 `--`，绝不用 ¥0.00 冒充；
 * 2. 角色视角按权限串分层：普通成员只看本人；租户管理员看本租户按人汇总与明细；
 *    平台管理员可按选中租户看同一汇总；
 * 3. 按人汇总里 operatorId 为空的桶显示「系统/未归属」，原样保留不丢弃。
 * 不算请求、不碰浏览器对象，node 环境可直接单测。
 */
import type { AiUsageByOperatorRow } from '@/api/smartdock/ai/types';

export const SUPER_PERMISSION = '*:*:*';
export const USAGE_VIEW_PERM = 'smartdock:usage:view';
export const USAGE_TENANT_PERM = 'smartdock:usage:tenant';
export const USAGE_PLATFORM_PERM = 'smartdock:usage:platform';

/** 缺价格占位（绝不显示 ¥0.00 / 0） */
export const MISSING_COST = '--';
/** 空操作人桶的显示名（后端 operator_id 为空的行） */
export const SYSTEM_OPERATOR_LABEL = '系统/未归属';

/** 严格金额格式：null / undefined / NaN / Infinity / costKnown=false → -- */
export function formatCost(value: number | null | undefined, known = true, currency?: string): string {
  if (known === false || value === null || value === undefined) return MISSING_COST;
  const n = Number(value);
  if (!Number.isFinite(n)) return MISSING_COST;
  const symbol = currency && currency !== 'CNY' ? currency : '¥';
  // 六位小数扫读吃力：0 或 ≥1 分显示两位，更小保留四位
  const digits = n === 0 || Math.abs(n) >= 0.01 ? 2 : 4;
  return `${symbol}${n.toFixed(digits)}`;
}

/** 计数 / tokens 的千分位显示；缺失或非数字 → -- */
function formatInteger(value: number | null | undefined): string {
  if (value === null || value === undefined) return MISSING_COST;
  const n = Number(value);
  if (!Number.isFinite(n)) return MISSING_COST;
  return n.toLocaleString('en-US');
}

export function formatTokens(value: number | null | undefined): string {
  return formatInteger(value);
}

export function formatCount(value: number | null | undefined): string {
  return formatInteger(value);
}

export interface UsageViewPermissions {
  /** 能否看「本租户按人汇总」表（租户管理员 / 平台管理员 / 通配） */
  canViewByOperator: boolean;
  /** 能否切换租户（平台管理员 / 通配） */
  canSelectTenant: boolean;
  /** 能否看原管理侧明细 / 分析 / 导出页签 */
  canViewDetail: boolean;
}

/** 按权限串判定角色视角；旧权限 smartdock:ai-config:query 不再作为管理员门槛 */
export function usageViewPermissions(permissions: readonly string[] | null | undefined): UsageViewPermissions {
  const list = permissions ?? [];
  const has = (perm: string) => list.includes(SUPER_PERMISSION) || list.includes(perm);
  const isPlatform = has(USAGE_PLATFORM_PERM);
  const isTenant = has(USAGE_TENANT_PERM);
  return {
    canViewByOperator: isTenant || isPlatform,
    canSelectTenant: isPlatform,
    canViewDetail: isTenant || isPlatform
  };
}

export interface UsageTenantParams {
  tenantId?: string;
}

/**
 * Q22 租户上下文：平台管理员选中租户的 tenantId 要贯穿成本看板全部 7 个接口；
 * 非平台管理员（租户管理员 / 普通成员）一律不传，由后端强制本租户（传别租户 403/忽略）。
 */
export function usageTenantParams(
  permissions: readonly string[] | null | undefined,
  selectedTenantId?: string | null
): UsageTenantParams {
  const perms = usageViewPermissions(permissions);
  if (!perms.canSelectTenant) return {};
  const id = String(selectedTenantId ?? '').trim();
  return id ? { tenantId: id } : {};
}

/**
 * 初始「查看租户」：平台管理员全局切换单位后，本地镜像（dynamic-tenant）优先于登录租户；
 * 否则页面会把登录租户 A 显式传给后端，覆盖全局当前单位 B（后端 TenantContext 显式参数优先）。
 * 镜像为空/空白时回退登录租户，两端都 trim。
 */
export function initialUsageTenantId(defaultTenantId?: unknown, mirrorTenantId?: unknown): string {
  const mirror = String(mirrorTenantId ?? '').trim();
  if (mirror) return mirror;
  return String(defaultTenantId ?? '').trim();
}

type OperatorLike = Pick<AiUsageByOperatorRow, 'operatorId' | 'operatorName'>;

/** 是否为系统 / 未归属桶（operatorId 为空串、null、undefined 都算） */
export function isSystemOperator(row: Pick<AiUsageByOperatorRow, 'operatorId'>): boolean {
  return row.operatorId === null || row.operatorId === undefined || String(row.operatorId).trim() === '';
}

/** 操作人显示名：空操作人固定显示「系统/未归属」，有名显示名，无名但有 ID 显示「用户 <id>」 */
export function operatorLabel(row: OperatorLike): string {
  if (isSystemOperator(row)) return SYSTEM_OPERATOR_LABEL;
  const name = String(row.operatorName ?? '').trim();
  if (name) return name;
  return `用户 ${String(row.operatorId).trim()}`;
}

export interface OperatorSummaryViewRow {
  key: string;
  label: string;
  callsText: string;
  tokensText: string;
  costText: string;
  isSystem: boolean;
}

/** 按人汇总表行的展示数据：保留顺序与「系统/未归属」空桶，金额严格格式化 */
export function toOperatorViewRows(rows: readonly AiUsageByOperatorRow[] | null | undefined): OperatorSummaryViewRow[] {
  return (rows ?? []).map((row, index) => {
    const system = isSystemOperator(row);
    return {
      key: system ? `system-${index}` : String(row.operatorId),
      label: operatorLabel(row),
      callsText: formatCount(row.calls),
      tokensText: formatTokens(row.tokens),
      costText: formatCost(row.costAmount, row.costKnown !== false),
      isSystem: system
    };
  });
}

/** Q5.7：按人汇总接口缺省按近 30 天统计（后端 parseRange 默认 end-29 天）；后端补窗口字段时优先按字段展示 */
export const OPERATOR_WINDOW_DEFAULT_DAYS = 30;

export function resolveOperatorWindowLabel(payload?: any): string {
  const days = Number(payload?.windowDays ?? payload?.days);
  if (Number.isFinite(days) && days > 0) return `近 ${days} 天`;
  const begin = String(payload?.beginDate ?? '').trim();
  const end = String(payload?.endDate ?? '').trim();
  if (begin && end) return `近 ${OPERATOR_WINDOW_DEFAULT_DAYS} 天（${begin} ~ ${end}）`;
  return `近 ${OPERATOR_WINDOW_DEFAULT_DAYS} 天`;
}

/** Q5.7：按人合计调用数——后端新增 callsTotal / totalCalls 时优先用字段，缺省按行累加 */
export function resolveOperatorCallsTotal(payload: any, rows: readonly AiUsageByOperatorRow[] | null | undefined): number {
  const fromPayload = Number(payload?.callsTotal ?? payload?.totalCalls);
  if (Number.isFinite(fromPayload) && fromPayload >= 0) return fromPayload;
  return (rows ?? []).reduce((sum, row) => sum + (Number(row.calls) || 0), 0);
}

/** Q5.7：按人合计（近 30 天）与调用明细合计对账展示；明细有筛选或拿不到总数时不硬对 */
export function usageReconcileText(operatorCalls: number, detailTotal: number | null | undefined, detailFiltered = false): string {
  const operator = Number(operatorCalls);
  if (!Number.isFinite(operator)) return '';
  if (detailTotal === null || detailTotal === undefined) return '';
  const total = Number(detailTotal);
  if (!Number.isFinite(total)) return '';
  if (detailFiltered) return `调用明细按当前筛选共 ${formatCount(total)} 次`;
  const diff = total - operator;
  if (diff === 0) return `与调用明细合计 ${formatCount(total)} 次一致`;
  const sign = diff > 0 ? '多' : '少';
  return `调用明细全部时间共 ${formatCount(total)} 次（比近 30 天${sign} ${formatCount(Math.abs(diff))} 次）`;
}

/**
 * 写操作审计 / 清理报告页纯函数（Q20/Q22）。
 *
 * 口径：
 * - 清理报告字段缺失显示 `—` 或 `--`，绝不拿 0 冒充（与成本看板严格金额同原则）；
 * - 跨租户操作日志字段（真实操作人 / 登录租户 / 目标租户 / 平台管理员标记）在旧后端不下发时
 *   仍能显示，空值统一落占位符；
 * - 所有函数不碰浏览器对象，node 环境可单测。
 */

import { cleanupTableLabel } from '@/utils/domainLabels';

export interface CleanupReportRow {
  id?: string | number | null;
  tenantId?: string | null;
  /** 表计数：对象 map / 数组 / JSON 字符串三种常见形状都兼容 */
  tableCounts?: Record<string, number> | string | Array<Record<string, unknown>> | null;
  fileCount?: number | null;
  automationTransferredCount?: number | null;
  automationCancelledCount?: number | null;
  retentionDeadline?: string | null;
  operatorName?: string | null;
  createTime?: string | null;
}

export interface CleanupReportRowView {
  id: string;
  tableCountsText: string;
  fileCountText: string;
  automationText: string;
  retentionDeadlineText: string;
  operatorText: string;
  createTimeText: string;
}

/** 非负数字统一千分位；缺失或非数字 → `--`（不显示 0） */
export function formatCleanupCount(value: unknown): string {
  if (value === null || value === undefined || value === '') return '--';
  const n = Number(value);
  if (!Number.isFinite(n)) return '--';
  return n.toLocaleString('en-US');
}

/** 表计数：对象 / 数组 / JSON 字符串都转成人话键值串；空值显示 `—` */
export function formatTableCounts(value: CleanupReportRow['tableCounts']): string {
  if (value === null || value === undefined || value === '') return '—';
  let data: unknown = value;
  if (typeof value === 'string') {
    const text = value.trim();
    if (!text) return '—';
    try {
      data = JSON.parse(text);
    } catch {
      return text;
    }
  }
  if (Array.isArray(data)) {
    const parts = data
      .map((item) => {
        if (!item || typeof item !== 'object') return '';
        const rec = item as Record<string, unknown>;
        const name = String(rec.tableName ?? rec.table ?? rec.name ?? '').trim();
        const count = formatCleanupCount(rec.count ?? rec.value);
        if (!name && count === '--') return '';
        return `${name ? cleanupTableLabel(name) : '未命名数据'} ${count}`;
      })
      .filter(Boolean);
    return parts.length ? parts.join('；') : '无';
  }
  if (data && typeof data === 'object') {
    const entries = Object.entries(data as Record<string, unknown>);
    if (!entries.length) return '无';
    return entries.map(([name, count]) => `${cleanupTableLabel(name)} ${formatCleanupCount(count)}`).join('；');
  }
  return '—';
}

/** 自动化转交 / 取消数：分开显示；只缺一个另一个仍显示；两个都缺 `—` */
export function formatAutomationCounts(
  row: Pick<CleanupReportRow, 'automationTransferredCount' | 'automationCancelledCount'>
): string {
  const hasTransferred = row.automationTransferredCount !== null && row.automationTransferredCount !== undefined;
  const hasCancelled = row.automationCancelledCount !== null && row.automationCancelledCount !== undefined;
  if (!hasTransferred && !hasCancelled) return '—';
  return `转交 ${hasTransferred ? formatCleanupCount(row.automationTransferredCount) : '--'} / 取消 ${
    hasCancelled ? formatCleanupCount(row.automationCancelledCount) : '--'
  }`;
}

function textOrDash(value?: string | null): string {
  const text = String(value ?? '').trim();
  return text || '—';
}

/** 清理报告整行展示数据 */
export function cleanupReportRowView(row: CleanupReportRow): CleanupReportRowView {
  return {
    id: String(row.id ?? ''),
    tableCountsText: formatTableCounts(row.tableCounts),
    fileCountText: formatCleanupCount(row.fileCount),
    automationText: formatAutomationCounts(row),
    retentionDeadlineText: textOrDash(row.retentionDeadline),
    operatorText: textOrDash(row.operatorName),
    createTimeText: textOrDash(row.createTime)
  };
}

export interface AuditCrossTenantLike {
  operatorName?: string | null;
  userName?: string | null;
  userId?: string | number | null;
  loginTenantId?: string | null;
  loginTenantName?: string | null;
  targetTenantId?: string | null;
  targetTenantName?: string | null;
  platformAdmin?: boolean | null;
  operatorIsPlatformAdmin?: boolean | null;
  operatorRole?: string | null;
}

/** 真实操作人：operatorName → userName → 用户 <id> → — */
export function auditOperatorLabel(row: AuditCrossTenantLike): string {
  const name = String(row.operatorName ?? '').trim() || String(row.userName ?? '').trim();
  if (name) return name;
  const id = row.userId;
  if (id !== null && id !== undefined && String(id).trim() !== '') return `用户 ${String(id).trim()}`;
  return '—';
}

function tenantLabel(id?: string | null, name?: string | null): string {
  const tid = String(id ?? '').trim();
  const tname = String(name ?? '').trim();
  if (tname && tid && tname !== tid) return `${tname}（${tid}）`;
  return tname || tid || '—';
}

/** 登录租户 / 目标租户：有名称显示名称（id），只有 id 显示 id，缺失 `—` */
export function auditLoginTenantLabel(row: Pick<AuditCrossTenantLike, 'loginTenantId' | 'loginTenantName'>): string {
  return tenantLabel(row.loginTenantId, row.loginTenantName);
}

export function auditTargetTenantLabel(row: Pick<AuditCrossTenantLike, 'targetTenantId' | 'targetTenantName'>): string {
  return tenantLabel(row.targetTenantId, row.targetTenantName);
}

/** 平台管理员标记：显式布尔字段或角色串，绝不靠猜 */
export function isPlatformAdminAudit(row: AuditCrossTenantLike): boolean {
  if (row.platformAdmin === true || row.operatorIsPlatformAdmin === true) return true;
  return String(row.operatorRole ?? '').trim() === 'platform_admin';
}
